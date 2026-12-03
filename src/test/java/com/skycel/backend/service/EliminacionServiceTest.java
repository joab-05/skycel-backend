package com.skycel.backend.service;

import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EliminacionServiceTest {

    private static final String IMEI = "351111111111119";

    @Mock private ProductoMasterRepository masterRepository;
    @Mock private ProductoRepository productoRepository;
    @Mock private ProductoImeiRepository imeiRepository;
    @Mock private VentaDetalleRepository ventaDetalleRepository;
    @Mock private GarantiaRepository garantiaRepository;
    @Mock private MovimientoInventarioRepository movimientoRepository;
    @Mock private TraspasoDetalleRepository traspasoDetalleRepository;
    @Mock private OrdenServicioDetalleRepository ordenDetalleRepository;
    @Mock private InventarioAuditoriaDetalleRepository auditoriaDetalleRepository;
    @Mock private InventarioAuditoriaUnidadRepository auditoriaUnidadRepository;
    @Mock private ColorRepository colorRepository;
    @Mock private SeccionRepository seccionRepository;
    @Mock private DescripcionProductoRepository descripcionRepository;
    @Mock private CategoriaRepository categoriaRepository;
    @Mock private ProveedorRepository proveedorRepository;
    @Mock private CompraRepository compraRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private RegistroEliminadoRepository registroRepository;
    @Mock private MovimientoInventarioService movimientoInventarioService;
    @InjectMocks private EliminacionService service;

    private final Tienda zocalo = Tienda.builder().codti(2).nombre("Zocalo").build();
    private final Tienda mina = Tienda.builder().codti(3).nombre("Mina").build();
    private RegistroEliminado guardado;

    @BeforeEach
    void setUp() {
        lenient().when(registroRepository.save(any())).thenAnswer(a -> {
            guardado = a.getArgument(0);
            guardado.setId(7L);
            return guardado;
        });
        lenient().when(registroRepository.findById(7L)).thenAnswer(a -> Optional.ofNullable(guardado));
    }

    private ProductoMaster master(int id, String nombre, TipoProducto tipo) {
        ProductoMaster m = new ProductoMaster();
        m.setIdprodmaster(id);
        m.setNombreBase(nombre);
        m.setTipo(tipo);
        m.setActivo(true);
        lenient().when(masterRepository.findById(id)).thenReturn(Optional.of(m));
        return m;
    }

    private Producto fila(ProductoMaster m, int id, Tienda t, int stock) {
        Producto p = Producto.builder().idproducto(id).codpro("FUN-1").tienda(t).stock(BigDecimal.valueOf(stock)).activo(true)
                .productoMaster(m).build();
        lenient().when(productoRepository.findById(id)).thenReturn(Optional.of(p));
        return p;
    }

    private void filas(ProductoMaster m, Producto... filas) {
        when(productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(m.getIdprodmaster())).thenReturn(Arrays.asList(filas));
    }

    private ProductoImei equipo(ProductoMaster m, long id, String estado) {
        ProductoImei u = new ProductoImei();
        u.setId(id);
        u.setImei(IMEI);
        u.setEstado(estado);
        u.setTienda(zocalo);
        u.setProductoMaster(m);
        lenient().when(imeiRepository.findByImei(IMEI)).thenAnswer(a -> IMEI.equals(u.getImei()) ? Optional.of(u) : Optional.empty());
        lenient().when(imeiRepository.findById(id)).thenReturn(Optional.of(u));
        return u;
    }

    @Test
    @DisplayName("eliminar un artículo lo saca del catálogo y de sus sucursales, y sus piezas salen como corrección (no como merma)")
    void eliminarArticulo() {
        ProductoMaster m = master(10, "Funda repetida", TipoProducto.ACCESORIO);
        Producto a = fila(m, 1, zocalo, 4);
        Producto b = fila(m, 2, mina, 0);
        filas(m, a, b);

        EliminacionService.Registro r = service.eliminarArticulo(10, "capturado dos veces", "root");

        assertThat(r.piezas()).isEqualByComparingTo("4");
        assertThat(m.getActivo()).isFalse();
        assertThat(a.getActivo()).isFalse();
        assertThat(b.getActivo()).isFalse();
        assertThat(a.getStock()).isEqualByComparingTo("0");
        verify(movimientoInventarioService).registrar(a, BigDecimal.valueOf(4), "ANULACION", "Registro eliminado: capturado dos veces", null);
        assertThat(MermaService.TIPOS).doesNotContain(EliminacionService.MOVIMIENTO);
    }

    @Test
    @DisplayName("restaurar devuelve el artículo con las piezas que tenía en cada sucursal")
    void restaurar() {
        ProductoMaster m = master(10, "Funda repetida", TipoProducto.ACCESORIO);
        Producto a = fila(m, 1, zocalo, 4);
        filas(m, a);
        service.eliminarArticulo(10, "error de captura", "root");

        EliminacionService.Registro r = service.restaurar(7L, "root");

        assertThat(m.getActivo()).isTrue();
        assertThat(a.getActivo()).isTrue();
        assertThat(a.getStock()).isEqualByComparingTo("4");
        assertThat(r.fechaRestauracion()).isNotNull();
        assertThatThrownBy(() -> service.restaurar(7L, "root")).hasMessageContaining("Ya se había restaurado");
    }

    @Test
    @DisplayName("quitar de una sucursal deja las demás; el artículo sale del catálogo solo si era la única")
    void quitarDeSucursal() {
        ProductoMaster m = master(10, "Funda", TipoProducto.ACCESORIO);
        Producto a = fila(m, 1, zocalo, 4);
        Producto b = fila(m, 2, mina, 2);
        filas(m, a, b);

        service.quitarDeSucursal(10, 2, "ya no se maneja ahí", "root");
        assertThat(a.getActivo()).isFalse();
        assertThat(b.getActivo()).isTrue();
        assertThat(b.getStock()).isEqualByComparingTo("2");
        assertThat(m.getActivo()).isTrue();

        service.quitarDeSucursal(10, 3, "ya no se maneja", "root");
        assertThat(m.getActivo()).isFalse();
    }

    @Test
    @DisplayName("con una orden de taller abierta o un traspaso sin terminar no se elimina nada")
    void conPendientes() {
        ProductoMaster m = master(10, "Pantalla", TipoProducto.REFACCION);
        Producto a = fila(m, 1, zocalo, 1);
        filas(m, a);
        OrdenServicio orden = OrdenServicio.builder().folio("OS-000001").tienda(zocalo).build();
        when(ordenDetalleRepository.enOrdenesAbiertas(10)).thenReturn(List.of(OrdenServicioDetalle.builder().orden(orden).build()));
        Traspaso t = Traspaso.builder().idtraspaso(33).tiendaOrigen(zocalo).tiendaDestino(mina).build();
        when(traspasoDetalleRepository.sinTerminar(any(), eq(10))).thenReturn(List.of(TraspasoDetalle.builder().traspaso(t).build()));

        assertThatThrownBy(() -> service.eliminarArticulo(10, "error", "root"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("#33").hasMessageContaining("OS-000001");
        assertThat(m.getActivo()).isTrue();
        assertThat(a.getStock()).isEqualByComparingTo("1");
    }

    @Test
    @DisplayName("anular un equipo deja libre su IMEI y restaurarlo se lo devuelve")
    void anularEquipo() {
        ProductoMaster m = master(20, "Poco C85", TipoProducto.CELULAR);
        ProductoImei u = equipo(m, 5L, ProductoImei.DISPONIBLE);
        List<String> imeiDelMovimiento = new ArrayList<>();
        doAnswer(a -> imeiDelMovimiento.add(((ProductoImei) a.getArgument(0)).getImei()))
                .when(movimientoInventarioService).registrarEquipo(any(), anyInt(), anyString(), anyString(), isNull());

        EliminacionService.Registro r = service.anularEquipo(IMEI.toLowerCase(), "modelo equivocado", "root");

        assertThat(u.getEstado()).isEqualTo("ANULADO");
        assertThat(u.getImei()).isEqualTo("ANUL-5");
        assertThat(r.codigo()).isEqualTo(IMEI);
        assertThat(imeiDelMovimiento).containsExactly(IMEI);

        service.restaurar(7L, "root");
        assertThat(u.getImei()).isEqualTo(IMEI);
        assertThat(u.getEstado()).isEqualTo(ProductoImei.DISPONIBLE);
    }

    @Test
    @DisplayName("si el IMEI ya se volvió a capturar, el anterior no se restaura")
    void restaurarImeiOcupado() {
        ProductoMaster m = master(20, "Poco C85", TipoProducto.CELULAR);
        ProductoImei u = equipo(m, 5L, ProductoImei.DISPONIBLE);
        service.anularEquipo(IMEI, "error de captura", "root");
        when(imeiRepository.findByImei(IMEI)).thenReturn(Optional.of(new ProductoImei()));

        assertThatThrownBy(() -> service.restaurar(7L, "root")).hasMessageContaining("ya se volvió a capturar");
        assertThat(u.getEstado()).isEqualTo("ANULADO");
    }

    @Test
    @DisplayName("un equipo que ya se vendió, o dado de baja, no se anula")
    void equipoVendido() {
        ProductoMaster m = master(20, "Poco C85", TipoProducto.CELULAR);
        ProductoImei u = equipo(m, 5L, ProductoImei.DISPONIBLE);
        when(movimientoRepository.existsByImeiAndTipoIn(eq(IMEI), any())).thenReturn(true);
        assertThatThrownBy(() -> service.anularEquipo(IMEI, "error", "root")).hasMessageContaining("Ya se vendió");

        u.setEstado("DEBAJA");
        assertThatThrownBy(() -> service.anularEquipo(IMEI, "error", "root")).hasMessageContaining("reactívalo");
        assertThat(u.getImei()).isEqualTo(IMEI);
        verify(registroRepository, never()).save(any());
    }

    @Test
    @DisplayName("solo se eliminan catálogos que nadie usa; al quitar una categoría salen y vuelven sus descripciones")
    void catalogos() {
        Categoria raiz = new Categoria();
        raiz.setIdcat((short) 1);
        raiz.setNombre("Accesorios");
        raiz.setActivo(true);
        Categoria hoja = new Categoria();
        hoja.setIdcat((short) 2);
        hoja.setNombre("Popotes");
        hoja.setCategoriaSuperior(raiz);
        hoja.setActivo(true);
        DescripcionProducto d = new DescripcionProducto();
        d.setIddescripcion(8);
        d.setNombre("Metálico");
        d.setCategoria(hoja);
        d.setActivo(true);
        Color usado = new Color();
        usado.setIdcolor((short) 4);
        usado.setNombre("Negro");
        usado.setActivo(true);
        when(categoriaRepository.findByActivoTrue()).thenReturn(List.of(raiz, hoja));
        when(categoriaRepository.findById((short) 2)).thenReturn(Optional.of(hoja));
        when(descripcionRepository.findByCategoria_IdcatAndActivoTrueOrderByNombreAsc((short) 2)).thenReturn(List.of(d));
        when(descripcionRepository.findById(8)).thenReturn(Optional.of(d));
        when(colorRepository.findByActivoTrue()).thenReturn(List.of(usado));
        when(masterRepository.countByColor_IdcolorAndActivoTrue((short) 4)).thenReturn(3L);

        assertThat(service.sinUso()).extracting(EliminacionService.Sobrante::tipo, EliminacionService.Sobrante::nombre)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("CATEGORIA", "Popotes"));
        assertThatThrownBy(() -> service.eliminarCatalogos(List.of(new EliminacionService.Elemento("COLOR", 4)), null, "root"))
                .hasMessageContaining("ya está en uso");

        assertThat(service.eliminarCatalogos(List.of(new EliminacionService.Elemento("CATEGORIA", 2)), "", "root")).isEqualTo(1);
        assertThat(hoja.getActivo()).isFalse();
        assertThat(d.getActivo()).isFalse();
        ArgumentCaptor<RegistroEliminado> r = ArgumentCaptor.forClass(RegistroEliminado.class);
        verify(registroRepository).save(r.capture());
        assertThat(r.getValue().getMotivo()).isEqualTo("Sin uso");

        service.restaurar(7L, "root");
        assertThat(hoja.getActivo()).isTrue();
        assertThat(d.getActivo()).isTrue();
    }
}
