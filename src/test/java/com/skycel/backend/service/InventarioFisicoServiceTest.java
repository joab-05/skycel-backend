package com.skycel.backend.service;

import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Pruebas unitarias del inventario físico por secciones (sin Spring ni base de datos). */
@ExtendWith(MockitoExtension.class)
class InventarioFisicoServiceTest {

    @Mock private InventarioAuditoriaRepository auditoriaRepository;
    @Mock private InventarioAuditoriaDetalleRepository detalleRepository;
    @Mock private ProductoRepository productoRepository;
    @Mock private TiendaRepository tiendaRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private MovimientoInventarioService movimientoInventarioService;
    @Mock private InventarioAuditoriaUnidadRepository unidadRepository;
    @Mock private ProductoImeiRepository imeiRepository;
    @Mock private NotificacionService notificacionService;
    @Mock private PermisoService permisoService;
    @Mock private CategoriaRepository categoriaRepository;
    @Mock private MovimientoInventarioRepository movimientoInventarioRepository;

    @InjectMocks
    private InventarioFisicoService service;

    private Tienda zocalo;
    private Usuario admin, encargadoZocalo, encargadoOtra;

    @BeforeEach
    void setUp() {
        zocalo = Tienda.builder().codti(2).nombre("Zócalo").build();
        admin = Usuario.builder().idusuario(1).username("admin").nombreCompleto("Admin").rol(Rol.ADMIN).build();
        encargadoZocalo = Usuario.builder().idusuario(2).username("enc2").nombreCompleto("Encargado Zócalo").rol(Rol.ENCARGADO_TIENDA).tienda(zocalo).build();
        Tienda otra = Tienda.builder().codti(9).nombre("Otra").build();
        encargadoOtra = Usuario.builder().idusuario(3).username("enc9").nombreCompleto("Encargado Otra").rol(Rol.ENCARGADO_TIENDA).tienda(otra).build();

        lenient().when(usuarioRepository.findByUsername("admin")).thenReturn(Optional.of(admin));
        lenient().when(usuarioRepository.findByUsername("enc2")).thenReturn(Optional.of(encargadoZocalo));
        lenient().when(usuarioRepository.findByUsername("enc9")).thenReturn(Optional.of(encargadoOtra));
        lenient().when(tiendaRepository.findById(2)).thenReturn(Optional.of(zocalo));
        // solo el administrador confirma; el encargado cuenta
        lenient().when(permisoService.tiene(any(Rol.class), anyString())).thenAnswer(inv ->
                inv.getArgument(0) == Rol.ADMIN || inv.getArgument(0) == Rol.ROOT);
        lenient().when(auditoriaRepository.save(any(InventarioAuditoria.class))).thenAnswer(inv -> {
            InventarioAuditoria a = inv.getArgument(0);
            if (a.getIdinventario() == null) a.setIdinventario(100);
            return a;
        });
        lenient().when(detalleRepository.save(any(InventarioAuditoriaDetalle.class))).thenAnswer(inv -> {
            InventarioAuditoriaDetalle d = inv.getArgument(0);
            if (d.getIddetalleInv() == null) d.setIddetalleInv(500);
            return d;
        });
    }

    private InventarioAuditoria auditoriaAbierta() {
        return InventarioAuditoria.builder()
                .idinventario(10).tienda(zocalo).usuarioAuditor(admin).usuarioEncargadoTienda(encargadoZocalo)
                .estado(InventarioFisicoService.ESTADO_ABIERTO).totalFaltantes(0).totalSobrantes(0).build();
    }

    private Producto accesorio(String codpro, BigDecimal stock) {
        ProductoMaster master = ProductoMaster.builder().idprodmaster(1).tipo(TipoProducto.ACCESORIO).nombreBase("Cable USB-C").build();
        Seccion seccion = Seccion.builder().idseccion((short) 1).nombre("Accesorios").tienda(zocalo).build();
        return Producto.builder().idproducto(50).codpro(codpro).tienda(zocalo).productoMaster(master).stock(stock).seccion(seccion).build();
    }

    // ── Antes de enviar: movimientos durante el conteo ───────────────────────

    private MovimientoInventario mov(Producto p, String tipo, String cantidad) {
        return MovimientoInventario.builder().producto(p).codti(2).tipo(tipo).cantidad(new BigDecimal(cantidad))
                .stockAntes(BigDecimal.TEN).stockDespues(BigDecimal.TEN).build();
    }

    @Test
    @DisplayName("revisión previa: avisa de lo vendido y de lo que llegó, y marca lo que llegó y no se ha contado")
    void revisionPrevia() {
        InventarioAuditoria a = auditoriaAbierta();
        a.setFechaInicio(java.time.LocalDateTime.now().minusHours(2));
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        Producto contado = accesorio("ACC-000001", new BigDecimal("8"));
        Producto sinContar = accesorio("ACC-000002", new BigDecimal("5"));
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder().inventarioAuditoria(a).codpro("ACC-000001")
                .seccion(contado.getSeccion()).conteo((short) 8).stockSistema((short) 10).estado((byte) 0).build();
        when(detalleRepository.findByInventarioAuditoria_IdinventarioOrderByIddetalleInvAsc(10)).thenReturn(List.of(d));
        when(movimientoInventarioRepository.buscar(eq(2), any(), any(), isNull())).thenReturn(List.of(
                mov(contado, "VENTA", "-2"),
                mov(sinContar, "TRASPASO_ENTRADA", "3"),
                mov(contado, "CORTE", "5")));   // el corte no cuenta como movimiento

        Map<String, Object> r = service.revisionPrevia(10, "enc2");

        assertThat(r.get("hayMovimientos")).isEqualTo(true);
        assertThat(r.get("recibidosSinContar")).isEqualTo(1L);
        List<Map<String, Object>> filas = (List<Map<String, Object>>) r.get("articulos");
        assertThat(filas).hasSize(2);
        assertThat(filas.get(0).get("codpro")).isEqualTo("ACC-000002");   // lo urgente va primero
        assertThat(filas.get(0).get("recibidoSinContar")).isEqualTo(true);
        assertThat((String) filas.get(0).get("aviso")).contains("no se ha contado").contains("deben estar en físico");
        assertThat(filas.get(1).get("vendidas")).isEqualTo(2);
        assertThat(filas.get(1).get("recibidoSinContar")).isEqualTo(false);
    }

    @Test
    @DisplayName("revisión previa sin movimientos: nada que avisar")
    void revisionPreviaSinMovimientos() {
        InventarioAuditoria a = auditoriaAbierta();
        a.setFechaInicio(java.time.LocalDateTime.now().minusHours(1));
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioOrderByIddetalleInvAsc(10)).thenReturn(List.of());
        when(movimientoInventarioRepository.buscar(eq(2), any(), any(), isNull())).thenReturn(List.of());

        Map<String, Object> r = service.revisionPrevia(10, "enc2");

        assertThat(r.get("hayMovimientos")).isEqualTo(false);
        assertThat((List<?>) r.get("articulos")).isEmpty();
    }

    // ── Aperturar ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("aperturar: crea la auditoría en estado ABIERTO")
    void aperturar_creaAbierta() {
        when(auditoriaRepository.findFirstByTienda_CodtiAndEstadoInOrderByFechaInicioDesc(eq2(2), any())).thenReturn(Optional.empty());

        Map<String, Object> r = service.abrir(2, null, "admin");

        assertThat(r.get("estado")).isEqualTo(InventarioFisicoService.ESTADO_ABIERTO);
        assertThat(r.get("codti")).isEqualTo(2);
    }

    @Test
    @DisplayName("aperturar: si ya hay una en curso para la sucursal -> 409")
    void aperturar_yaHayEnCurso_lanza409() {
        when(auditoriaRepository.findFirstByTienda_CodtiAndEstadoInOrderByFechaInicioDesc(eq2(2), any()))
                .thenReturn(Optional.of(auditoriaAbierta()));

        assertThatThrownBy(() -> service.abrir(2, null, "admin"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    @DisplayName("aperturar: un encargado de otra sucursal -> 403")
    void aperturar_encargadoOtraSucursal_lanza403() {
        assertThatThrownBy(() -> service.abrir(2, null, "enc9"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    // ── Alcance por categorías ───────────────────────────────────────────────

    private Categoria micas() {
        Categoria accesorios = Categoria.builder().idcat((short) 1).nombre("Accesorios").build();
        return Categoria.builder().idcat((short) 7).nombre("Micas").categoriaSuperior(accesorios).build();
    }

    private InventarioAuditoria auditoriaSoloMicas() {
        InventarioAuditoria a = auditoriaAbierta();
        a.setAlcance("7");
        lenient().when(categoriaRepository.findById((short) 7)).thenReturn(Optional.of(micas()));
        return a;
    }

    private Producto accesorioDe(String codpro, Categoria categoria, BigDecimal stock, Seccion seccion) {
        ProductoMaster master = ProductoMaster.builder().idprodmaster(9).tipo(TipoProducto.ACCESORIO).nombreBase("Mica " + codpro)
                .categoria(categoria).build();
        return Producto.builder().idproducto(60).codpro(codpro).tienda(zocalo).productoMaster(master).stock(stock).seccion(seccion).build();
    }

    @Test
    @DisplayName("aperturar con categorías: guarda el alcance (solo micas, solo equipos...)")
    void aperturar_conAlcance() {
        when(auditoriaRepository.findFirstByTienda_CodtiAndEstadoInOrderByFechaInicioDesc(eq2(2), any())).thenReturn(Optional.empty());
        when(categoriaRepository.findById((short) 7)).thenReturn(Optional.of(micas()));

        Map<String, Object> r = service.abrir(2, null, List.of((short) 7), "admin");

        assertThat(r.get("alcance")).isEqualTo("Micas");
    }

    @Test
    @DisplayName("aperturar con una categoría que no existe: 400")
    void aperturar_categoriaInexistente() {
        when(auditoriaRepository.findFirstByTienda_CodtiAndEstadoInOrderByFechaInicioDesc(eq2(2), any())).thenReturn(Optional.empty());
        when(categoriaRepository.findById((short) 99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.abrir(2, null, List.of((short) 99), "admin"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no existe");
    }

    @Test
    @DisplayName("aperturar con una categoría de servicios: 400 (no tienen conteo físico)")
    void aperturar_conServicios() {
        when(auditoriaRepository.findFirstByTienda_CodtiAndEstadoInOrderByFechaInicioDesc(eq2(2), any())).thenReturn(Optional.empty());
        Categoria servicios = Categoria.builder().idcat((short) 20).nombre("Servicios").tipo(TipoProducto.SERVICIO).build();
        Categoria cambio = Categoria.builder().idcat((short) 21).nombre("Cambio de pantalla").categoriaSuperior(servicios).build();
        when(categoriaRepository.findById((short) 21)).thenReturn(Optional.of(cambio));

        assertThatThrownBy(() -> service.abrir(2, null, List.of((short) 21), "admin"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("servicios");
    }

    @Test
    @DisplayName("escanear con alcance: un artículo de otra categoría se rechaza (400)")
    void escanear_fueraDelAlcance() {
        InventarioAuditoria soloMicas = auditoriaSoloMicas();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(soloMicas));
        Categoria cargadores = Categoria.builder().idcat((short) 8).nombre("Cargadores").build();
        when(productoRepository.findByCodproAndTienda_Codti("CAR-1", 2)).thenReturn(Optional.of(accesorioDe("CAR-1", cargadores, BigDecimal.TEN, null)));

        assertThatThrownBy(() -> service.escanear(10, "CAR-1", null, "admin"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no pertenece").hasMessageContaining("Micas");
    }

    @Test
    @DisplayName("escanear con alcance: un artículo de la categoría se cuenta aunque no tenga sección")
    void escanear_dentroDelAlcance_sinSeccion() {
        InventarioAuditoria soloMicas = auditoriaSoloMicas();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(soloMicas));
        when(productoRepository.findByCodproAndTienda_Codti("MIC-1", 2)).thenReturn(Optional.of(accesorioDe("MIC-1", micas(), new BigDecimal("4"), null)));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioAndCodpro(10, "MIC-1")).thenReturn(Optional.empty());

        Map<String, Object> r = service.escanear(10, "MIC-1", null, "admin");

        assertThat(r.get("conteo")).isEqualTo((short) 1);
    }

    @Test
    @DisplayName("un lector con otro teclado manda el guion como apóstrofo: MIC'000002 se cuenta como MIC-000002")
    void escanear_guionComoApostrofo() {
        InventarioAuditoria soloMicas = auditoriaSoloMicas();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(soloMicas));
        when(productoRepository.findByCodproAndTienda_Codti("MIC-000002", 2)).thenReturn(Optional.of(accesorioDe("MIC-000002", micas(), new BigDecimal("4"), null)));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioAndCodpro(10, "MIC-000002")).thenReturn(Optional.empty());

        Map<String, Object> r = service.escanear(10, "MIC'000002", null, "admin");

        assertThat(r.get("conteo")).isEqualTo((short) 1);
    }

    @Test
    @DisplayName("cerrarConteo con alcance: lo que hay en esas categorías y no se contó queda en 0; lo de otras categorías no se toca")
    void cerrarConteo_conAlcance() {
        InventarioAuditoria a = auditoriaSoloMicas();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioOrderByIddetalleInvAsc(10)).thenReturn(new java.util.ArrayList<>());
        Categoria cargadores = Categoria.builder().idcat((short) 8).nombre("Cargadores").build();
        when(productoRepository.findByTienda_CodtiAndActivoTrue(2)).thenReturn(List.of(
                accesorioDe("MIC-1", micas(), new BigDecimal("4"), null),
                accesorioDe("CAR-1", cargadores, new BigDecimal("6"), null)));
        when(imeiRepository.deLaSucursal(eq(2), any())).thenReturn(List.of());

        Map<String, Object> r = service.cerrarConteo(10, "admin");

        assertThat(r.get("totalFaltantes")).isEqualTo(1);
        org.mockito.ArgumentCaptor<InventarioAuditoriaDetalle> cap = org.mockito.ArgumentCaptor.forClass(InventarioAuditoriaDetalle.class);
        verify(detalleRepository, atLeastOnce()).save(cap.capture());
        assertThat(cap.getAllValues()).extracting(InventarioAuditoriaDetalle::getCodpro).containsExactly("MIC-1");
    }

    // ── Escanear ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("escanear: primera vez crea el detalle con el stock del sistema como snapshot")
    void escanear_primeraVez_creaDetalle() {
        InventarioAuditoria a = auditoriaAbierta();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(productoRepository.findByCodproAndTienda_Codti("ACC-001", 2)).thenReturn(Optional.of(accesorio("ACC-001", new BigDecimal("5"))));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioAndCodpro(10, "ACC-001")).thenReturn(Optional.empty());

        Map<String, Object> r = service.escanear(10, "ACC-001", null, "admin");

        assertThat(r.get("conteo")).isEqualTo((short) 1);
        // conteo ciego: mientras se cuenta no se entrega lo que dice el sistema ni la diferencia
        assertThat(r.get("stockSistema")).isNull();
        assertThat(r.get("diferencia")).isNull();
    }

    @Test
    @DisplayName("escanear un IMEI: cuenta el equipo en su artículo (stock del sistema = disponibles de la sucursal) y no se cuenta dos veces")
    void escanear_equipo() {
        InventarioAuditoria a = auditoriaAbierta();
        ProductoMaster celular = ProductoMaster.builder().idprodmaster(7).tipo(TipoProducto.CELULAR).nombreBase("Celular A15").build();
        ProductoImei u = ProductoImei.builder().imei("350000000000011").productoMaster(celular).tienda(zocalo).estado("DISPONIBLE").build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(imeiRepository.findByImei("350000000000011")).thenReturn(Optional.of(u));
        when(imeiRepository.countByProductoMaster_IdprodmasterAndTienda_CodtiAndEstado(7, 2, "DISPONIBLE")).thenReturn(3L);

        Map<String, Object> r = service.escanear(10, "350000000000011", null, "enc2");

        assertThat(r.get("conteo")).isEqualTo((short) 1);
        assertThat(r.get("stockSistema")).isNull();
        assertThat(r.get("enSistema")).isEqualTo(true);
        verify(unidadRepository).save(any(InventarioAuditoriaUnidad.class));

        when(unidadRepository.findByInventarioAuditoria_IdinventarioAndImei(10, "350000000000011"))
                .thenReturn(Optional.of(InventarioAuditoriaUnidad.builder().imei("350000000000011").build()));
        assertThatThrownBy(() -> service.escanear(10, "350000000000011", null, "enc2"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    @DisplayName("escanear: un código que no es producto ni IMEI -> 404")
    void escanear_noExiste() {
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(auditoriaAbierta()));

        assertThatThrownBy(() -> service.escanear(10, "NOEXISTE", null, "enc2"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    @DisplayName("escanear: si ya se había escaneado, acumula el conteo")
    void escanear_yaExiste_acumula() {
        InventarioAuditoria a = auditoriaAbierta();
        InventarioAuditoriaDetalle existente = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 3).stockSistema((short) 5)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(productoRepository.findByCodproAndTienda_Codti("ACC-001", 2)).thenReturn(Optional.of(accesorio("ACC-001", new BigDecimal("5"))));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioAndCodpro(10, "ACC-001")).thenReturn(Optional.of(existente));

        Map<String, Object> r = service.escanear(10, "ACC-001", 2, "admin");

        assertThat(r.get("conteo")).isEqualTo((short) 5);
        assertThat(r.get("diferencia")).isNull();
    }

    @Test
    @DisplayName("escanear: un artículo sin sección asignada -> 400 con mensaje claro (en vez de tronar por la columna NOT NULL)")
    void escanear_sinSeccion_lanza400() {
        InventarioAuditoria a = auditoriaAbierta();
        Producto sinSeccion = accesorio("ACC-002", new BigDecimal("3"));
        sinSeccion.setSeccion(null);
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(productoRepository.findByCodproAndTienda_Codti("ACC-002", 2)).thenReturn(Optional.of(sinSeccion));

        assertThatThrownBy(() -> service.escanear(10, "ACC-002", null, "admin"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        verifyNoInteractions(detalleRepository);
    }

    @Test
    @DisplayName("escanear: si la auditoría ya no está ABIERTA -> 400")
    void escanear_noAbierta_lanza400() {
        InventarioAuditoria a = auditoriaAbierta();
        a.setEstado(InventarioFisicoService.ESTADO_EN_REVISION);
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));

        assertThatThrownBy(() -> service.escanear(10, "ACC-001", null, "admin"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        verifyNoInteractions(productoRepository);
    }

    // ── Cerrar conteo / resolver / finalizar ────────────────────────────────

    @Test
    @DisplayName("cerrarConteo: pasa de ABIERTO a EN REVISIÓN, avisa a los administradores y no toca las existencias")
    void cerrarConteo_cambiaEstado() {
        InventarioAuditoria a = auditoriaAbierta();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioOrderByIddetalleInvAsc(10)).thenReturn(List.of());

        Map<String, Object> r = service.cerrarConteo(10, "admin");

        assertThat(r.get("estado")).isEqualTo(InventarioFisicoService.ESTADO_EN_REVISION);
        verify(notificacionService).notificarRol(eq(Rol.ADMIN), eq("INVENTARIO_REVISION"), anyString(), anyString());
        verifyNoInteractions(movimientoInventarioService);
    }

    @Test
    @DisplayName("cerrarConteo: lo que no se escaneó en las secciones contadas queda en 0 (faltante)")
    void cerrarConteo_agregaLoQueNoSeEncontro() {
        InventarioAuditoria a = auditoriaAbierta();
        Producto contado = accesorio("ACC-001", new BigDecimal("5"));
        Producto noEncontrado = accesorio("ACC-009", new BigDecimal("3"));
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder().iddetalleInv(500).inventarioAuditoria(a)
                .seccion(contado.getSeccion()).codpro("ACC-001").conteo((short) 5).stockSistema((short) 5)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioOrderByIddetalleInvAsc(10)).thenReturn(List.of(d));
        when(productoRepository.findByTienda_CodtiAndSeccion_IdseccionAndActivoTrue(2, (short) 1)).thenReturn(List.of(contado, noEncontrado));

        Map<String, Object> r = service.cerrarConteo(10, "enc2");

        assertThat(r.get("totalFaltantes")).isEqualTo(1);
        assertThat(r.get("totalArticulos")).isEqualTo(2);
    }

    private InventarioAuditoria auditoriaCatalogando() {
        InventarioAuditoria a = auditoriaAbierta();
        a.setEstado(InventarioFisicoService.ESTADO_CATALOGANDO);
        return a;
    }

    @Test
    @DisplayName("resolverDetalle: AJUSTAR solo deja la decisión; las existencias no cambian hasta cerrar el inventario")
    void resolverDetalle_ajustar_soloDecide() {
        InventarioAuditoria a = auditoriaCatalogando();
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 8).stockSistema((short) 5)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findById(500)).thenReturn(Optional.of(d));

        Map<String, Object> r = service.resolverDetalle(10, 500, "AJUSTAR", null, "admin");

        assertThat(r.get("estado")).isEqualTo(InventarioFisicoService.DETALLE_AJUSTADO);
        verifyNoInteractions(movimientoInventarioService);
        verifyNoInteractions(productoRepository);
    }

    @Test
    @DisplayName("resolverDetalle: un encargado no decide los ajustes -> 403")
    void resolverDetalle_encargado_lanza403() {
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(auditoriaCatalogando()));
        assertThatThrownBy(() -> service.resolverDetalle(10, 500, "AJUSTAR", null, "enc2"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    @DisplayName("resolverDetalle: un equipo que sobra no se puede ajustar (no se sabe su costo ni precio): solo justificar")
    void resolverDetalle_equipoSobrante() {
        InventarioAuditoria a = auditoriaCatalogando();
        ProductoMaster celular = ProductoMaster.builder().idprodmaster(7).tipo(TipoProducto.CELULAR).nombreBase("Celular A15").build();
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder().iddetalleInv(500).inventarioAuditoria(a)
                .productoMaster(celular).codpro("EQ7").conteo((short) 4).stockSistema((short) 3)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findById(500)).thenReturn(Optional.of(d));

        assertThatThrownBy(() -> service.resolverDetalle(10, 500, "AJUSTAR", null, "admin"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThat(service.resolverDetalle(10, 500, "JUSTIFICAR", "Llegó sin registrar", "admin").get("estado"))
                .isEqualTo(InventarioFisicoService.DETALLE_JUSTIFICADO);
    }

    @Test
    @DisplayName("corregirConteoRevision: guarda lo que contó el encargado, quién corrigió y por qué, y borra la decisión previa")
    void corregirConteoRevision_dejaHuella() {
        InventarioAuditoria a = auditoriaCatalogando();
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 8).stockSistema((short) 10)
                .estado(InventarioFisicoService.DETALLE_JUSTIFICADO).motivo("x").build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findById(500)).thenReturn(Optional.of(d));

        Map<String, Object> r = service.corregirConteoRevision(10, 500, 9, "Faltó contar un cable", "admin");

        assertThat(d.getConteo()).isEqualTo((short) 9);
        assertThat(d.getConteoOriginal()).isEqualTo((short) 8);
        assertThat(d.getCorreccionPor()).isEqualTo("admin");
        assertThat(d.getEstado()).isEqualTo(InventarioFisicoService.DETALLE_PENDIENTE);
        assertThat(d.getMotivo()).isNull();
        assertThat(r.get("conteoOriginal")).isEqualTo((short) 8);

        service.corregirConteoRevision(10, 500, 10, "Era uno más", "admin");
        assertThat(d.getConteoOriginal()).isEqualTo((short) 8);   // sigue siendo lo que contó el encargado
        assertThat(d.getCorreccionMotivo()).isEqualTo("Faltó contar un cable | Era uno más");
    }

    @Test
    @DisplayName("corregirConteoRevision: la cantidad corregida es lo que hay ahora y se compara con las existencias de hoy (no se cuentan dos veces las ventas)")
    void corregirConteoRevision_comparaConLoDeHoy() {
        InventarioAuditoria a = auditoriaCatalogando();
        // se escaneó con 5 en el sistema y se contaron 3; luego se vendieron 2 (hoy el sistema tiene 3) y en físico queda 1
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 3).stockSistema((short) 5)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findById(500)).thenReturn(Optional.of(d));
        when(productoRepository.findByCodproAndTienda_Codti("ACC-001", 2)).thenReturn(Optional.of(accesorioDe("ACC-001", micas(), new BigDecimal("3"), null)));

        Map<String, Object> r = service.corregirConteoRevision(10, 500, 1, "Se vendieron 2 y en físico queda 1", "admin");

        assertThat(d.getStockSistema()).isEqualTo((short) 3);
        assertThat(r.get("diferencia")).isEqualTo(-2);   // los 2 que faltaban, no -4
    }

    @Test
    @DisplayName("corregirConteoRevision con la misma cantidad: si el sistema cambió desde que se escaneó se confirma y se compara con lo de hoy; si no cambió, se rechaza")
    void corregirConteoRevision_mismaCantidadConfirma() {
        InventarioAuditoria a = auditoriaCatalogando();
        // se contaron 8 con 9 en el sistema; luego se vendió 1 (hoy 8) y en físico hay 8
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 8).stockSistema((short) 9)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findById(500)).thenReturn(Optional.of(d));
        when(productoRepository.findByCodproAndTienda_Codti("ACC-001", 2)).thenReturn(Optional.of(accesorioDe("ACC-001", micas(), new BigDecimal("8"), null)));

        Map<String, Object> r = service.corregirConteoRevision(10, 500, 8, "Recontado en físico: hay 8", "admin");

        assertThat(d.getStockSistema()).isEqualTo((short) 8);
        assertThat(r.get("diferencia")).isEqualTo(0);
        assertThat(d.getConteoOriginal()).isNull();   // no cambió lo contado
        assertThat(d.getCorreccionMotivo()).contains("Confirmado en físico");

        // ya está al día: repetirlo no tiene nada que actualizar
        assertThatThrownBy(() -> service.corregirConteoRevision(10, 500, 8, "otra vez", "admin"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    @DisplayName("actualizarSistemaRevision: una cantidad ya corregida toma las existencias de hoy y borra la decisión; un conteo sin corregir se rechaza")
    void actualizarSistemaRevision() {
        InventarioAuditoria a = auditoriaCatalogando();
        InventarioAuditoriaDetalle corregido = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 1).conteoOriginal((short) 3).stockSistema((short) 5)
                .estado(InventarioFisicoService.DETALLE_AJUSTADO).build();
        InventarioAuditoriaDetalle sinCorregir = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(501).inventarioAuditoria(a).codpro("ACC-002").conteo((short) 3).stockSistema((short) 5)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findById(500)).thenReturn(Optional.of(corregido));
        lenient().when(detalleRepository.findById(501)).thenReturn(Optional.of(sinCorregir));
        lenient().when(productoRepository.findByCodproAndTienda_Codti("ACC-001", 2)).thenReturn(Optional.of(accesorioDe("ACC-001", micas(), new BigDecimal("3"), null)));

        Map<String, Object> r = service.actualizarSistemaRevision(10, 500, "admin");

        assertThat(corregido.getStockSistema()).isEqualTo((short) 3);
        assertThat(corregido.getEstado()).isEqualTo(InventarioFisicoService.DETALLE_PENDIENTE);
        assertThat(r.get("diferencia")).isEqualTo(-2);
        assertThatThrownBy(() -> service.actualizarSistemaRevision(10, 501, "admin"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(sinCorregir.getStockSistema()).isEqualTo((short) 5);
    }

    @Test
    @DisplayName("corregirConteoRevision: el motivo es opcional (queda quién corrigió y lo que contó el encargado) y solo lo hace quien confirma")
    void corregirConteoRevision_validaciones() {
        InventarioAuditoria a = auditoriaCatalogando();
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 8).stockSistema((short) 10)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        lenient().when(detalleRepository.findById(500)).thenReturn(Optional.of(d));

        assertThatThrownBy(() -> service.corregirConteoRevision(10, 500, 9, "Motivo", "enc2"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThat(d.getConteo()).isEqualTo((short) 8);

        service.corregirConteoRevision(10, 500, 9, null, "admin");   // sin motivo

        assertThat(d.getConteo()).isEqualTo((short) 9);
        assertThat(d.getConteoOriginal()).isEqualTo((short) 8);
        assertThat(d.getCorreccionPor()).isEqualTo("admin");
        assertThat(d.getCorreccionMotivo()).isNull();
    }

    @Test
    @DisplayName("corregirEquipoRevision: marcar que un IMEI no estaba lo quita del conteo; marcar que sí estaba lo suma")
    void corregirEquipoRevision_quitaYSuma() {
        InventarioAuditoria a = auditoriaCatalogando();
        ProductoMaster celular = ProductoMaster.builder().idprodmaster(7).tipo(TipoProducto.CELULAR).nombreBase("Celular A15").build();
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder().iddetalleInv(500).inventarioAuditoria(a)
                .productoMaster(celular).codpro("EQ7").conteo((short) 2).stockSistema((short) 3)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        InventarioAuditoriaUnidad contada = InventarioAuditoriaUnidad.builder().imei("350000000000011").productoMaster(celular).enSistema(true).build();
        ProductoImei faltante = ProductoImei.builder().imei("350000000000022").productoMaster(celular).tienda(zocalo).estado("DISPONIBLE").build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioAndCodpro(10, "EQ7")).thenReturn(Optional.of(d));
        when(unidadRepository.findByInventarioAuditoria_IdinventarioAndImei(10, "350000000000011")).thenReturn(Optional.of(contada));
        when(imeiRepository.findByImei("350000000000022")).thenReturn(Optional.of(faltante));

        service.corregirEquipoRevision(10, "350000000000011", false, "No estaba, era otro modelo", "admin");
        assertThat(d.getConteo()).isEqualTo((short) 1);
        verify(unidadRepository).delete(contada);

        service.corregirEquipoRevision(10, "350000000000022", true, "Estaba en el mostrador", "admin");
        assertThat(d.getConteo()).isEqualTo((short) 2);
        assertThat(d.getConteoOriginal()).isEqualTo((short) 2);
        verify(unidadRepository).save(any(InventarioAuditoriaUnidad.class));
    }

    @Test
    @DisplayName("un equipo que llegó después de la foto del inicio y se marca «sí estaba»: el Sistema se pone al día y ya no sobra uno")
    void equipoEncontradoPoneAlDiaElSistema() {
        InventarioAuditoria a = auditoriaCatalogando();
        ProductoMaster celular = ProductoMaster.builder().idprodmaster(7).tipo(TipoProducto.CELULAR).nombreBase("Celular A57").build();
        // la foto del inicio decía 1; después llegó otro por traspaso (hoy hay 2 disponibles); se escaneó uno
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder().iddetalleInv(500).inventarioAuditoria(a)
                .productoMaster(celular).codpro("EQ7").conteo((short) 1).stockSistema((short) 1)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        ProductoImei llegado = ProductoImei.builder().imei("350000000000033").productoMaster(celular).tienda(zocalo).estado("DISPONIBLE").build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioAndCodpro(10, "EQ7")).thenReturn(Optional.of(d));
        when(imeiRepository.findByImei("350000000000033")).thenReturn(Optional.of(llegado));
        when(imeiRepository.countByProductoMaster_IdprodmasterAndTienda_CodtiAndEstado(7, 2, "DISPONIBLE")).thenReturn(2L);

        service.corregirEquipoRevision(10, "350000000000033", true, null, "admin");

        assertThat(d.getConteo()).isEqualTo((short) 2);
        assertThat(d.getStockSistema()).isEqualTo((short) 2);              // 2 contados contra 2 en el sistema: cuadra
    }

    @Test
    @DisplayName("actualizarSistemaRevision también pone al día un equipo ya corregido (los disponibles de hoy)")
    void actualizarSistemaDeUnEquipo() {
        InventarioAuditoria a = auditoriaCatalogando();
        ProductoMaster celular = ProductoMaster.builder().idprodmaster(7).tipo(TipoProducto.CELULAR).nombreBase("Celular A57").build();
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder().iddetalleInv(500).inventarioAuditoria(a)
                .productoMaster(celular).codpro("EQ7").conteo((short) 2).conteoOriginal((short) 1).stockSistema((short) 1)
                .estado(InventarioFisicoService.DETALLE_JUSTIFICADO).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findById(500)).thenReturn(Optional.of(d));
        when(imeiRepository.countByProductoMaster_IdprodmasterAndTienda_CodtiAndEstado(7, 2, "DISPONIBLE")).thenReturn(2L);

        Map<String, Object> r = service.actualizarSistemaRevision(10, 500, "admin");

        assertThat(d.getStockSistema()).isEqualTo((short) 2);
        assertThat(d.getEstado()).isEqualTo(InventarioFisicoService.DETALLE_PENDIENTE);
        assertThat(r.get("stockActual")).isEqualTo((short) 2);
    }

    @Test
    @DisplayName("devolver: el administrador regresa el conteo al encargado y las decisiones se borran")
    void devolver_reabre() {
        InventarioAuditoria a = auditoriaCatalogando();
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder().iddetalleInv(500).inventarioAuditoria(a)
                .codpro("ACC-001").conteo((short) 8).stockSistema((short) 5).estado(InventarioFisicoService.DETALLE_AJUSTADO).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioOrderByIddetalleInvAsc(10)).thenReturn(List.of(d));

        Map<String, Object> r = service.devolver(10, "Falta la vitrina", "admin");

        assertThat(r.get("estado")).isEqualTo(InventarioFisicoService.ESTADO_ABIERTO);
        assertThat(d.getEstado()).isEqualTo(InventarioFisicoService.DETALLE_PENDIENTE);
        verify(notificacionService).notificarTienda(eq(2), eq("INVENTARIO_DEVUELTO"), contains("Falta la vitrina"), anyString());
    }

    @Test
    @DisplayName("resolverDetalle: JUSTIFICAR sin motivo se acepta (el motivo es opcional)")
    void resolverDetalle_justificarSinMotivo() {
        InventarioAuditoria a = auditoriaCatalogando();
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 8).stockSistema((short) 5)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findById(500)).thenReturn(Optional.of(d));

        service.resolverDetalle(10, 500, "JUSTIFICAR", "  ", "admin");

        assertThat(d.getEstado()).isEqualTo(InventarioFisicoService.DETALLE_JUSTIFICADO);
        assertThat(d.getMotivo()).isNull();
        verifyNoInteractions(movimientoInventarioService);
    }

    @Test
    @DisplayName("resolverDetalle: sin diferencia no hay nada que catalogar -> 400")
    void resolverDetalle_sinDiferencia_lanza400() {
        InventarioAuditoria a = auditoriaCatalogando();
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 5).stockSistema((short) 5)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findById(500)).thenReturn(Optional.of(d));

        assertThatThrownBy(() -> service.resolverDetalle(10, 500, "AJUSTAR", null, "admin"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    @DisplayName("finalizar: con diferencias pendientes por catalogar -> 400")
    void finalizar_conPendientes_lanza400() {
        InventarioAuditoria a = auditoriaCatalogando();
        InventarioAuditoriaDetalle pendiente = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 8).stockSistema((short) 5)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioOrderByIddetalleInvAsc(10)).thenReturn(List.of(pendiente));

        assertThatThrownBy(() -> service.finalizar(10, "admin"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    @DisplayName("finalizar: aplica a las existencias lo decidido como ajustar (la diferencia medida), justifica el resto y cierra")
    void finalizar_todoCatalogado_cierra() {
        InventarioAuditoria a = auditoriaCatalogando();
        InventarioAuditoriaDetalle faltante = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 3).stockSistema((short) 5)
                .estado(InventarioFisicoService.DETALLE_AJUSTADO).build();
        InventarioAuditoriaDetalle sobrante = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(501).inventarioAuditoria(a).codpro("ACC-002").conteo((short) 9).stockSistema((short) 6)
                .estado(InventarioFisicoService.DETALLE_JUSTIFICADO).build();
        InventarioAuditoriaDetalle sinDiferencia = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(502).inventarioAuditoria(a).codpro("ACC-003").conteo((short) 4).stockSistema((short) 4)
                .estado(InventarioFisicoService.DETALLE_PENDIENTE).build();
        Producto p = accesorio("ACC-001", new BigDecimal("4"));   // mientras tanto se vendió 1 pieza: el sistema ya dice 4
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioOrderByIddetalleInvAsc(10))
                .thenReturn(List.of(faltante, sobrante, sinDiferencia));
        when(productoRepository.findByCodproAndTienda_Codti("ACC-001", 2)).thenReturn(Optional.of(p));

        Map<String, Object> r = service.finalizar(10, "admin");

        assertThat(r.get("estado")).isEqualTo(InventarioFisicoService.ESTADO_FINALIZADO);
        assertThat(r.get("totalFaltantes")).isEqualTo(1);
        assertThat(r.get("totalSobrantes")).isEqualTo(1);
        assertThat(p.getStock()).isEqualByComparingTo("2");   // 4 − 2 (faltaban 2): se respeta la venta de mientras
        verify(movimientoInventarioService).registrar(eq(p), eq(new BigDecimal("4")), eq("AJUSTE"), anyString(), anyString());
        assertThat(a.getUsuarioConfirma()).isSameAs(admin);
    }

    @Test
    @DisplayName("finalizar: lo que ya salió durante el conteo no se descuenta otra vez: queda en 0 y se avisa")
    void finalizar_noDejaNegativos() {
        InventarioAuditoria a = auditoriaCatalogando();
        InventarioAuditoriaDetalle faltante = InventarioAuditoriaDetalle.builder()
                .iddetalleInv(500).inventarioAuditoria(a).codpro("ACC-001").conteo((short) 0).stockSistema((short) 2)
                .estado(InventarioFisicoService.DETALLE_AJUSTADO).build();
        Producto p = accesorio("ACC-001", new BigDecimal("1"));   // contaron 0 de 2 y mientras tanto salió 1
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioOrderByIddetalleInvAsc(10)).thenReturn(List.of(faltante));
        when(productoRepository.findByCodproAndTienda_Codti("ACC-001", 2)).thenReturn(Optional.of(p));

        service.finalizar(10, "admin");

        assertThat(p.getStock()).isEqualByComparingTo("0");
        verify(notificacionService).notificarAdministradores(eq("INVENTARIO_SIN_EXISTENCIA"),
                org.mockito.ArgumentMatchers.contains("Cable USB-C (ACC-001)"), eq("#/inventario-fisico"));
    }

    @Test
    @DisplayName("finalizar: los equipos disponibles que no se escanearon se dan de baja")
    void finalizar_equiposFaltantesSeDanDeBaja() {
        InventarioAuditoria a = auditoriaCatalogando();
        ProductoMaster celular = ProductoMaster.builder().idprodmaster(7).tipo(TipoProducto.CELULAR).nombreBase("Celular A15").build();
        InventarioAuditoriaDetalle d = InventarioAuditoriaDetalle.builder().iddetalleInv(500).inventarioAuditoria(a)
                .productoMaster(celular).codpro("EQ7").conteo((short) 1).stockSistema((short) 2)
                .estado(InventarioFisicoService.DETALLE_AJUSTADO).build();
        ProductoImei encontrado = ProductoImei.builder().imei("350000000000011").productoMaster(celular).tienda(zocalo).estado("DISPONIBLE").build();
        ProductoImei perdido = ProductoImei.builder().imei("350000000000029").productoMaster(celular).tienda(zocalo).estado("DISPONIBLE").build();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(a));
        when(detalleRepository.findByInventarioAuditoria_IdinventarioOrderByIddetalleInvAsc(10)).thenReturn(List.of(d));
        when(unidadRepository.findByInventarioAuditoria_IdinventarioOrderByIdAsc(10)).thenReturn(List.of(
                InventarioAuditoriaUnidad.builder().imei("350000000000011").productoMaster(celular).enSistema(true).build()));
        when(imeiRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndEstado(7, 2, "DISPONIBLE")).thenReturn(List.of(encontrado, perdido));

        service.finalizar(10, "admin");

        assertThat(encontrado.getEstado()).isEqualTo("DISPONIBLE");
        assertThat(perdido.getEstado()).isEqualTo("DEBAJA");
        verify(movimientoInventarioService).registrarEquipo(eq(perdido), eq(-1), eq("AJUSTE"), anyString(), anyString());
    }

    @Test
    @DisplayName("finalizar: un encargado no cierra el inventario -> 403")
    void finalizar_encargado_lanza403() {
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(auditoriaCatalogando()));
        assertThatThrownBy(() -> service.finalizar(10, "enc2"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    @DisplayName("cancelar: el encargado cancela mientras cuenta; en revisión solo quien lo confirma")
    void cancelar() {
        InventarioAuditoria abierta = auditoriaAbierta();
        when(auditoriaRepository.findById(10)).thenReturn(Optional.of(abierta));
        assertThat(service.cancelar(10, "enc2").get("estado")).isEqualTo(InventarioFisicoService.ESTADO_CANCELADO);

        InventarioAuditoria enRevision = auditoriaCatalogando();
        when(auditoriaRepository.findById(11)).thenReturn(Optional.of(enRevision));
        assertThatThrownBy(() -> service.cancelar(11, "enc2"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThat(service.cancelar(11, "admin").get("estado")).isEqualTo(InventarioFisicoService.ESTADO_CANCELADO);
    }

    @Test
    @DisplayName("detalle: cada diferencia se valora al costo y a precio de venta; el encargado (sin permiso de costos) no ve ninguna cifra")
    void detalle_valoraAlCostoYAPrecioDeVenta() {
        InventarioAuditoria revision = auditoriaCatalogando();
        when(auditoriaRepository.findById(11)).thenReturn(Optional.of(revision));
        Producto cable = accesorio("ACC-000001", new BigDecimal("10"));
        cable.setPreciopro(new BigDecimal("5"));
        cable.setPreciopub(new BigDecimal("15"));
        Producto funda = accesorio("ACC-000002", new BigDecimal("4"));
        funda.setPreciopro(new BigDecimal("20"));
        funda.setPreciopub(new BigDecimal("60"));
        InventarioAuditoriaDetalle faltan = InventarioAuditoriaDetalle.builder().iddetalleInv(1).inventarioAuditoria(revision).codpro("ACC-000001")
                .seccion(cable.getSeccion()).conteo((short) 7).stockSistema((short) 10).estado((byte) 0).build();      // faltan 3
        InventarioAuditoriaDetalle sobra = InventarioAuditoriaDetalle.builder().iddetalleInv(2).inventarioAuditoria(revision).codpro("ACC-000002")
                .seccion(funda.getSeccion()).conteo((short) 5).stockSistema((short) 4).estado((byte) 0).build();       // sobra 1
        when(detalleRepository.findByInventarioAuditoria_IdinventarioOrderByIddetalleInvAsc(11)).thenReturn(List.of(faltan, sobra));
        when(productoRepository.findByCodproInAndTienda_Codti(anyList(), eq(2))).thenReturn(List.of(cable, funda));
        when(unidadRepository.findByInventarioAuditoria_IdinventarioOrderByIdAsc(11)).thenReturn(List.of());

        Map<String, Object> r = service.detalle(11, false, "admin");

        assertThat((BigDecimal) r.get("valorFaltantes")).isEqualByComparingTo("-15");          // 3 × $5 de costo
        assertThat((BigDecimal) r.get("valorVentaFaltantes")).isEqualByComparingTo("-45");     // 3 × $15 de venta
        assertThat((BigDecimal) r.get("valorSobrantes")).isEqualByComparingTo("20");
        assertThat((BigDecimal) r.get("valorVentaSobrantes")).isEqualByComparingTo("60");
        List<Map<String, Object>> items = (List<Map<String, Object>>) r.get("items");
        assertThat((BigDecimal) items.get(0).get("valorVentaDiferencia")).isEqualByComparingTo("-45");
        assertThat((BigDecimal) items.get(0).get("precioVentaUnitario")).isEqualByComparingTo("15");

        Map<String, Object> deEncargado = service.detalle(11, false, "enc2");
        assertThat(deEncargado.get("valorVentaFaltantes")).isNull();
        assertThat(deEncargado.get("valorVentaSobrantes")).isNull();
        assertThat(((List<Map<String, Object>>) deEncargado.get("items")).get(0).get("valorVentaDiferencia")).isNull();
        assertThat(((List<Map<String, Object>>) deEncargado.get("items")).get(0).get("precioVentaUnitario")).isNull();
    }

    /** Mockito matcher chico: exactamente ese codti. */
    private static Integer eq2(Integer codti) {
        return org.mockito.ArgumentMatchers.eq(codti);
    }
}
