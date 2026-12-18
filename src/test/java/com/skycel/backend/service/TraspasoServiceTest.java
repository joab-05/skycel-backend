package com.skycel.backend.service;

import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.dto.traspaso.*;
import com.skycel.backend.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pruebas de TraspasoService sin Spring ni base de datos. Los repositorios se simulan con una
 * "base de datos" en memoria, para recorrer el ciclo completo (despachar, recibir, anular).
 */
@ExtendWith(MockitoExtension.class)
class TraspasoServiceTest {

    @Mock private TraspasoRepository        traspasoRepository;
    @Mock private TraspasoDetalleRepository detalleRepository;
    @Mock private TraspasoFaltanteMovRepository faltanteMovRepository;
    @Mock private TiendaRepository          tiendaRepository;
    @Mock private UsuarioRepository         usuarioRepository;
    @Mock private ProductoRepository        productoRepository;
    @Mock private ProductoImeiRepository    productoImeiRepository;
    @Mock private ProductoMasterRepository  productoMasterRepository;
    @Mock private ProductoService           productoService;
    @Mock private MovimientoInventarioService movimientoInventarioService;
    @Mock private NotificacionService       notificacionService;

    @InjectMocks
    private TraspasoService service;

    // "base de datos" en memoria
    private final Map<Integer, Traspaso> traspasos = new HashMap<>();
    private final List<TraspasoDetalle> detalles = new ArrayList<>();
    private final List<TraspasoFaltanteMov> movs = new ArrayList<>();
    private final List<Producto> productos = new ArrayList<>();
    private final Map<String, ProductoImei> imeis = new HashMap<>();
    private int siguienteId = 100;

    private Tienda almacen, zocalo, corpo;
    private Usuario root, encZocalo, encCorpo, vendedor;
    private ProductoMaster celular, accesorio, servicio;
    private Color negro, azul;

    @BeforeEach
    void setUp() {
        almacen = Tienda.builder().codti(1).nombre("Almacen").build();
        zocalo  = Tienda.builder().codti(2).nombre("Zocalo").build();
        corpo   = Tienda.builder().codti(3).nombre("Corpo").build();
        root       = usuario(1, "root", Rol.ROOT, almacen);
        encZocalo  = usuario(4, "abigail", Rol.ENCARGADO_TIENDA, zocalo);
        encCorpo   = usuario(5, "guillermo", Rol.ENCARGADO_TIENDA, corpo);
        vendedor   = usuario(9, "yamilet", Rol.VENDEDOR, zocalo);
        celular   = ProductoMaster.builder().idprodmaster(1).tipo(TipoProducto.CELULAR).nombreBase("Samsung Galaxy A15").build();
        accesorio = ProductoMaster.builder().idprodmaster(2).tipo(TipoProducto.ACCESORIO).nombreBase("Funda Silicon").build();
        servicio  = ProductoMaster.builder().idprodmaster(3).tipo(TipoProducto.SERVICIO).nombreBase("Cambio de Pantalla").build();
        negro = Color.builder().idcolor((short) 1).nombre("Negro").build();
        azul  = Color.builder().idcolor((short) 3).nombre("Azul").build();

        for (Tienda t : List.of(almacen, zocalo, corpo)) lenient().when(tiendaRepository.findById(t.getCodti())).thenReturn(Optional.of(t));
        lenient().when(tiendaRepository.findById(99)).thenReturn(Optional.empty());
        for (Usuario u : List.of(root, encZocalo, encCorpo, vendedor)) lenient().when(usuarioRepository.findByUsername(u.getUsername())).thenReturn(Optional.of(u));

        lenient().when(traspasoRepository.save(any(Traspaso.class))).thenAnswer(inv -> {
            Traspaso t = inv.getArgument(0);
            if (t.getIdtraspaso() == null) t.setIdtraspaso(siguienteId++);
            traspasos.put(t.getIdtraspaso(), t);
            return t;
        });
        lenient().when(traspasoRepository.findById(anyInt())).thenAnswer(inv -> Optional.ofNullable(traspasos.get((Integer) inv.getArgument(0))));
        lenient().when(detalleRepository.save(any(TraspasoDetalle.class))).thenAnswer(inv -> {
            TraspasoDetalle d = inv.getArgument(0);
            if (d.getIddetalle() == null) d.setIddetalle(siguienteId++);
            if (!detalles.contains(d)) detalles.add(d);
            return d;
        });
        lenient().when(detalleRepository.findById(anyInt())).thenAnswer(inv ->
                detalles.stream().filter(d -> d.getIddetalle().equals(inv.getArgument(0))).findFirst());
        lenient().when(detalleRepository.faltantesPendientes(any())).thenAnswer(inv -> detalles.stream()
                .filter(d -> Boolean.TRUE.equals(d.getTraspaso().getConFaltantes()) && d.getCantidadRecibida() != null
                        && d.getCantidad().subtract(d.getCantidadRecibida()).subtract(d.getCantidadBaja()).subtract(d.getCantidadReintegrada()).signum() > 0)
                .filter(d -> inv.getArgument(0) == null || d.getTraspaso().getTiendaOrigen().getCodti().equals(inv.getArgument(0))
                        || d.getTraspaso().getTiendaDestino().getCodti().equals(inv.getArgument(0)))
                .collect(Collectors.toList()));
        lenient().when(faltanteMovRepository.save(any(TraspasoFaltanteMov.class))).thenAnswer(inv -> {
            movs.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        lenient().when(faltanteMovRepository.findByDetalle_IddetalleOrderByIdmov(anyInt())).thenAnswer(inv ->
                movs.stream().filter(m -> m.getDetalle().getIddetalle().equals(inv.getArgument(0))).collect(Collectors.toList()));
        lenient().when(detalleRepository.findByTraspaso_IdtraspasoOrderByIddetalle(anyInt())).thenAnswer(inv ->
                detalles.stream().filter(d -> d.getTraspaso().getIdtraspaso().equals(inv.getArgument(0))).collect(Collectors.toList()));

        lenient().when(productoRepository.findByCodproAndTienda_Codti(anyString(), anyInt())).thenAnswer(inv ->
                productos.stream().filter(p -> p.getCodpro().equals(inv.getArgument(0)) && p.getTienda().getCodti().equals(inv.getArgument(1))).findFirst());
        lenient().when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(anyInt(), anyInt())).thenAnswer(inv ->
                productos.stream().filter(p -> p.getProductoMaster().getIdprodmaster().equals(inv.getArgument(0))
                        && p.getTienda().getCodti().equals(inv.getArgument(1)) && Boolean.TRUE.equals(p.getActivo())).collect(Collectors.toList()));
        lenient().when(productoRepository.save(any(Producto.class))).thenAnswer(inv -> {
            Producto p = inv.getArgument(0);
            if (!productos.contains(p)) {
                if (p.getIdproducto() == null) p.setIdproducto(siguienteId++);
                productos.add(p);
            }
            return p;
        });
        lenient().when(productoImeiRepository.findByImei(anyString())).thenAnswer(inv -> Optional.ofNullable(imeis.get((String) inv.getArgument(0))));
        lenient().when(productoImeiRepository.save(any(ProductoImei.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(productoImeiRepository.countByProductoMaster_IdprodmasterAndTienda_CodtiAndEstado(anyInt(), anyInt(), anyString())).thenAnswer(inv ->
                imeis.values().stream().filter(u -> u.getProductoMaster().getIdprodmaster().equals(inv.getArgument(0))
                        && u.getTienda().getCodti().equals(inv.getArgument(1)) && u.getEstado().equals(inv.getArgument(2))).count());
        lenient().when(productoMasterRepository.findById(1)).thenReturn(Optional.of(celular));
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private Usuario usuario(int id, String username, Rol rol, Tienda t) {
        return Usuario.builder().idusuario(id).username(username).nombreCompleto(username.toUpperCase()).rol(rol).tienda(t).build();
    }

    private Producto stock(String codpro, Tienda t, ProductoMaster m, String cantidad, Color color) {
        Producto p = Producto.builder().idproducto(siguienteId++).codpro(codpro).tienda(t).productoMaster(m)
                .stock(new BigDecimal(cantidad)).color(color).preciopro(new BigDecimal("100")).preciopub(new BigDecimal("150"))
                .activo(true).build();
        productos.add(p);
        return p;
    }

    /** Un equipo (celular) en una sucursal: se identifica por su IMEI, sin código de producto. */
    private ProductoImei equipo(Tienda t, String imei) {
        ProductoImei pi = ProductoImei.builder().id((long) siguienteId++).productoMaster(celular).tienda(t).imei(imei)
                .estado("DISPONIBLE").precioVenta(new BigDecimal("3000")).costo(new BigDecimal("2000")).build();
        imeis.put(imei, pi);
        return pi;
    }

    /** Un renglón de equipos: solo los IMEI que viajan (y, si se quiere, la cantidad que se declara). */
    private TraspasoLineaRequestDto lineaEquipos(String cantidad, String... imeisViajan) {
        TraspasoLineaRequestDto l = new TraspasoLineaRequestDto();
        l.setCantidad(cantidad == null ? null : new BigDecimal(cantidad));
        l.setImeis(imeisViajan.length == 0 ? null : List.of(imeisViajan));
        return l;
    }

    /** Pedir equipos: el artículo y cuántos. */
    private TraspasoLineaRequestDto pedidoEquipos(int idprodmaster, String cantidad) {
        TraspasoLineaRequestDto l = new TraspasoLineaRequestDto();
        l.setIdprodmaster(idprodmaster);
        l.setCantidad(new BigDecimal(cantidad));
        return l;
    }

    /** Una solicitud de equipos con las unidades concretas que se piden. */
    private TraspasoLineaRequestDto pedidoConImeis(int idprodmaster, String... imeisPedidos) {
        TraspasoLineaRequestDto l = new TraspasoLineaRequestDto();
        l.setIdprodmaster(idprodmaster);
        l.setImeis(List.of(imeisPedidos));
        return l;
    }

    private TraspasoLineaRequestDto linea(String codpro, String cantidad, String... imeisViajan) {
        TraspasoLineaRequestDto l = new TraspasoLineaRequestDto();
        l.setCodpro(codpro);
        l.setCantidad(new BigDecimal(cantidad));
        l.setImeis(imeisViajan.length == 0 ? null : List.of(imeisViajan));
        return l;
    }

    private EnvioRequestDto envio(Integer origen, int destino, TraspasoLineaRequestDto... lineas) {
        EnvioRequestDto dto = new EnvioRequestDto();
        dto.setCodtiOrigen(origen);
        dto.setCodtiDestino(destino);
        dto.setLineas(List.of(lineas));
        return dto;
    }

    private SolicitudRequestDto solicitud(Integer solicitante, int surte, TraspasoLineaRequestDto... lineas) {
        SolicitudRequestDto dto = new SolicitudRequestDto();
        dto.setCodtiOrigen(solicitante);
        dto.setCodtiDestino(surte);
        dto.setLineas(List.of(lineas));
        return dto;
    }

    private Producto enTienda(String codpro, Tienda t) {
        return productos.stream().filter(p -> p.getCodpro().equals(codpro) && p.getTienda().equals(t)).findFirst().orElseThrow();
    }

    private void assertEstado(HttpStatus esperado, Runnable accion) {
        assertThatThrownBy(accion::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(esperado));
    }

    // ── Envío ────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("crear un envío")
    class CrearEnvio {

        @Test
        @DisplayName("accesorio: el stock sale del origen y el envío queda Enviado, con su detalle")
        void accesorio() {
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);

            TraspasoResponseDto r = service.crearEnvio(envio(null, 2, linea("ACC-000001", "15")), "root");

            assertThat(funda.getStock()).isEqualByComparingTo("25");
            assertThat(r.getTipo()).isEqualTo((byte) 1);
            assertThat(r.getEstado()).isEqualTo((byte) 1);
            assertThat(r.getEstadoDisplay()).isEqualTo("Enviado");
            assertThat(r.getCodtiOrigen()).isEqualTo(1);
            assertThat(r.getCodtiDestino()).isEqualTo(2);
            assertThat(r.getLineas()).hasSize(1);
            assertThat(r.getLineas().get(0).getCantidad()).isEqualByComparingTo("15");
            assertThat(r.getLineas().get(0).getNombreProducto()).isEqualTo("Funda Silicon");
            assertThat(r.getLineas().get(0).getImeis()).isNull();
        }

        @Test
        @DisplayName("avisa a la tienda destino que le llega mercancía, con un enlace al traspaso")
        void avisaALaDestino() {
            stock("ACC-000001", almacen, accesorio, "40", negro);

            TraspasoResponseDto r = service.crearEnvio(envio(null, 2, linea("ACC-000001", "15")), "root");

            verify(notificacionService).notificarTienda(eq(2), eq("TRASPASO_ENVIO"),
                    contains("te envió mercancía"), eq("#/traspaso/" + r.getIdtraspaso()));
        }

        @Test
        @DisplayName("equipos: cada unidad queda TRASPASADO (en tránsito) y el detalle lleva sus IMEI, sin código")
        void equipos() {
            ProductoImei u1 = equipo(almacen, "350000000000011");
            ProductoImei u2 = equipo(almacen, "350000000000029");
            equipo(almacen, "350000000000037");

            TraspasoResponseDto r = service.crearEnvio(
                    envio(1, 2, lineaEquipos("2", "350000000000011", "350000000000029")), "root");

            assertThat(u1.getEstado()).isEqualTo("TRASPASADO");
            assertThat(u2.getEstado()).isEqualTo("TRASPASADO");
            assertThat(imeis.get("350000000000037").getEstado()).isEqualTo("DISPONIBLE");
            assertThat(r.getLineas()).hasSize(1);
            assertThat(r.getLineas().get(0).getCodpro()).isNull();
            assertThat(r.getLineas().get(0).getIdprodmaster()).isEqualTo(1);
            assertThat(r.getLineas().get(0).getNombreProducto()).isEqualTo("Samsung Galaxy A15");
            assertThat(r.getLineas().get(0).getCantidad()).isEqualByComparingTo("2");
            assertThat(r.getLineas().get(0).getImeis()).containsExactly("350000000000011", "350000000000029");
            assertThat(detalles).hasSize(2).allSatisfy(d -> {
                assertThat(d.getCantidad()).isEqualByComparingTo("1");
                assertThat(d.getCodpro()).isNull();
                assertThat(d.getProductoMaster()).isSameAs(celular);
            });
            verify(movimientoInventarioService).registrarEquipo(u1, -1, "TRASPASO_SALIDA", null, "Traspaso #" + r.getIdtraspaso());
        }

        @Test
        @DisplayName("un encargado envía desde su propia tienda si no indica el origen")
        void origenPorDefecto() {
            stock("ACC-000001", zocalo, accesorio, "10", negro);

            assertThat(service.crearEnvio(envio(null, 3, linea("ACC-000001", "2")), "abigail").getCodtiOrigen()).isEqualTo(2);
        }

        @Test
        @DisplayName("un encargado no puede enviar desde la tienda de otro (403) ni un vendedor enviar nada (403)")
        void permisos() {
            stock("ACC-000001", zocalo, accesorio, "10", negro);

            assertEstado(HttpStatus.FORBIDDEN, () -> service.crearEnvio(envio(2, 3, linea("ACC-000001", "1")), "guillermo"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.crearEnvio(envio(2, 3, linea("ACC-000001", "1")), "yamilet"));
        }

        @Test
        @DisplayName("stock insuficiente: 400")
        void stockInsuficiente() {
            stock("ACC-000001", almacen, accesorio, "5", negro);

            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, linea("ACC-000001", "6")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Stock insuficiente");
        }

        @Test
        @DisplayName("origen y destino iguales, tienda inexistente o producto que no existe: 400")
        void datosInvalidos() {
            stock("ACC-000001", almacen, accesorio, "5", negro);

            assertThatThrownBy(() -> service.crearEnvio(envio(1, 1, linea("ACC-000001", "1")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no pueden ser la misma");
            assertThatThrownBy(() -> service.crearEnvio(envio(1, 99, linea("ACC-000001", "1")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Tienda no encontrada");
            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, linea("NO-EXISTE", "1")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no existe");
        }

        @Test
        @DisplayName("un servicio no se puede traspasar: 400")
        void servicio() {
            stock("SRV-000001", almacen, servicio, "0", null);

            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, linea("SRV-000001", "1")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("servicio");
        }

        @Test
        @DisplayName("equipos: cantidad distinta a los IMEI, IMEI repetido, de otra sucursal, no disponible o sin registrar: 400")
        void imeisInvalidos() {
            equipo(almacen, "350000000000011");
            equipo(almacen, "350000000000029");
            equipo(zocalo, "350000000000037");
            ProductoImei vendida = equipo(almacen, "350000000000045");
            vendida.setEstado("VENDIDO");

            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, lineaEquipos("2", "350000000000011")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("exactamente 2 IMEI");
            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, lineaEquipos("2", "350000000000011", "350000000000011")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("repetido");
            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, lineaEquipos(null, "350000000000037")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no está en la tienda origen");
            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, lineaEquipos(null, "350000000000045")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no está disponible");
            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, lineaEquipos(null, "999999999999999")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no está registrado");
            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, lineaEquipos(null)), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Indique los IMEI");
        }

        @Test
        @DisplayName("un accesorio con IMEI, una cantidad no entera de equipos o un equipo con código: 400")
        void imeiEnAccesorioYCantidadNoEntera() {
            equipo(almacen, "350000000000011");
            stock("ACC-000001", almacen, accesorio, "5", negro);
            stock("CEL-000004", almacen, celular, "3", negro);   // producto por modelo de antes: ya no se usa

            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, linea("ACC-000001", "1", "350000000000011")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no lleva IMEI");
            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, lineaEquipos("1.5", "350000000000011")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("número entero");
            assertThatThrownBy(() -> service.crearEnvio(envio(1, 2, linea("CEL-000004", "1")), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("es un equipo");
        }
    }

    // ── Recibir ──────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("recibir un envío")
    class Recibir {

        @Test
        @DisplayName("accesorio: si la tienda destino no lo tenía, se crea su producto con los datos del origen y el MISMO código, y el stock llega")
        void creaElProductoEnDestino() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "15")), "root").getIdtraspaso();

            TraspasoResponseDto r = service.recibir(id, "abigail");

            Producto nuevo = enTienda("ACC-000001", zocalo);
            assertThat(nuevo.getStock()).isEqualByComparingTo("15");
            assertThat(nuevo.getPreciopub()).isEqualByComparingTo("150");
            assertThat(nuevo.getColor()).isSameAs(negro);
            assertThat(nuevo.getActivo()).isTrue();
            // el artículo conserva su código: no se pide uno nuevo al generador
            verify(productoService, never()).generarCodigoPara(any(ProductoMaster.class));
            assertThat(r.getEstado()).isEqualTo((byte) 2);
            assertThat(r.getEstadoDisplay()).isEqualTo("Recibido");
            assertThat(r.getNombreValida()).isEqualTo("ABIGAIL");
        }

        @Test
        @DisplayName("si la tienda destino ya tiene ese código, le suma el stock y no crea otro producto")
        void sumaAlProductoExistente() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            Producto yaTenia = stock("ACC-000001", zocalo, accesorio, "5", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "15")), "root").getIdtraspaso();

            service.recibir(id, "abigail");

            assertThat(yaTenia.getStock()).isEqualByComparingTo("20");
            assertThat(productos).filteredOn(p -> p.getTienda().equals(zocalo) && p.getCodpro().equals("ACC-000001")).hasSize(1);
        }

        @Test
        @DisplayName("otro código en la destino no se mezcla aunque sea el mismo modelo y color: se crea el del código que llegó")
        void otroCodigoNoSeMezcla() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            Producto otroCodigo = stock("ACC-000050", zocalo, accesorio, "5", negro);   // mismo maestro y color, otra etiqueta
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "15")), "root").getIdtraspaso();

            service.recibir(id, "abigail");

            assertThat(otroCodigo.getStock()).isEqualByComparingTo("5");
            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("15");
        }

        @Test
        @DisplayName("si la destino había dado de baja ese código, al llegar mercancía vuelve a estar activo")
        void reactivaElProductoDadoDeBaja() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            Producto baja = stock("ACC-000001", zocalo, accesorio, "0", negro);
            baja.setActivo(false);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "15")), "root").getIdtraspaso();

            service.recibir(id, "abigail");

            assertThat(baja.getActivo()).isTrue();
            assertThat(baja.getStock()).isEqualByComparingTo("15");
        }

        @Test
        @DisplayName("equipos: cada IMEI pasa a la sucursal destino, DISPONIBLE, conservando su condición y costo")
        void equipos() {
            ProductoImei usado = equipo(almacen, "350000000000011");
            usado.setCondicion("SEMINUEVO");
            usado.setCosto(new BigDecimal("1900"));
            equipo(almacen, "350000000000029");
            int id = service.crearEnvio(envio(1, 2, lineaEquipos(null, "350000000000011", "350000000000029")), "root").getIdtraspaso();
            assertThat(usado.getEstado()).isEqualTo("TRASPASADO");

            service.recibir(id, "abigail");

            assertThat(usado.getTienda()).isSameAs(zocalo);
            assertThat(usado.getEstado()).isEqualTo("DISPONIBLE");
            assertThat(usado.getCondicion()).isEqualTo("SEMINUEVO");
            assertThat(usado.getCosto()).isEqualByComparingTo("1900");
            assertThat(imeis.get("350000000000029").getTienda()).isSameAs(zocalo);
            verify(movimientoInventarioService).registrarEquipo(usado, +1, "TRASPASO_ENTRADA", null, "Traspaso #" + id);
        }

        @Test
        @DisplayName("solo la tienda destino (o un ADMIN) recibe: otra tienda 403; una segunda recepción 409")
        void permisosYDobleRecepcion() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "5")), "root").getIdtraspaso();

            assertEstado(HttpStatus.FORBIDDEN, () -> service.recibir(id, "guillermo"));
            service.recibir(id, "abigail");
            assertEstado(HttpStatus.CONFLICT, () -> service.recibir(id, "abigail"));
            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("5");   // no se duplicó
        }

        @Test
        @DisplayName("una solicitud no se recibe: 400")
        void solicitudNoSeRecibe() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearSolicitud(solicitud(2, 1, linea("ACC-000001", "5")), "abigail").getIdtraspaso();

            assertThatThrownBy(() -> service.recibir(id, "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Solo se recibe un envío");
        }
    }

    // ── Recepción parcial ────────────────────────────────────────────────────

    @Nested
    @DisplayName("recepción parcial y faltantes")
    class Faltantes {

        private RecepcionRequestDto falta(String comentario, String codpro, String cantidad, String... imeisQueFaltan) {
            RecepcionRequestDto.FaltanteDto f = new RecepcionRequestDto.FaltanteDto();
            f.setCodpro(codpro);
            f.setCantidad(cantidad == null ? null : new BigDecimal(cantidad));
            f.setImeis(imeisQueFaltan.length == 0 ? null : List.of(imeisQueFaltan));
            RecepcionRequestDto dto = new RecepcionRequestDto();
            dto.setFaltantes(List.of(f));
            dto.setComentario(comentario);
            return dto;
        }

        private ResolverFaltanteRequestDto resolver(String accion, String cantidad, String nota) {
            ResolverFaltanteRequestDto dto = new ResolverFaltanteRequestDto();
            dto.setAccion(accion);
            dto.setCantidad(cantidad == null ? null : new BigDecimal(cantidad));
            dto.setNota(nota);
            return dto;
        }

        private int idDetalle(String codpro) {
            return detalles.stream().filter(d -> d.getCodpro().equals(codpro)).findFirst().orElseThrow().getIddetalle();
        }

        @Test
        @DisplayName("accesorio: al destino solo entra lo que llegó; el origen sigue descontado y queda el faltante pendiente")
        void accesorioParcial() {
            Producto origen = stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "15")), "root").getIdtraspaso();

            TraspasoResponseDto r = service.recibir(id, falta("Caja rota", "ACC-000001", "4"), "abigail");

            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("11");
            assertThat(origen.getStock()).isEqualByComparingTo("25");
            assertThat(r.getConFaltantes()).isTrue();
            assertThat(r.getLineas().get(0).getCantidadRecibida()).isEqualByComparingTo("11");
            assertThat(r.getLineas().get(0).getFaltantePendiente()).isEqualByComparingTo("4");
            assertThat(movs).hasSize(1);
            assertThat(movs.get(0).getAccion()).isEqualTo("REPORTADO");
        }

        @Test
        @DisplayName("si algo no llegó el comentario es obligatorio; y no puede faltar más de lo enviado ni todo")
        void validaciones() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "15")), "root").getIdtraspaso();

            assertEstado(HttpStatus.BAD_REQUEST, () -> service.recibir(id, falta(" ", "ACC-000001", "4"), "abigail"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.recibir(id, falta("x", "ACC-000001", "16"), "abigail"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.recibir(id, falta("x", "ACC-000001", "15"), "abigail"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.recibir(id, falta("x", "ACC-000777", "1"), "abigail"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.recibir(id, falta("x", "ACC-000001", null), "abigail"));
            assertThat(traspasos.get(id).getEstado()).isEqualTo((byte) 1);   // nada se aplicó
        }

        @Test
        @DisplayName("equipos: el IMEI que no llegó queda FALTANTE en el origen; el que llegó pasa a la destino")
        void equipoParcial() {
            ProductoImei llega = equipo(almacen, "350000000000011");
            ProductoImei noLlega = equipo(almacen, "350000000000029");
            int id = service.crearEnvio(envio(1, 2, lineaEquipos(null, "350000000000011", "350000000000029")), "root").getIdtraspaso();

            service.recibir(id, falta("Se quedó en la caja del repartidor", null, null, "350000000000029"), "abigail");

            assertThat(llega.getEstado()).isEqualTo("DISPONIBLE");
            assertThat(llega.getTienda()).isSameAs(zocalo);
            assertThat(noLlega.getEstado()).isEqualTo("FALTANTE");
            assertThat(noLlega.getTienda()).isSameAs(almacen);
        }

        @Test
        @DisplayName("un IMEI que no viene en el envío: 400")
        void imeiInvalido() {
            equipo(almacen, "350000000000011");
            int id = service.crearEnvio(envio(1, 2, lineaEquipos(null, "350000000000011")), "root").getIdtraspaso();

            assertEstado(HttpStatus.BAD_REQUEST, () -> service.recibir(id, falta("x", null, null, "350000000009999"), "abigail"));
        }

        @Test
        @DisplayName("llegó tarde: entra al inventario del destino (solo lo confirma el destino) y se puede resolver por partes")
        void llegoTarde() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "15")), "root").getIdtraspaso();
            service.recibir(id, falta("Faltaron", "ACC-000001", "4"), "abigail");
            int det = idDetalle("ACC-000001");

            assertEstado(HttpStatus.FORBIDDEN, () -> service.resolverFaltante(det, resolver("RECIBIDO_TARDE", "1", null), "guillermo"));
            FaltanteResponseDto r = service.resolverFaltante(det, resolver("RECIBIDO_TARDE", "3", null), "abigail");

            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("14");
            assertThat(r.getPendiente()).isEqualByComparingTo("1");
            assertThat(r.getCantidadRecibida()).isEqualByComparingTo("14");
            assertThat(r.getHistorial()).extracting(FaltanteResponseDto.MovimientoDto::getAccion).containsExactly("REPORTADO", "RECIBIDO_TARDE");
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.resolverFaltante(det, resolver("RECIBIDO_TARDE", "2", null), "abigail"));
        }

        @Test
        @DisplayName("reintegrado al origen: el equipo vuelve a estar disponible y solo lo confirma el origen (o un admin)")
        void reintegrado() {
            ProductoImei u = equipo(almacen, "350000000000011");
            equipo(almacen, "350000000000029");
            int id = service.crearEnvio(envio(1, 2, lineaEquipos(null, "350000000000011", "350000000000029")), "root").getIdtraspaso();
            service.recibir(id, falta("No estaba", null, null, "350000000000011"), "abigail");
            int det = detalles.stream().filter(d -> "350000000000011".equals(d.getImei())).findFirst().orElseThrow().getIddetalle();

            assertEstado(HttpStatus.FORBIDDEN, () -> service.resolverFaltante(det, resolver("REINTEGRADO_ORIGEN", null, null), "abigail"));
            service.resolverFaltante(det, resolver("REINTEGRADO_ORIGEN", null, "Estaba en bodega"), "root");

            assertThat(u.getEstado()).isEqualTo("DISPONIBLE");
            assertThat(u.getTienda()).isSameAs(almacen);
            assertThat(service.listarFaltantes(null, "root")).isEmpty();
        }

        @Test
        @DisplayName("baja: solo ROOT/ADMIN, con nota; el equipo queda DEBAJA")
        void baja() {
            equipo(almacen, "350000000000011");
            ProductoImei perdido = equipo(almacen, "350000000000029");
            int id = service.crearEnvio(envio(1, 2, lineaEquipos(null, "350000000000011", "350000000000029")), "root").getIdtraspaso();
            service.recibir(id, falta("Extraviado", null, null, "350000000000029"), "abigail");
            int det = detalles.stream().filter(d -> "350000000000029".equals(d.getImei())).findFirst().orElseThrow().getIddetalle();

            assertEstado(HttpStatus.FORBIDDEN, () -> service.resolverFaltante(det, resolver("BAJA", null, "Extraviado"), "abigail"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.resolverFaltante(det, resolver("BAJA", null, " "), "root"));
            service.resolverFaltante(det, resolver("BAJA", null, "Extraviado en ruta"), "root");

            assertThat(perdido.getEstado()).isEqualTo("DEBAJA");
            assertThat(service.listarFaltantes(null, "root")).isEmpty();
        }

        @Test
        @DisplayName("acción inválida o renglón sin faltante: 400 / 409")
        void invalidos() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int completo = service.crearEnvio(envio(1, 2, linea("ACC-000001", "5")), "root").getIdtraspaso();
            service.recibir(completo, "abigail");
            int det = idDetalle("ACC-000001");

            assertEstado(HttpStatus.CONFLICT, () -> service.resolverFaltante(det, resolver("BAJA", null, "x"), "root"));

            int parcial = service.crearEnvio(envio(1, 2, linea("ACC-000001", "5")), "root").getIdtraspaso();
            service.recibir(parcial, falta("x", "ACC-000001", "2"), "abigail");
            int det2 = detalles.stream().filter(d -> d.getTraspaso().getIdtraspaso() == parcial).findFirst().orElseThrow().getIddetalle();
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.resolverFaltante(det2, resolver("REGALAR", null, null), "root"));
        }

        @Test
        @DisplayName("listar: el admin ve todos; el encargado solo los de su tienda")
        void listar() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "5")), "root").getIdtraspaso();
            service.recibir(id, falta("x", "ACC-000001", "2"), "abigail");

            assertThat(service.listarFaltantes(null, "root")).hasSize(1);
            assertThat(service.listarFaltantes(null, "abigail")).hasSize(1);
            assertThat(service.listarFaltantes(null, "guillermo")).isEmpty();   // solo ve los de su tienda (Corpo)
            assertEstado(HttpStatus.FORBIDDEN, () -> service.listarFaltantes(1, "abigail"));
        }

        @Test
        @DisplayName("un envío recibido completo no tiene faltantes")
        void completoNoTiene() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "5")), "root").getIdtraspaso();

            TraspasoResponseDto r = service.recibir(id, "abigail");

            assertThat(r.getConFaltantes()).isFalse();
            assertThat(r.getLineas().get(0).getFaltantePendiente()).isEqualByComparingTo("0");
            assertThat(service.listarFaltantes(null, "root")).isEmpty();
        }
    }

    // ── Anular ───────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("anular")
    class Anular {

        @Test
        @DisplayName("un envío sin recibir: el stock y las unidades regresan al origen y queda Anulado")
        void envioSinRecibir() {
            ProductoImei u1 = equipo(almacen, "350000000000011");
            equipo(almacen, "350000000000029");
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, lineaEquipos(null, "350000000000011"), linea("ACC-000001", "10")), "root").getIdtraspaso();
            assertThat(u1.getEstado()).isEqualTo("TRASPASADO");
            assertThat(funda.getStock()).isEqualByComparingTo("30");

            TraspasoResponseDto r = service.anular(id, "root");

            assertThat(u1.getEstado()).isEqualTo("DISPONIBLE");
            assertThat(u1.getTienda()).isSameAs(almacen);
            verify(movimientoInventarioService).registrarEquipo(u1, +1, "TRASPASO_ANULADO", null, "Traspaso #" + id);
            assertThat(funda.getStock()).isEqualByComparingTo("40");
            assertThat(r.getActivo()).isFalse();
            assertThat(r.getEstadoDisplay()).isEqualTo("Anulado");
        }

        @Test
        @DisplayName("un envío ya recibido no se puede anular (409); uno ya anulado, tampoco (409)")
        void noSePuede() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int recibido = service.crearEnvio(envio(1, 2, linea("ACC-000001", "5")), "root").getIdtraspaso();
            service.recibir(recibido, "abigail");
            int anulado = service.crearEnvio(envio(1, 2, linea("ACC-000001", "5")), "root").getIdtraspaso();
            service.anular(anulado, "root");

            assertEstado(HttpStatus.CONFLICT, () -> service.anular(recibido, "root"));
            assertEstado(HttpStatus.CONFLICT, () -> service.anular(anulado, "root"));
        }

        @Test
        @DisplayName("solo la tienda que lo creó lo anula: la destino recibe 403")
        void soloElOrigen() {
            stock("ACC-000001", zocalo, accesorio, "40", negro);
            int id = service.crearEnvio(envio(2, 3, linea("ACC-000001", "5")), "abigail").getIdtraspaso();

            assertEstado(HttpStatus.FORBIDDEN, () -> service.anular(id, "guillermo"));
        }

        @Test
        @DisplayName("un envío anulado ya no se puede recibir: 409")
        void anuladoNoSeRecibe() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "5")), "root").getIdtraspaso();
            service.anular(id, "root");

            assertEstado(HttpStatus.CONFLICT, () -> service.recibir(id, "abigail"));
        }
    }

    // ── Solicitud ────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("solicitudes de reabastecimiento")
    class Solicitudes {

        private int pedir(TraspasoLineaRequestDto... lineas) {
            return service.crearSolicitud(solicitud(null, 1, lineas), "abigail").getIdtraspaso();
        }

        @Test
        @DisplayName("el técnico encargado opera los traspasos de su taller; los demás técnicos no (403), ni el encargado de otro taller")
        void tecnicoEncargadoDelTaller() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            Usuario encargadoTaller = usuario(30, "alex", Rol.TECNICO, zocalo);
            encargadoTaller.setTecnicoEncargado(true);
            Usuario tecnicoComun = usuario(31, "mike", Rol.TECNICO, zocalo);
            Usuario encargadoDeOtro = usuario(32, "oscar", Rol.TECNICO, corpo);
            encargadoDeOtro.setTecnicoEncargado(true);
            for (Usuario u : List.of(encargadoTaller, tecnicoComun, encargadoDeOtro))
                lenient().when(usuarioRepository.findByUsername(u.getUsername())).thenReturn(Optional.of(u));

            // el encargado del taller pide refacciones y ve lo pendiente de su taller
            TraspasoResponseDto pedida = service.crearSolicitud(solicitud(null, 1, linea("ACC-000001", "3")), "alex");
            assertThat(pedida.getCodtiOrigen()).isEqualTo(2);
            assertThat(service.pendientes(2, "alex")).isNotNull();

            // el técnico común y el encargado de otro taller no
            assertEstado(HttpStatus.FORBIDDEN, () -> service.crearSolicitud(solicitud(null, 1, linea("ACC-000001", "1")), "mike"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.pendientes(2, "mike"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.pendientes(2, "oscar"));
        }

        /** El envío activo que salió de cada solicitud, como lo busca el servicio. */
        private void enlazarEnvios() {
            lenient().when(traspasoRepository.findFirstByIdtraspasoRefAndTipoAndActivoTrue(anyInt(), any())).thenAnswer(inv ->
                    traspasos.values().stream().filter(t -> inv.getArgument(0).equals(t.getIdtraspasoRef())
                            && t.getTipo().equals(inv.getArgument(1)) && Boolean.TRUE.equals(t.getActivo())).findFirst());
            lenient().doAnswer(inv -> { detalles.removeAll((java.util.Collection<?>) inv.getArgument(0)); return null; })
                    .when(detalleRepository).deleteAll(org.mockito.ArgumentMatchers.<Iterable<TraspasoDetalle>>any());
        }

        private RecepcionRequestDto noLlegaron(String codpro, String cantidad) {
            RecepcionRequestDto.FaltanteDto f = new RecepcionRequestDto.FaltanteDto();
            f.setCodpro(codpro);
            f.setCantidad(new BigDecimal(cantidad));
            RecepcionRequestDto dto = new RecepcionRequestDto();
            dto.setFaltantes(List.of(f));
            dto.setComentario("caja abierta");
            return dto;
        }

        private void resolver(int idDetalle, String accion, String cantidad) {
            ResolverFaltanteRequestDto dto = new ResolverFaltanteRequestDto();
            dto.setAccion(accion);
            dto.setCantidad(new BigDecimal(cantidad));
            dto.setNota("revisado");
            service.resolverFaltante(idDetalle, dto, "root");
        }

        @Test
        @DisplayName("anular el envío de una solicitud aceptada la devuelve a «por atender»: no se queda aceptada sin nada en camino")
        void anularElEnvioReabreLaSolicitud() {
            enlazarEnvios();
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = pedir(linea("ACC-000001", "12"));
            TraspasoResponseDto envio = service.aceptar(id, null, "root");

            service.anular(envio.getIdtraspaso(), "root");

            assertThat(funda.getStock()).isEqualByComparingTo("40");
            assertThat(traspasos.get(id).getEstado()).isEqualTo((byte) 1);
            assertThat(traspasos.get(id).getUsuarioValida()).isNull();
            assertThat(service.aceptar(id, null, "root")).isNotNull();   // se puede volver a atender
        }

        @Test
        @DisplayName("reabrir lo recibido con faltantes: del destino sale lo que llegó, al origen vuelve también lo pendiente y la baja se queda perdida")
        void reabrirConFaltantes() {
            enlazarEnvios();
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = pedir(linea("ACC-000001", "12"));
            TraspasoResponseDto envio = service.aceptar(id, null, "root");
            service.recibir(envio.getIdtraspaso(), noLlegaron("ACC-000001", "5"), "abigail");   // llegan 7
            int renglon = detalles.stream().filter(d -> d.getTraspaso().getIdtraspaso().equals(envio.getIdtraspaso()))
                    .findFirst().orElseThrow().getIddetalle();
            resolver(renglon, "RECIBIDO_TARDE", "1");       // destino: 8
            resolver(renglon, "REINTEGRADO_ORIGEN", "1");   // origen: 28 + 1
            resolver(renglon, "BAJA", "1");                 // se perdió; quedan 2 sin resolver

            TraspasoResponseDto r = service.reabrir(id, "root");

            assertThat(r.getEstadoDisplay()).isEqualTo("Enviado");
            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("0");
            assertThat(funda.getStock()).isEqualByComparingTo("39");   // 40 menos la pieza dada de baja
            assertThat(traspasos.get(envio.getIdtraspaso()).getActivo()).isFalse();
        }

        @Test
        @DisplayName("editar un envío directo: conserva su número, regresa lo anterior y envía lo corregido, aunque ya se hubiera recibido")
        void editarEnvioDirecto() {
            enlazarEnvios();
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "12")), "root").getIdtraspaso();
            service.recibir(id, "abigail");

            TraspasoResponseDto r = service.editarEnvio(id, envio(1, 2, linea("ACC-000001", "5")), "root");

            assertThat(r.getIdtraspaso()).isEqualTo(id);
            assertThat(r.getEstadoDisplay()).isEqualTo("Enviado");
            assertThat(r.getLineas()).hasSize(1);
            assertThat(r.getLineas().get(0).getCantidad()).isEqualByComparingTo("5");
            assertThat(funda.getStock()).isEqualByComparingTo("35");
            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("0");
        }

        @Test
        @DisplayName("editar un envío con faltantes: el anterior queda anulado con su historial y el corregido lleva otro número")
        void editarEnvioConFaltantes() {
            enlazarEnvios();
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "12")), "root").getIdtraspaso();
            service.recibir(id, noLlegaron("ACC-000001", "2"), "abigail");

            TraspasoResponseDto r = service.editarEnvio(id, envio(1, 2, linea("ACC-000001", "10")), "root");

            assertThat(r.getIdtraspaso()).isNotEqualTo(id);
            assertThat(traspasos.get(id).getActivo()).isFalse();
            assertThat(funda.getStock()).isEqualByComparingTo("30");
            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("0");
        }

        @Test
        @DisplayName("editar un envío: solo un administrador, y el que salió de una solicitud se corrige por la solicitud")
        void editarEnvioNoAplica() {
            enlazarEnvios();
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int directo = service.crearEnvio(envio(1, 2, linea("ACC-000001", "2")), "root").getIdtraspaso();
            int deSolicitud = service.aceptar(pedir(linea("ACC-000001", "2")), null, "root").getIdtraspaso();

            assertEstado(HttpStatus.FORBIDDEN, () -> service.editarEnvio(directo, envio(1, 2, linea("ACC-000001", "1")), "abigail"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.editarEnvio(deSolicitud, envio(1, 2, linea("ACC-000001", "1")), "root"));
        }

        @Test
        @DisplayName("cancelar un envío directo ya recibido: la mercancía regresa y queda anulado")
        void cancelarEnvioRecibido() {
            enlazarEnvios();
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "12")), "root").getIdtraspaso();
            service.recibir(id, "abigail");

            service.cancelar(id, "root");

            assertThat(traspasos.get(id).getActivo()).isFalse();
            assertThat(funda.getStock()).isEqualByComparingTo("40");
            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("0");
            assertEstado(HttpStatus.CONFLICT, () -> service.cancelar(id, "root"));
        }

        @Test
        @DisplayName("cancelar desde el envío o desde la solicitud: quedan anulados los dos, vaya en camino o ya recibido")
        void cancelarSolicitudYEnvio() {
            enlazarEnvios();
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            int enCamino = pedir(linea("ACC-000001", "3"));
            int envioEnCamino = service.aceptar(enCamino, null, "root").getIdtraspaso();
            int recibida = pedir(linea("ACC-000001", "5"));
            int envioRecibido = service.aceptar(recibida, null, "root").getIdtraspaso();
            service.recibir(envioRecibido, noLlegaron("ACC-000001", "2"), "abigail");

            service.cancelar(envioEnCamino, "root");
            service.cancelar(recibida, "root");

            for (int id : new int[]{enCamino, envioEnCamino, recibida, envioRecibido}) assertThat(traspasos.get(id).getActivo()).isFalse();
            assertThat(funda.getStock()).isEqualByComparingTo("40");
            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("0");
        }

        @Test
        @DisplayName("cancelar: solo un administrador")
        void cancelarSoloAdministrador() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "2")), "root").getIdtraspaso();

            assertEstado(HttpStatus.FORBIDDEN, () -> service.cancelar(id, "abigail"));
        }

        @Test
        @DisplayName("reabrir (administrador): aunque ya se recibió, la mercancía regresa al origen, el envío se anula y la solicitud vuelve a quedar nueva")
        void reabrirUnTraspasoRecibido() {
            enlazarEnvios();
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = pedir(linea("ACC-000001", "12"));
            TraspasoResponseDto envio = service.aceptar(id, null, "root");
            service.recibir(envio.getIdtraspaso(), "abigail");
            assertThat(funda.getStock()).isEqualByComparingTo("28");
            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("12");

            TraspasoResponseDto r = service.reabrir(id, "root");

            assertThat(r.getEstadoDisplay()).isEqualTo("Enviado");
            assertThat(funda.getStock()).isEqualByComparingTo("40");
            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("0");
            assertThat(traspasos.get(envio.getIdtraspaso()).getActivo()).isFalse();
            assertThat(traspasos.get(id).getUsuarioValida()).isNull();
        }

        @Test
        @DisplayName("reabrir: si la tienda que recibió ya usó parte de lo recibido, no se toca nada (409) y se dice qué pasó")
        void reabrirConLoRecibidoYaUsado() {
            enlazarEnvios();
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = pedir(linea("ACC-000001", "12"));
            TraspasoResponseDto envio = service.aceptar(id, null, "root");
            service.recibir(envio.getIdtraspaso(), "abigail");
            enTienda("ACC-000001", zocalo).setStock(new BigDecimal("5"));   // ya vendió 7

            assertThatThrownBy(() -> service.reabrir(id, "root"))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                        assertThat(e.getReason()).contains("ACC-000001").contains("solo tiene 5");
                    });
            assertThat(funda.getStock()).isEqualByComparingTo("28");
            assertThat(traspasos.get(envio.getIdtraspaso()).getActivo()).isTrue();
            assertThat(traspasos.get(id).getEstado()).isEqualTo((byte) 4);
        }

        @Test
        @DisplayName("reabrir: solo un administrador (403)")
        void reabrirSoloAdministrador() {
            enlazarEnvios();
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = pedir(linea("ACC-000001", "2"));
            service.aceptar(id, null, "root");

            assertEstado(HttpStatus.FORBIDDEN, () -> service.reabrir(id, "abigail"));
        }

        @Test
        @DisplayName("un administrador edita una solicitud ya completada en un solo paso: cambia lo que pide y vuelve a quedar nueva")
        void administradorEditaUnaSolicitudCompletada() {
            enlazarEnvios();
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            stock("ACC-000002", almacen, accesorio, "20", azul);
            int id = pedir(linea("ACC-000001", "12"));
            TraspasoResponseDto envio = service.aceptar(id, null, "root");
            service.recibir(envio.getIdtraspaso(), "abigail");

            TraspasoResponseDto r = service.editarSolicitud(id, solicitud(null, 1, linea("ACC-000001", "4"), linea("ACC-000002", "6")), "root");

            assertThat(r.getEstadoDisplay()).isEqualTo("Enviado");
            assertThat(r.getLineas()).hasSize(2);
            assertThat(funda.getStock()).isEqualByComparingTo("40");   // lo que se había movido regresó al origen
            assertThat(traspasos.get(envio.getIdtraspaso()).getActivo()).isFalse();
        }

        @Test
        @DisplayName("editar: quien pidió cambia las cantidades y la solicitud vuelve a quedar como nueva para quien surte")
        void editar() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            stock("ACC-000002", almacen, accesorio, "20", azul);
            int id = pedir(linea("ACC-000001", "12"));
            service.leer(id, "root");   // quien surte ya la había leído
            lenient().doAnswer(inv -> { detalles.removeAll((java.util.Collection<?>) inv.getArgument(0)); return null; })
                    .when(detalleRepository).deleteAll(org.mockito.ArgumentMatchers.<Iterable<TraspasoDetalle>>any());

            TraspasoResponseDto r = service.editarSolicitud(id, solicitud(null, 1, linea("ACC-000001", "5"), linea("ACC-000002", "3")), "abigail");

            assertThat(r.getEstadoDisplay()).isEqualTo("Enviado");   // otra vez por leer
            assertThat(r.getLineas()).hasSize(2);
            assertThat(r.getLineas()).extracting(l -> l.getCantidad().intValue()).containsExactlyInAnyOrder(5, 3);
            assertThat(r.getFolio()).isEqualTo(id);
        }

        @Test
        @DisplayName("editar: ya aceptada o rechazada no se edita (409); solo la edita quien pidió (403)")
        void editarNoPuede() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int aceptada = pedir(linea("ACC-000001", "2"));
            service.aceptar(aceptada, null, "root");
            int rechazada = pedir(linea("ACC-000001", "2"));
            RechazoRequestDto motivo = new RechazoRequestDto();
            motivo.setMotivo("No hay");
            service.rechazar(rechazada, motivo, "root");
            int vigente = pedir(linea("ACC-000001", "2"));

            assertEstado(HttpStatus.CONFLICT, () -> service.editarSolicitud(aceptada, solicitud(null, 1, linea("ACC-000001", "1")), "abigail"));
            assertEstado(HttpStatus.CONFLICT, () -> service.editarSolicitud(rechazada, solicitud(null, 1, linea("ACC-000001", "1")), "abigail"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.editarSolicitud(vigente, solicitud(null, 1, linea("ACC-000001", "1")), "guillermo"));
        }

        @Test
        @DisplayName("la solicitud y el envío que genera al aceptarse comparten folio")
        void folioUnico() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = pedir(linea("ACC-000001", "2"));

            TraspasoResponseDto envio = service.aceptar(id, null, "root");

            assertThat(envio.getIdtraspaso()).isNotEqualTo(id);
            assertThat(envio.getFolio()).isEqualTo(id);
            assertThat(service.obtener(id, "root").getFolio()).isEqualTo(id);
        }

        @Test
        @DisplayName("crear: queda Enviada de la tienda que pide hacia la que surte, sin mover stock")
        void crear() {
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);

            TraspasoResponseDto r = service.crearSolicitud(solicitud(null, 1, linea("ACC-000001", "12")), "abigail");

            assertThat(r.getTipo()).isEqualTo((byte) 2);
            assertThat(r.getCodtiOrigen()).isEqualTo(2);
            assertThat(r.getCodtiDestino()).isEqualTo(1);
            assertThat(r.getEstadoDisplay()).isEqualTo("Enviado");
            assertThat(r.getLineas().get(0).getNombreProducto()).isEqualTo("Funda Silicon");  // el código es del que surte
            assertThat(funda.getStock()).isEqualByComparingTo("40");
        }

        @Test
        @DisplayName("con IMEI, repetida, de un servicio o de un producto que no tiene el que surte: 400")
        void invalidas() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            stock("SRV-000001", almacen, servicio, "0", null);

            assertThatThrownBy(() -> pedir(linea("ACC-000001", "1", "350000000000011")))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("los elige");
            assertThatThrownBy(() -> pedir(linea("ACC-000001", "1"), linea("ACC-000001", "2")))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("repetido");
            assertThatThrownBy(() -> pedir(linea("SRV-000001", "1")))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("servicio");
            assertThatThrownBy(() -> pedir(linea("NO-EXISTE", "1")))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no existe");
        }

        @Test
        @DisplayName("no se puede pedir más de lo que tiene la tienda que surte (accesorios ni equipos)")
        void noMasDeLoQueHay() {
            stock("ACC-000001", almacen, accesorio, "10", negro);
            equipo(almacen, "350000000000011");

            assertThatThrownBy(() -> pedir(linea("ACC-000001", "11")))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("solo tiene 10");
            assertThatThrownBy(() -> pedir(pedidoEquipos(1, "2")))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("solo tiene 1");
            assertThat(pedir(linea("ACC-000001", "10"))).isPositive();
        }

        @Test
        @DisplayName("pedir equipos por IMEI: una unidad por renglón, deben estar disponibles en quien surte; al aceptar viajan esos")
        void pedirEquiposPorImei() {
            ProductoImei u1 = equipo(almacen, "350000000000011");
            ProductoImei u2 = equipo(almacen, "350000000000029");
            equipo(zocalo, "350000000000037");                       // está en la tienda que pide, no en la que surte
            ProductoImei vendido = equipo(almacen, "350000000000045");
            vendido.setEstado("VENDIDO");

            assertThatThrownBy(() -> pedir(pedidoConImeis(1, "350000000000045")))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no está disponible");
            assertThatThrownBy(() -> pedir(pedidoConImeis(1, "350000000000037")))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no está disponible");
            assertThatThrownBy(() -> pedir(pedidoConImeis(1, "350000000000011", "350000000000011")))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("repetido");
            assertThatThrownBy(() -> pedir(pedidoConImeis(1, "999")))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no está registrado");

            detalles.clear();
            int id = pedir(pedidoConImeis(1, "350000000000011", "350000000000029"));
            assertThat(detalles).hasSize(2).allSatisfy(d -> assertThat(d.getCantidad()).isEqualByComparingTo("1"));

            // al aceptar sin elegir otros, viajan las unidades que se pidieron
            TraspasoResponseDto envio = service.aceptar(id, null, "root");
            assertThat(envio.getLineas()).hasSize(1);
            assertThat(envio.getLineas().get(0).getImeis()).containsExactlyInAnyOrder("350000000000011", "350000000000029");
            assertThat(u1.getEstado()).isEqualTo("TRASPASADO");
            assertThat(u2.getEstado()).isEqualTo("TRASPASADO");
        }

        @Test
        @DisplayName("leer: la tienda que surte la marca Leída (una sola vez); quien la pidió no puede (403)")
        void leer() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = pedir(linea("ACC-000001", "5"));

            assertEstado(HttpStatus.FORBIDDEN, () -> service.leer(id, "abigail"));
            TraspasoResponseDto r = service.leer(id, "root");
            assertThat(r.getEstado()).isEqualTo((byte) 3);
            assertThat(r.getEstadoDisplay()).isEqualTo("Leído");
            assertThat(service.leer(id, "root").getEstado()).isEqualTo((byte) 3);   // idempotente
        }

        @Test
        @DisplayName("aceptar: genera el envío ligado a la solicitud, sale el stock del que surte y la solicitud queda Aceptada")
        void aceptar() {
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = pedir(linea("ACC-000001", "12"));

            TraspasoResponseDto envio = service.aceptar(id, null, "root");

            assertThat(envio.getTipo()).isEqualTo((byte) 1);
            assertThat(envio.getIdtraspasoRef()).isEqualTo(id);
            assertThat(envio.getCodtiOrigen()).isEqualTo(1);     // surte el almacén
            assertThat(envio.getCodtiDestino()).isEqualTo(2);    // lo recibe quien pidió
            assertThat(funda.getStock()).isEqualByComparingTo("28");
            assertThat(traspasos.get(id).getEstado()).isEqualTo((byte) 4);
            assertThat(traspasos.get(id).getUsuarioValida()).isSameAs(root);

            // y la tienda que pidió lo recibe como cualquier envío
            service.recibir(envio.getIdtraspaso(), "abigail");
            assertThat(enTienda("ACC-000001", zocalo).getStock()).isEqualByComparingTo("12");
        }

        @Test
        @DisplayName("pedir equipos es por artículo y cantidad; al aceptar hay que elegir los IMEI, y solo de lo pedido")
        void aceptarEquipos() {
            ProductoImei u1 = equipo(almacen, "350000000000011");
            equipo(almacen, "350000000000029");
            int id = pedir(pedidoEquipos(1, "1"));
            assertThat(detalles).hasSize(1).allSatisfy(d -> {
                assertThat(d.getCodpro()).isNull();
                assertThat(d.getProductoMaster()).isSameAs(celular);
            });

            assertThatThrownBy(() -> service.aceptar(id, null, "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("1 IMEI");

            AceptarSolicitudRequestDto ajeno = new AceptarSolicitudRequestDto();
            AceptarSolicitudRequestDto.UnidadesElegidasDto otro = new AceptarSolicitudRequestDto.UnidadesElegidasDto();
            otro.setIdprodmaster(777);
            otro.setImeis(List.of("350000000000011"));
            ajeno.setEquipos(List.of(otro));
            assertThatThrownBy(() -> service.aceptar(id, ajeno, "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no está en la solicitud");

            AceptarSolicitudRequestDto ok = new AceptarSolicitudRequestDto();
            AceptarSolicitudRequestDto.UnidadesElegidasDto elegida = new AceptarSolicitudRequestDto.UnidadesElegidasDto();
            elegida.setIdprodmaster(1);
            elegida.setImeis(List.of("350000000000011"));
            ok.setEquipos(List.of(elegida));
            TraspasoResponseDto envio = service.aceptar(id, ok, "root");

            assertThat(u1.getEstado()).isEqualTo("TRASPASADO");
            assertThat(envio.getLineas().get(0).getImeis()).containsExactly("350000000000011");
        }

        @Test
        @DisplayName("rechazar: queda Rechazada con su motivo, sin mover stock; después ya no se puede aceptar (409)")
        void rechazar() {
            Producto funda = stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = pedir(linea("ACC-000001", "12"));
            RechazoRequestDto rechazo = new RechazoRequestDto();
            rechazo.setMotivo("  No hay existencia suficiente  ");

            TraspasoResponseDto r = service.rechazar(id, rechazo, "root");

            assertThat(r.getEstadoDisplay()).isEqualTo("Rechazada");
            assertThat(r.getMotivoRechazo()).isEqualTo("No hay existencia suficiente");
            assertThat(funda.getStock()).isEqualByComparingTo("40");
            assertEstado(HttpStatus.CONFLICT, () -> service.aceptar(id, null, "root"));
            assertEstado(HttpStatus.CONFLICT, () -> service.rechazar(id, rechazo, "root"));
            // quien pidió se entera del rechazo y de su motivo, con enlace al traspaso
            verify(notificacionService).notificarTienda(eq(r.getCodtiOrigen()), eq("TRASPASO_RECHAZO"),
                    contains("No hay existencia suficiente"), eq("#/traspaso/" + id));
        }

        @Test
        @DisplayName("aceptar o rechazar un envío (no una solicitud): 400")
        void envioNoSeAcepta() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int envio = service.crearEnvio(envio(1, 2, linea("ACC-000001", "5")), "root").getIdtraspaso();

            assertEstado(HttpStatus.BAD_REQUEST, () -> service.aceptar(envio, null, "abigail"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.leer(envio, "abigail"));
        }

        @Test
        @DisplayName("una solicitud pendiente se puede anular (sin tocar stock); resuelta, no (409)")
        void anular() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int pendiente = pedir(linea("ACC-000001", "5"));
            int resuelta = pedir(linea("ACC-000001", "5"));
            RechazoRequestDto rechazo = new RechazoRequestDto();
            rechazo.setMotivo("no");
            service.rechazar(resuelta, rechazo, "root");

            assertThat(service.anular(pendiente, "abigail").getEstadoDisplay()).isEqualTo("Anulado");
            assertEstado(HttpStatus.CONFLICT, () -> service.anular(resuelta, "abigail"));
        }
    }

    // ── Consultas ────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("consultas")
    class Consultas {

        @Test
        @DisplayName("obtener: lo ven las tiendas involucradas y los administradores; una tercera tienda no (403)")
        void obtener() {
            stock("ACC-000001", almacen, accesorio, "40", negro);
            int id = service.crearEnvio(envio(1, 2, linea("ACC-000001", "5")), "root").getIdtraspaso();

            assertThat(service.obtener(id, "abigail").getIdtraspaso()).isEqualTo(id);
            assertThat(service.obtener(id, "root").getIdtraspaso()).isEqualTo(id);
            assertEstado(HttpStatus.FORBIDDEN, () -> service.obtener(id, "guillermo"));
            assertEstado(HttpStatus.NOT_FOUND, () -> service.obtener(9999, "root"));
        }

        @Test
        @DisplayName("listar y pendientes: solo de la tienda que el usuario opera")
        void permisosDeConsulta() {
            assertEstado(HttpStatus.FORBIDDEN, () -> service.listar(2, null, null, false, "guillermo"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.pendientes(2, "guillermo"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.listar(2, null, null, false, "yamilet"));
        }
    }
}
