package com.skycel.backend.service;

import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.dto.venta.VentaDetalleRequestDto;
import com.skycel.backend.dto.venta.VentaRequestDto;
import com.skycel.backend.dto.venta.VentaResponseDto;
import com.skycel.backend.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Pruebas unitarias de VentaService. Sin Spring ni base de datos: todos los
 * repositorios están mockeados. Cubre las reglas acordadas para esta primera
 * versión del módulo:
 *  - 1 IMEI por línea para CELULAR (cantidad = 1).
 *  - Venta a crédito (monto abonado < total) exige cliente.
 *  - Cancelar revierte stock e IMEIs.
 */
@ExtendWith(MockitoExtension.class)
class VentaServiceTest {

    @Mock private VentaRepository          ventaRepository;
    @Mock private VentaDetalleRepository   ventaDetalleRepository;
    @Mock private ProductoRepository       productoRepository;
    @Mock private ProductoMasterRepository productoMasterRepository;
    @Mock private ProductoImeiRepository   productoImeiRepository;
    @Mock private TiendaRepository         tiendaRepository;
    @Mock private CajaRepository           cajaRepository;
    @Mock private ClienteRepository        clienteRepository;
    @Mock private UsuarioRepository        usuarioRepository;
    @Mock private MovimientoCajaService    movimientoCajaService;
    @Mock private CuentaPorCobrarService   cuentaPorCobrarService;
    @Mock private VentaPagoDetalleRepository ventaPagoDetalleRepository;
    @Mock private OrdenServicioRepository  ordenServicioRepository;
    @Mock private MovimientoInventarioService movimientoInventarioService;
    @Mock private com.skycel.backend.repository.DevolucionRepository devolucionRepository;
    @Mock private ClienteService clienteService;
    @Mock private DescuentoService descuentoService;
    @Mock private PromocionEquipoService promocionEquipoService;
    @Mock private SolicitudDescuentoService solicitudDescuentoService;
    @Mock private ConfiguracionNegocioService configuracionNegocioService;
    @Mock private PermisoService permisoService;
    @Mock private NotificacionService notificacionService;

    @InjectMocks
    private VentaService ventaService;

    @Captor private ArgumentCaptor<Venta> ventaCaptor;
    @Captor private ArgumentCaptor<Producto> productoCaptor;
    @Captor private ArgumentCaptor<ProductoImei> imeiCaptor;

    private static final Integer CODTI = 1;
    private static final Integer ID_CAJA = 10;
    private static final Integer ID_VENDEDOR = 100;

    private Tienda tienda;
    private Caja caja;
    private Usuario vendedor;

    @BeforeEach
    void setUp() {
        tienda = Tienda.builder().codti(CODTI).nombre("Sucursal Centro").build();
        caja = Caja.builder().idCaja(ID_CAJA).tienda(tienda).nombreCaja("Caja 1").build();
        vendedor = Usuario.builder().idusuario(ID_VENDEDOR).username("jdoe").nombreCompleto("Juan Pérez")
                .rol(com.skycel.backend.domain.enums.Rol.VENDEDOR).tienda(tienda).build();

        lenient().when(tiendaRepository.findById(CODTI)).thenReturn(Optional.of(tienda));
        lenient().when(cajaRepository.findById(ID_CAJA)).thenReturn(Optional.of(caja));
        lenient().when(usuarioRepository.findById(ID_VENDEDOR)).thenReturn(Optional.of(vendedor));
        // Sin reglas de descuento salvo que una prueba diga lo contrario: el precio de sistema es el de lista.
        lenient().when(descuentoService.calcularDescuento(any(), any(), any())).thenReturn(BigDecimal.ZERO);
        lenient().when(descuentoService.calcularDescuento(any(), any(), any(), any())).thenReturn(BigDecimal.ZERO);
        // La tarjeta está habilitada salvo que una prueba diga lo contrario (por omisión el negocio no la acepta).
        lenient().when(configuracionNegocioService.aceptaTarjeta()).thenReturn(true);
        // Quien cobra puede autorizar un crédito personal salvo que una prueba diga lo contrario.
        lenient().when(permisoService.tiene("CREDITO_PERSONAL")).thenReturn(true);
        // Sin promoción de equipo salvo que una prueba diga lo contrario.
        lenient().when(promocionEquipoService.calcularConPrevios(any(), any())).thenAnswer(inv ->
                java.util.Collections.nCopies(((List<?>) inv.getArgument(0)).size(), PromocionEquipoService.Beneficio.NINGUNO));

        // save(...) devuelve la misma entidad recibida, como haría JPA con un save simple.
        lenient().when(ventaRepository.save(any(Venta.class))).thenAnswer(inv -> {
            Venta v = inv.getArgument(0);
            if (v.getIdventa() == null) v.setIdventa(500);
            return v;
        });
        lenient().when(ventaDetalleRepository.save(any(VentaDetalle.class))).thenAnswer(inv -> {
            VentaDetalle d = inv.getArgument(0);
            if (d.getIddetalleVenta() == null) d.setIddetalleVenta(900);
            return d;
        });
        lenient().when(productoRepository.save(any(Producto.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(productoImeiRepository.save(any(ProductoImei.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private ProductoMaster masterCelular() {
        return ProductoMaster.builder().idprodmaster(1).tipo(TipoProducto.CELULAR).nombreBase("iPhone 13").build();
    }

    private ProductoMaster masterAccesorio() {
        return ProductoMaster.builder().idprodmaster(2).tipo(TipoProducto.ACCESORIO).nombreBase("Cable USB-C").build();
    }

    private Producto productoCelular(ProductoMaster master, BigDecimal stock) {
        return Producto.builder()
                .idproducto(10).codpro("CEL-0001").tienda(tienda).productoMaster(master)
                .stock(stock).preciopro(new BigDecimal("100")).preciopub(new BigDecimal("199"))
                .build();
    }

    private Producto productoAccesorio(ProductoMaster master, BigDecimal stock) {
        return Producto.builder()
                .idproducto(20).codpro("ACC-0001").tienda(tienda).productoMaster(master)
                .stock(stock).preciopro(new BigDecimal("5")).preciopub(new BigDecimal("15"))
                .build();
    }

    private VentaDetalleRequestDto lineaCelular(String imei) {
        VentaDetalleRequestDto d = new VentaDetalleRequestDto();
        d.setIdprodmaster(1);
        d.setCantidad((short) 1);
        d.setPrecioUnitarioFinal(new BigDecimal("199"));
        d.setImei(imei);
        return d;
    }

    private VentaDetalleRequestDto lineaAccesorio(short cantidad) {
        VentaDetalleRequestDto d = new VentaDetalleRequestDto();
        d.setIdprodmaster(2);
        d.setCantidad(cantidad);
        d.setPrecioUnitarioFinal(new BigDecimal("15"));
        return d;
    }

    private VentaRequestDto ventaBase(List<VentaDetalleRequestDto> detalles) {
        VentaRequestDto dto = new VentaRequestDto();
        dto.setCodti(CODTI);
        dto.setIdCaja(ID_CAJA);
        dto.setTipoComprobante((byte) 1);
        dto.setMetodoPago((byte) 1);
        dto.setDetalles(detalles);
        return dto;
    }

    // ── Crear — CELULAR ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("crear — CELULAR")
    class CrearCelular {

        @Test
        @DisplayName("el mismo cobro enviado dos veces en el mismo instante (doble clic, claves distintas) se registra una sola vez: 409")
        void dobleClicNoDuplicaLaVenta() {
            ProductoMaster master = masterCelular();
            productoCelular(master, BigDecimal.ONE);
            ProductoImei pi = ProductoImei.builder().id(1L).productoMaster(master).tienda(tienda).precioVenta(new BigDecimal("199")).costo(new BigDecimal("100")).imei("123456789012345").estado("DISPONIBLE").build();
            when(productoMasterRepository.findById(1)).thenReturn(Optional.of(master));
            when(productoImeiRepository.findByImei("123456789012345")).thenReturn(Optional.of(pi));
            VentaRequestDto primera = ventaBase(List.of(lineaCelular("123456789012345")));
            primera.setClaveOffline("uno");
            VentaRequestDto segunda = ventaBase(List.of(lineaCelular("123456789012345")));
            segunda.setClaveOffline("dos");

            ventaService.crear(primera, ID_VENDEDOR);

            assertThatThrownBy(() -> ventaService.crear(segunda, ID_VENDEDOR))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                        assertThat(e.getReason()).contains("ya se registró");
                    });
        }

        @Test
        @DisplayName("con IMEI disponible: marca el IMEI como VENDIDO, deja constancia en el historial y calcula el total")
        void ventaExitosa_marcaImeiVendido() {
            ProductoMaster master = masterCelular();
            Producto producto = productoCelular(master, BigDecimal.ONE);
            ProductoImei pi = ProductoImei.builder().id(1L).productoMaster(master).tienda(tienda).precioVenta(new BigDecimal("199")).costo(new BigDecimal("100")).imei("123456789012345").estado("DISPONIBLE").build();

            when(productoMasterRepository.findById(1)).thenReturn(Optional.of(master));
            when(productoImeiRepository.findByImei("123456789012345")).thenReturn(Optional.of(pi));

            VentaRequestDto request = ventaBase(List.of(lineaCelular("123456789012345")));

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getTotal()).isEqualByComparingTo("199");
            assertThat(pi.getEstado()).isEqualTo("VENDIDO");
            ArgumentCaptor<VentaDetalle> detalle = ArgumentCaptor.forClass(VentaDetalle.class);
            verify(ventaDetalleRepository).save(detalle.capture());
            assertThat(detalle.getValue().getCodpro()).isNull();   // un equipo no lleva código: lo identifica su IMEI
            assertThat(detalle.getValue().getImei()).isEqualTo("123456789012345");
            verify(movimientoInventarioService).registrarEquipo(eq(pi), eq(-1), eq("VENTA"), any(), any(), any());
        }

        @Test
        @DisplayName("el precio de referencia es el de ESTA unidad (una liquidación no cambia el de las demás)")
        void imeiConPrecioPropio_usaEsePrecioComoBase() {
            ProductoMaster master = masterCelular();
            Producto producto = productoCelular(master, BigDecimal.ONE); // preciopub = 200
            ProductoImei pi = ProductoImei.builder().id(1L).productoMaster(master).tienda(tienda).precioVenta(new BigDecimal("199")).costo(new BigDecimal("100")).imei("123456789012345")
                    .estado("DISPONIBLE").precioVenta(new BigDecimal("150")).build(); // liquidación

            when(productoMasterRepository.findById(1)).thenReturn(Optional.of(master));
            when(productoImeiRepository.findByImei("123456789012345")).thenReturn(Optional.of(pi));

            VentaDetalleRequestDto linea = lineaCelular("123456789012345");
            linea.setPrecioUnitarioFinal(new BigDecimal("150")); // el cajero cobra el precio de liquidación
            VentaRequestDto request = ventaBase(List.of(linea));

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getDetalles().get(0).getPrecioUnitarioBase()).isEqualByComparingTo("150");
            assertThat(response.getTotal()).isEqualByComparingTo("150");
        }

        @Test
        @DisplayName("solo con el IMEI (sin indicar el artículo): la unidad ya sabe de cuál es")
        void soloConImei_tomaElArticuloDeLaUnidad() {
            ProductoMaster master = masterCelular();
            ProductoImei pi = ProductoImei.builder().id(1L).productoMaster(master).tienda(tienda)
                    .precioVenta(new BigDecimal("199")).costo(new BigDecimal("100")).imei("123456789012345").estado("DISPONIBLE").build();
            when(productoImeiRepository.findByImei("123456789012345")).thenReturn(Optional.of(pi));
            VentaDetalleRequestDto linea = lineaCelular("123456789012345");
            linea.setIdprodmaster(null);

            VentaResponseDto response = ventaService.crear(ventaBase(List.of(linea)), ID_VENDEDOR);

            assertThat(response.getTotal()).isEqualByComparingTo("199");
            assertThat(pi.getEstado()).isEqualTo("VENDIDO");
        }

        @Test
        @DisplayName("IMEI de otra sucursal: 400")
        void imeiDeOtraSucursal() {
            ProductoMaster master = masterCelular();
            Tienda otra = Tienda.builder().codti(9).nombre("Otra").build();
            ProductoImei pi = ProductoImei.builder().id(1L).productoMaster(master).tienda(otra)
                    .precioVenta(new BigDecimal("199")).imei("123456789012345").estado("DISPONIBLE").build();
            when(productoImeiRepository.findByImei("123456789012345")).thenReturn(Optional.of(pi));
            VentaDetalleRequestDto linea = lineaCelular("123456789012345");
            linea.setIdprodmaster(null);

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(linea)), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("otra tienda");
            verify(ventaRepository, never()).save(any());
        }

        @Test
        @DisplayName("cantidad distinta de 1 en una línea de CELULAR: 400")
        void cantidadDistintaDeUno_lanzaBadRequest() {
            ProductoMaster master = masterCelular();
            when(productoMasterRepository.findById(1)).thenReturn(Optional.of(master));

            VentaDetalleRequestDto linea = lineaCelular("123456789012345");
            linea.setCantidad((short) 2);
            VentaRequestDto request = ventaBase(List.of(linea));

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("cantidad = 1");

            verify(ventaRepository, never()).save(any());
        }

        @Test
        @DisplayName("IMEI que ya no está DISPONIBLE: 400 y no se guarda la venta")
        void imeiNoDisponible_lanzaBadRequest() {
            ProductoMaster master = masterCelular();
            Producto producto = productoCelular(master, BigDecimal.ONE);
            ProductoImei pi = ProductoImei.builder().id(1L).productoMaster(master).tienda(tienda).precioVenta(new BigDecimal("199")).costo(new BigDecimal("100")).imei("123456789012345").estado("VENDIDO").build();

            when(productoMasterRepository.findById(1)).thenReturn(Optional.of(master));
            when(productoImeiRepository.findByImei("123456789012345")).thenReturn(Optional.of(pi));

            VentaRequestDto request = ventaBase(List.of(lineaCelular("123456789012345")));

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("no está disponible");

            verify(ventaRepository, never()).save(any());
        }

        @Test
        @DisplayName("falta el IMEI en una línea de CELULAR: 400")
        void sinImei_lanzaBadRequest() {
            ProductoMaster master = masterCelular();
            when(productoMasterRepository.findById(1)).thenReturn(Optional.of(master));

            VentaRequestDto request = ventaBase(List.of(lineaCelular(null)));

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("IMEI");
        }
    }

    // ── Crear — crédito ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("crear — venta a crédito")
    class CrearCredito {

        @Test
        @DisplayName("monto abonado menor al total sin cliente: 400, no se guarda nada")
        void sinCliente_lanzaBadRequest() {
            ProductoMaster master = masterAccesorio();
            Producto producto = productoAccesorio(master, BigDecimal.TEN);
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(producto));

            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1)));
            request.setMontoAbonado(new BigDecimal("5")); // total es 15

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("requiere un cliente registrado");

            verify(ventaRepository, never()).save(any());
            // El stock no debe haberse tocado: la validación de crédito ocurre
            // antes de aplicar cualquier descuento.
            assertThat(producto.getStock()).isEqualByComparingTo("10");
        }

        @Test
        @DisplayName("monto abonado menor al total CON cliente: se permite y se guarda tal cual")
        void conCliente_sePermite() {
            ProductoMaster master = masterAccesorio();
            Producto producto = productoAccesorio(master, BigDecimal.TEN);
            Cliente cliente = Cliente.builder().idcliente(7).nombreCompleto("María López").telefono("5512345678").build();

            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(producto));
            when(clienteRepository.findById(7)).thenReturn(Optional.of(cliente));

            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1)));
            request.setIdcliente(7);
            request.setMontoAbonado(new BigDecimal("5"));

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getTotal()).isEqualByComparingTo("15");
            assertThat(response.getMontoAbonado()).isEqualByComparingTo("5");
            assertThat(response.getCambio()).isEqualByComparingTo("0"); // no hay cambio negativo
            assertThat(response.getNombreCliente()).isEqualTo("María López");

            // El saldo (15 - 5 = 10) queda como cuenta por cobrar, con el plazo por defecto (null).
            verify(cuentaPorCobrarService).crearDesdeVenta(any(Venta.class), eq(new BigDecimal("10")), isNull());
        }

        @Test
        @DisplayName("un crédito personal (abonar menos del total) sin el permiso CREDITO_PERSONAL: 403 y no se guarda nada")
        void creditoSinPermiso_lanza403() {
            ProductoMaster master = masterAccesorio();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(master, BigDecimal.TEN)));
            when(clienteRepository.findById(7)).thenReturn(Optional.of(Cliente.builder().idcliente(7).nombreCompleto("Tío Beto").build()));
            when(permisoService.tiene("CREDITO_PERSONAL")).thenReturn(false);

            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1)));
            request.setIdcliente(7);
            request.setMontoAbonado(BigDecimal.ZERO);

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
            verify(ventaRepository, never()).save(any());
            verify(cuentaPorCobrarService, never()).crearDesdeVenta(any(), any(), any());
        }

        @Test
        @DisplayName("un crédito personal con permiso y sin abono: no entra nada a la caja y todo queda como cuenta por cobrar")
        void creditoSinAbono_todoALaCuenta() {
            ProductoMaster master = masterAccesorio();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(master, BigDecimal.TEN)));
            when(clienteRepository.findById(7)).thenReturn(Optional.of(Cliente.builder().idcliente(7).nombreCompleto("Tío Beto").build()));

            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 2)));
            request.setIdcliente(7);
            request.setMontoAbonado(BigDecimal.ZERO);

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getMontoAbonado()).isEqualByComparingTo("0");
            verify(cuentaPorCobrarService).crearDesdeVenta(any(Venta.class), eq(new BigDecimal("30")), isNull());
            // la caja recibe la venta con abono $0: MovimientoCajaService no registra entradas de monto cero
            ArgumentCaptor<Venta> cap = ArgumentCaptor.forClass(Venta.class);
            verify(movimientoCajaService).registrarVentaEfectivo(cap.capture(), any());
            assertThat(cap.getValue().getMontoAbonado()).isEqualByComparingTo("0");
        }

        @Test
        @DisplayName("venta a crédito con fecha de vencimiento: se la pasa a la cuenta por cobrar")
        void conFechaDeVencimiento_sePasaALaCuenta() {
            ProductoMaster master = masterAccesorio();
            Producto producto = productoAccesorio(master, BigDecimal.TEN);
            Cliente cliente = Cliente.builder().idcliente(7).nombreCompleto("María López").build();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(producto));
            when(clienteRepository.findById(7)).thenReturn(Optional.of(cliente));

            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1)));
            request.setIdcliente(7);
            request.setMontoAbonado(new BigDecimal("5"));
            java.time.LocalDate vence = java.time.LocalDate.now().plusDays(15);
            request.setFechaVencimientoCredito(vence);

            ventaService.crear(request, ID_VENDEDOR);

            verify(cuentaPorCobrarService).crearDesdeVenta(any(Venta.class), eq(new BigDecimal("10")), eq(vence));
        }

        @Test
        @DisplayName("fecha de vencimiento anterior a hoy: 400 y no se guarda nada")
        void fechaDeVencimientoPasada_lanzaBadRequest() {
            ProductoMaster master = masterAccesorio();
            Producto producto = productoAccesorio(master, BigDecimal.TEN);
            Cliente cliente = Cliente.builder().idcliente(7).nombreCompleto("María López").build();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(producto));
            when(clienteRepository.findById(7)).thenReturn(Optional.of(cliente));

            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1)));
            request.setIdcliente(7);
            request.setMontoAbonado(new BigDecimal("5"));
            request.setFechaVencimientoCredito(java.time.LocalDate.now().minusDays(1));

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("anterior a hoy");
            verify(ventaRepository, never()).save(any());
            verify(cuentaPorCobrarService, never()).crearDesdeVenta(any(), any(), any());
        }

        @Test
        @DisplayName("venta pagada completa: no genera cuenta por cobrar")
        void pagoCompleto_noGeneraCuenta() {
            ProductoMaster master = masterAccesorio();
            Producto producto = productoAccesorio(master, BigDecimal.TEN);
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(producto));

            ventaService.crear(ventaBase(List.of(lineaAccesorio((short) 1))), ID_VENDEDOR);

            verify(cuentaPorCobrarService, never()).crearDesdeVenta(any(), any(), any());
        }
    }

    // ── Crear — venta a crédito PayJoy ────────────────────────────────────────

    @Nested
    @DisplayName("crear — crédito PayJoy")
    class CreditoPayjoy {

        private VentaDetalleRequestDto lineaCelularPayjoy(String imei, BigDecimal enganche, Integer plazoSemanas) {
            VentaDetalleRequestDto d = lineaCelular(imei);
            d.setEnganchePayjoy(enganche);
            d.setPlazoSemanasPayjoy(plazoSemanas);
            return d;
        }

        private void celularDisponible(String imei) {
            ProductoMaster master = masterCelular();
            Producto producto = productoCelular(master, BigDecimal.ONE);
            ProductoImei pi = ProductoImei.builder().id(1L).productoMaster(master).tienda(tienda).precioVenta(new BigDecimal("199")).costo(new BigDecimal("100")).imei(imei).estado("DISPONIBLE").build();
            lenient().when(productoMasterRepository.findById(1)).thenReturn(Optional.of(master));
            lenient().when(productoImeiRepository.findByImei(imei)).thenReturn(Optional.of(pi));
        }

        @Test
        @DisplayName("enganche en efectivo: se guarda tipoVenta=1, montoAbonado=enganche, no genera cuenta por cobrar y SÍ mueve caja")
        void enganeEfectivo_sePermiteSinCxcYMueveCaja() {
            celularDisponible("123456789012345");

            VentaDetalleRequestDto linea = lineaCelularPayjoy("123456789012345", new BigDecimal("50"), 10);
            VentaRequestDto request = ventaBase(List.of(linea));
            request.setTipoVenta((byte) 1);
            request.setMetodoPago((byte) 1); // efectivo

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getTipoVenta()).isEqualTo((byte) 1);
            assertThat(response.getTotal()).isEqualByComparingTo("199");
            assertThat(response.getMontoAbonado()).isEqualByComparingTo("50");
            assertThat(response.getDetalles().get(0).getEnganchePayjoy()).isEqualByComparingTo("50");
            assertThat(response.getDetalles().get(0).getPlazoSemanasPayjoy()).isEqualTo(10);

            verify(cuentaPorCobrarService, never()).crearDesdeVenta(any(), any(), any());
            verify(movimientoCajaService).registrarVentaEfectivo(any(Venta.class), eq(vendedor));
        }

        @Test
        @DisplayName("el plazo se da en meses (3, 6, 9 o 12) y de ahí salen las semanas: 6 meses = 26 semanas")
        void plazoEnMeses() {
            celularDisponible("123456789012345");
            VentaDetalleRequestDto linea = lineaCelularPayjoy("123456789012345", new BigDecimal("50"), null);
            linea.setPlazoMesesPayjoy(6);
            VentaRequestDto request = ventaBase(List.of(linea));
            request.setTipoVenta((byte) 1);
            request.setMetodoPago((byte) 1);

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getDetalles().get(0).getPlazoMesesPayjoy()).isEqualTo(6);
            assertThat(response.getDetalles().get(0).getPlazoSemanasPayjoy()).isEqualTo(26);
        }

        @Test
        @DisplayName("un plazo que no es de 3, 6, 9 o 12 meses: 400")
        void plazoNoValido() {
            celularDisponible("123456789012345");
            VentaDetalleRequestDto linea = lineaCelularPayjoy("123456789012345", new BigDecimal("50"), null);
            linea.setPlazoMesesPayjoy(5);
            VentaRequestDto request = ventaBase(List.of(linea));
            request.setTipoVenta((byte) 1);
            request.setMetodoPago((byte) 1);

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("3, 6, 9 o 12 meses");
        }

        @Test
        @DisplayName("sin plazo (ni en meses ni en semanas): 400")
        void sinPlazo() {
            celularDisponible("123456789012345");
            VentaDetalleRequestDto linea = lineaCelularPayjoy("123456789012345", new BigDecimal("50"), null);
            VentaRequestDto request = ventaBase(List.of(linea));
            request.setTipoVenta((byte) 1);
            request.setMetodoPago((byte) 1);

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("plazo");
        }

        @Test
        @DisplayName("enganche por transferencia: no mueve caja (igual que cualquier venta por transferencia)")
        void engancheTransferencia_noMueveCaja() {
            celularDisponible("123456789012345");

            VentaDetalleRequestDto linea = lineaCelularPayjoy("123456789012345", new BigDecimal("50"), 10);
            VentaRequestDto request = ventaBase(List.of(linea));
            request.setTipoVenta((byte) 1);
            request.setMetodoPago((byte) 3); // transferencia

            ventaService.crear(request, ID_VENDEDOR);

            verify(movimientoCajaService, never()).registrarVentaEfectivo(any(), any());
            verify(movimientoCajaService, never()).registrarEntradaVenta(any(), any(), any());
        }

        @Test
        @DisplayName("metodoPago tarjeta en una venta PayJoy: 400 (el enganche solo se cobra en efectivo o transferencia)")
        void metodoTarjeta_lanzaBadRequest() {
            VentaDetalleRequestDto linea = lineaCelularPayjoy("123456789012345", new BigDecimal("50"), 10);
            VentaRequestDto request = ventaBase(List.of(linea));
            request.setTipoVenta((byte) 1);
            request.setMetodoPago((byte) 2); // tarjeta

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("Efectivo o Transferencia");
            verify(ventaRepository, never()).save(any());
        }

        @Test
        @DisplayName("un accesorio en una venta PayJoy: 400 (PayJoy solo financia equipos)")
        void accesorioEnPayjoy_lanzaBadRequest() {
            ProductoMaster master = masterAccesorio();
            Producto producto = productoAccesorio(master, BigDecimal.TEN);
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(producto));

            VentaDetalleRequestDto linea = lineaAccesorio((short) 1);
            linea.setEnganchePayjoy(new BigDecimal("5"));
            linea.setPlazoSemanasPayjoy(4);
            VentaRequestDto request = ventaBase(List.of(linea));
            request.setTipoVenta((byte) 1);

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("solo financia equipos");
        }

        @Test
        @DisplayName("enganche mayor o igual al precio: 400 (debe quedar algo por financiar)")
        void engancheMayorOIgualAlPrecio_lanzaBadRequest() {
            celularDisponible("123456789012345");
            VentaDetalleRequestDto linea = lineaCelularPayjoy("123456789012345", new BigDecimal("199"), 10);
            VentaRequestDto request = ventaBase(List.of(linea));
            request.setTipoVenta((byte) 1);

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("menor al precio");
        }

        @Test
        @DisplayName("montoAbonado explícito que no coincide con la suma de enganches: 400")
        void montoAbonadoNoCoincide_lanzaBadRequest() {
            celularDisponible("123456789012345");
            VentaDetalleRequestDto linea = lineaCelularPayjoy("123456789012345", new BigDecimal("50"), 10);
            VentaRequestDto request = ventaBase(List.of(linea));
            request.setTipoVenta((byte) 1);
            request.setMontoAbonado(new BigDecimal("999"));

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("no coincide con la suma de los enganches");
        }

        @Test
        @DisplayName("el desglose de pagos solo aplica al método Mixto, también en una venta PayJoy: 400")
        void conDesglose_lanzaBadRequest() {
            celularDisponible("123456789012345");
            VentaDetalleRequestDto linea = lineaCelularPayjoy("123456789012345", new BigDecimal("50"), 10);
            VentaRequestDto request = ventaBase(List.of(linea));
            request.setTipoVenta((byte) 1);
            request.setPagos(List.of(pago(1, "50")));

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("solo aplica al método Mixto");
        }

        private com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto pago(int metodo, String monto) {
            com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto p = new com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto();
            p.setMetodoPago((byte) metodo);
            p.setMonto(new BigDecimal(monto));
            return p;
        }

        private void accesorioEnStock() {
            ProductoMaster master = masterAccesorio();
            lenient().when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            lenient().when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(master, BigDecimal.TEN)));
        }

        @Test
        @DisplayName("un carrito con un equipo a crédito y un accesorio es UNA venta: total completo, abonado = enganche + accesorio, caja en efectivo")
        void equipoPayjoyYAccesorio_unaSolaVenta() {
            celularDisponible("123456789012345");
            accesorioEnStock();

            VentaRequestDto request = ventaBase(List.of(lineaCelularPayjoy("123456789012345", new BigDecimal("50"), 10), lineaAccesorio((short) 1)));
            request.setMetodoPago((byte) 1);

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getTipoVenta()).isEqualTo((byte) 1);
            assertThat(response.getDetalles()).hasSize(2);
            assertThat(response.getTotal()).isEqualByComparingTo("214");        // 199 del equipo + 15 del accesorio
            assertThat(response.getMontoAbonado()).isEqualByComparingTo("65");  // 50 de enganche + 15 del accesorio
            verify(cuentaPorCobrarService, never()).crearDesdeVenta(any(), any(), any());
            verify(movimientoCajaService).registrarVentaEfectivo(any(Venta.class), eq(vendedor));
            verify(ventaRepository, times(1)).save(any(Venta.class));
        }

        @Test
        @DisplayName("PayJoy + accesorio con pago Mixto: el desglose suma lo que se cobra hoy y solo el efectivo entra a la caja")
        void equipoPayjoyYAccesorio_mixto() {
            celularDisponible("123456789012345");
            accesorioEnStock();

            VentaRequestDto request = ventaBase(List.of(lineaCelularPayjoy("123456789012345", new BigDecimal("50"), 10), lineaAccesorio((short) 1)));
            request.setMetodoPago((byte) 4);
            request.setPagos(List.of(pago(1, "20"), pago(3, "45")));

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getMontoAbonado()).isEqualByComparingTo("65");
            verify(movimientoCajaService).registrarEntradaVenta(any(Venta.class), eq(vendedor), eq(new BigDecimal("20")));
            verify(movimientoCajaService, never()).registrarVentaEfectivo(any(), any());
        }

        @Test
        @DisplayName("PayJoy + accesorio con Mixto: si el desglose no suma lo que se cobra hoy: 400")
        void equipoPayjoyYAccesorio_mixtoNoSuma() {
            celularDisponible("123456789012345");
            accesorioEnStock();

            VentaRequestDto request = ventaBase(List.of(lineaCelularPayjoy("123456789012345", new BigDecimal("50"), 10), lineaAccesorio((short) 1)));
            request.setMetodoPago((byte) 4);
            request.setPagos(List.of(pago(1, "20"), pago(3, "40")));

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("debe sumar lo que se cobra hoy");
            verify(ventaRepository, never()).save(any());
        }

        @Test
        @DisplayName("un equipo a crédito con accesorios por transferencia: abonado = enganche + accesorios, sin mover caja")
        void equipoPayjoyYAccesoriosPorTransferencia() {
            celularDisponible("123456789012345");
            VentaDetalleRequestDto aCredito = lineaCelularPayjoy("123456789012345", new BigDecimal("50"), 10);
            accesorioEnStock();
            VentaRequestDto request = ventaBase(List.of(aCredito, lineaAccesorio((short) 2)));
            request.setMetodoPago((byte) 3);

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getTotal()).isEqualByComparingTo("229");        // 199 + 2 × 15
            assertThat(response.getMontoAbonado()).isEqualByComparingTo("80");  // 50 + 30
            verify(movimientoCajaService, never()).registrarVentaEfectivo(any(), any());
        }

        @Test
        @DisplayName("sin cliente registrado: se permite igual (el saldo lo financia PayJoy, no es deuda del cliente)")
        void sinCliente_sePermite() {
            celularDisponible("123456789012345");
            VentaDetalleRequestDto linea = lineaCelularPayjoy("123456789012345", new BigDecimal("50"), 10);
            VentaRequestDto request = ventaBase(List.of(linea));
            request.setTipoVenta((byte) 1);

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getIdventa()).isNotNull();
            verify(cuentaPorCobrarService, never()).crearDesdeVenta(any(), any(), any());
        }
    }

    // ── Avisos a la administración: PayJoy y transferencias ──────────────────

    @Nested
    @DisplayName("crear — aviso a administración (PayJoy y transferencia)")
    class AvisoAdministracion {

        private void celularDisponible(String imei) {
            ProductoMaster master = masterCelular();
            ProductoImei pi = ProductoImei.builder().id(1L).productoMaster(master).tienda(tienda).precioVenta(new BigDecimal("199")).costo(new BigDecimal("100")).imei(imei).estado("DISPONIBLE").build();
            lenient().when(productoMasterRepository.findById(1)).thenReturn(Optional.of(master));
            lenient().when(productoImeiRepository.findByImei(imei)).thenReturn(Optional.of(pi));
        }

        private void accesorioEnStock() {
            ProductoMaster master = masterAccesorio();
            lenient().when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            lenient().when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(master, BigDecimal.TEN)));
        }

        private VentaDetalleRequestDto celularAPayjoy() {
            VentaDetalleRequestDto d = lineaCelular("123456789012345");
            d.setEnganchePayjoy(new BigDecimal("50"));
            d.setPlazoMesesPayjoy(6);
            return d;
        }

        private com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto pago(int metodo, String monto, String folio) {
            com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto p = new com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto();
            p.setMetodoPago((byte) metodo);
            p.setMonto(new BigDecimal(monto));
            p.setFolioOperacion(folio);
            return p;
        }

        @Test
        @DisplayName("una venta con PayJoy avisa a los administradores: equipo, enganche, plazo, sucursal, vendedor y venta")
        void payjoyAvisa() {
            celularDisponible("123456789012345");
            VentaRequestDto request = ventaBase(List.of(celularAPayjoy()));
            request.setMetodoPago((byte) 1);

            ventaService.crear(request, ID_VENDEDOR);

            ArgumentCaptor<String> titulo = ArgumentCaptor.forClass(String.class);
            verify(notificacionService).notificarAdministradores(eq("VENTA_PAYJOY"), titulo.capture(), eq("#/caja"));
            assertThat(titulo.getValue()).contains("iPhone 13", "enganche $50", "6 meses", "Sucursal Centro", "Juan Pérez", "venta #500");
            verify(notificacionService, never()).notificarAdministradores(eq("VENTA_TRANSFERENCIA"), any(), any());
        }

        @Test
        @DisplayName("un cobro por transferencia avisa a los administradores con el monto")
        void transferenciaAvisa() {
            accesorioEnStock();
            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 2)));
            request.setMetodoPago((byte) 3);

            ventaService.crear(request, ID_VENDEDOR);

            ArgumentCaptor<String> titulo = ArgumentCaptor.forClass(String.class);
            verify(notificacionService).notificarAdministradores(eq("VENTA_TRANSFERENCIA"), titulo.capture(), eq("#/caja"));
            assertThat(titulo.getValue()).contains("transferencia de $30", "Sucursal Centro", "Juan Pérez");
            verify(notificacionService, never()).notificarAdministradores(eq("VENTA_PAYJOY"), any(), any());
        }

        @Test
        @DisplayName("un pago Mixto avisa solo de la parte pagada por transferencia, con su referencia")
        void mixtoAvisaSoloLaTransferencia() {
            accesorioEnStock();
            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 2)));
            request.setMetodoPago((byte) 4);
            request.setPagos(List.of(pago(1, "10", null), pago(3, "20", "REF-778")));

            ventaService.crear(request, ID_VENDEDOR);

            ArgumentCaptor<String> titulo = ArgumentCaptor.forClass(String.class);
            verify(notificacionService).notificarAdministradores(eq("VENTA_TRANSFERENCIA"), titulo.capture(), eq("#/caja"));
            assertThat(titulo.getValue()).contains("transferencia de $20", "referencia REF-778");
        }

        @Test
        @DisplayName("PayJoy con el enganche por transferencia: llegan los dos avisos")
        void payjoyYTransferencia() {
            celularDisponible("123456789012345");
            VentaRequestDto request = ventaBase(List.of(celularAPayjoy()));
            request.setMetodoPago((byte) 3);

            ventaService.crear(request, ID_VENDEDOR);

            verify(notificacionService).notificarAdministradores(eq("VENTA_PAYJOY"), any(), any());
            verify(notificacionService).notificarAdministradores(eq("VENTA_TRANSFERENCIA"), any(), any());
        }

        @Test
        @DisplayName("una venta normal en efectivo no avisa a nadie")
        void efectivoNoAvisa() {
            accesorioEnStock();
            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1)));

            ventaService.crear(request, ID_VENDEDOR);

            verifyNoInteractions(notificacionService);
        }

        @Test
        @DisplayName("el monto del aviso no lleva centavos si son cero y los conserva si no")
        void formatoDelMonto() {
            assertThat(VentaService.dineroAviso(new BigDecimal("1500.00"))).isEqualTo("$1,500");
            assertThat(VentaService.dineroAviso(new BigDecimal("1500.5"))).isEqualTo("$1,500.50");
            assertThat(VentaService.dineroAviso(BigDecimal.ZERO)).isEqualTo("$0");
        }
    }

    // ── Crear — regalos y costo por unidad ───────────────────────────────────

    @Nested
    @DisplayName("crear — regalos (precio $0)")
    class Regalo {

        private void accesorioEnStock() {
            ProductoMaster master = masterAccesorio();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(master, BigDecimal.TEN)));
        }

        private VentaDetalleRequestDto regalo(String precio) {
            VentaDetalleRequestDto d = lineaAccesorio((short) 1);
            d.setPrecioUnitarioFinal(new BigDecimal(precio));
            d.setEsRegalo(true);
            return d;
        }

        private VentaDetalleRequestDto conPrecio(String precio) {
            VentaDetalleRequestDto d = lineaAccesorio((short) 1);
            d.setPrecioUnitarioFinal(new BigDecimal(precio));
            return d;
        }

        private void vendedorConRol(com.skycel.backend.domain.enums.Rol rol) {
            vendedor.setRol(rol);
        }

        @Test
        @DisplayName("un encargado puede regalar: la línea queda con precio $0, marcada como regalo, y el stock baja")
        void encargadoRegala() {
            accesorioEnStock();
            vendedorConRol(com.skycel.backend.domain.enums.Rol.ENCARGADO_TIENDA);

            VentaResponseDto r = ventaService.crear(
                    ventaBase(List.of(lineaAccesorio((short) 1), regalo("0"))), ID_VENDEDOR);

            assertThat(r.getTotal()).isEqualByComparingTo("15");        // el regalo no suma
            ArgumentCaptor<VentaDetalle> cap = ArgumentCaptor.forClass(VentaDetalle.class);
            verify(ventaDetalleRepository, times(2)).save(cap.capture());
            VentaDetalle regaloGuardado = cap.getAllValues().get(1);
            assertThat(regaloGuardado.getEsRegalo()).isTrue();
            assertThat(regaloGuardado.getPrecioUnitarioFinal()).isEqualByComparingTo("0");
            assertThat(regaloGuardado.getCostoUnitarioCompra()).isEqualByComparingTo("5"); // la pérdida queda registrada
        }

        @Test
        @DisplayName("un vendedor no puede regalar: 403")
        void vendedorNoRegala() {
            accesorioEnStock();
            vendedorConRol(com.skycel.backend.domain.enums.Rol.VENDEDOR);

            assertThatThrownBy(() -> ventaService.crear(
                    ventaBase(List.of(lineaAccesorio((short) 1), regalo("0"))), ID_VENDEDOR))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
            verify(ventaRepository, never()).save(any());
        }

        @Test
        @DisplayName("precio $0 sin marcarlo como regalo: 400")
        void precioCeroSinRegalo() {
            accesorioEnStock();

            assertThatThrownBy(() -> ventaService.crear(
                    ventaBase(List.of(lineaAccesorio((short) 1), conPrecio("0"))), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("solo se permite en artículos marcados como regalo");
        }

        @Test
        @DisplayName("un regalo con precio mayor a $0: 400")
        void regaloConPrecio() {
            accesorioEnStock();
            vendedorConRol(com.skycel.backend.domain.enums.Rol.ADMIN);

            assertThatThrownBy(() -> ventaService.crear(
                    ventaBase(List.of(lineaAccesorio((short) 1), regalo("10"))), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("debe tener precio $0");
        }

        @Test
        @DisplayName("una venta solo de regalos (total $0): 400")
        void ventaDeCero() {
            accesorioEnStock();
            vendedorConRol(com.skycel.backend.domain.enums.Rol.ADMIN);

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(regalo("0"))), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("no puede ser de $0");
            verify(ventaRepository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("crear — costo por unidad de un equipo")
    class CostoPorUnidad {

        private ProductoImei unidadConCosto(Producto producto, BigDecimal costo) {
            ProductoImei pi = ProductoImei.builder().id(1L).productoMaster(producto.getProductoMaster()).tienda(tienda)
                    .precioVenta(new BigDecimal("199")).imei("350000000000011")
                    .estado("DISPONIBLE").costo(costo).build();
            when(productoImeiRepository.findByImei("350000000000011")).thenReturn(Optional.of(pi));
            return pi;
        }

        @Test
        @DisplayName("un usado con costo propio: el costo de la venta es el de esa unidad, no el del modelo")
        void usaElCostoDeLaUnidad() {
            ProductoMaster master = masterCelular();
            Producto producto = productoCelular(master, BigDecimal.ONE);   // costo del modelo: 100
            unidadConCosto(producto, new BigDecimal("80"));
            when(productoMasterRepository.findById(1)).thenReturn(Optional.of(master));

            ventaService.crear(ventaBase(List.of(lineaCelular("350000000000011"))), ID_VENDEDOR);

            ArgumentCaptor<VentaDetalle> cap = ArgumentCaptor.forClass(VentaDetalle.class);
            verify(ventaDetalleRepository).save(cap.capture());
            assertThat(cap.getValue().getCostoUnitarioCompra()).isEqualByComparingTo("80");
        }

        @Test
        @DisplayName("sin costo registrado en la unidad: el costo de la venta es 0")
        void sinCostoRegistrado() {
            ProductoMaster master = masterCelular();
            Producto producto = productoCelular(master, BigDecimal.ONE);
            unidadConCosto(producto, null);
            when(productoMasterRepository.findById(1)).thenReturn(Optional.of(master));

            ventaService.crear(ventaBase(List.of(lineaCelular("350000000000011"))), ID_VENDEDOR);

            ArgumentCaptor<VentaDetalle> cap = ArgumentCaptor.forClass(VentaDetalle.class);
            verify(ventaDetalleRepository).save(cap.capture());
            assertThat(cap.getValue().getCostoUnitarioCompra()).isEqualByComparingTo("0");
        }
    }

    // ── Venta de una orden de servicio (con anticipo) ────────────────────────

    @Nested
    @DisplayName("venta de una orden de servicio: línea de pago ANTICIPO")
    class DesdeOrdenServicio {

        private com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto pago(int metodo, String monto) {
            var p = new com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto();
            p.setMetodoPago((byte) metodo);
            p.setMonto(new BigDecimal(monto));
            return p;
        }

        /** Venta de 4 accesorios a $15 = $60 con método Mixto y el desglose indicado. */
        private VentaRequestDto mixta(com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto... pagos) {
            ProductoMaster master = masterAccesorio();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(master, BigDecimal.TEN)));
            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 4)));
            request.setMetodoPago((byte) 4);
            request.setPagos(List.of(pagos));
            return request;
        }

        @Test
        @DisplayName("anticipo + saldo en efectivo: la venta queda pagada y a la caja entra solo el efectivo del saldo")
        void anticipoMasSaldo() {
            VentaRequestDto request = mixta(pago(6, "20"), pago(1, "40"));

            VentaResponseDto r = ventaService.crearDesdeOrdenServicio(request, ID_VENDEDOR);

            assertThat(r.getMontoAbonado()).isEqualByComparingTo("60");
            verify(movimientoCajaService).registrarEntradaVenta(any(Venta.class), eq(vendedor),
                    argThat(m -> m.compareTo(new BigDecimal("40")) == 0));
            verify(cuentaPorCobrarService, never()).crearDesdeVenta(any(), any(), any());
        }

        @Test
        @DisplayName("si el anticipo cubre todo basta una línea, y a la caja no entra nada (ya entró al recibirlo)")
        void soloAnticipo() {
            VentaRequestDto request = mixta(pago(6, "60"));

            ventaService.crearDesdeOrdenServicio(request, ID_VENDEDOR);

            verify(movimientoCajaService).registrarEntradaVenta(any(Venta.class), eq(vendedor), argThat(m -> m.signum() == 0));
        }

        @Test
        @DisplayName("la línea ANTICIPO se muestra en el desglose de la respuesta como \"Anticipo\"")
        void seMuestraComoAnticipo() {
            when(ventaPagoDetalleRepository.findByVenta_IdventaOrderByIdpagoDetalle(500)).thenReturn(List.of(
                    VentaPagoDetalle.builder().metodoPago((byte) 6).monto(new BigDecimal("20")).build(),
                    VentaPagoDetalle.builder().metodoPago((byte) 1).monto(new BigDecimal("40")).build()));

            VentaResponseDto r = ventaService.crearDesdeOrdenServicio(mixta(pago(6, "20"), pago(1, "40")), ID_VENDEDOR);

            assertThat(r.getPagos()).extracting(p -> p.getDescripcionMetodoPago()).containsExactly("Anticipo", "Efectivo");
        }

        @Test
        @DisplayName("una venta normal (no de una orden) no admite líneas ANTICIPO: 400")
        void ventaNormalNoAdmiteAnticipo() {
            assertThatThrownBy(() -> ventaService.crear(mixta(pago(6, "20"), pago(1, "40")), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no válido");
            verify(ventaRepository, never()).save(any());
        }

        @Test
        @DisplayName("un regalo ya autorizado en la orden no se rechaza aunque quien entrega sea un vendedor")
        void regaloYaAutorizado() {
            vendedor.setRol(com.skycel.backend.domain.enums.Rol.VENDEDOR);
            ProductoMaster master = masterAccesorio();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(master, BigDecimal.TEN)));
            VentaDetalleRequestDto regalo = lineaAccesorio((short) 1);
            regalo.setPrecioUnitarioFinal(BigDecimal.ZERO);
            regalo.setEsRegalo(true);
            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1), regalo));

            assertThat(ventaService.crearDesdeOrdenServicio(request, ID_VENDEDOR).getTotal()).isEqualByComparingTo("15");
            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        }

        @Test
        @DisplayName("una venta que salió de una orden de servicio no se cancela por separado: 409")
        void noSeCancelaPorSeparado() {
            Venta venta = Venta.builder().idventa(500).estado((byte) 1).build();
            when(ventaRepository.findById(500)).thenReturn(Optional.of(venta));
            when(ordenServicioRepository.existsByVenta_Idventa(500)).thenReturn(true);

            assertThatThrownBy(() -> ventaService.cancelar(500, ID_VENDEDOR))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                        assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.CONFLICT);
                        assertThat(e.getReason()).contains("orden de servicio");
                    });
            assertThat(venta.getEstado()).isEqualTo((byte) 1);
            verifyNoInteractions(ventaDetalleRepository);
        }
    }

    // ── Crear — pago MIXTO ───────────────────────────────────────────────────

    @Nested
    @DisplayName("crear — pago Mixto")
    class PagoMixto {

        private com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto pago(int metodo, String monto, String folio) {
            var p = new com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto();
            p.setMetodoPago((byte) metodo);
            p.setMonto(new BigDecimal(monto));
            p.setFolioOperacion(folio);
            return p;
        }

        /** Venta de 4 accesorios a $15 = $60, con método Mixto y el desglose indicado. */
        private VentaRequestDto mixta(com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto... pagos) {
            ProductoMaster master = masterAccesorio();
            Producto producto = productoAccesorio(master, BigDecimal.TEN);
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(producto));
            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 4)));
            request.setMetodoPago((byte) 4);
            request.setPagos(pagos.length == 0 ? null : List.of(pagos));
            return request;
        }

        private void conCliente(VentaRequestDto request) {
            Cliente cliente = Cliente.builder().idcliente(7).nombreCompleto("María López").build();
            when(clienteRepository.findById(7)).thenReturn(Optional.of(cliente));
            request.setIdcliente(7);
        }

        @Test
        @DisplayName("desglose completo: guarda cada línea, abona la suma y solo el efectivo entra a caja")
        void desgloseCompleto_soloElEfectivoEntraACaja() {
            VentaRequestDto request = mixta(pago(1, "40", null), pago(2, "20", "VOU-123"));
            when(ventaPagoDetalleRepository.findByVenta_IdventaOrderByIdpagoDetalle(500)).thenReturn(List.of(
                    VentaPagoDetalle.builder().metodoPago((byte) 1).monto(new BigDecimal("40")).build(),
                    VentaPagoDetalle.builder().metodoPago((byte) 2).monto(new BigDecimal("20")).folioOperacion("VOU-123").build()));

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getTotal()).isEqualByComparingTo("60");
            assertThat(response.getMontoAbonado()).isEqualByComparingTo("60");
            assertThat(response.getPagos()).hasSize(2);
            assertThat(response.getPagos().get(0).getDescripcionMetodoPago()).isEqualTo("Efectivo");
            assertThat(response.getPagos().get(1).getFolioOperacion()).isEqualTo("VOU-123");

            ArgumentCaptor<VentaPagoDetalle> cap = ArgumentCaptor.forClass(VentaPagoDetalle.class);
            verify(ventaPagoDetalleRepository, times(2)).save(cap.capture());
            assertThat(cap.getAllValues().get(0).getMonto()).isEqualByComparingTo("40");
            assertThat(cap.getAllValues().get(1).getMonto()).isEqualByComparingTo("20");
            assertThat(cap.getAllValues().get(1).getFolioOperacion()).isEqualTo("VOU-123");
            verify(movimientoCajaService).registrarEntradaVenta(any(Venta.class), eq(vendedor),
                    argThat(m -> m.compareTo(new BigDecimal("40")) == 0));
            verify(movimientoCajaService, never()).registrarVentaEfectivo(any(), any());
            verify(cuentaPorCobrarService, never()).crearDesdeVenta(any(), any(), any());
        }

        @Test
        @DisplayName("sin efectivo en el desglose (tarjeta + transferencia): no entra dinero a caja")
        void sinEfectivo_noEntraNadaACaja() {
            ventaService.crear(mixta(pago(2, "30", null), pago(3, "30", "SPEI-9")), ID_VENDEDOR);

            verify(movimientoCajaService).registrarEntradaVenta(any(Venta.class), eq(vendedor),
                    argThat(m -> m.signum() == 0));
        }

        @Test
        @DisplayName("desglose menor al total con cliente: es venta a crédito por el saldo")
        void sumaMenorAlTotal_conCliente_generaCuentaPorElSaldo() {
            VentaRequestDto request = mixta(pago(1, "30", null), pago(2, "10", null));
            conCliente(request);

            VentaResponseDto response = ventaService.crear(request, ID_VENDEDOR);

            assertThat(response.getMontoAbonado()).isEqualByComparingTo("40");
            verify(cuentaPorCobrarService).crearDesdeVenta(any(Venta.class), argThat(s -> s.compareTo(new BigDecimal("20")) == 0), isNull());
        }

        @Test
        @DisplayName("desglose menor al total sin cliente: 400")
        void sumaMenorAlTotal_sinCliente() {
            assertThatThrownBy(() -> ventaService.crear(mixta(pago(1, "30", null), pago(2, "10", null)), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("requiere un cliente registrado");
            verify(ventaRepository, never()).save(any());
        }

        @Test
        @DisplayName("desglose mayor al total: 400")
        void sumaMayorAlTotal() {
            assertThatThrownBy(() -> ventaService.crear(mixta(pago(1, "40", null), pago(2, "30", null)), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("supera el total");
            verify(ventaRepository, never()).save(any());
        }

        @Test
        @DisplayName("monto abonado que contradice la suma del desglose: 400")
        void montoAbonadoContradice() {
            VentaRequestDto request = mixta(pago(1, "40", null), pago(2, "20", null));
            request.setMontoAbonado(new BigDecimal("50"));

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("no coincide");
        }

        @Test
        @DisplayName("método Mixto sin desglose: 400")
        void sinDesglose() {
            assertThatThrownBy(() -> ventaService.crear(mixta(), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("desglose");
        }

        @Test
        @DisplayName("desglose de una sola línea: 400")
        void unaSolaLinea() {
            assertThatThrownBy(() -> ventaService.crear(mixta(pago(1, "60", null)), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("al menos 2 líneas");
        }

        @Test
        @DisplayName("una línea con método no válido (p. ej. Mixto dentro del Mixto): 400")
        void metodoNoValidoEnLinea() {
            assertThatThrownBy(() -> ventaService.crear(mixta(pago(1, "30", null), pago(4, "30", null)), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("no válido");
        }

        @Test
        @DisplayName("desglose con un método que no es Mixto: 400")
        void desgloseConMetodoNoMixto() {
            VentaRequestDto request = mixta(pago(1, "30", null), pago(2, "30", null));
            request.setMetodoPago((byte) 1);

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("solo aplica al método Mixto");
        }
    }

    // ── Crear — ACCESORIO / validaciones generales ──────────────────────────

    @Nested
    @DisplayName("crear — validaciones generales")
    class Validaciones {

        @Test
        @DisplayName("cobrar en línea exige la caja abierta: si está cerrada, 409 y no se descuenta nada")
        void cajaCerrada() {
            doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "La caja Caja 1 esta cerrada"))
                    .when(movimientoCajaService).exigirCajaAbierta(caja);

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(lineaAccesorio((short) 1))), ID_VENDEDOR))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.CONFLICT));
            verify(ventaRepository, never()).save(any());
        }

        @Test
        @DisplayName("stock insuficiente en ACCESORIO: 400")
        void stockInsuficiente_lanzaBadRequest() {
            ProductoMaster master = masterAccesorio();
            Producto producto = productoAccesorio(master, BigDecimal.ONE);
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(producto));

            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 5)));

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("Stock insuficiente");
        }

        @Test
        @DisplayName("varios códigos del mismo artículo en la tienda: sin código explícito se vende del que tiene stock")
        void variosCodigos_vendeDelQueTieneStock() {
            ProductoMaster master = masterAccesorio();
            Producto agotado = productoAccesorio(master, BigDecimal.ZERO);           // idproducto 20, ACC-0001
            Producto conStock = productoAccesorio(master, BigDecimal.TEN);
            conStock.setIdproducto(21);
            conStock.setCodpro("ACC-0002");
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(agotado, conStock));

            ventaService.crear(ventaBase(List.of(lineaAccesorio((short) 3))), ID_VENDEDOR);

            assertThat(conStock.getStock()).isEqualByComparingTo("7");
            assertThat(agotado.getStock()).isEqualByComparingTo("0");
        }

        @Test
        @DisplayName("la caja no pertenece a la tienda indicada: 400")
        void cajaDeOtraTienda_lanzaBadRequest() {
            Tienda otraTienda = Tienda.builder().codti(2).nombre("Sucursal Norte").build();
            Caja cajaDeOtraTienda = Caja.builder().idCaja(ID_CAJA).tienda(otraTienda).nombreCaja("Caja Norte").build();
            when(cajaRepository.findById(ID_CAJA)).thenReturn(Optional.of(cajaDeOtraTienda));

            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1)));

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("no pertenece a la tienda");

            verifyNoInteractions(productoMasterRepository);
        }
    }

    // ── Precio del sistema y tienda del vendedor ─────────────────────────────

    @Nested
    @DisplayName("crear — el precio lo pone el sistema y se vende en la propia tienda")
    class PrecioYTienda {

        private void accesorioEnStock() {
            ProductoMaster master = masterAccesorio();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(master, BigDecimal.TEN)));
        }

        private VentaDetalleRequestDto conPrecio(String precio) {
            VentaDetalleRequestDto d = lineaAccesorio((short) 1);
            d.setPrecioUnitarioFinal(new BigDecimal(precio));
            return d;
        }

        @Test
        @DisplayName("un precio distinto al del sistema se rechaza (400), aunque lo mande un administrador")
        void precioDistinto_seRechaza() {
            accesorioEnStock();
            vendedor.setRol(com.skycel.backend.domain.enums.Rol.ADMIN);

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(conPrecio("10"))), ID_VENDEDOR))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                        assertThat(e.getStatusCode().value()).isEqualTo(400);
                        assertThat(e.getReason()).contains("Cable USB-C").contains("15.00").contains("10.00").contains("Inventario");
                    });
            verify(ventaRepository, never()).save(any(Venta.class));
        }

        @Test
        @DisplayName("el mismo precio con otra escala decimal (15.0 = 15.00) sí se acepta")
        void mismoPrecioOtraEscala_seAcepta() {
            accesorioEnStock();

            VentaResponseDto r = ventaService.crear(ventaBase(List.of(conPrecio("15.0"))), ID_VENDEDOR);

            assertThat(r.getTotal()).isEqualByComparingTo("15");
        }

        @Test
        @DisplayName("sin conexión: el precio de antes se acepta (la venta ya ocurrió) y queda anotado en las observaciones")
        void sinConexion_precioDistinto_seAceptaConAviso() {
            accesorioEnStock();
            VentaRequestDto request = ventaBase(List.of(conPrecio("12")));
            request.setClaveOffline("clave-precio-1");
            request.setSinConexion(true);

            ventaService.crear(request, ID_VENDEDOR);

            verify(ventaRepository, atLeastOnce()).save(ventaCaptor.capture());
            assertThat(ventaCaptor.getAllValues().get(0).getObservaciones())
                    .contains("PRECIO DISTINTO AL DEL SISTEMA").contains("Cable USB-C").contains("12.00");
        }

        @Test
        @DisplayName("la venta que genera una orden de servicio arma sus propios precios: no se compara con el catálogo")
        void desdeOrdenDeServicio_precioLibre() {
            accesorioEnStock();

            VentaResponseDto r = ventaService.crearDesdeOrdenServicio(ventaBase(List.of(conPrecio("99"))), ID_VENDEDOR);

            assertThat(r.getTotal()).isEqualByComparingTo("99");
        }

        @Test
        @DisplayName("un vendedor sí puede vender en otra tienda: no tiene tienda fija, rota día a día")
        void vendedorEnOtraTienda_sePermite() {
            accesorioEnStock();
            vendedor.setTienda(Tienda.builder().codti(2).nombre("Otra").build());

            VentaResponseDto r = ventaService.crear(ventaBase(List.of(lineaAccesorio((short) 1))), ID_VENDEDOR);

            assertThat(r.getTotal()).isEqualByComparingTo("15");
        }

        @Test
        @DisplayName("un encargado no puede vender en otra tienda (403)")
        void encargadoEnOtraTienda_seRechaza() {
            vendedor.setRol(com.skycel.backend.domain.enums.Rol.ENCARGADO_TIENDA);
            vendedor.setTienda(Tienda.builder().codti(2).nombre("Otra").build());

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(lineaAccesorio((short) 1))), ID_VENDEDOR))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(403));
            verifyNoInteractions(productoMasterRepository);
        }

        @Test
        @DisplayName("un administrador sí puede vender en cualquier tienda")
        void administradorEnCualquierTienda() {
            accesorioEnStock();
            vendedor.setRol(com.skycel.backend.domain.enums.Rol.ADMIN);
            vendedor.setTienda(Tienda.builder().codti(2).nombre("Otra").build());

            VentaResponseDto r = ventaService.crear(ventaBase(List.of(lineaAccesorio((short) 1))), ID_VENDEDOR);

            assertThat(r.getTotal()).isEqualByComparingTo("15");
        }

        @Test
        @DisplayName("con un descuento automático activo, el precio del sistema ya lo trae restado")
        void conDescuentoActivo_precioSistemaYaDescontado() {
            accesorioEnStock();
            when(descuentoService.calcularDescuento(any(Producto.class), eq(new BigDecimal("15")), any()))
                    .thenReturn(new BigDecimal("3"));

            VentaResponseDto r = ventaService.crear(ventaBase(List.of(conPrecio("12"))), ID_VENDEDOR);

            assertThat(r.getTotal()).isEqualByComparingTo("12");
        }

        @Test
        @DisplayName("con un descuento automático activo, ya no se acepta cobrar el precio de lista sin descontar")
        void conDescuentoActivo_precioDeListaSeRechaza() {
            accesorioEnStock();
            when(descuentoService.calcularDescuento(any(Producto.class), eq(new BigDecimal("15")), any()))
                    .thenReturn(new BigDecimal("3"));

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(conPrecio("15"))), ID_VENDEDOR))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getReason()).contains("12.00").contains("15.00"));
        }
    }

    // ── Costos ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("el detalle de una venta solo trae el costo de compra para quien tiene COSTOS_VER")
    void costoDeCompraSoloConPermiso() {
        ProductoMaster master = masterCelular();
        Venta venta = Venta.builder().idventa(501).estado((byte) 1).total(new BigDecimal("199"))
                .tienda(tienda).caja(caja).usuarioVendedor(vendedor).montoAbonado(new BigDecimal("199")).build();
        VentaDetalle detalle = VentaDetalle.builder().iddetalleVenta(901).venta(venta).productoMaster(master).cantidad((short) 1)
                .precioUnitarioBase(new BigDecimal("200")).precioUnitarioFinal(new BigDecimal("199"))
                .costoUnitarioCompra(new BigDecimal("100")).build();
        when(ventaRepository.findById(501)).thenReturn(Optional.of(venta));
        when(ventaDetalleRepository.findByVenta_Idventa(501)).thenReturn(List.of(detalle));

        when(permisoService.tiene("COSTOS_VER")).thenReturn(false);
        assertThat(ventaService.obtenerPorId(501).getDetalles().get(0).getCostoUnitarioCompra()).isNull();

        when(permisoService.tiene("COSTOS_VER")).thenReturn(true);
        assertThat(ventaService.obtenerPorId(501).getDetalles().get(0).getCostoUnitarioCompra()).isEqualByComparingTo("100");
    }

    // ── Cancelar ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("cancelar")
    class Cancelar {

        @Test
        @DisplayName("revierte el IMEI a DISPONIBLE, deja constancia en el historial y marca la venta como CANCELADA")
        void cancelarVentaDeCelular_revierteImei() {
            ProductoMaster master = masterCelular();
            Venta venta = Venta.builder()
                    .idventa(500).estado((byte) 1).total(new BigDecimal("199"))
                    .tienda(tienda).caja(caja).usuarioVendedor(vendedor)
                    .montoAbonado(new BigDecimal("199"))
                    .build();
            VentaDetalle detalle = VentaDetalle.builder()
                    .iddetalleVenta(900).venta(venta).productoMaster(master)
                    .cantidad((short) 1)
                    .precioUnitarioBase(new BigDecimal("200")).precioUnitarioFinal(new BigDecimal("199"))
                    .costoUnitarioCompra(new BigDecimal("100")).imei("123456789012345")
                    .build();
            ProductoImei pi = ProductoImei.builder().id(1L).productoMaster(master).tienda(tienda).precioVenta(new BigDecimal("199")).costo(new BigDecimal("100")).imei("123456789012345").estado("VENDIDO").build();

            when(ventaRepository.findById(500)).thenReturn(Optional.of(venta));
            when(ventaDetalleRepository.findByVenta_Idventa(500)).thenReturn(List.of(detalle));
            when(productoImeiRepository.findByImei("123456789012345")).thenReturn(Optional.of(pi));

            ventaService.cancelar(500, ID_VENDEDOR);

            assertThat(pi.getEstado()).isEqualTo("DISPONIBLE");
            verify(movimientoInventarioService).registrarEquipo(pi, +1, "CANCELACION_VENTA", null, "Venta #500");
            assertThat(venta.getEstado()).isEqualTo((byte) 2);
        }

        @Test
        @DisplayName("cancelar una venta ya cancelada: 400")
        void yaCancelada_lanzaBadRequest() {
            Venta venta = Venta.builder().idventa(500).estado((byte) 2).build();
            when(ventaRepository.findById(500)).thenReturn(Optional.of(venta));

            assertThatThrownBy(() -> ventaService.cancelar(500, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("ya está cancelada");

            verifyNoInteractions(ventaDetalleRepository);
        }

        @Test
        @DisplayName("cancelar consulta la cuenta por cobrar de la venta; si tiene abonos (409) no se revierte nada")
        void conAbonosEnLaCuenta_bloqueaLaCancelacion() {
            Venta venta = Venta.builder().idventa(500).estado((byte) 1).build();
            when(ventaRepository.findById(500)).thenReturn(Optional.of(venta));
            doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "tiene abonos"))
                    .when(cuentaPorCobrarService).cancelarPorVenta(500);

            assertThatThrownBy(() -> ventaService.cancelar(500, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("tiene abonos");

            assertThat(venta.getEstado()).isEqualTo((byte) 1);          // sigue completada
            verifyNoInteractions(ventaDetalleRepository);                // no se tocó stock ni IMEIs
            verify(movimientoCajaService, never()).registrarCancelacionVenta(any(), any());
        }

        @Test
        @DisplayName("venta inexistente: 404")
        void ventaInexistente_lanza404() {
            when(ventaRepository.findById(999)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> ventaService.cancelar(999, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("no encontrada");
        }
    }

    // ── Ventas hechas sin conexión ───────────────────────────────────────────

    @Nested
    @DisplayName("ventas hechas sin conexión (se envían después)")
    class SinConexion {

        private VentaRequestDto sinConexion(short cantidad) {
            VentaRequestDto r = ventaBase(List.of(lineaAccesorio(cantidad)));
            r.setClaveOffline("3f6c0c9e-1111-4222-8333-444455556666");
            r.setSinConexion(true);
            r.setFolioLocal("OFF-ZOC1-000007");
            r.setFechaVenta(java.time.LocalDateTime.now().minusHours(5));
            return r;
        }

        private Producto accesorioConStock(String stock) {
            ProductoMaster master = masterAccesorio();
            Producto p = productoAccesorio(master, new BigDecimal(stock));
            lenient().when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            lenient().when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI)).thenReturn(List.of(p));
            return p;
        }

        @Test
        @DisplayName("una venta hecha sin conexión se acepta sin exigir la caja abierta (ya ocurrió)")
        void noExigeCajaAbierta() {
            accesorioConStock("10");

            ventaService.crear(sinConexion((short) 1), ID_VENDEDOR);

            verify(movimientoCajaService, never()).exigirCajaAbierta(any());
        }

        @Test
        @DisplayName("conserva la fecha en que ocurrió, la clave y el folio provisional; el efectivo entra a caja con esa fecha")
        void conservaLaFecha() {
            accesorioConStock("10");
            VentaRequestDto r = sinConexion((short) 2);

            VentaResponseDto resp = ventaService.crear(r, ID_VENDEDOR);

            verify(ventaRepository).save(ventaCaptor.capture());
            assertThat(ventaCaptor.getValue().getFechaVenta()).isEqualTo(r.getFechaVenta());
            assertThat(ventaCaptor.getValue().getClaveOffline()).isEqualTo("3f6c0c9e-1111-4222-8333-444455556666");
            assertThat(resp.getFolioLocal()).isEqualTo("OFF-ZOC1-000007");
        }

        @Test
        @DisplayName("idempotente: si la clave ya se registró, devuelve la misma venta y no descuenta stock otra vez")
        void idempotente() {
            Producto p = accesorioConStock("10");
            Venta yaEstaba = Venta.builder().idventa(321).tienda(tienda).caja(caja).usuarioVendedor(vendedor).metodoPago((byte) 1)
                    .estado((byte) 1).total(new BigDecimal("30")).claveOffline("3f6c0c9e-1111-4222-8333-444455556666").build();
            when(ventaRepository.findByClaveOffline("3f6c0c9e-1111-4222-8333-444455556666")).thenReturn(Optional.of(yaEstaba));

            VentaResponseDto resp = ventaService.crear(sinConexion((short) 2), ID_VENDEDOR);

            assertThat(resp.getIdventa()).isEqualTo(321);
            verify(ventaRepository, never()).save(any());
            assertThat(p.getStock()).isEqualByComparingTo("10");
        }

        @Test
        @DisplayName("ya ocurrió: no se rechaza por stock insuficiente (queda negativo para que el encargado lo revise)")
        void stockNegativoPermitido() {
            Producto p = accesorioConStock("1");

            ventaService.crear(sinConexion((short) 3), ID_VENDEDOR);

            assertThat(p.getStock()).isEqualByComparingTo("-2");
        }

        @Test
        @DisplayName("una venta hecha CON conexión pero con clave (para reintentos seguros) sigue validando stock y usa la fecha de ahora")
        void conClaveEnLineaValidaNormal() {
            accesorioConStock("1");
            VentaRequestDto enLinea = ventaBase(List.of(lineaAccesorio((short) 3)));
            enLinea.setClaveOffline("aaaaaaaa-1111-4222-8333-444455556666");
            enLinea.setFechaVenta(java.time.LocalDateTime.now().minusDays(10));   // se ignora: no es sin conexión

            assertThatThrownBy(() -> ventaService.crear(enLinea, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Stock insuficiente");

            accesorioConStock("10");
            ventaService.crear(enLinea, ID_VENDEDOR);
            verify(ventaRepository).save(ventaCaptor.capture());
            assertThat(ventaCaptor.getValue().getFechaVenta()).isNull();   // la asigna la base (ahora)
            assertThat(ventaCaptor.getValue().getFolioLocal()).isNull();
            assertThat(ventaCaptor.getValue().getClaveOffline()).isEqualTo("aaaaaaaa-1111-4222-8333-444455556666");
        }

        @Test
        @DisplayName("una venta normal (sin clave) sigue rechazándose por stock insuficiente")
        void ventaNormalSigueValidando() {
            accesorioConStock("1");

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(lineaAccesorio((short) 3))), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Stock insuficiente");
        }

        @Test
        @DisplayName("fecha futura o de hace más de 45 días: 400")
        void fechasInvalidas() {
            accesorioConStock("10");
            VentaRequestDto futura = sinConexion((short) 1);
            futura.setFechaVenta(java.time.LocalDateTime.now().plusHours(2));
            VentaRequestDto vieja = sinConexion((short) 1);
            vieja.setFechaVenta(java.time.LocalDateTime.now().minusDays(46));

            assertThatThrownBy(() -> ventaService.crear(futura, ID_VENDEDOR)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("futura");
            assertThatThrownBy(() -> ventaService.crear(vieja, ID_VENDEDOR)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("45 días");
            verify(ventaRepository, never()).save(any());
        }

        @Test
        @DisplayName("cliente no registrado al vender: se busca por teléfono y, si no existe, se crea (permite vender a crédito)")
        void clienteNuevo() {
            accesorioConStock("10");
            VentaRequestDto r = sinConexion((short) 2);
            r.setClienteNombre("Rosa Meza");
            r.setClienteTelefono("7571110000");
            r.setMontoAbonado(new BigDecimal("10"));
            Cliente creado = Cliente.builder().idcliente(88).nombreCompleto("Rosa Meza").telefono("7571110000").build();
            when(clienteRepository.findByTelefono("7571110000")).thenReturn(Optional.empty());
            when(clienteService.crear(any())).thenReturn(com.skycel.backend.dto.cliente.ClienteResponseDto.builder().idcliente(88).build());
            when(clienteRepository.findById(88)).thenReturn(Optional.of(creado));

            VentaResponseDto resp = ventaService.crear(r, ID_VENDEDOR);

            assertThat(resp.getNombreCliente()).isEqualTo("Rosa Meza");
            verify(cuentaPorCobrarService).crearDesdeVenta(any(Venta.class), eq(new BigDecimal("20")), isNull());
        }
    }

    @Nested
    @DisplayName("crear — tarjeta deshabilitada")
    class TarjetaDeshabilitada {

        private void accesorioEnStock() {
            ProductoMaster master = masterAccesorio();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(master, BigDecimal.TEN)));
        }

        @Test
        @DisplayName("sin tarjeta habilitada, una venta con tarjeta se rechaza (400)")
        void conTarjeta_seRechaza() {
            when(configuracionNegocioService.aceptaTarjeta()).thenReturn(false);
            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1)));
            request.setMetodoPago((byte) 2);

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no se aceptan pagos con tarjeta");
            verify(ventaRepository, never()).save(any(Venta.class));
        }

        @Test
        @DisplayName("tampoco vale una parte con tarjeta dentro de un pago mixto")
        void mixtoConTarjeta_seRechaza() {
            when(configuracionNegocioService.aceptaTarjeta()).thenReturn(false);
            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1)));
            request.setMetodoPago((byte) 4);
            com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto p1 = new com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto();
            p1.setMetodoPago((byte) 1);
            p1.setMonto(new BigDecimal("5"));
            com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto p2 = new com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto();
            p2.setMetodoPago((byte) 2);
            p2.setMonto(new BigDecimal("10"));
            request.setPagos(List.of(p1, p2));

            assertThatThrownBy(() -> ventaService.crear(request, ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("tarjeta");
        }

        @Test
        @DisplayName("efectivo y transferencia siguen funcionando")
        void efectivoYTransferencia() {
            lenient().when(configuracionNegocioService.aceptaTarjeta()).thenReturn(false);
            accesorioEnStock();
            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1)));
            request.setMetodoPago((byte) 3);

            assertThat(ventaService.crear(request, ID_VENDEDOR).getTotal()).isEqualByComparingTo("15");
        }

        @Test
        @DisplayName("una venta hecha sin conexión ya ocurrió: no se rechaza aunque la tarjeta esté apagada")
        void sinConexion_noSeRechaza() {
            lenient().when(configuracionNegocioService.aceptaTarjeta()).thenReturn(false);
            accesorioEnStock();
            VentaRequestDto request = ventaBase(List.of(lineaAccesorio((short) 1)));
            request.setMetodoPago((byte) 2);
            request.setClaveOffline("clave-tarjeta-1");
            request.setSinConexion(true);

            assertThat(ventaService.crear(request, ID_VENDEDOR).getTotal()).isEqualByComparingTo("15");
        }
    }

    @Nested
    @DisplayName("crear — descuento aprobado por un administrador")
    class DescuentoAprobado {

        private ProductoMaster accesorioEnStock() {
            ProductoMaster master = masterAccesorio();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(master, BigDecimal.TEN)));
            return master;
        }

        private SolicitudDescuento aprobada(ProductoMaster master, String descuento, int cantidad) {
            return SolicitudDescuento.builder().idsolicitud(9).tienda(tienda).solicitante(vendedor).productoMaster(master)
                    .cantidad((short) cantidad).precioLista(new BigDecimal("15")).descuentoPorPieza(new BigDecimal(descuento))
                    .estado(SolicitudDescuento.APROBADA).motivo("cliente frecuente").build();
        }

        private VentaDetalleRequestDto conSolicitud(short cantidad, String precio) {
            VentaDetalleRequestDto d = lineaAccesorio(cantidad);
            d.setPrecioUnitarioFinal(new BigDecimal(precio));
            d.setIdSolicitudDescuento(9);
            return d;
        }

        @Test
        @DisplayName("la línea se cobra con el descuento aprobado y la solicitud queda usada en esa venta")
        void aplicaYMarcaUsada() {
            ProductoMaster master = accesorioEnStock();
            when(solicitudDescuentoService.validarParaVenta(eq(9), any(), eq(CODTI), any(), any())).thenReturn(aprobada(master, "5", 2));

            VentaResponseDto r = ventaService.crear(ventaBase(List.of(conSolicitud((short) 2, "10"))), ID_VENDEDOR);

            assertThat(r.getTotal()).isEqualByComparingTo("20");
            verify(solicitudDescuentoService).marcarUsada(9, 500);
        }

        @Test
        @DisplayName("cobrar sin el descuento aprobado también se rechaza: el precio lo fija el sistema")
        void precioSinDescuento_seRechaza() {
            ProductoMaster master = accesorioEnStock();
            when(solicitudDescuentoService.validarParaVenta(eq(9), any(), eq(CODTI), any(), any())).thenReturn(aprobada(master, "5", 2));

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(conSolicitud((short) 2, "15"))), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("10.00");
        }

        @Test
        @DisplayName("más piezas de las que cubre la aprobación: 400")
        void masPiezasQueLaAprobacion() {
            ProductoMaster master = accesorioEnStock();
            when(solicitudDescuentoService.validarParaVenta(eq(9), any(), eq(CODTI), any(), any())).thenReturn(aprobada(master, "5", 1));

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(conSolicitud((short) 2, "10"))), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("es para 1 pieza");
        }

        @Test
        @DisplayName("una aprobación inválida (ya usada, de otro vendedor, vencida) se rechaza")
        void aprobacionInvalida() {
            accesorioEnStock();
            when(solicitudDescuentoService.validarParaVenta(eq(9), any(), eq(CODTI), any(), any()))
                    .thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "El descuento ya se usó en otra venta."));

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(conSolicitud((short) 1, "10"))), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("ya se usó");
            verify(ventaRepository, never()).save(any(Venta.class));
        }
    }

    @Nested
    @DisplayName("crear — promoción de equipo (chip, mica y protector)")
    class PromocionEquipo {

        private static final String IMEI = "123456789012345";

        /** Un celular y un accesorio de $15 (cable) en el mismo carrito. */
        private void celularYAccesorio() {
            ProductoMaster celular = masterCelular();
            ProductoMaster accesorio = masterAccesorio();
            ProductoImei pi = ProductoImei.builder().id(1L).productoMaster(celular).tienda(tienda)
                    .precioVenta(new BigDecimal("199")).costo(new BigDecimal("100")).imei(IMEI).estado("DISPONIBLE").build();
            when(productoMasterRepository.findById(1)).thenReturn(Optional.of(celular));
            when(productoImeiRepository.findByImei(IMEI)).thenReturn(Optional.of(pi));
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(accesorio));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(accesorio, BigDecimal.TEN)));
        }

        private void promocion(int piezas, String descuento) {
            doReturn(List.of(PromocionEquipoService.Beneficio.NINGUNO,
                    new PromocionEquipoService.Beneficio(piezas, new BigDecimal(descuento))))
                    .when(promocionEquipoService).calcularConPrevios(any(), any());
        }

        private VentaDetalleRequestDto accesorio(short cantidad, String precio) {
            VentaDetalleRequestDto d = lineaAccesorio(cantidad);
            d.setPrecioUnitarioFinal(new BigDecimal(precio));
            return d;
        }

        @Test
        @DisplayName("descuento: la línea se cobra con el descuento de la promoción")
        void conDescuento() {
            celularYAccesorio();
            promocion(1, "5");

            VentaResponseDto r = ventaService.crear(ventaBase(List.of(lineaCelular(IMEI), accesorio((short) 1, "10"))), ID_VENDEDOR);

            assertThat(r.getTotal()).isEqualByComparingTo("209");   // 199 + (15 - 5)
        }

        @Test
        @DisplayName("regalo: un vendedor vende sin autorización lo que la promoción deja en $0, y queda marcado como regalo")
        void regaloPorPromocion() {
            celularYAccesorio();
            promocion(1, "15");

            VentaResponseDto r = ventaService.crear(ventaBase(List.of(lineaCelular(IMEI), accesorio((short) 1, "0"))), ID_VENDEDOR);

            assertThat(r.getTotal()).isEqualByComparingTo("199");
            ArgumentCaptor<VentaDetalle> cap = ArgumentCaptor.forClass(VentaDetalle.class);
            verify(ventaDetalleRepository, times(2)).save(cap.capture());
            assertThat(cap.getAllValues().get(1).getEsRegalo()).isTrue();
        }

        @Test
        @DisplayName("el precio sin la promoción se rechaza (400)")
        void sinElDescuento_seRechaza() {
            celularYAccesorio();
            promocion(1, "5");

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(lineaCelular(IMEI), accesorio((short) 1, "15"))), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("10.00").hasMessageContaining("15.00");
            verify(ventaRepository, never()).save(any(Venta.class));
        }

        @Test
        @DisplayName("la promoción alcanza para menos piezas de las del renglón: 400, se mandan por separado")
        void piezasParciales() {
            celularYAccesorio();
            promocion(1, "5");

            assertThatThrownBy(() -> ventaService.crear(ventaBase(List.of(lineaCelular(IMEI), accesorio((short) 2, "10"))), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("alcanza para 1 pieza").hasMessageContaining("Cable USB-C");
        }

        @Test
        @DisplayName("sin conexión: la venta con el precio de antes se acepta y queda anotada")
        void sinConexion_seAceptaConAviso() {
            celularYAccesorio();
            promocion(1, "5");
            VentaRequestDto request = ventaBase(List.of(lineaCelular(IMEI), accesorio((short) 1, "15")));
            request.setClaveOffline("clave-promo-1");
            request.setSinConexion(true);

            ventaService.crear(request, ID_VENDEDOR);

            verify(ventaRepository, atLeastOnce()).save(ventaCaptor.capture());
            assertThat(ventaCaptor.getAllValues().get(0).getObservaciones()).contains("PRECIO DISTINTO AL DEL SISTEMA");
        }

        @Test
        @DisplayName("el accesorio va en otra venta del mismo carrito: cuenta el equipo de la otra venta y lo ya rebajado")
        void equipoEnOtraVentaDelCarrito() {
            ProductoMaster accesorio = masterAccesorio();
            ProductoMaster celular = masterCelular();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(accesorio));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(accesorio, BigDecimal.TEN)));
            Venta previa = Venta.builder().idventa(77).estado((byte) 1).tienda(tienda).usuarioVendedor(vendedor).build();
            VentaDetalle equipoPrevio = VentaDetalle.builder().productoMaster(celular).cantidad((short) 1).build();
            VentaDetalle micaPrevia = VentaDetalle.builder().productoMaster(accesorio).cantidad((short) 1).promoTipo("MICA").build();
            when(ventaRepository.findByIdOperacion("OP-1")).thenReturn(List.of(previa));
            when(ventaDetalleRepository.findByVenta_Idventa(77)).thenReturn(List.of(equipoPrevio, micaPrevia));
            doReturn(List.of(PromocionEquipoService.Beneficio.NINGUNO)).when(promocionEquipoService).calcularConPrevios(any(), any());
            VentaRequestDto request = ventaBase(List.of(accesorio((short) 1, "15")));
            request.setIdOperacion("OP-1");

            ventaService.crear(request, ID_VENDEDOR);

            verify(promocionEquipoService).calcularConPrevios(any(), eq(new PromocionEquipoService.Previos(1, java.util.Map.of("MICA", 1))));
            verify(ventaRepository, atLeastOnce()).save(ventaCaptor.capture());
            assertThat(ventaCaptor.getAllValues().get(0).getIdOperacion()).isEqualTo("OP-1");
        }

        @Test
        @DisplayName("las ventas que arma una orden de servicio no llevan la promoción")
        void desdeOrden_noLaAplica() {
            ProductoMaster accesorio = masterAccesorio();
            when(productoMasterRepository.findById(2)).thenReturn(Optional.of(accesorio));
            when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI))
                    .thenReturn(List.of(productoAccesorio(accesorio, BigDecimal.TEN)));

            ventaService.crearDesdeOrdenServicio(ventaBase(List.of(accesorio((short) 1, "15"))), ID_VENDEDOR);

            verify(promocionEquipoService, never()).calcularConPrevios(any(), any());
        }
    }

    // ── Refacciones que salen de otra sucursal (el taller) ───────────────────

    @Nested
    @DisplayName("stock de otra sucursal (codtiStock)")
    class StockDeOtraSucursal {

        private Tienda taller;
        private Producto enElTaller;
        private Producto enLaSucursal;

        @org.junit.jupiter.api.BeforeEach
        void montar() {
            taller = Tienda.builder().codti(4).nombre("Taller Superche").build();
            lenient().when(tiendaRepository.findById(4)).thenReturn(Optional.of(taller));
            ProductoMaster master = masterAccesorio();
            lenient().when(productoMasterRepository.findById(2)).thenReturn(Optional.of(master));
            enLaSucursal = productoAccesorio(master, new BigDecimal("1"));
            enElTaller = Producto.builder().idproducto(21).codpro("ACC-0001").tienda(taller).productoMaster(master)
                    .stock(new BigDecimal("3")).preciopro(new BigDecimal("5")).preciopub(new BigDecimal("15")).build();
            lenient().when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, CODTI)).thenReturn(List.of(enLaSucursal));
            lenient().when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(2, 4)).thenReturn(List.of(enElTaller));
        }

        private VentaRequestDto delTaller() {
            VentaDetalleRequestDto d = lineaAccesorio((short) 2);
            d.setCodtiStock(4);
            return ventaBase(List.of(d));
        }

        @Test
        @DisplayName("la venta de una orden de servicio descuenta del inventario del taller y deja intacto el de la sucursal que cobra")
        void desdeOrden_descuentaDelTaller() {
            VentaResponseDto r = ventaService.crearDesdeOrdenServicio(delTaller(), ID_VENDEDOR);

            assertThat(r.getCodti()).isEqualTo(CODTI);
            assertThat(enElTaller.getStock()).isEqualByComparingTo("1");
            assertThat(enLaSucursal.getStock()).isEqualByComparingTo("1");
        }

        @Test
        @DisplayName("si el taller no alcanza, la venta se rechaza aunque la sucursal tenga")
        void desdeOrden_sinStockEnElTaller() {
            enElTaller.setStock(BigDecimal.ONE);
            enLaSucursal.setStock(new BigDecimal("50"));

            assertThatThrownBy(() -> ventaService.crearDesdeOrdenServicio(delTaller(), ID_VENDEDOR))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Stock insuficiente");
        }

        @Test
        @DisplayName("en una venta normal del punto de venta se ignora: nadie puede sacar stock de otra sucursal")
        void ventaNormal_loIgnora() {
            enLaSucursal.setStock(new BigDecimal("5"));

            ventaService.crear(delTaller(), ID_VENDEDOR);

            assertThat(enLaSucursal.getStock()).isEqualByComparingTo("3");
            assertThat(enElTaller.getStock()).isEqualByComparingTo("3");
        }
    }
}
