package com.skycel.backend.service;

import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.dto.ordenservicio.*;
import com.skycel.backend.dto.venta.VentaRequestDto;
import com.skycel.backend.dto.venta.VentaResponseDto;
import com.skycel.backend.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

/**
 * Pruebas de OrdenServicioService sin Spring ni base de datos. Los repositorios se simulan con una
 * "base de datos" en memoria para recorrer el ciclo completo de una orden.
 */
@ExtendWith(MockitoExtension.class)
class OrdenServicioServiceTest {

    @Mock private OrdenServicioRepository          ordenRepository;
    @Mock private OrdenServicioDetalleRepository   detalleRepository;
    @Mock private OrdenServicioAnticipoRepository  anticipoRepository;
    @Mock private OrdenServicioHistorialRepository historialRepository;
    @Mock private TiendaRepository                 tiendaRepository;
    @Mock private ClienteRepository                clienteRepository;
    @Mock private UsuarioRepository                usuarioRepository;
    @Mock private ProductoRepository               productoRepository;
    @Mock private VentaRepository                  ventaRepository;
    @Mock private CategoriaFolioRepository         categoriaFolioRepository;
    @Mock private MovimientoCajaService            movimientoCajaService;
    @Mock private VentaService                     ventaService;
    @Mock private ClienteService                   clienteService;
    @Mock private NotificacionService              notificacionService;
    @Mock private ConfiguracionNegocioRepository   negocioRepository;
    @Mock private OrdenServicioFotoRepository      fotoRepository;
    @Mock private ProductoService                  productoService;
    @Mock private CategoriaService                 categoriaService;
    @Mock private CategoriaRepository              categoriaRepository;
    @Mock private PermisoService                   permisoService;
    @Mock private ProductoMasterRepository         productoMasterRepository;

    @InjectMocks
    private OrdenServicioService service;

    // "base de datos" en memoria
    private final Map<Integer, OrdenServicio> ordenes = new HashMap<>();
    private final List<OrdenServicioDetalle> detalles = new ArrayList<>();
    private final List<OrdenServicioAnticipo> anticipos = new ArrayList<>();
    private final List<OrdenServicioHistorial> historial = new ArrayList<>();
    private final List<OrdenServicioFoto> fotos = new ArrayList<>();
    private final List<Producto> productos = new ArrayList<>();
    private int id = 100;
    private long folio = 0;

    private Tienda zocalo, corpo;
    private Usuario root, encZocalo, vendZocalo, encCorpo, tecnico, otroTecnico, sinRol, tecnicoEncargado;
    private Cliente cliente;
    private ProductoMaster mServicio, mMica, mCelular;
    private Producto pantalla, mica, celular, esim;
    private Caja cajaZocalo;

    @BeforeEach
    void setUp() {
        zocalo = Tienda.builder().codti(2).nombre("Zocalo").build();
        corpo  = Tienda.builder().codti(3).nombre("Corpo").build();
        root       = usuario(1, "root", Rol.ROOT, zocalo);
        encZocalo  = usuario(4, "abigail", Rol.ENCARGADO_TIENDA, zocalo);
        vendZocalo = usuario(9, "yamilet", Rol.VENDEDOR, zocalo);
        encCorpo   = usuario(5, "guillermo", Rol.ENCARGADO_TIENDA, corpo);
        tecnico    = usuario(20, "juan.perez", Rol.TECNICO, zocalo);
        otroTecnico = usuario(21, "ana.lopez", Rol.TECNICO, corpo);
        sinRol     = usuario(22, "oscar", Rol.VENDEDOR, corpo);
        tecnicoEncargado = usuario(23, "luis.tecnico", Rol.TECNICO, zocalo);
        tecnicoEncargado.setTecnicoEncargado(true);
        cliente = Cliente.builder().idcliente(7).nombreCompleto("Sofia Ramirez").telefono("7571200001").build();

        mServicio = ProductoMaster.builder().idprodmaster(1).tipo(TipoProducto.SERVICIO).nombreBase("Cambio de Pantalla").diasGarantia(30).paraReparacion(true).build();
        mMica     = ProductoMaster.builder().idprodmaster(2).tipo(TipoProducto.ACCESORIO).nombreBase("Mica Hidrogel").diasGarantia(15).build();
        mCelular  = ProductoMaster.builder().idprodmaster(3).tipo(TipoProducto.CELULAR).nombreBase("iPhone 15").build();
        pantalla = producto("SRV-000001", mServicio, "0", "1200");
        mica     = producto("ACC-000010", mMica, "10", "90");
        esim     = producto("ESM-000001", ProductoMaster.builder().idprodmaster(4).tipo(TipoProducto.SERVICIO).nombreBase("E-SIM Telcel Prepago").build(), "0", "299");
        celular  = producto("CEL-000001", mCelular, "3", "15999");
        cajaZocalo = Caja.builder().idCaja(1).nombreCaja("Caja Zocalo").tienda(zocalo).build();

        for (Tienda t : List.of(zocalo, corpo)) lenient().when(tiendaRepository.findById(t.getCodti())).thenReturn(Optional.of(t));
        lenient().when(clienteRepository.findById(7)).thenReturn(Optional.of(cliente));
        for (Usuario u : List.of(root, encZocalo, vendZocalo, encCorpo, tecnico, otroTecnico, sinRol, tecnicoEncargado)) {
            lenient().when(usuarioRepository.findByUsername(u.getUsername())).thenReturn(Optional.of(u));
            lenient().when(usuarioRepository.findById(u.getIdusuario())).thenReturn(Optional.of(u));
        }
        lenient().when(categoriaFolioRepository.obtenerUltimoFolioGenerado((short) -1)).thenAnswer(inv -> ++folio);

        lenient().when(ordenRepository.save(any(OrdenServicio.class))).thenAnswer(inv -> {
            OrdenServicio o = inv.getArgument(0);
            if (o.getIdorden() == null) { o.setIdorden(id++); if (o.getFechaIngreso() == null) o.setFechaIngreso(LocalDateTime.now()); }
            ordenes.put(o.getIdorden(), o);
            return o;
        });
        lenient().when(ordenRepository.findByClaveOffline(any())).thenAnswer(inv ->
                ordenes.values().stream().filter(o -> inv.getArgument(0).equals(o.getClaveOffline())).findFirst());
        lenient().when(ordenRepository.findById(anyInt())).thenAnswer(inv -> Optional.ofNullable(ordenes.get((Integer) inv.getArgument(0))));
        lenient().when(ordenRepository.findByFolio(any())).thenAnswer(inv ->
                ordenes.values().stream().filter(o -> o.getFolio().equals(inv.getArgument(0))).findFirst());
        lenient().when(detalleRepository.save(any(OrdenServicioDetalle.class))).thenAnswer(inv -> {
            OrdenServicioDetalle d = inv.getArgument(0);
            if (d.getIddetalle() == null) { d.setIddetalle(id++); detalles.add(d); }
            return d;
        });
        lenient().when(detalleRepository.findById(anyInt())).thenAnswer(inv ->
                detalles.stream().filter(d -> d.getIddetalle().equals(inv.getArgument(0))).findFirst());
        lenient().doAnswer(inv -> { detalles.remove((OrdenServicioDetalle) inv.getArgument(0)); return null; })
                .when(detalleRepository).delete(any(OrdenServicioDetalle.class));
        lenient().when(detalleRepository.findByOrden_IdordenOrderByIddetalle(anyInt())).thenAnswer(inv ->
                detalles.stream().filter(d -> d.getOrden().getIdorden().equals(inv.getArgument(0))).collect(Collectors.toList()));
        lenient().when(anticipoRepository.save(any(OrdenServicioAnticipo.class))).thenAnswer(inv -> {
            OrdenServicioAnticipo a = inv.getArgument(0);
            if (a.getIdanticipo() == null) { a.setIdanticipo(id++); anticipos.add(a); }
            return a;
        });
        lenient().when(anticipoRepository.findByOrden_IdordenOrderByIdanticipo(anyInt())).thenAnswer(inv ->
                anticipos.stream().filter(a -> a.getOrden().getIdorden().equals(inv.getArgument(0))).collect(Collectors.toList()));
        lenient().when(historialRepository.save(any(OrdenServicioHistorial.class))).thenAnswer(inv -> {
            historial.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        lenient().when(historialRepository.findByOrden_IdordenOrderByIdhistorial(anyInt())).thenAnswer(inv ->
                historial.stream().filter(h -> h.getOrden().getIdorden().equals(inv.getArgument(0))).collect(Collectors.toList()));

        lenient().when(ordenRepository.listasSinRecoger(any())).thenAnswer(inv -> ordenes.values().stream()
                .filter(o -> o.getEstado() == OrdenServicioService.LISTA && (inv.getArgument(0) == null || o.getTienda().getCodti().equals(inv.getArgument(0))))
                .collect(Collectors.toList()));
        lenient().when(fotoRepository.save(any(OrdenServicioFoto.class))).thenAnswer(inv -> {
            OrdenServicioFoto f = inv.getArgument(0);
            f.setIdfoto(id++);
            fotos.add(f);
            return f;
        });
        lenient().when(fotoRepository.countByOrden_Idorden(anyInt())).thenAnswer(inv ->
                fotos.stream().filter(f -> f.getOrden().getIdorden().equals(inv.getArgument(0))).count());
        lenient().when(fotoRepository.findById(anyInt())).thenAnswer(inv ->
                fotos.stream().filter(f -> f.getIdfoto().equals(inv.getArgument(0))).findFirst());
        lenient().doAnswer(inv -> { fotos.remove((OrdenServicioFoto) inv.getArgument(0)); return null; })
                .when(fotoRepository).delete(any(OrdenServicioFoto.class));
        lenient().when(fotoRepository.findByOrden_IdordenOrderByIdfoto(anyInt())).thenAnswer(inv ->
                fotos.stream().filter(f -> f.getOrden().getIdorden().equals(inv.getArgument(0))).map(f -> new OrdenServicioFotoRepository.Resumen() {
                    public Integer getIdfoto() { return f.getIdfoto(); }
                    public String getDescripcion() { return f.getDescripcion(); }
                    public String getTipo() { return f.getTipo(); }
                    public LocalDateTime getFecha() { return f.getFecha(); }
                }).collect(Collectors.toList()));

        lenient().when(productoRepository.findByCodproAndTienda_Codti(any(), anyInt())).thenAnswer(inv ->
                productos.stream().filter(p -> p.getCodpro().equals(inv.getArgument(0)) && p.getTienda().getCodti().equals(inv.getArgument(1))).findFirst());
        lenient().when(movimientoCajaService.cajaParaTienda(any(), any(Tienda.class))).thenReturn(cajaZocalo);
        lenient().when(movimientoCajaService.registrarAnticipoServicio(any(), any(OrdenServicio.class), any(OrdenServicioAnticipo.class), any(Usuario.class))).thenReturn(900);
        lenient().when(ventaService.crearDesdeOrdenServicio(any(VentaRequestDto.class), anyInt()))
                .thenReturn(VentaResponseDto.builder().idventa(55).build());
        lenient().when(ventaRepository.findById(55)).thenReturn(Optional.of(Venta.builder().idventa(55).build()));
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private Usuario usuario(int idu, String username, Rol rol, Tienda t) {
        return Usuario.builder().idusuario(idu).username(username).nombreCompleto(username.toUpperCase()).rol(rol).tienda(t).activo(true).build();
    }

    private Producto producto(String codpro, ProductoMaster m, String stock, String precio) {
        Producto p = Producto.builder().idproducto(id++).codpro(codpro).tienda(zocalo).productoMaster(m)
                .stock(new BigDecimal(stock)).preciopub(new BigDecimal(precio)).preciopro(new BigDecimal("10")).activo(true).build();
        productos.add(p);
        return p;
    }

    private OrdenServicioRequestDto recepcion() {
        OrdenServicioRequestDto dto = new OrdenServicioRequestDto();
        dto.setIdcliente(7);
        dto.setMarca("Apple");
        dto.setModelo("iPhone 13");
        dto.setFallaReportada("Pantalla estrellada");
        return dto;
    }

    private OrdenLineaRequestDto linea(String codpro, Integer cantidad, String precio, Boolean regalo) {
        OrdenLineaRequestDto l = new OrdenLineaRequestDto();
        l.setCodpro(codpro);
        l.setCantidad(cantidad == null ? null : cantidad.shortValue());
        l.setPrecioUnitario(precio == null ? null : new BigDecimal(precio));
        l.setEsRegalo(regalo);
        return l;
    }

    private AnticipoRequestDto anticipo(String monto, int metodo) {
        AnticipoRequestDto a = new AnticipoRequestDto();
        a.setMonto(new BigDecimal(monto));
        a.setMetodoPago((byte) metodo);
        return a;
    }

    /** Recibe una orden (como encargado) con el técnico asignado y los renglones indicados. */
    private int orden(OrdenLineaRequestDto... lineas) {
        OrdenServicioRequestDto dto = recepcion();
        dto.setLineas(lineas.length == 0 ? null : List.of(lineas));
        int idorden = service.crear(dto, "abigail").getIdorden();
        ordenes.get(idorden).setTecnico(tecnico);   // la asignación la hace el técnico encargado o un administrador
        return idorden;
    }

    private void autenticado(String username) {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(username, "x", List.of()));
    }

    private OrdenServicio viva(int idorden) {
        return ordenes.get(idorden);
    }

    private void assertEstado(HttpStatus esperado, Runnable accion) {
        assertThatThrownBy(accion::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(esperado));
    }

    private EntregaRequestDto entrega(Integer metodo) {
        EntregaRequestDto e = new EntregaRequestDto();
        e.setMetodoPago(metodo == null ? null : metodo.byteValue());
        return e;
    }

    /** Lleva la orden hasta "Lista para entrega". */
    private void hastaLista(int idorden) {
        service.iniciar(idorden, "juan.perez");
        service.marcarLista(idorden, "juan.perez");
    }

    // ── Recibir ──────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("recibir un equipo sin conexión")
    class RecibirSinConexion {

        private OrdenServicioRequestDto sinConexion(String clave) {
            OrdenServicioRequestDto d = recepcion();
            d.setClaveOffline(clave);
            d.setFolioLocal("OFF-ZOC-000001");
            d.setFechaRecepcion(LocalDateTime.now().minusHours(3).withNano(0));
            return d;
        }

        @Test
        @DisplayName("conserva la fecha original y el folio provisional")
        void conservaFechaYFolio() {
            OrdenServicioRequestDto d = sinConexion("clave-1");
            OrdenServicioResponseDto r = service.crear(d, "abigail");

            assertThat(r.getFolioLocal()).isEqualTo("OFF-ZOC-000001");
            assertThat(ordenes.get(r.getIdorden()).getFechaIngreso()).isEqualTo(d.getFechaRecepcion());
            assertThat(r.getHistorial().get(0).getComentario()).contains("sin conexión").contains("OFF-ZOC-000001");
        }

        @Test
        @DisplayName("reenviar la misma clave devuelve la misma orden y no duplica")
        void idempotente() {
            OrdenServicioResponseDto a = service.crear(sinConexion("clave-2"), "abigail");
            OrdenServicioResponseDto b = service.crear(sinConexion("clave-2"), "abigail");

            assertThat(b.getIdorden()).isEqualTo(a.getIdorden());
            assertThat(ordenes).hasSize(1);
        }

        @Test
        @DisplayName("rechaza fechas futuras y de hace más de 45 días")
        void fechas() {
            OrdenServicioRequestDto futura = sinConexion("clave-3");
            futura.setFechaRecepcion(LocalDateTime.now().plusHours(2));
            assertThatThrownBy(() -> service.crear(futura, "abigail")).hasMessageContaining("futura");

            OrdenServicioRequestDto vieja = sinConexion("clave-4");
            vieja.setFechaRecepcion(LocalDateTime.now().minusDays(46));
            assertThatThrownBy(() -> service.crear(vieja, "abigail")).hasMessageContaining("45 días");
        }

        @Test
        @DisplayName("el anticipo conserva la fecha real de la recepción, no la de sincronización")
        void anticipoConservaFecha() {
            OrdenServicioRequestDto d = sinConexion("clave-anticipo");
            d.setAnticipo(anticipo("300", 1));

            OrdenServicioResponseDto r = service.crear(d, "abigail");

            assertThat(r.getAnticipos()).hasSize(1);
            assertThat(r.getAnticipos().get(0).getFecha()).isEqualTo(d.getFechaRecepcion());
        }

        @Test
        @DisplayName("crea el cliente por teléfono si no existía, y sin clave no se acepta cliente nuevo")
        void clienteNuevo() {
            Cliente nuevo = Cliente.builder().idcliente(50).nombreCompleto("Cliente Nuevo").telefono("7570000000").build();
            lenient().when(clienteRepository.findByTelefono("7570000000")).thenReturn(Optional.empty());
            com.skycel.backend.dto.cliente.ClienteResponseDto resp = com.skycel.backend.dto.cliente.ClienteResponseDto.builder().idcliente(50).build();
            lenient().when(clienteService.crear(any())).thenReturn(resp);
            lenient().when(clienteRepository.findById(50)).thenReturn(Optional.of(nuevo));

            OrdenServicioRequestDto d = sinConexion("clave-5");
            d.setIdcliente(null); d.setClienteNombre("Cliente Nuevo"); d.setClienteTelefono("7570000000");
            assertThat(service.crear(d, "abigail").getNombreCliente()).isEqualTo("Cliente Nuevo");

            OrdenServicioRequestDto sinClave = recepcion();
            sinClave.setIdcliente(null); sinClave.setClienteNombre("X"); sinClave.setClienteTelefono("1");
            assertThatThrownBy(() -> service.crear(sinClave, "abigail")).hasMessageContaining("cliente es obligatorio");
        }
    }

    @Nested
    @DisplayName("recibir un equipo")
    class Recibir {

        @Test
        @DisplayName("crea la orden Recibida con folio OS-000001, en la tienda del usuario, y anota la recepción en la bitácora")
        void crea() {
            OrdenServicioResponseDto r = service.crear(recepcion(), "abigail");

            assertThat(r.getFolio()).isEqualTo("OS-000001");
            assertThat(r.getEstado()).isEqualTo((byte) 1);
            assertThat(r.getEstadoDisplay()).isEqualTo("Recibida");
            assertThat(r.getCodti()).isEqualTo(2);
            assertThat(r.getNombreCliente()).isEqualTo("Sofia Ramirez");
            assertThat(r.getNombreRecibe()).isEqualTo("ABIGAIL");
            assertThat(r.getTotal()).isEqualByComparingTo("0");
            assertThat(r.getHistorial()).hasSize(1);
            assertThat(r.getHistorial().get(0).getComentario()).isEqualTo("Equipo recibido");
        }

        @Test
        @DisplayName("con tiempo estimado en horas: promete el día y la hora (recepción + horas) y manda sobre la fecha")
        void horasEstimadas() {
            OrdenServicioRequestDto dto = recepcion();
            dto.setHorasEstimadas(30);
            dto.setFechaPromesa(LocalDate.now().plusDays(10));

            OrdenServicioResponseDto r = service.crear(dto, "abigail");

            assertThat(r.getHorasEstimadas()).isEqualTo(30);
            assertThat(r.getFechaPromesaHora()).isBetween(LocalDateTime.now().plusHours(30).minusMinutes(1), LocalDateTime.now().plusHours(30).plusMinutes(1));
            assertThat(r.getFechaPromesa()).isEqualTo(r.getFechaPromesaHora().toLocalDate());
        }

        @Test
        @DisplayName("las horas estimadas van de 1 a 720: 0 o 721 dan 400")
        void horasFueraDeRango() {
            for (int horas : new int[]{0, 721}) {
                OrdenServicioRequestDto dto = recepcion();
                dto.setHorasEstimadas(horas);
                assertThatThrownBy(() -> service.crear(dto, "abigail")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("1 a 720");
            }
        }

        @Test
        @DisplayName("los folios son consecutivos")
        void folios() {
            assertThat(service.crear(recepcion(), "abigail").getFolio()).isEqualTo("OS-000001");
            assertThat(service.crear(recepcion(), "abigail").getFolio()).isEqualTo("OS-000002");
        }

        @Test
        @DisplayName("con técnico, renglones y anticipo en efectivo: calcula total y saldo, y el efectivo entra a caja")
        void completa() {
            OrdenServicioRequestDto dto = recepcion();
            dto.setIdTecnico(20);
            dto.setLineas(List.of(linea("SRV-000001", null, null, null), linea("ACC-000010", 2, null, null)));
            dto.setAnticipo(anticipo("500", 1));
            dto.getAnticipo().setIdCaja(1);

            assertEstado(HttpStatus.FORBIDDEN, () -> service.crear(dto, "abigail"));   // el encargado de la tienda no asigna técnico
            OrdenServicioResponseDto r = service.crear(dto, "root");

            assertThat(r.getNombreTecnico()).isEqualTo("JUAN.PEREZ");
            assertThat(r.getLineas()).hasSize(2);
            assertThat(r.getLineas().get(0).getNombre()).isEqualTo("Cambio de Pantalla");
            assertThat(r.getLineas().get(0).getCantidad()).isEqualTo((short) 1);              // cantidad por defecto
            assertThat(r.getLineas().get(1).getSubtotal()).isEqualByComparingTo("180");        // 2 × 90
            assertThat(r.getTotal()).isEqualByComparingTo("1380");
            assertThat(r.getTotalAnticipos()).isEqualByComparingTo("500");
            assertThat(r.getSaldo()).isEqualByComparingTo("880");
            assertThat(r.getAnticipos().get(0).getIdmovimientoCaja()).isEqualTo(900);
            verify(movimientoCajaService).registrarAnticipoServicio(eq(1), any(OrdenServicio.class), any(OrdenServicioAnticipo.class), eq(root));
        }

        @Test
        @DisplayName("un anticipo con tarjeta o transferencia no toca la caja")
        void anticipoSinEfectivo() {
            OrdenServicioRequestDto dto = recepcion();
            dto.setAnticipo(anticipo("300", 2));

            OrdenServicioResponseDto r = service.crear(dto, "abigail");

            assertThat(r.getTotalAnticipos()).isEqualByComparingTo("300");
            assertThat(r.getAnticipos().get(0).getIdmovimientoCaja()).isNull();
            verify(movimientoCajaService, never()).registrarAnticipoServicio(any(), any(), any(), any());
        }

        @Test
        @DisplayName("un anticipo por transferencia avisa a los administradores; uno en efectivo o con tarjeta, no")
        void anticipoTransferenciaAvisa() {
            OrdenServicioRequestDto efectivo = recepcion();
            efectivo.setAnticipo(anticipo("300", 1));
            efectivo.getAnticipo().setIdCaja(1);
            service.crear(efectivo, "abigail");
            OrdenServicioRequestDto tarjeta = recepcion();
            tarjeta.setAnticipo(anticipo("300", 2));
            service.crear(tarjeta, "abigail");
            verify(notificacionService, never()).notificarAdministradores(any(), any(), any());

            OrdenServicioRequestDto transferencia = recepcion();
            transferencia.setAnticipo(anticipo("450", 3));
            service.crear(transferencia, "abigail");

            org.mockito.ArgumentCaptor<String> titulo = org.mockito.ArgumentCaptor.forClass(String.class);
            verify(notificacionService).notificarAdministradores(eq("ANTICIPO_TRANSFERENCIA"), titulo.capture(), any());
            assertThat(titulo.getValue()).contains("transferencia de $450");
        }

        @Test
        @DisplayName("método de anticipo no válido (PayJoy): 400")
        void anticipoMetodoInvalido() {
            OrdenServicioRequestDto dto = recepcion();
            dto.setAnticipo(anticipo("300", 5));

            assertThatThrownBy(() -> service.crear(dto, "abigail"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Método del anticipo no válido");
        }

        @Test
        @DisplayName("técnico que no existe, sin el rol TECNICO o inactivo: 400")
        void tecnicoInvalido() {
            OrdenServicioRequestDto noExiste = recepcion();
            noExiste.setIdTecnico(999);
            assertThatThrownBy(() -> service.crear(noExiste, "root")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("no encontrado");

            OrdenServicioRequestDto vendedor = recepcion();
            vendedor.setIdTecnico(9);
            assertThatThrownBy(() -> service.crear(vendedor, "root")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("no tiene el rol TECNICO");

            tecnico.setActivo(false);
            OrdenServicioRequestDto inactivo = recepcion();
            inactivo.setIdTecnico(20);
            assertThatThrownBy(() -> service.crear(inactivo, "root")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("inactivo");
        }

        @Test
        @DisplayName("cliente inexistente, fecha prometida pasada o IMEI inválido: 400")
        void datosInvalidos() {
            OrdenServicioRequestDto cli = recepcion();
            cli.setIdcliente(999);
            assertThatThrownBy(() -> service.crear(cli, "abigail")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("Cliente no encontrado");

            OrdenServicioRequestDto fecha = recepcion();
            fecha.setFechaPromesa(LocalDate.now().minusDays(1));
            assertThatThrownBy(() -> service.crear(fecha, "abigail")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("anterior a hoy");

            OrdenServicioRequestDto imei = recepcion();
            imei.setImei("12 34");
            assertThatThrownBy(() -> service.crear(imei, "abigail")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("5 y 20");
        }

        @Test
        @DisplayName("permisos: un encargado no recibe en la tienda de otro (403); un técnico no recibe equipos (403)")
        void permisos() {
            OrdenServicioRequestDto enCorpo = recepcion();
            enCorpo.setCodti(3);
            assertEstado(HttpStatus.FORBIDDEN, () -> service.crear(enCorpo, "abigail"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.crear(recepcion(), "juan.perez"));
            enCorpo.setCodti(3);
            assertThat(service.crear(enCorpo, "root").getCodti()).isEqualTo(3);   // un administrador sí
        }
    }

    // ── Renglones ────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("servicios y refacciones (renglones)")
    class Renglones {

        @Test
        @DisplayName("un equipo o un producto que no existe en la tienda no se puede agregar: 400")
        void productosInvalidos() {
            int o = orden();

            assertThatThrownBy(() -> service.agregarLinea(o, linea("CEL-000001", 1, null, null), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Un equipo no se agrega");
            assertThatThrownBy(() -> service.agregarLinea(o, linea("NO-EXISTE", 1, null, null), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no existe en el inventario de");
        }

        @Test
        @DisplayName("pieza comprada para la orden: se da de alta en el inventario del taller con su costo y se agrega como renglón")
        void piezaComprada() {
            int o = orden();
            Categoria raizRefacciones = Categoria.builder().idcat((short) 88).nombre("Refacciones").tipo(TipoProducto.REFACCION).activo(true).build();
            Categoria general = Categoria.builder().idcat((short) 90).nombre("General").tipo(TipoProducto.REFACCION).categoriaSuperior(raizRefacciones).activo(true).build();
            when(categoriaRepository.findByNombreIgnoreCaseAndCategoriaSuperiorIsNull("Refacciones")).thenReturn(Optional.of(raizRefacciones));
            when(categoriaRepository.findByNombreIgnoreCaseAndCategoriaSuperiorIdcat("General", (short) 88)).thenReturn(Optional.of(general));
            ProductoMaster mPieza = ProductoMaster.builder().idprodmaster(9).tipo(TipoProducto.REFACCION).nombreBase("Pantalla Samsung A16 (OS)").build();
            when(productoService.crearProducto(any())).thenAnswer(inv -> {
                com.skycel.backend.domain.dto.request.ProductoRequestDTO alta = inv.getArgument(0);
                mPieza.setNombreBase(alta.getNombreProducto());
                Producto p = producto("REF-000001", mPieza, alta.getStock().toPlainString(), alta.getPrecioVenta().toPlainString());
                p.setPreciopro(alta.getPrecioCompra());
                com.skycel.backend.domain.dto.response.ProductoResponseDTO r = new com.skycel.backend.domain.dto.response.ProductoResponseDTO();
                r.setCodpro(p.getCodpro());
                return r;
            });
            PiezaCompradaRequestDto dto = new PiezaCompradaRequestDto();
            dto.setDescripcion("  Pantalla   Samsung A16 ");
            dto.setCantidad((short) 1);
            dto.setCosto(new BigDecimal("650"));
            dto.setPrecio(new BigDecimal("1200"));

            OrdenServicioResponseDto r = service.agregarPiezaComprada(o, dto, "root");

            org.mockito.ArgumentCaptor<com.skycel.backend.domain.dto.request.ProductoRequestDTO> alta =
                    org.mockito.ArgumentCaptor.forClass(com.skycel.backend.domain.dto.request.ProductoRequestDTO.class);
            verify(productoService).crearProducto(alta.capture());
            assertThat(alta.getValue().getIdCategoria()).isEqualTo((short) 90);
            assertThat(alta.getValue().getNombreProducto()).startsWith("Pantalla Samsung A16 (").contains("OS-");
            assertThat(alta.getValue().getPrecioCompra()).isEqualByComparingTo("650");
            assertThat(alta.getValue().getStock()).isEqualByComparingTo("1");
            assertThat(r.getLineas()).hasSize(1);
            assertThat(r.getLineas().get(0).getPrecioUnitario()).isEqualByComparingTo("1200");
            // el costo de la pieza no se escribe en la bitácora de la orden, que la ven vendedores y encargados
            assertThat(historial).noneMatch(h -> h.getComentario() != null && h.getComentario().contains("650"));

            // la misma pieza dos veces en la misma orden se rechaza, sin duplicar el producto
            assertThatThrownBy(() -> service.agregarPiezaComprada(o, dto, "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Ya agregaste");
            verify(productoService, times(1)).crearProducto(any());

            // al quitar el renglón, la pieza dada de alta sale del inventario (sin existencias y desactivada) y se le avisa a administración
            Producto creada = productos.get(productos.size() - 1);
            service.eliminarLinea(o, detalles.get(0).getIddetalle(), "root");
            assertThat(creada.getActivo()).isFalse();
            assertThat(creada.getStock()).isEqualByComparingTo("0");
            assertThat(mPieza.getActivo()).isFalse();
            verify(notificacionService).notificarRol(org.mockito.ArgumentMatchers.eq(Rol.ADMIN), org.mockito.ArgumentMatchers.eq("AJUSTE_INVENTARIO"),
                    org.mockito.ArgumentMatchers.contains("salió del inventario"), any());
        }

        @Test
        @DisplayName("una cantidad exagerada (el importe escrito en «Cantidad») se rechaza en cualquier renglón")
        void cantidadExagerada() {
            int o = orden();
            assertThatThrownBy(() -> service.agregarLinea(o, linea("ACC-000010", 1750, "1", null), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no parece correcta");
            PiezaCompradaRequestDto dto = new PiezaCompradaRequestDto();
            dto.setDescripcion("Centro de carga");
            dto.setCantidad((short) 450);
            dto.setCosto(new BigDecimal("1"));
            dto.setPrecio(new BigDecimal("1"));
            assertThatThrownBy(() -> service.agregarPiezaComprada(o, dto, "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no parece correcta");
            verify(productoService, org.mockito.Mockito.never()).crearProducto(any());
        }

        @Test
        @DisplayName("una «pieza comprada» sin costo se rechaza: eso es un servicio")
        void piezaSinCosto() {
            int o = orden();
            PiezaCompradaRequestDto dto = new PiezaCompradaRequestDto();
            dto.setDescripcion("Revisión");
            dto.setCosto(BigDecimal.ZERO);
            dto.setPrecio(new BigDecimal("350"));
            assertThatThrownBy(() -> service.agregarPiezaComprada(o, dto, "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("es un servicio");
            verify(productoService, org.mockito.Mockito.never()).crearProducto(any());
        }

        @Test
        @DisplayName("el costo de la refacción en la orden solo lo ve el técnico encargado o quien tenga COSTOS_VER")
        void costoDeLaRefaccion() {
            int o = orden(linea("ACC-000010", 1, null, null));
            mica.setPreciopro(new BigDecimal("35"));
            when(productoRepository.findByCodproAndTienda_Codti(eq("ACC-000010"), anyInt())).thenReturn(Optional.of(mica));
            try {
                autenticado("juan.perez");   // el técnico que repara, pero no el encargado
                assertThat(service.obtener(o, "juan.perez").getLineas().get(0).getCostoUnitario()).isNull();

                autenticado("luis.tecnico");  // el técnico encargado
                assertThat(service.obtener(o, "luis.tecnico").getLineas().get(0).getCostoUnitario()).isEqualByComparingTo("35");

                autenticado("juan.perez");
                when(permisoService.tiene("COSTOS_VER")).thenReturn(true);
                assertThat(service.obtener(o, "juan.perez").getLineas().get(0).getCostoUnitario()).isEqualByComparingTo("35");
            } finally {
                org.springframework.security.core.context.SecurityContextHolder.clearContext();
            }
        }

        @Test
        @DisplayName("sin renglones no hay cotización que avisar: 400 (con renglones sí)")
        void avisoDeCotizacionSinRenglones() {
            int o = orden();
            service.agregarLinea(o, linea("SRV-000001", 1, null, null), "juan.perez");
            service.eliminarLinea(o, detalles.get(0).getIddetalle(), "juan.perez");

            assertEstado(HttpStatus.BAD_REQUEST, () -> service.avisoWhatsapp(o, "COTIZACION", "juan.perez"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.avisoWhatsapp(o, "PRECIO_CAMBIO", "juan.perez"));

            service.agregarLinea(o, linea("SRV-000001", 1, null, null), "juan.perez");
            assertThat(service.avisoWhatsapp(o, "COTIZACION", "juan.perez").get("tipo")).isEqualTo("COTIZACION");
        }

        @Test
        @DisplayName("un servicio de la tienda (E-SIM, registro de línea...) se cobra en caja: no se agrega a una orden (400)")
        void servicioDeLaTienda() {
            int o = orden();

            assertThatThrownBy(() -> service.agregarLinea(o, linea("ESM-000001", 1, null, null), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("se cobra en caja");
        }

        @Test
        @DisplayName("precio personalizado; y $0 solo si es regalo")
        void precios() {
            int o = orden();

            OrdenServicioResponseDto r = service.agregarLinea(o, linea("SRV-000001", 1, "1000", null), "root");
            assertThat(r.getLineas().get(0).getPrecioUnitario()).isEqualByComparingTo("1000");
            assertThatThrownBy(() -> service.agregarLinea(o, linea("ACC-000010", 1, "0", null), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("solo se permite en artículos marcados como regalo");
        }

        @Test
        @DisplayName("regalo: un administrador lo autoriza ($0 aunque no se indique precio); vendedor y técnico no (403)")
        void regalo() {
            int o = orden();

            OrdenServicioResponseDto r = service.agregarLinea(o, linea("ACC-000010", 1, null, true), "root");
            assertThat(r.getLineas().get(0).getPrecioUnitario()).isEqualByComparingTo("0");
            assertThat(r.getLineas().get(0).getEsRegalo()).isTrue();
            assertEstado(HttpStatus.FORBIDDEN, () -> service.agregarLinea(o, linea("ACC-000010", 1, null, true), "yamilet"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.agregarLinea(o, linea("ACC-000010", 1, null, true), "juan.perez"));
            assertThatThrownBy(() -> service.agregarLinea(o, linea("ACC-000010", 1, "50", true), "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("debe tener precio $0");
        }

        @Test
        @DisplayName("se puede quitar un renglón; uno que no es de la orden da 404")
        void quitar() {
            int o = orden(linea("SRV-000001", null, null, null));
            int iddetalle = service.obtener(o, "root").getLineas().get(0).getIddetalle();

            assertEstado(HttpStatus.NOT_FOUND, () -> service.eliminarLinea(o, 99999, "root"));
            assertThat(service.eliminarLinea(o, iddetalle, "root").getLineas()).isEmpty();
        }

        @Test
        @DisplayName("ya lista, la orden no admite más renglones (409)")
        void ordenLista() {
            int o = orden(linea("SRV-000001", null, null, null));
            hastaLista(o);

            assertEstado(HttpStatus.CONFLICT, () -> service.agregarLinea(o, linea("ACC-000010", 1, null, null), "root"));
            assertEstado(HttpStatus.CONFLICT, () -> service.eliminarLinea(o, 1, "root"));
        }
    }

    // ── Ciclo del taller ─────────────────────────────────────────────────────

    @Nested
    @DisplayName("ciclo de la reparación")
    class Ciclo {

        @Test
        @DisplayName("iniciar exige técnico asignado; se inicia una sola vez (409 después)")
        void iniciar() {
            int sinTecnico = service.crear(recepcion(), "abigail").getIdorden();
            assertThatThrownBy(() -> service.iniciar(sinTecnico, "root"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Asigne un técnico");

            int o = orden();
            assertThat(service.iniciar(o, "juan.perez").getEstadoDisplay()).isEqualTo("En reparación");
            assertEstado(HttpStatus.CONFLICT, () -> service.iniciar(o, "juan.perez"));
        }

        @Test
        @DisplayName("marcar lista exige renglones y stock de las refacciones; luego queda Lista con su fecha")
        void lista() {
            int vacia = orden();
            service.iniciar(vacia, "juan.perez");
            assertThatThrownBy(() -> service.marcarLista(vacia, "juan.perez"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("al menos un servicio");

            int sinStock = orden(linea("SRV-000001", null, null, null), linea("ACC-000010", 20, null, null));
            service.iniciar(sinStock, "juan.perez");
            assertThatThrownBy(() -> service.marcarLista(sinStock, "juan.perez"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Falta stock de la refacción 'Mica Hidrogel'");

            int repetida = orden(linea("ACC-000010", 6, null, null), linea("ACC-000010", 6, null, null));
            service.iniciar(repetida, "juan.perez");
            assertThatThrownBy(() -> service.marcarLista(repetida, "juan.perez"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("se necesitan 12");

            int ok = orden(linea("SRV-000001", null, null, null), linea("ACC-000010", 2, null, null));
            service.iniciar(ok, "juan.perez");
            OrdenServicioResponseDto r = service.marcarLista(ok, "juan.perez");
            assertThat(r.getEstadoDisplay()).isEqualTo("Lista para entrega");
            assertThat(r.getFechaLista()).isNotNull();
        }

        @Test
        @DisplayName("marcar lista sin haber iniciado: 409")
        void listaSinIniciar() {
            int o = orden(linea("SRV-000001", null, null, null));

            assertEstado(HttpStatus.CONFLICT, () -> service.marcarLista(o, "juan.perez"));
        }

        @Test
        @DisplayName("reabrir una orden lista la devuelve a reparación (con comentario); en otro estado, 409")
        void reabrir() {
            int o = orden(linea("SRV-000001", null, null, null));
            ComentarioRequestDto motivo = new ComentarioRequestDto();
            motivo.setComentario("El cliente reporta que la bocina tambien falla");
            assertEstado(HttpStatus.CONFLICT, () -> service.reabrir(o, motivo, "juan.perez"));

            hastaLista(o);
            OrdenServicioResponseDto r = service.reabrir(o, motivo, "juan.perez");

            assertThat(r.getEstadoDisplay()).isEqualTo("En reparación");
            assertThat(r.getFechaLista()).isNull();
            assertThat(r.getHistorial().get(r.getHistorial().size() - 1).getComentario()).contains("la bocina tambien falla");
        }

        @Test
        @DisplayName("diagnóstico y datos: se pueden actualizar mientras la orden esté abierta; entregada, 409")
        void actualizar() {
            int o = orden();
            OrdenActualizarDto dto = new OrdenActualizarDto();
            dto.setDiagnostico("  Display roto y flex dañado  ");
            dto.setFechaPromesa(LocalDate.now().plusDays(3));

            OrdenServicioResponseDto r = service.actualizar(o, dto, "juan.perez");

            assertThat(r.getDiagnostico()).isEqualTo("Display roto y flex dañado");
            assertThat(r.getFechaPromesa()).isEqualTo(LocalDate.now().plusDays(3));
            assertThat(r.getHistorial().get(r.getHistorial().size() - 1).getComentario()).isEqualTo("Diagnóstico registrado");

            viva(o).setEstado((byte) 4);
            assertEstado(HttpStatus.CONFLICT, () -> service.actualizar(o, dto, "abigail"));
        }

        @Test
        @DisplayName("asignar técnico: lo hace el técnico encargado (de su tienda) o un administrador; ni el encargado de la tienda ni un vendedor ni otro técnico (403)")
        void asignarTecnico() {
            int o = service.crear(recepcion(), "abigail").getIdorden();
            AsignarTecnicoDto dto = new AsignarTecnicoDto();
            dto.setIdTecnico(20);

            assertEstado(HttpStatus.FORBIDDEN, () -> service.asignarTecnico(o, dto, "yamilet"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.asignarTecnico(o, dto, "abigail"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.asignarTecnico(o, dto, "juan.perez"));
            OrdenServicioResponseDto r = service.asignarTecnico(o, dto, "luis.tecnico");
            assertThat(r.getNombreTecnico()).isEqualTo("JUAN.PEREZ");
            assertThat(r.getHistorial().get(r.getHistorial().size() - 1).getComentario()).contains("Técnico asignado");
            assertThat(service.asignarTecnico(o, dto, "root").getNombreTecnico()).isEqualTo("JUAN.PEREZ");
        }

        @Test
        @DisplayName("el taller atiende a todas las sucursales: el técnico encargado asigna a cualquier técnico, de cualquier tienda")
        void tecnicoEncargadoTodasLasTiendas() {
            int o = service.crear(recepcion(), "abigail").getIdorden();   // recibida en Zócalo
            AsignarTecnicoDto deOtraTienda = new AsignarTecnicoDto();
            deOtraTienda.setIdTecnico(21);   // ana.lopez, registrada en Corpo

            assertThat(service.asignarTecnico(o, deOtraTienda, "luis.tecnico").getNombreTecnico()).isEqualTo("ANA.LOPEZ");
        }

        @Test
        @DisplayName("tomar: un técnico toma una orden libre (recibe el equipo en el taller) y queda asignada; con el encargado ausente, cualquiera puede")
        void tomar() {
            int o = service.crear(recepcion(), "abigail").getIdorden();

            assertEstado(HttpStatus.FORBIDDEN, () -> service.tomar(o, "abigail"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.tomar(o, "yamilet"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.iniciar(o, "juan.perez"));   // antes de tomarla no se trabaja
            OrdenServicioResponseDto r = service.tomar(o, "ana.lopez");   // un técnico de otra tienda, en el taller

            assertThat(r.getNombreTecnico()).isEqualTo("ANA.LOPEZ");
            assertThat(r.getHistorial().get(r.getHistorial().size() - 1).getComentario()).contains("Equipo recibido en el taller").contains("lo envió Zocalo");
            assertEstado(HttpStatus.CONFLICT, () -> service.tomar(o, "juan.perez"));   // ya la tomó otro
            assertEstado(HttpStatus.CONFLICT, () -> service.tomar(o, "ana.lopez"));
            assertThat(service.iniciar(o, "ana.lopez").getEstadoDisplay()).isEqualTo("En reparación");
            assertEstado(HttpStatus.CONFLICT, () -> service.tomar(o, "luis.tecnico"));   // ya no está recibida
        }

        @Test
        @DisplayName("taller: el administrador y el técnico encargado ven todas las abiertas; un técnico, las libres y las suyas; el mostrador no")
        void taller() {
            OrdenServicio libre = OrdenServicio.builder().idorden(1).folio("OS-1").tienda(zocalo).cliente(Cliente.builder().idcliente(7).nombreCompleto("Sofia").build()).usuarioRecibe(encZocalo).estado((byte) 1).build();
            OrdenServicio mia = OrdenServicio.builder().idorden(2).folio("OS-2").tienda(corpo).cliente(Cliente.builder().idcliente(7).nombreCompleto("Sofia").build()).usuarioRecibe(encCorpo).tecnico(tecnico).estado((byte) 2).build();
            when(ordenRepository.abiertasDeTodas()).thenReturn(List.of(libre, mia));
            when(ordenRepository.abiertasPorTomarODelTecnico(20)).thenReturn(List.of(libre, mia));
            when(ordenRepository.abiertasPorTomarODelTecnico(21)).thenReturn(List.of(libre));
            lenient().when(anticipoRepository.findByOrden_IdordenOrderByIdanticipo(anyInt())).thenReturn(List.of());

            assertThat(service.taller("root")).hasSize(2);
            assertThat(service.taller("luis.tecnico")).hasSize(2);
            assertThat(service.taller("juan.perez")).hasSize(2);
            assertThat(service.taller("ana.lopez")).hasSize(1);
            assertEstado(HttpStatus.FORBIDDEN, () -> service.taller("abigail"));
        }

        @Test
        @DisplayName("el taller (estados, diagnóstico, renglones y observaciones) es de administradores y técnicos: el personal de mostrador, 403")
        void soloAdminYTecnicos() {
            int o = orden(linea("SRV-000001", null, null, null));
            ComentarioRequestDto nota = new ComentarioRequestDto();
            nota.setComentario("El cliente pidió que no se borren los datos");
            OrdenActualizarDto diag = new OrdenActualizarDto();
            diag.setDiagnostico("Flex dañado");

            for (String quien : List.of("abigail", "yamilet")) {
                assertEstado(HttpStatus.FORBIDDEN, () -> service.iniciar(o, quien));
                assertEstado(HttpStatus.FORBIDDEN, () -> service.agregarNota(o, nota, quien));
                assertEstado(HttpStatus.FORBIDDEN, () -> service.actualizar(o, diag, quien));
                assertEstado(HttpStatus.FORBIDDEN, () -> service.agregarLinea(o, linea("ACC-000010", 1, null, null), quien));
                assertEstado(HttpStatus.FORBIDDEN, () -> service.eliminarLinea(o, 1, quien));
            }
            // el personal sí corrige los datos de recepción (no el diagnóstico)
            OrdenActualizarDto datos = new OrdenActualizarDto();
            datos.setModelo("iPhone 13 Pro");
            assertThat(service.actualizar(o, datos, "abigail").getModelo()).isEqualTo("iPhone 13 Pro");

            assertThat(service.agregarNota(o, nota, "juan.perez").getHistorial()).extracting(OrdenServicioResponseDto.HistorialResponseDto::getComentario)
                    .anyMatch(c -> c.startsWith("Observación: El cliente pidió"));
            assertThat(service.iniciar(o, "root").getEstadoDisplay()).isEqualTo("En reparación");
            assertThat(service.actualizar(o, diag, "luis.tecnico").getDiagnostico()).isEqualTo("Flex dañado");
        }

        @Test
        @DisplayName("el técnico encargado ve y trabaja todas las órdenes (de cualquier sucursal); otro técnico solo las suyas y las libres")
        void tecnicoEncargadoVeTodo() {
            int o = orden(linea("SRV-000001", null, null, null));   // asignada a juan.perez, recibida en Zócalo

            assertThat(service.obtener(o, "luis.tecnico").getIdorden()).isEqualTo(o);
            when(ordenRepository.buscar(2, null, null)).thenReturn(List.of(viva(o)));
            assertThat(service.listar(2, null, null, "luis.tecnico")).hasSize(1);
            assertThat(service.listar(3, null, null, "luis.tecnico")).isEmpty();   // también las de otras tiendas
            assertEstado(HttpStatus.FORBIDDEN, () -> service.listar(2, null, null, "juan.perez"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.obtener(o, "ana.lopez"));   // asignada a otro técnico
            assertThat(service.iniciar(o, "luis.tecnico").getEstadoDisplay()).isEqualTo("En reparación");
        }
    }

    // ── Permisos por rol ─────────────────────────────────────────────────────

    @Nested
    @DisplayName("permisos: personal de la tienda y técnicos")
    class Permisos {

        @Test
        @DisplayName("en el taller, un técnico recibe el equipo y cobra anticipos; en una tienda que no es el taller, no")
        void tecnicoEnElTaller() {
            OrdenServicioRequestDto enTienda = recepcion();
            enTienda.setCodti(2);
            assertEstado(HttpStatus.FORBIDDEN, () -> service.crear(enTienda, "juan.perez"));

            zocalo.setEsTaller(true);
            int o = service.crear(enTienda, "juan.perez").getIdorden();
            service.registrarAnticipo(o, anticipo("100", 3), "juan.perez");
            assertThat(anticipos).hasSize(1);

            // el técnico de otra sucursal sigue sin poder cobrar las del taller
            assertEstado(HttpStatus.FORBIDDEN, () -> service.registrarAnticipo(o, anticipo("100", 3), "ana.lopez"));
        }

        @Test
        @DisplayName("el técnico asignado ve y trabaja su orden; otro técnico no (403)")
        void tecnicoAsignado() {
            int o = orden(linea("SRV-000001", null, null, null));

            assertThat(service.obtener(o, "juan.perez").getFolio()).isEqualTo("OS-000001");
            assertEstado(HttpStatus.FORBIDDEN, () -> service.obtener(o, "ana.lopez"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.iniciar(o, "ana.lopez"));
        }

        @Test
        @DisplayName("el técnico no recibe dinero, no entrega ni cancela (403)")
        void tecnicoNoCobra() {
            int o = orden(linea("SRV-000001", null, null, null));
            hastaLista(o);
            CancelarOrdenRequestDto cancelar = new CancelarOrdenRequestDto();
            cancelar.setMotivo("x");

            assertEstado(HttpStatus.FORBIDDEN, () -> service.registrarAnticipo(o, anticipo("100", 1), "juan.perez"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.entregar(o, entrega(1), "juan.perez"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.cancelar(o, cancelar, "juan.perez"));
        }

        @Test
        @DisplayName("un encargado de otra tienda no ve ni opera la orden (403); un vendedor sí, no tiene tienda fija")
        void otraTienda() {
            int o = orden(linea("SRV-000001", null, null, null));

            assertEstado(HttpStatus.FORBIDDEN, () -> service.obtener(o, "guillermo"));
            assertThat(service.obtener(o, "oscar").getIdorden()).isEqualTo(o);
            assertThat(service.obtener(o, "root").getIdorden()).isEqualTo(o);
        }

        @Test
        @DisplayName("todas las sucursales: la administración y el técnico encargado sí; un técnico, un vendedor y un encargado de tienda no")
        void todasLasSucursales() {
            int o = orden(linea("SRV-000001", null, null, null));
            when(ordenRepository.buscar(null, null, null)).thenReturn(List.of(viva(o)));
            assertThat(service.listarTodas(null, null, "root")).hasSize(1);
            assertThat(service.listarTodas(null, null, "luis.tecnico")).hasSize(1);
            assertEstado(HttpStatus.FORBIDDEN, () -> service.listarTodas(null, null, "juan.perez"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.listarTodas(null, null, "guillermo"));
        }

        @Test
        @DisplayName("consultas: un técnico no lista por tienda (403); mis-ordenes es solo de técnicos")
        void consultas() {
            assertEstado(HttpStatus.FORBIDDEN, () -> service.listar(2, null, null, "juan.perez"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.listar(2, null, null, "guillermo"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.misOrdenes("abigail"));
            when(ordenRepository.abiertasDelTecnico(20)).thenReturn(List.of());
            assertThat(service.misOrdenes("juan.perez")).isEmpty();
        }

        @Test
        @DisplayName("por folio (sin importar mayúsculas)")
        void porFolio() {
            int o = orden();

            assertThat(service.obtenerPorFolio(" os-000001 ", "abigail").getIdorden()).isEqualTo(o);
            assertEstado(HttpStatus.NOT_FOUND, () -> service.obtenerPorFolio("OS-999999", "abigail"));
        }
    }

    // ── Entregar ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("entregar y cobrar (genera la venta)")
    class Entregar {

        private VentaRequestDto ventaGenerada() {
            ArgumentCaptor<VentaRequestDto> cap = ArgumentCaptor.forClass(VentaRequestDto.class);
            verify(ventaService).crearDesdeOrdenServicio(cap.capture(), anyInt());
            return cap.getValue();
        }

        private int listaConPantallaYMica() {
            int o = orden(linea("SRV-000001", null, null, null), linea("ACC-000010", 2, null, null));   // 1200 + 180 = 1380
            hastaLista(o);
            return o;
        }

        @Test
        @DisplayName("sin anticipos: la venta lleva los renglones y el método elegido; la orden queda Entregada con su venta y sin garantía automática")
        void sinAnticipos() {
            int o = listaConPantallaYMica();
            EntregaRequestDto dto = entrega(2);
            dto.setObservaciones("Entrega con voucher");

            OrdenServicioResponseDto r = service.entregar(o, dto, "yamilet");

            VentaRequestDto v = ventaGenerada();
            assertThat(v.getMetodoPago()).isEqualTo((byte) 2);
            assertThat(v.getPagos()).isNull();
            assertThat(v.getCodti()).isEqualTo(2);
            assertThat(v.getIdCaja()).isEqualTo(1);
            assertThat(v.getIdcliente()).isEqualTo(7);
            assertThat(v.getObservaciones()).isEqualTo("Orden de servicio OS-000001. Entrega con voucher");
            assertThat(v.getDetalles()).hasSize(2);
            assertThat(v.getDetalles().get(0).getCodpro()).isEqualTo("SRV-000001");
            assertThat(v.getDetalles().get(0).getPrecioUnitarioFinal()).isEqualByComparingTo("1200");
            assertThat(v.getDetalles().get(1).getCantidad()).isEqualTo((short) 2);

            assertThat(r.getEstadoDisplay()).isEqualTo("Entregada");
            assertThat(r.getIdventa()).isEqualTo(55);
            assertThat(r.getFechaEntrega()).isNotNull();
            assertThat(r.getDiasGarantia()).isNull();                // pantalla y mica tienen días en el catálogo: no se aplican
            assertThat(r.getFechaGarantiaHasta()).isNull();
        }

        @Test
        @DisplayName("sin anticipos y sin indicar cómo paga: 400")
        void sinMetodo() {
            int o = listaConPantallaYMica();

            assertThatThrownBy(() -> service.entregar(o, entrega(null), "abigail"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Indique cómo se paga");
            verify(ventaService, never()).crearDesdeOrdenServicio(any(), anyInt());
        }

        @Test
        @DisplayName("con anticipo parcial: pago Mixto = línea ANTICIPO (lo ya cobrado) + línea del saldo con el método elegido")
        void anticipoParcial() {
            int o = listaConPantallaYMica();
            service.registrarAnticipo(o, anticipo("500", 1), "abigail");

            EntregaRequestDto dto = entrega(3);
            dto.setFolioOperacion("SPEI-88");
            service.entregar(o, dto, "abigail");

            VentaRequestDto v = ventaGenerada();
            assertThat(v.getMetodoPago()).isEqualTo((byte) 4);
            assertThat(v.getPagos()).hasSize(2);
            assertThat(v.getPagos().get(0).getMetodoPago()).isEqualTo((byte) 6);
            assertThat(v.getPagos().get(0).getMonto()).isEqualByComparingTo("500");
            assertThat(v.getPagos().get(1).getMetodoPago()).isEqualTo((byte) 3);
            assertThat(v.getPagos().get(1).getMonto()).isEqualByComparingTo("880");          // 1380 - 500
            assertThat(v.getPagos().get(1).getFolioOperacion()).isEqualTo("SPEI-88");
        }

        @Test
        @DisplayName("si el anticipo cubre todo el total: una sola línea ANTICIPO y no hace falta indicar cómo paga")
        void anticipoCubreTodo() {
            int o = listaConPantallaYMica();
            service.registrarAnticipo(o, anticipo("1380", 2), "abigail");

            OrdenServicioResponseDto r = service.entregar(o, entrega(null), "abigail");

            VentaRequestDto v = ventaGenerada();
            assertThat(v.getMetodoPago()).isEqualTo((byte) 4);
            assertThat(v.getPagos()).hasSize(1);
            assertThat(v.getPagos().get(0).getMetodoPago()).isEqualTo((byte) 6);
            assertThat(r.getSaldo()).isEqualByComparingTo("0");
        }

        @Test
        @DisplayName("anticipos mayores al total: 409, no se genera la venta")
        void anticiposDeMas() {
            int o = listaConPantallaYMica();
            service.registrarAnticipo(o, anticipo("2000", 1), "abigail");

            assertThatThrownBy(() -> service.entregar(o, entrega(1), "abigail"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("superan el total");
            verify(ventaService, never()).crearDesdeOrdenServicio(any(), anyInt());
        }

        @Test
        @DisplayName("lo que entrega el cliente (para el cambio) pasa a la venta cuando no hay anticipos")
        void montoRecibido() {
            int o = listaConPantallaYMica();
            EntregaRequestDto dto = entrega(1);
            dto.setMontoRecibido(new BigDecimal("1500"));

            service.entregar(o, dto, "abigail");

            assertThat(ventaGenerada().getMontoAbonado()).isEqualByComparingTo("1500");
        }

        @Test
        @DisplayName("con garantía asignada a la orden, empieza a contar al entregar")
        void conGarantiaAsignada() {
            int o = orden(linea("SRV-000001", null, null, null));
            hastaLista(o);
            GarantiaOrdenRequestDto quincena = new GarantiaOrdenRequestDto();
            quincena.setDias(15);
            service.ponerGarantia(o, quincena, "luis.tecnico");

            OrdenServicioResponseDto r = service.entregar(o, entrega(1), "abigail");

            assertThat(r.getDiasGarantia()).isEqualTo(15);
            assertThat(r.getFechaGarantiaHasta()).isEqualTo(LocalDate.now().plusDays(15));
        }

        @Test
        @DisplayName("solo se entrega una orden Lista (409); y solo el personal de su tienda (403)")
        void estadoYPermisos() {
            int enReparacion = orden(linea("SRV-000001", null, null, null));
            service.iniciar(enReparacion, "juan.perez");
            assertEstado(HttpStatus.CONFLICT, () -> service.entregar(enReparacion, entrega(1), "abigail"));

            int lista = orden(linea("SRV-000001", null, null, null));
            hastaLista(lista);
            assertEstado(HttpStatus.FORBIDDEN, () -> service.entregar(lista, entrega(1), "guillermo"));
            service.entregar(lista, entrega(1), "abigail");
            assertEstado(HttpStatus.CONFLICT, () -> service.entregar(lista, entrega(1), "abigail"));   // ya entregada
        }
    }

    // ── Cancelar ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("cancelar")
    class Cancelar {

        private CancelarOrdenRequestDto motivo(Boolean devolver) {
            CancelarOrdenRequestDto c = new CancelarOrdenRequestDto();
            c.setMotivo("El cliente ya no quiere el arreglo");
            c.setDevolverAnticipo(devolver);
            return c;
        }

        private CancelarOrdenRequestDto cargo() {
            CancelarOrdenRequestDto c = motivo(null);
            c.setDestinoAnticipo("CARGO_REVISION");
            return c;
        }

        private void conServicioDeRevision() {
            ProductoMaster m = ProductoMaster.builder().idprodmaster(9).tipo(TipoProducto.SERVICIO).nombreBase("Revisión y diagnóstico").build();
            Producto revision = producto("SRV-000009", m, "0", "150");
            lenient().when(productoMasterRepository.findByNombreBaseIgnoreCaseAndActivoTrue("Revisión y diagnóstico")).thenReturn(Optional.of(m));
            lenient().when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(9, 2)).thenReturn(List.of(revision));
        }

        @Test
        @DisplayName("con anticipo hay que decir qué pasa con él: sin decidirlo no se cancela (409)")
        void sinDecidir() {
            int o = orden();
            service.registrarAnticipo(o, anticipo("300", 1), "abigail");

            assertThatThrownBy(() -> service.cancelar(o, motivo(null), "abigail"))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT))
                    .hasMessageContaining("$300");
            assertThatThrownBy(() -> service.cancelar(o, motivo(false), "abigail")).isInstanceOf(ResponseStatusException.class);

            assertThat(ordenes.get(o).getEstado()).isNotEqualTo(OrdenServicioService.CANCELADA);
            verify(movimientoCajaService, never()).registrarDevolucionAnticipo(any(), any(), any());
        }

        @Test
        @DisplayName("se queda como cargo por revisión: venta del servicio pagada con el anticipo, sin devolver nada")
        void cargoPorRevision() {
            conServicioDeRevision();
            int o = orden();
            service.registrarAnticipo(o, anticipo("300", 1), "abigail");
            service.registrarAnticipo(o, anticipo("100", 2), "abigail");

            OrdenServicioResponseDto r = service.cancelar(o, cargo(), "abigail");

            assertThat(r.getEstadoDisplay()).isEqualTo("Cancelada");
            assertThat(r.getHistorial().get(r.getHistorial().size() - 1).getComentario()).contains("$400", "cargo por revisión", "venta #55");
            ArgumentCaptor<VentaRequestDto> venta = ArgumentCaptor.forClass(VentaRequestDto.class);
            verify(ventaService).crearDesdeOrdenServicio(venta.capture(), eq(encZocalo.getIdusuario()));
            assertThat(venta.getValue().getDetalles()).singleElement().satisfies(d -> {
                assertThat(d.getCodpro()).isEqualTo("SRV-000009");
                assertThat(d.getPrecioUnitarioFinal()).isEqualByComparingTo("400");
            });
            assertThat(venta.getValue().getPagos()).singleElement().satisfies(p -> {
                assertThat(p.getMetodoPago()).isEqualTo((byte) 6);
                assertThat(p.getMonto()).isEqualByComparingTo("400");
            });
            assertThat(ordenes.get(o).getVenta().getIdventa()).isEqualTo(55);
            verify(movimientoCajaService, never()).registrarDevolucionAnticipo(any(), any(), any());
        }

        @Test
        @DisplayName("sin el servicio «Revisión y diagnóstico» en la tienda: 409 y la orden sigue abierta")
        void cargoSinServicio() {
            int o = orden();
            service.registrarAnticipo(o, anticipo("300", 1), "abigail");

            assertThatThrownBy(() -> service.cancelar(o, cargo(), "abigail"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Revisión y diagnóstico");

            assertThat(ordenes.get(o).getEstado()).isNotEqualTo(OrdenServicioService.CANCELADA);
            verify(ventaService, never()).crearDesdeOrdenServicio(any(), anyInt());
        }

        @Test
        @DisplayName("sin anticipo se cancela sin decidir nada y no se genera venta")
        void sinAnticipo() {
            int o = orden();

            OrdenServicioResponseDto r = service.cancelar(o, motivo(null), "abigail");

            assertThat(r.getEstadoDisplay()).isEqualTo("Cancelada");
            assertThat(r.getMotivoCancelacion()).isEqualTo("El cliente ya no quiere el arreglo");
            verify(ventaService, never()).crearDesdeOrdenServicio(any(), anyInt());
        }

        @Test
        @DisplayName("lo pagado con tarjeta o transferencia no sale de la caja: se avisa a la administración")
        void devolucionPorFuera() {
            int o = orden();
            service.registrarAnticipo(o, anticipo("100", 3), "abigail");
            CancelarOrdenRequestDto c = motivo(null);
            c.setDestinoAnticipo("DEVOLVER");

            OrdenServicioResponseDto r = service.cancelar(o, c, "abigail");

            assertThat(r.getHistorial().get(r.getHistorial().size() - 1).getComentario()).contains("no efectivo por $100");
            verify(notificacionService).notificarAdministradores(eq("ANTICIPO_POR_DEVOLVER"), org.mockito.ArgumentMatchers.contains("$100"), eq("#/orden/" + o));
            verify(movimientoCajaService, never()).registrarDevolucionAnticipo(any(), any(), any());
        }

        @Test
        @DisplayName("devolviendo el anticipo: solo los anticipos en efectivo salen de la caja")
        void devolviendo() {
            int o = orden();
            service.registrarAnticipo(o, anticipo("300", 1), "abigail");
            service.registrarAnticipo(o, anticipo("200", 1), "abigail");
            service.registrarAnticipo(o, anticipo("100", 2), "abigail");   // tarjeta: se reembolsa por fuera

            OrdenServicioResponseDto r = service.cancelar(o, motivo(true), "abigail");

            verify(movimientoCajaService, times(2)).registrarDevolucionAnticipo(any(OrdenServicio.class), any(OrdenServicioAnticipo.class), eq(encZocalo));
            assertThat(r.getHistorial().get(r.getHistorial().size() - 1).getComentario()).contains("Anticipo devuelto en efectivo: $500");
        }

        @Test
        @DisplayName("una orden entregada o ya cancelada no se cancela (409)")
        void noSePuede() {
            int entregada = orden(linea("SRV-000001", null, null, null));
            hastaLista(entregada);
            service.entregar(entregada, entrega(1), "abigail");
            int cancelada = orden();
            service.cancelar(cancelada, motivo(null), "abigail");

            assertEstado(HttpStatus.CONFLICT, () -> service.cancelar(entregada, motivo(null), "abigail"));
            assertEstado(HttpStatus.CONFLICT, () -> service.cancelar(cancelada, motivo(null), "abigail"));
            assertEstado(HttpStatus.NOT_FOUND, () -> service.cancelar(99999, motivo(null), "abigail"));
        }

        @Test
        @DisplayName("una orden cancelada ya no acepta anticipos ni entrega (409)")
        void canceladaCerrada() {
            int o = orden(linea("SRV-000001", null, null, null));
            service.cancelar(o, motivo(null), "abigail");

            assertEstado(HttpStatus.CONFLICT, () -> service.registrarAnticipo(o, anticipo("100", 1), "abigail"));
            assertEstado(HttpStatus.CONFLICT, () -> service.entregar(o, entrega(1), "abigail"));
        }
    }

    // ── Autorización de la cotización y avisos al cliente ────────────────────

    @Nested
    @DisplayName("autorización del cliente a la cotización")
    class Autorizacion {

        private AutorizacionRequestDto respuesta(boolean autoriza, String medio) {
            AutorizacionRequestDto r = new AutorizacionRequestDto();
            r.setAutorizada(autoriza);
            r.setMedio(medio);
            r.setNota("Dijo que sí");
            return r;
        }

        @Test
        @DisplayName("cotizar deja la orden esperando al cliente; no se puede terminar hasta que autorice")
        void cotizarYBloquear() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            service.iniciar(o, "juan.perez");
            OrdenServicioResponseDto cot = service.solicitarAutorizacion(o, "juan.perez");
            assertThat(cot.getAutorizacionEstado()).isEqualTo(OrdenServicioService.AUT_PENDIENTE);
            assertThat(cot.getAutorizacionTotal()).isEqualByComparingTo("1200");

            assertEstado(HttpStatus.BAD_REQUEST, () -> service.marcarLista(o, "juan.perez"));

            OrdenServicioResponseDto ok = service.registrarAutorizacion(o, respuesta(true, "whatsapp"), "abigail");
            assertThat(ok.getAutorizacionEstado()).isEqualTo(OrdenServicioService.AUT_AUTORIZADA);
            assertThat(ok.getAutorizacionMedio()).isEqualTo("WHATSAPP");
            assertThat(ok.getAutorizacionPor()).isEqualTo("ABIGAIL");
            assertThat(service.marcarLista(o, "juan.perez").getEstado()).isEqualTo(OrdenServicioService.LISTA);
            assertThat(historial.stream().map(OrdenServicioHistorial::getComentario)).anyMatch(c -> c.contains("AUTORIZÓ") && c.contains("por WhatsApp"));
        }

        @Test
        @DisplayName("si el total cambia después de autorizado, vuelve a pedirse la autorización y se recuerda el precio anterior")
        void cambioDePrecio() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            service.iniciar(o, "juan.perez");
            service.solicitarAutorizacion(o, "juan.perez");
            service.registrarAutorizacion(o, respuesta(true, "EN_PERSONA"), "abigail");

            OrdenServicioResponseDto r = service.agregarLinea(o, linea("ACC-000010", 1, "90", false), "juan.perez");

            assertThat(r.getAutorizacionEstado()).isEqualTo(OrdenServicioService.AUT_PENDIENTE);
            assertThat(r.getAutorizacionTotalPrevio()).isEqualByComparingTo("1200");
            assertThat(r.getAutorizacionTotal()).isEqualByComparingTo("1290");
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.marcarLista(o, "juan.perez"));
            Map<String, Object> aviso = service.avisoWhatsapp(o, null, "abigail");
            assertThat(aviso.get("tipo")).isEqualTo("PRECIO_CAMBIO");
            assertThat((String) aviso.get("texto")).contains("$1,200").contains("$1,290");
        }

        @Test
        @DisplayName("si el cliente no autoriza, no se puede terminar ni entregar; se debe volver a cotizar o cancelar")
        void rechazada() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            service.iniciar(o, "juan.perez");
            service.solicitarAutorizacion(o, "juan.perez");
            assertThat(service.registrarAutorizacion(o, respuesta(false, "LLAMADA"), "abigail").getAutorizacionEstado())
                    .isEqualTo(OrdenServicioService.AUT_RECHAZADA);
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.marcarLista(o, "juan.perez"));
        }

        @Test
        @DisplayName("responder exige una cotización pendiente y un medio válido; un técnico no registra la respuesta")
        void validaciones() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            service.iniciar(o, "juan.perez");
            int sinRenglones = orden();
            service.iniciar(sinRenglones, "juan.perez");
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.solicitarAutorizacion(sinRenglones, "juan.perez"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.registrarAutorizacion(o, respuesta(true, "EN_PERSONA"), "abigail"));   // no hay pendiente
            service.solicitarAutorizacion(o, "juan.perez");
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.registrarAutorizacion(o, respuesta(true, "paloma mensajera"), "abigail"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.registrarAutorizacion(o, respuesta(true, "EN_PERSONA"), "juan.perez"));
        }

        @Test
        @DisplayName("una orden sin cotización formal sigue funcionando como antes")
        void sinCotizacion() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            hastaLista(o);
            assertThat(viva(o).getEstado()).isEqualTo(OrdenServicioService.LISTA);
            assertThat(service.obtener(o, "abigail").getAutorizacionDisplay()).isEqualTo("Sin cotizar");
        }
    }

    @Nested
    @DisplayName("aviso por WhatsApp al cliente")
    class AvisoWhatsapp {

        @Test
        @DisplayName("sugiere el aviso según el momento, arma el enlace con el teléfono de México y deja constancia")
        void sugerido() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            Map<String, Object> r = service.avisoWhatsapp(o, null, "abigail");
            assertThat(r.get("tipo")).isEqualTo("RECIBIDA");
            assertThat(r.get("telefono")).isEqualTo("527571200001");
            assertThat((String) r.get("url")).startsWith("https://wa.me/527571200001?text=");
            assertThat((String) r.get("texto")).contains("Sofia").contains("Apple iPhone 13").contains("OS-");

            hastaLista(o);
            assertThat(service.avisoWhatsapp(o, null, "abigail").get("tipo")).isEqualTo("LISTA");
            assertThat(historial.stream().map(OrdenServicioHistorial::getComentario)).anyMatch(c -> c.startsWith("Aviso por WhatsApp al cliente"));
        }

        @Test
        @DisplayName("sin teléfono válido o con la orden cancelada no se arma el aviso")
        void sinTelefono() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            cliente.setTelefono("123");
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.avisoWhatsapp(o, null, "abigail"));
            cliente.setTelefono("7571200001");
            CancelarOrdenRequestDto c = new CancelarOrdenRequestDto();
            c.setMotivo("Ya no lo quiso");
            service.cancelar(o, c, "abigail");
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.avisoWhatsapp(o, null, "abigail"));
        }
    }

    // ── Espera de refacción, equipos sin recoger, revisión y fotos, reporte ─────

    @Nested
    @DisplayName("el inventario del taller")
    class InventarioDelTaller {

        private Tienda superche;
        private Producto micaSuperche;

        @BeforeEach
        void taller() {
            superche = Tienda.builder().codti(4).nombre("Taller Superche").build();
            lenient().when(tiendaRepository.findById(4)).thenReturn(Optional.of(superche));
            otroTecnico.setTienda(superche);
            micaSuperche = Producto.builder().idproducto(id++).codpro("ACC-000010").tienda(superche).productoMaster(mMica)
                    .stock(new BigDecimal("5")).preciopub(new BigDecimal("90")).preciopro(new BigDecimal("10")).activo(true).build();
            productos.add(micaSuperche);
        }

        private int ordenDelTaller(OrdenLineaRequestDto... lineas) {
            OrdenServicioRequestDto dto = recepcion();
            dto.setLineas(lineas.length == 0 ? null : List.of(lineas));
            int idorden = service.crear(dto, "abigail").getIdorden();
            ordenes.get(idorden).setTecnico(otroTecnico);   // el técnico trabaja en Taller Superche; la orden es de Zócalo
            return idorden;
        }

        @Test
        @DisplayName("las refacciones se toman del inventario del técnico, no del de la sucursal que recibió el equipo")
        void agregaDelTaller() {
            int o = ordenDelTaller();

            OrdenServicioResponseDto r = service.agregarLinea(o, linea("ACC-000010", 2, null, null), "ana.lopez");

            assertThat(r.getCodtiTaller()).isEqualTo(4);
            assertThat(r.getNombreTaller()).isEqualTo("Taller Superche");
            assertThat(r.getLineas().get(0).getCodtiStock()).isEqualTo(4);
            assertThat(r.getLineas().get(0).getNombreTiendaStock()).isEqualTo("Taller Superche");
            assertThat(r.getCodti()).isEqualTo(2);   // la orden (y su cobro) siguen siendo de Zócalo
        }

        @Test
        @DisplayName("si la refacción no existe en el taller, lo dice con su nombre aunque sí exista en la sucursal")
        void noExisteEnElTaller() {
            productos.remove(micaSuperche);
            int o = ordenDelTaller();

            assertThatThrownBy(() -> service.agregarLinea(o, linea("ACC-000010", 1, null, null), "ana.lopez"))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(e.getReason()).contains("Taller Superche");
                    });
        }

        @Test
        @DisplayName("sin técnico asignado, el técnico que cotiza usa el inventario de su propia sucursal")
        void tecnicoQueCotizaSinAsignar() {
            OrdenServicioRequestDto dto = recepcion();
            int o = service.crear(dto, "abigail").getIdorden();   // sin técnico
            ordenes.get(o).setTecnico(null);

            OrdenServicioResponseDto r = service.agregarLinea(o, linea("ACC-000010", 1, null, null), "luis.tecnico");   // técnico encargado de Zócalo

            assertThat(r.getCodtiTaller()).isNull();
            assertThat(r.getLineas().get(0).getCodtiStock()).isEqualTo(2);
        }

        @Test
        @DisplayName("marcar lista exige stock en el taller, no en la sucursal: Zócalo tiene 10 pero el taller solo 1")
        void stockDelTaller() {
            micaSuperche.setStock(new BigDecimal("1"));
            int o = ordenDelTaller();
            service.agregarLinea(o, linea("SRV-000001", null, null, null), "ana.lopez");
            service.agregarLinea(o, linea("ACC-000010", 2, null, null), "ana.lopez");
            service.iniciar(o, "ana.lopez");

            assertThatThrownBy(() -> service.marcarLista(o, "ana.lopez"))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(e.getReason()).contains("Taller Superche").contains("hay 1");
                    });

            micaSuperche.setStock(new BigDecimal("2"));
            assertThat(service.marcarLista(o, "ana.lopez").getEstado()).isEqualTo(OrdenServicioService.LISTA);
        }

        @Test
        @DisplayName("al entregar, la venta es de la sucursal pero la refacción sale del taller; el servicio de la sucursal no indica otra sucursal")
        void ventaDeLaSucursalConStockDelTaller() {
            int o = ordenDelTaller();
            service.agregarLinea(o, linea("SRV-000001", null, null, null), "ana.lopez");
            service.agregarLinea(o, linea("ACC-000010", 1, null, null), "ana.lopez");
            service.iniciar(o, "ana.lopez");
            service.marcarLista(o, "ana.lopez");
            service.regresoATienda(o, "abigail");

            service.entregar(o, entrega(1), "abigail");

            ArgumentCaptor<VentaRequestDto> cap = ArgumentCaptor.forClass(VentaRequestDto.class);
            verify(ventaService).crearDesdeOrdenServicio(cap.capture(), anyInt());
            assertThat(cap.getValue().getCodti()).isEqualTo(2);
            assertThat(cap.getValue().getDetalles()).extracting("codpro", "codtiStock")
                    .containsExactly(org.assertj.core.groups.Tuple.tuple("SRV-000001", null), org.assertj.core.groups.Tuple.tuple("ACC-000010", 4));
        }

        @Test
        @DisplayName("regreso a la tienda: lista en el taller no se cobra ni se avisa al cliente hasta que regrese; entonces sí")
        void regresoATienda() {
            int o = ordenDelTaller();
            service.agregarLinea(o, linea("SRV-000001", null, "300", null), "ana.lopez");
            service.iniciar(o, "ana.lopez");

            OrdenServicioResponseDto lista = service.marcarLista(o, "ana.lopez");
            assertThat(lista.getRegresoPendiente()).isTrue();
            assertThat(lista.getFechaRegresoTienda()).isNull();
            assertEstado(HttpStatus.CONFLICT, () -> service.entregar(o, entrega(1), "abigail"));
            assertEstado(HttpStatus.CONFLICT, () -> service.avisoWhatsapp(o, "LISTA", "abigail"));
            assertEstado(HttpStatus.CONFLICT, () -> service.avisoWhatsapp(o, null, "abigail"));
            assertThat(service.consultaPublica(viva(o).getFolio(), "0001").getMensaje()).containsIgnoringCase("de regreso");

            OrdenServicioResponseDto regreso = service.regresoATienda(o, "abigail");
            assertThat(regreso.getRegresoPendiente()).isFalse();
            assertThat(regreso.getFechaRegresoTienda()).isNotNull();
            assertThat(regreso.getHistorial().get(regreso.getHistorial().size() - 1).getComentario()).contains("regresó a Zocalo");
            assertThat(service.avisoWhatsapp(o, null, "abigail").get("tipo")).isEqualTo("LISTA");
            assertThat(service.entregar(o, entrega(1), "abigail").getEstadoDisplay()).isEqualTo("Entregada");
        }

        @Test
        @DisplayName("regreso: lo confirma quien atiende esa sucursal, solo con la orden lista, y repetirlo no cambia nada")
        void regresoPermisos() {
            int o = ordenDelTaller();
            service.agregarLinea(o, linea("SRV-000001", null, "300", null), "ana.lopez");
            assertEstado(HttpStatus.CONFLICT, () -> service.regresoATienda(o, "abigail"));   // aún no está lista
            service.iniciar(o, "ana.lopez");
            service.marcarLista(o, "ana.lopez");

            assertEstado(HttpStatus.FORBIDDEN, () -> service.regresoATienda(o, "guillermo"));   // encargado de otra sucursal
            service.regresoATienda(o, "abigail");
            LocalDateTime cuando = viva(o).getFechaRegresoTienda();
            assertThat(service.regresoATienda(o, "root").getFechaRegresoTienda()).isEqualTo(cuando);
        }

        @Test
        @DisplayName("si se repara en la misma sucursal que cobra no hay viaje: queda en la tienda al marcarla lista, y reabrir lo vuelve a pedir")
        void mismaSucursal() {
            int o = orden(linea("SRV-000001", 1, "1200", false));   // el técnico es de Zócalo, igual que la orden
            service.iniciar(o, "juan.perez");

            OrdenServicioResponseDto lista = service.marcarLista(o, "juan.perez");
            assertThat(lista.getRegresoPendiente()).isFalse();
            assertThat(lista.getFechaRegresoTienda()).isNotNull();

            int d = ordenDelTaller();
            service.agregarLinea(d, linea("SRV-000001", null, "300", null), "ana.lopez");
            service.iniciar(d, "ana.lopez");
            service.marcarLista(d, "ana.lopez");
            service.regresoATienda(d, "abigail");
            ComentarioRequestDto motivo = new ComentarioRequestDto();
            motivo.setComentario("Falló otra cosa");
            OrdenServicioResponseDto reabierta = service.reabrir(d, motivo, "ana.lopez");
            assertThat(reabierta.getFechaRegresoTienda()).isNull();
            assertThat(service.marcarLista(d, "ana.lopez").getRegresoPendiente()).isTrue();
        }

        @Test
        @DisplayName("el aviso diario de equipos sin recoger no cuenta los que siguen en el taller")
        void recordatoriosOmitenLosDelTaller() {
            int o = ordenDelTaller();
            service.agregarLinea(o, linea("SRV-000001", null, "300", null), "ana.lopez");
            service.iniciar(o, "ana.lopez");
            service.marcarLista(o, "ana.lopez");
            viva(o).setFechaLista(LocalDateTime.now().minusDays(10));

            OrdenRecordatoriosService avisos = new OrdenRecordatoriosService(ordenRepository, notificacionService);
            assertThat(avisos.avisar(LocalDate.now())).isZero();
            service.regresoATienda(o, "abigail");
            viva(o).setFechaRegresoTienda(LocalDateTime.now().minusDays(10));
            assertThat(avisos.avisar(LocalDate.now())).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("la reparación no quedó")
    class NoQuedo {

        private NoQuedoRequestDto reporte(String motivo, String detalle) {
            NoQuedoRequestDto d = new NoQuedoRequestDto();
            d.setMotivo(motivo);
            d.setDetalle(detalle);
            return d;
        }

        @Test
        @DisplayName("el técnico lo reporta con su motivo: la orden pasa a lista sin reparación, queda en la bitácora y el aviso al cliente cambia")
        void reporta() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            service.iniciar(o, "juan.perez");

            OrdenServicioResponseDto r = service.noQuedo(o, reporte("placa_danada", "ya no enciende ni con el cargador"), "juan.perez");

            assertThat(r.getEstado()).isEqualTo(OrdenServicioService.LISTA);
            assertThat(r.getEstadoDisplay()).isEqualTo("Sin reparación");
            assertThat(r.getNoQuedoMotivo()).isEqualTo("PLACA_DANADA");
            assertThat(r.getNoQuedoMotivoDisplay()).contains("placa");
            assertThat(r.getNoQuedoPor()).isNotBlank();
            assertThat(historial.stream().map(OrdenServicioHistorial::getComentario)).anyMatch(c -> c.startsWith("NO QUEDÓ la reparación"));
            assertThat(service.avisoWhatsapp(o, null, "abigail").get("tipo")).isEqualTo("SIN_REPARACION");
            assertThat(service.consultaPublica(viva(o).getFolio(), "0001").getMensaje()).contains("No fue posible reparar");
            assertEstado(HttpStatus.CONFLICT, () -> service.avisoWhatsapp(o, "LISTA", "abigail"));
        }

        @Test
        @DisplayName("el motivo debe ser de la lista, «otro» pide contar qué pasó, y solo el taller lo reporta")
        void validaciones() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.noQuedo(o, reporte("HUMEDAD", null), "yamilet"));
            service.iniciar(o, "juan.perez");
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.noQuedo(o, reporte("INVENTADO", null), "juan.perez"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.noQuedo(o, reporte("OTRO", "  "), "juan.perez"));
        }

        @Test
        @DisplayName("si se reabre, el reporte se borra y la reparación se vuelve a intentar")
        void reabrirLoBorra() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            service.iniciar(o, "juan.perez");
            service.noQuedo(o, reporte("HUMEDAD", null), "juan.perez");

            ComentarioRequestDto c = new ComentarioRequestDto();
            c.setComentario("el cliente trae otra pieza");
            OrdenServicioResponseDto r = service.reabrir(o, c, "juan.perez");

            assertThat(r.getEstado()).isEqualTo(OrdenServicioService.EN_REPARACION);
            assertThat(r.getNoQuedoMotivo()).isNull();
        }
    }

    @Nested
    @DisplayName("solo entregar un equipo que no se pudo reparar")
    class SoloEntregar {

        private NoQuedoRequestDto reporte() {
            NoQuedoRequestDto d = new NoQuedoRequestDto();
            d.setMotivo("HUMEDAD");
            return d;
        }

        private SoloEntregarRequestDto soloEntregar(boolean devolver) {
            SoloEntregarRequestDto d = new SoloEntregarRequestDto();
            d.setDevolverAnticipo(devolver);
            return d;
        }

        /** Una orden sin nada que cobrar, ya reportada como «no quedó». */
        private int sinReparar() {
            int o = orden();
            service.iniciar(o, "juan.perez");
            service.noQuedo(o, reporte(), "juan.perez");
            return o;
        }

        @Test
        @DisplayName("la orden queda «Entregada sin reparar» y NO se genera ninguna venta (ni en $0)")
        void sinVenta() {
            int o = sinReparar();

            OrdenServicioResponseDto r = service.entregarSinReparar(o, soloEntregar(false), "abigail");

            assertThat(r.getEstado()).isEqualTo(OrdenServicioService.ENTREGADA);
            assertThat(r.getEstadoDisplay()).isEqualTo("Entregada sin reparar");
            assertThat(r.getIdventa()).isNull();
            assertThat(r.getFechaEntrega()).isNotNull();
            verify(ventaService, never()).crearDesdeOrdenServicio(any(), anyInt());
            assertThat(historial.stream().map(OrdenServicioHistorial::getComentario)).anyMatch(c -> c.contains("SIN REPARAR"));
            assertThat(service.consultaPublica(viva(o).getFolio(), "0001").getMensaje()).contains("sin reparación");
        }

        @Test
        @DisplayName("«Entregar y cobrar» de una orden que no quedó y no tiene nada que cobrar se rechaza (409): no se crea una venta en $0")
        void entregarYCobrarNo() {
            int o = sinReparar();
            assertEstado(HttpStatus.CONFLICT, () -> service.entregar(o, new EntregaRequestDto(), "abigail"));
            verify(ventaService, never()).crearDesdeOrdenServicio(any(), anyInt());
        }

        @Test
        @DisplayName("si se acordó cobrar algo (la revisión), se cobra con «Entregar y cobrar» y «Solo entregar» no aplica")
        void conRenglones() {
            int o = orden(linea("SRV-000001", 1, "150", false));
            service.iniciar(o, "juan.perez");
            service.noQuedo(o, reporte(), "juan.perez");

            assertEstado(HttpStatus.CONFLICT, () -> service.entregarSinReparar(o, soloEntregar(false), "abigail"));
            EntregaRequestDto cobro = new EntregaRequestDto();
            cobro.setMetodoPago((byte) 1);
            assertThat(service.entregar(o, cobro, "abigail").getEstado()).isEqualTo(OrdenServicioService.ENTREGADA);
            verify(ventaService).crearDesdeOrdenServicio(any(), anyInt());
        }

        @Test
        @DisplayName("una reparación que sí quedó no se entrega sin cobrar")
        void soloLasQueNoQuedaron() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            service.iniciar(o, "juan.perez");
            service.marcarLista(o, "juan.perez");
            assertEstado(HttpStatus.CONFLICT, () -> service.entregarSinReparar(o, soloEntregar(false), "abigail"));
        }

        @Test
        @DisplayName("con anticipo hay que devolverlo: sin marcar la devolución, 409; marcada, se devuelve el efectivo de la caja")
        void conAnticipo() {
            int o = orden();
            service.registrarAnticipo(o, anticipo("300", 1), "abigail");
            service.iniciar(o, "juan.perez");
            service.noQuedo(o, reporte(), "juan.perez");

            assertEstado(HttpStatus.CONFLICT, () -> service.entregarSinReparar(o, soloEntregar(false), "abigail"));
            verify(movimientoCajaService, never()).registrarDevolucionAnticipo(any(), any(), any());

            service.entregarSinReparar(o, soloEntregar(true), "abigail");

            verify(movimientoCajaService).registrarDevolucionAnticipo(any(OrdenServicio.class), any(OrdenServicioAnticipo.class), any(Usuario.class));
            verify(ventaService, never()).crearDesdeOrdenServicio(any(), anyInt());
        }

        @Test
        @DisplayName("el técnico no entrega: es del personal de la tienda")
        void soloLaTienda() {
            int o = sinReparar();
            assertEstado(HttpStatus.FORBIDDEN, () -> service.entregarSinReparar(o, soloEntregar(false), "juan.perez"));
        }
    }

    @Nested
    @DisplayName("espera de refacción")
    class Espera {

        private ComentarioRequestDto motivo(String t) {
            ComentarioRequestDto c = new ComentarioRequestDto();
            c.setComentario(t);
            return c;
        }

        @Test
        @DisplayName("detiene la reparación: no se puede terminar hasta que llegue; al reanudar queda anotado cuánto esperó")
        void ciclo() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            service.iniciar(o, "juan.perez");
            OrdenServicioResponseDto e = service.esperarRefaccion(o, motivo("Pantalla original del proveedor"), "juan.perez");
            assertThat(e.getEsperaMotivo()).isEqualTo("Pantalla original del proveedor");
            assertThat(e.getEsperaDesde()).isNotNull();
            assertEstado(HttpStatus.CONFLICT, () -> service.marcarLista(o, "juan.perez"));
            assertEstado(HttpStatus.CONFLICT, () -> service.esperarRefaccion(o, motivo("otra"), "juan.perez"));
            assertThat(service.avisoWhatsapp(o, null, "abigail").get("tipo")).isEqualTo("ESPERA_REFACCION");
            assertThat(service.consultaPublica(viva(o).getFolio(), "0001").getMensaje()).containsIgnoringCase("esperando una refacción");

            viva(o).setEsperaDesde(LocalDateTime.now().minusMinutes(150));
            OrdenServicioResponseDto r = service.reanudarEspera(o, "juan.perez");
            assertThat(r.getEsperaMotivo()).isNull();
            assertThat(r.getEsperaMinutos()).isBetween(149, 152);
            assertThat(service.marcarLista(o, "juan.perez").getEstado()).isEqualTo(OrdenServicioService.LISTA);
            assertThat(historial.stream().map(OrdenServicioHistorial::getComentario))
                    .anyMatch(c -> c.startsWith("Esperando una refacción")).anyMatch(c -> c.startsWith("Llegó la refacción"));
        }

        @Test
        @DisplayName("solo el taller la registra; reanudar sin espera y esperar una orden ya lista no proceden")
        void permisosYEstados() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.esperarRefaccion(o, motivo("x"), "yamilet"));
            service.iniciar(o, "juan.perez");
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.reanudarEspera(o, "juan.perez"));
            service.marcarLista(o, "juan.perez");
            assertEstado(HttpStatus.CONFLICT, () -> service.esperarRefaccion(o, motivo("x"), "juan.perez"));
        }

        @Test
        @DisplayName("una orden en espera no se puede iniciar; al cancelar se cierra la espera")
        void iniciarYCancelar() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            service.esperarRefaccion(o, motivo("Batería"), "juan.perez");
            assertEstado(HttpStatus.CONFLICT, () -> service.iniciar(o, "juan.perez"));
            CancelarOrdenRequestDto c = new CancelarOrdenRequestDto();
            c.setMotivo("No quiso esperar");
            service.cancelar(o, c, "abigail");
            assertThat(viva(o).getEsperaDesde()).isNull();
        }
    }

    @Nested
    @DisplayName("equipos listos sin recoger")
    class SinRecoger {

        @Test
        @DisplayName("la lista trae los días sin recoger; pasada una semana el aviso sugerido es el recordatorio y queda registrado")
        void recordatorio() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            hastaLista(o);
            assertThat(service.porRecoger(2, "abigail").get(0).getDiasListaSinRecoger()).isZero();
            assertThat(service.avisoWhatsapp(o, null, "abigail").get("tipo")).isEqualTo("LISTA");

            viva(o).setFechaLista(LocalDateTime.now().minusDays(10));

            viva(o).setFechaRegresoTienda(viva(o).getFechaLista());
            assertThat(service.porRecoger(2, "abigail")).singleElement().satisfies(d -> {
                assertThat(d.getDiasListaSinRecoger()).isEqualTo(10);
                assertThat(d.getUltimoRecordatorio()).isNull();
            });
            assertThat(service.avisoWhatsapp(o, null, "abigail").get("tipo")).isEqualTo("RECORDATORIO");
            assertThat(viva(o).getUltimoRecordatorio()).isNotNull();
        }

        @Test
        @DisplayName("el encargado de otra tienda no ve las de esta; sin tienda solo el administrador")
        void permisos() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            hastaLista(o);
            assertEstado(HttpStatus.FORBIDDEN, () -> service.porRecoger(2, "guillermo"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.porRecoger(null, "abigail"));
            assertThat(service.porRecoger(null, "root")).hasSize(1);
        }

        @Test
        @DisplayName("el aviso diario cuenta por sucursal solo lo que ya pasó la semana y no se había recordado")
        void avisoDiario() {
            int a = orden(linea("SRV-000001", 1, "1200", false));
            int b = orden(linea("SRV-000001", 1, "1200", false));
            int c = orden(linea("SRV-000001", 1, "1200", false));
            hastaLista(a);
            hastaLista(b);
            hastaLista(c);
            viva(a).setFechaLista(LocalDateTime.now().minusDays(9));
            viva(a).setFechaRegresoTienda(viva(a).getFechaLista());
            viva(b).setFechaLista(LocalDateTime.now().minusDays(40));
            viva(b).setFechaRegresoTienda(viva(b).getFechaLista());
            viva(c).setFechaLista(LocalDateTime.now().minusDays(12));
            viva(c).setFechaRegresoTienda(viva(c).getFechaLista());
            viva(c).setUltimoRecordatorio(LocalDateTime.now().minusDays(2));   // ya se le recordó hace poco
            OrdenRecordatoriosService avisos = new OrdenRecordatoriosService(ordenRepository, notificacionService);

            assertThat(avisos.avisar(LocalDate.now())).isEqualTo(1);
            verify(notificacionService).notificarTienda(eq(2), eq("ORDEN_SIN_RECOGER"), argThat(t -> t.startsWith("2 equipos listos") && t.contains("1 ya pasó")), eq("#/por-recoger"));
        }
    }

    @Nested
    @DisplayName("revisión del equipo y código de desbloqueo")
    class Revision {

        @Test
        @DisplayName("la revisión se normaliza y el código solo sale en el detalle, no en los listados; al entregar se borra")
        void guardaYOculta() {
            OrdenServicioRequestDto dto = recepcion();
            dto.setChecklist(new LinkedHashMap<>(Map.of("pantalla", "falla", "enciende", "ok", "humedad", "sin_probar")));
            dto.setCodigoDesbloqueo("  1234 ");
            dto.setLineas(List.of(linea("SRV-000001", 1, "1200", false)));
            int o = service.crear(dto, "abigail").getIdorden();
            ordenes.get(o).setTecnico(tecnico);
            when(ordenRepository.buscar(any(), any(), any())).thenAnswer(inv -> new ArrayList<>(ordenes.values()));
            when(ordenRepository.abiertasDeTodas()).thenAnswer(inv -> new ArrayList<>(ordenes.values()));

            OrdenServicioResponseDto d = service.obtener(o, "abigail");
            assertThat(d.getChecklist()).containsEntry("pantalla", "FALLA").containsEntry("enciende", "OK").containsEntry("humedad", "SIN_PROBAR");
            assertThat(d.getCodigoDesbloqueo()).isEqualTo("1234");
            assertThat(service.listar(2, null, null, "abigail")).hasSize(1).allSatisfy(x -> assertThat(x.getCodigoDesbloqueo()).isNull());
            assertThat(service.taller("root")).hasSize(1).allSatisfy(x -> assertThat(x.getCodigoDesbloqueo()).isNull());

            hastaLista(o);
            service.entregar(o, entrega(1), "abigail");
            assertThat(viva(o).getCodigoDesbloqueo()).isNull();
        }

        @Test
        @DisplayName("un punto o un valor desconocido se rechaza")
        void invalidos() {
            OrdenServicioRequestDto dto = recepcion();
            dto.setChecklist(Map.of("teclado", "OK"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.crear(dto, "abigail"));
            OrdenServicioRequestDto dto2 = recepcion();
            dto2.setChecklist(Map.of("enciende", "tal vez"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.crear(dto2, "abigail"));
        }

        @Test
        @DisplayName("se puede corregir después y el código se borra con vacío")
        void corregir() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            OrdenActualizarDto a = new OrdenActualizarDto();
            a.setChecklist(Map.of("audio", "FALLA"));
            a.setCodigoDesbloqueo("patrón L");
            OrdenServicioResponseDto r = service.actualizar(o, a, "abigail");
            assertThat(r.getChecklist()).containsOnlyKeys("audio");
            assertThat(r.getCodigoDesbloqueo()).isEqualTo("patrón L");
            OrdenActualizarDto b = new OrdenActualizarDto();
            b.setCodigoDesbloqueo("  ");
            assertThat(service.actualizar(o, b, "abigail").getCodigoDesbloqueo()).isNull();
        }
    }

    @Nested
    @DisplayName("fotos del equipo")
    class Fotos {

        private final byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F'};

        @Test
        @DisplayName("acepta JPEG y PNG, las lista sin la imagen y se pueden borrar")
        void agregarListarBorrar() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            List<Map<String, Object>> l = service.agregarFoto(o, jpeg, "Pantalla estrellada", "abigail");
            assertThat(l).hasSize(1);
            assertThat(l.get(0)).containsEntry("tipo", "image/jpeg").containsEntry("descripcion", "Pantalla estrellada").doesNotContainKey("contenido");
            assertThat(service.obtener(o, "abigail").getTotalFotos()).isEqualTo(1);
            byte[] png = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0};
            assertThat(service.agregarFoto(o, png, null, "abigail")).hasSize(2);
            Integer idfoto = (Integer) l.get(0).get("idfoto");
            assertThat(service.foto(o, idfoto, "abigail").getContenido()).isEqualTo(jpeg);
            assertThat(service.eliminarFoto(o, idfoto, "abigail")).hasSize(1);
        }

        @Test
        @DisplayName("rechaza lo que no es imagen, lo muy pesado y más de 8 por orden; una foto de otra orden no se ve")
        void limites() {
            int o = orden(linea("SRV-000001", 1, "1200", false));
            int otra = orden(linea("SRV-000001", 1, "1200", false));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.agregarFoto(o, "no soy una imagen".getBytes(), null, "abigail"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.agregarFoto(o, new byte[0], null, "abigail"));
            byte[] grande = new byte[OrdenServicioService.MAX_BYTES_FOTO + 1];
            System.arraycopy(jpeg, 0, grande, 0, jpeg.length);
            assertEstado(HttpStatus.PAYLOAD_TOO_LARGE, () -> service.agregarFoto(o, grande, null, "abigail"));
            for (int i = 0; i < OrdenServicioService.MAX_FOTOS; i++) service.agregarFoto(o, jpeg, null, "abigail");
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.agregarFoto(o, jpeg, null, "abigail"));
            Integer idfoto = fotos.get(0).getIdfoto();
            assertEstado(HttpStatus.NOT_FOUND, () -> service.foto(otra, idfoto, "abigail"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.fotos(o, "guillermo"));
        }
    }

    @Nested
    @DisplayName("reporte de tiempos")
    class Reporte {

        @Test
        @DisplayName("la tienda ve el suyo; todas las sucursales solo el administrador; el periodo no puede ser mayor a un año")
        void permisos() {
            when(ordenRepository.recibidasEntre(any(), any(), any())).thenReturn(List.of());
            assertThat(service.reporte(2, null, null, "abigail")).containsKeys("recibidas", "porTecnico", "retrasadas", "listasSinRecoger");
            assertEstado(HttpStatus.FORBIDDEN, () -> service.reporte(null, null, null, "abigail"));
            assertEstado(HttpStatus.FORBIDDEN, () -> service.reporte(2, null, null, "guillermo"));
            assertThat(service.reporte(null, null, null, "root")).containsKey("promedioHorasTaller");
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.reporte(2, LocalDate.now().minusDays(400), LocalDate.now(), "abigail"));
            assertEstado(HttpStatus.BAD_REQUEST, () -> service.reporte(2, LocalDate.now(), LocalDate.now().minusDays(1), "abigail"));
        }
    }

    // ── Consulta pública del cliente ─────────────────────────────────────────

    @Nested
    @DisplayName("consulta pública por folio")
    class Publica {

        /** Una orden con IMEI, técnico, renglones, anticipo y diagnóstico: mucha información interna que no debe salir. */
        private int ordenConDatosInternos() {
            OrdenServicioRequestDto dto = recepcion();
            dto.setImei("352999000000001");
            dto.setIdTecnico(20);
            dto.setLineas(List.of(linea("SRV-000001", null, null, null)));
            dto.setAnticipo(anticipo("500", 1));
            int o = service.crear(dto, "root").getIdorden();
            OrdenActualizarDto diag = new OrdenActualizarDto();
            diag.setDiagnostico("Display y digitalizador dañados");
            service.iniciar(o, "juan.perez");
            service.actualizar(o, diag, "juan.perez");
            return o;
        }

        @Test
        @DisplayName("folio + últimos 4 dígitos del teléfono: equipo, IMEI enmascarado, estado con su mensaje y solo los cambios de estado")
        void consulta() {
            int o = ordenConDatosInternos();
            service.marcarLista(o, "juan.perez");

            OrdenServicioPublicaResponseDto r = service.consultaPublica("os-000001", "0001");

            assertThat(r.getFolio()).isEqualTo("OS-000001");
            assertThat(r.getEquipo()).isEqualTo("Apple iPhone 13");
            assertThat(r.getImei()).isEqualTo("•••••••••••0001");
            assertThat(r.getSucursal()).isEqualTo("Zocalo");
            assertThat(r.getEstado()).isEqualTo("Lista para entrega");
            assertThat(r.getMensaje()).isEqualTo("Tu equipo está listo. Pasa a recogerlo a la sucursal.");
            // la bitácora interna tiene varias anotaciones en «Recibida» y en «En reparación»; aquí solo se ven los cambios
            assertThat(r.getAvance()).extracting(OrdenServicioPublicaResponseDto.PasoDto::getEstado)
                    .containsExactly("Recibida", "En reparación", "Lista para entrega");
        }

        @Test
        @DisplayName("nunca expone técnico, empleados, datos del cliente ni anotaciones de la bitácora")
        void sinDatosInternos() {
            ordenConDatosInternos();

            String salida = service.consultaPublica("OS-000001", "0001").toString();

            assertThat(salida).doesNotContain("JUAN.PEREZ", "ABIGAIL", "Sofia", "7571200001", "Técnico asignado",
                    "352999000000001", "SRV-000001");
        }

        @Test
        @DisplayName("muestra la falla, el diagnóstico, el total, el anticipo, el saldo y las fotos")
        void detalleParaElCliente() {
            int o = ordenConDatosInternos();
            service.agregarFoto(o, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1}, "Pantalla rota", "juan.perez");

            OrdenServicioPublicaResponseDto r = service.consultaPublica("OS-000001", "0001");

            assertThat(r.getFallaReportada()).isEqualTo("Pantalla estrellada");
            assertThat(r.getDiagnostico()).isEqualTo("Display y digitalizador dañados");
            assertThat(r.getTotal()).isEqualByComparingTo("1200");
            assertThat(r.getAnticipo()).isEqualByComparingTo("500");
            assertThat(r.getSaldo()).isEqualByComparingTo("700");
            assertThat(r.isCotizacionPendiente()).isFalse();
            assertThat(r.getFotos()).extracting(OrdenServicioPublicaResponseDto.FotoDto::getDescripcion).containsExactly("Pantalla rota");
            int idfoto = r.getFotos().get(0).getIdfoto();
            assertThat(service.fotoPublica("OS-000001", "0001", idfoto).getContenido()).hasSize(4);
        }

        @Test
        @DisplayName("sin nada que cobrar no hay importes; entregada ya no marca saldo; cancelada no muestra ninguno")
        void importesSegunElEstado() {
            int sinPrecio = orden();
            assertThat(service.consultaPublica("OS-000001", "0001").getTotal()).isNull();
            assertThat(service.consultaPublica("OS-000001", "0001").getSaldo()).isNull();
            service.cancelar(sinPrecio, sinMotivoEspecial(), "abigail");

            int o = orden(linea("SRV-000001", null, null, null));
            hastaLista(o);
            service.entregar(o, entrega(1), "abigail");
            OrdenServicioPublicaResponseDto entregada = service.consultaPublica("OS-000002", "0001");
            assertThat(entregada.getTotal()).isEqualByComparingTo("1200");
            assertThat(entregada.getSaldo()).isNull();

            int c = orden(linea("SRV-000001", null, null, null));
            service.cancelar(c, sinMotivoEspecial(), "abigail");
            OrdenServicioPublicaResponseDto cancelada = service.consultaPublica("OS-000003", "0001");
            assertThat(cancelada.getTotal()).isNull();
            assertThat(cancelada.getAnticipo()).isNull();
            assertThat(cancelada.getSaldo()).isNull();
        }

        private CancelarOrdenRequestDto sinMotivoEspecial() {
            CancelarOrdenRequestDto d = new CancelarOrdenRequestDto();
            d.setMotivo("El cliente ya no quiere el arreglo");
            return d;
        }

        @Test
        @DisplayName("la foto pide el mismo folio y teléfono, y no se puede sacar la de otra orden")
        void fotoProtegida() {
            int una = orden();
            service.agregarFoto(una, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1}, null, "juan.perez");
            int idfoto = service.consultaPublica("OS-000001", "0001").getFotos().get(0).getIdfoto();
            orden();

            assertThatThrownBy(() -> service.fotoPublica("OS-000001", "9999", idfoto))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("404");
            assertThatThrownBy(() -> service.fotoPublica("OS-000002", "0001", idfoto))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("404");
        }

        @Test
        @DisplayName("con demasiados intentos fallidos el folio deja de contestar, aun con el teléfono correcto")
        void demasiadosIntentos() {
            orden();
            orden();
            for (int i = 0; i < 10; i++) {
                String mal = String.format("%04d", 5000 + i);
                assertThatThrownBy(() -> service.consultaPublica("OS-000001", mal)).hasMessageContaining("404");
            }

            assertThatThrownBy(() -> service.consultaPublica("OS-000001", "0001")).hasMessageContaining("429");
            assertThat(service.consultaPublica("OS-000002", "0001").getFolio()).isEqualTo("OS-000002");
        }

        @Test
        @DisplayName("acepta el teléfono con formato o completo; solo compara los últimos 4 dígitos")
        void formatoDelTelefono() {
            orden();

            assertThat(service.consultaPublica("OS-000001", "757-120-0001").getFolio()).isEqualTo("OS-000001");
            assertThat(service.consultaPublica("OS-000001", "7571200001").getFolio()).isEqualTo("OS-000001");
        }

        @Test
        @DisplayName("teléfono que no coincide, folio inexistente, teléfono incompleto o cliente sin teléfono: siempre el mismo 404")
        void noRevelaNada() {
            orden();
            when(clienteRepository.findById(8)).thenReturn(Optional.of(Cliente.builder().idcliente(8).nombreCompleto("Sin Telefono").build()));
            OrdenServicioRequestDto sinTelefono = recepcion();
            sinTelefono.setIdcliente(8);
            service.crear(sinTelefono, "abigail");                       // OS-000002: su cliente no tiene teléfono

            Set<String> mensajes = new HashSet<>();
            int intentos = 0;
            for (String[] i : new String[][]{{"OS-000001", "9999"}, {"OS-000777", "0001"}, {"OS-000001", "01"}, {"OS-000001", null}, {"OS-000002", "0000"}}) {
                try {
                    service.consultaPublica(i[0], i[1]);
                } catch (ResponseStatusException e) {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    mensajes.add(e.getReason());
                    intentos++;
                }
            }

            assertThat(intentos).isEqualTo(5);
            assertThat(mensajes).hasSize(1);                             // los cinco casos dan exactamente el mismo mensaje
        }

        @Test
        @DisplayName("la garantía del trabajo solo se muestra una vez entregada; cancelada muestra su mensaje")
        void garantiaYCancelada() {
            int o = orden(linea("SRV-000001", null, null, null));
            hastaLista(o);
            OrdenServicioPublicaResponseDto lista = service.consultaPublica("OS-000001", "0001");
            assertThat(lista.getDiasGarantia()).isNull();

            GarantiaOrdenRequestDto mes = new GarantiaOrdenRequestDto();
            mes.setDias(30);
            service.ponerGarantia(o, mes, "luis.tecnico");
            assertThat(service.consultaPublica("OS-000001", "0001").getDiasGarantia()).isNull();   // todavía no la ve
            service.entregar(o, entrega(1), "abigail");
            OrdenServicioPublicaResponseDto entregada = service.consultaPublica("OS-000001", "0001");
            assertThat(entregada.getEstado()).isEqualTo("Entregada");
            assertThat(entregada.getDiasGarantia()).isEqualTo(30);
            assertThat(entregada.getGarantiaHasta()).isEqualTo(LocalDate.now().plusDays(30));
            assertThat(entregada.getFechaEntrega()).isNotNull();

            int c = orden();
            CancelarOrdenRequestDto cancelar = new CancelarOrdenRequestDto();
            cancelar.setMotivo("El cliente ya no la quiere");
            service.cancelar(c, cancelar, "abigail");
            assertThat(service.consultaPublica("OS-000002", "0001").getMensaje()).contains("cancelada");
        }
    }

    @Nested
    @DisplayName("garantía puesta a mano")
    class GarantiaManual {

        private GarantiaOrdenRequestDto garantia(int dias, String nota) {
            GarantiaOrdenRequestDto d = new GarantiaOrdenRequestDto();
            d.setDias(dias);
            d.setNota(nota);
            return d;
        }

        @Test
        @DisplayName("puesta antes de entregar manda sobre la del catálogo y cuenta desde la entrega; el cliente ve la nota")
        void antesDeEntregar() {
            int o = orden(linea("SRV-000001", null, null, null));
            OrdenServicioResponseDto puesta = service.ponerGarantia(o, garantia(90, " No cubre humedad "), "juan.perez");
            assertThat(puesta.getDiasGarantia()).isEqualTo(90);
            assertThat(puesta.getFechaGarantiaHasta()).isNull();
            assertThat(puesta.getGarantiaNota()).isEqualTo("No cubre humedad");

            hastaLista(o);
            OrdenServicioResponseDto entregada = service.entregar(o, entrega(1), "abigail");

            assertThat(entregada.getDiasGarantia()).isEqualTo(90);                       // no los 30 de la pantalla
            assertThat(entregada.getFechaGarantiaHasta()).isEqualTo(LocalDate.now().plusDays(90));
            assertThat(service.consultaPublica("OS-000001", "0001").getGarantiaNota()).isEqualTo("No cubre humedad");
        }

        @Test
        @DisplayName("en una orden entregada cuenta desde la entrega y ya solo la cambia un administrador o el técnico encargado")
        void despuesDeEntregar() {
            mServicio.setDiasGarantia(null);
            int o = orden(linea("SRV-000001", null, null, null));
            hastaLista(o);
            service.entregar(o, entrega(1), "abigail");
            ordenes.get(o).setFechaEntrega(LocalDateTime.now().minusDays(10));

            OrdenServicioResponseDto r = service.ponerGarantia(o, garantia(30, null), "juan.perez");

            assertThat(r.getFechaGarantiaHasta()).isEqualTo(LocalDate.now().plusDays(20));
            assertThatThrownBy(() -> service.ponerGarantia(o, garantia(365, null), "juan.perez"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("ya se llevó");
            assertThatThrownBy(() -> service.quitarGarantia(o, "juan.perez"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("ya se llevó");
            assertThat(service.ponerGarantia(o, garantia(60, null), "luis.tecnico").getFechaGarantiaHasta())
                    .isEqualTo(LocalDate.now().plusDays(50));
        }

        @Test
        @DisplayName("al quitarla de una orden abierta se entrega sin garantía")
        void quitar() {
            int o = orden(linea("SRV-000001", null, null, null));
            service.ponerGarantia(o, garantia(7, "Solo la pantalla"), "juan.perez");

            OrdenServicioResponseDto r = service.quitarGarantia(o, "juan.perez");

            assertThat(r.getDiasGarantia()).isNull();
            assertThat(r.getGarantiaNota()).isNull();
            hastaLista(o);
            assertThat(service.entregar(o, entrega(1), "abigail").getDiasGarantia()).isNull();
        }

        @Test
        @DisplayName("solo la asignan su técnico, el técnico encargado o un administrador: ni el mostrador ni otro técnico")
        void soloElTecnico() {
            int o = orden(linea("SRV-000001", null, null, null));
            for (String quien : List.of("abigail", "yamilet", "guillermo", "ana.lopez")) {
                assertEstado(HttpStatus.FORBIDDEN, () -> service.ponerGarantia(o, garantia(30, null), quien));
                assertEstado(HttpStatus.FORBIDDEN, () -> service.quitarGarantia(o, quien));
            }
            assertThat(service.ponerGarantia(o, garantia(7, null), "juan.perez").getDiasGarantia()).isEqualTo(7);
            assertThat(service.ponerGarantia(o, garantia(15, null), "luis.tecnico").getDiasGarantia()).isEqualTo(15);
            assertThat(service.ponerGarantia(o, garantia(30, null), "root").getDiasGarantia()).isEqualTo(30);
        }

        @Test
        @DisplayName("no se pone en una orden cancelada")
        void rechazos() {
            int o = orden();
            CancelarOrdenRequestDto cancelar = new CancelarOrdenRequestDto();
            cancelar.setMotivo("El cliente ya no la quiere");
            service.cancelar(o, cancelar, "abigail");
            assertThatThrownBy(() -> service.ponerGarantia(o, garantia(30, null), "luis.tecnico"))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("cancelada");
        }

        @Test
        @DisplayName("las vigentes se buscan por IMEI o teléfono; sin datos suficientes no se consulta")
        void vigentes() {
            assertThat(service.garantiasVigentes("123", "  ")).isEmpty();
            verify(ordenRepository, never()).enGarantia(any(), any(), any());

            int o = orden(linea("SRV-000001", null, null, null));
            ordenes.get(o).setImei("356789012345678");
            service.ponerGarantia(o, garantia(30, "Solo pantalla"), "juan.perez");
            when(ordenRepository.enGarantia(any(), eq("356789012345678"), eq("7571200001")))
                    .thenReturn(List.of(ordenes.get(o)));

            List<GarantiaVigenteDto> r = service.garantiasVigentes("757-120-0001", "356789012345678");

            assertThat(r).hasSize(1);
            assertThat(r.get(0).mismoEquipo()).isTrue();
            assertThat(r.get(0).nota()).isEqualTo("Solo pantalla");
        }
    }
}
