package com.skycel.backend.service;

import com.skycel.backend.domain.dto.request.ProductoMasterUpdateDTO;
import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.repository.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ArticuloEdicionServiceTest {

    @Mock private ProductoMasterRepository masterRepository;
    @Mock private ProductoRepository productoRepository;
    @Mock private ProductoImeiRepository imeiRepository;
    @Mock private TiendaRepository tiendaRepository;
    @Mock private ProveedorRepository proveedorRepository;
    @Mock private SeccionRepository seccionRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private ProductoService productoService;
    @Mock private EquipoService equipoService;
    @Mock private PermisoService permisoService;
    @Mock private SeparadorDeFicha separador;
    @InjectMocks private ArticuloEdicionService service;

    private ProductoMaster master(int id, String modelo, String color, TipoProducto tipo) {
        ProductoMaster m = new ProductoMaster();
        m.setIdprodmaster(id);
        m.setNombreBase(modelo + " " + color);
        m.setTipo(tipo);
        m.setActivo(true);
        Color c = new Color();
        c.setIdcolor((short) id);
        c.setNombre(color);
        m.setColor(c);
        Categoria cat = new Categoria();
        cat.setIdcat((short) 5);
        cat.setNombre("Fundas");
        m.setCategoria(cat);
        return m;
    }

    private Tienda tienda(int codti, String nombre) {
        Tienda t = new Tienda();
        t.setCodti(codti);
        t.setNombre(nombre);
        return t;
    }

    private Producto fila(ProductoMaster m, Tienda t, String codigo, String precio) {
        Producto p = new Producto();
        p.setProductoMaster(m);
        p.setTienda(t);
        p.setCodpro(codigo);
        p.setPreciopub(new BigDecimal(precio));
        p.setPreciopro(new BigDecimal("40"));
        p.setActivo(true);
        return p;
    }

    private ArticuloEdicionService.Cambios cambios(Integer codti, String precio, Integer garantia, Short color, boolean todos) {
        return new ArticuloEdicionService.Cambios(null, null, null, null, color, null, garantia, null, todos, codti, null,
                precio == null ? null : new BigDecimal(precio), null, null, null, "FUN-1", null, null, null, null, null);
    }

    @Test
    @DisplayName("al elegir una sucursal el precio solo cambia ahí")
    void elPrecioDeUnaSolaSucursal() {
        ProductoMaster negra = master(1, "Funda A15", "Negro", TipoProducto.ACCESORIO);
        Tienda zocalo = tienda(2, "Zocalo"), mina = tienda(3, "Mina");
        Producto enZocalo = fila(negra, zocalo, "FUN-1", "100"), enMina = fila(negra, mina, "FUN-1", "100");
        when(masterRepository.findById(1)).thenReturn(Optional.of(negra));
        when(masterRepository.findByActivoTrue()).thenReturn(List.of(negra));
        when(tiendaRepository.findById(3)).thenReturn(Optional.of(mina));
        when(productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(1)).thenReturn(List.of(enZocalo, enMina));

        ArticuloEdicionService.Resultado r = service.guardar(1, cambios(3, "150", null, null, false), "root");

        assertThat(r.registros()).isEqualTo(1);
        assertThat(enMina.getPreciopub()).isEqualByComparingTo("150");
        assertThat(enZocalo.getPreciopub()).isEqualByComparingTo("100");
        verifyNoInteractions(productoService);
    }

    /** Dos baterías que quedaron en la misma ficha: la FUN-1 y la FUN-2. */
    private ArticuloEdicionService.Cambios compartida(String precio, Integer garantia, Boolean todaLaFicha, Boolean separar) {
        return new ArticuloEdicionService.Cambios(null, null, null, null, null, null, garantia, null, false, null, null,
                precio == null ? null : new BigDecimal(precio), null, null, null, "FUN-1", null, null, null, todaLaFicha, separar);
    }

    @Test
    @DisplayName("si el código comparte ficha, el precio cambia solo en el que se buscó y no se separa")
    void precioSoloDelCodigoBuscado() {
        ProductoMaster ficha = master(1, "Funda A15", "Negro", TipoProducto.ACCESORIO);
        Tienda zocalo = tienda(2, "Zocalo");
        Producto uno = fila(ficha, zocalo, "FUN-1", "100"), dos = fila(ficha, zocalo, "FUN-2", "100");
        when(masterRepository.findById(1)).thenReturn(Optional.of(ficha));
        when(productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(1)).thenReturn(List.of(uno, dos));

        ArticuloEdicionService.Resultado r = service.guardar(1, compartida("150", null, null, null), "root");

        assertThat(r.separado()).isFalse();
        assertThat(r.registros()).isEqualTo(1);
        assertThat(r.ficha().compartidoCon()).containsExactly("FUN-2");
        assertThat(uno.getPreciopub()).isEqualByComparingTo("150");
        assertThat(dos.getPreciopub()).isEqualByComparingTo("100");
        verifyNoInteractions(separador, productoService);
    }

    @Test
    @DisplayName("con «toda la ficha» el cambio llega a los códigos que la comparten")
    void precioDeTodaLaFicha() {
        ProductoMaster ficha = master(1, "Funda A15", "Negro", TipoProducto.ACCESORIO);
        Tienda zocalo = tienda(2, "Zocalo");
        Producto uno = fila(ficha, zocalo, "FUN-1", "100"), dos = fila(ficha, zocalo, "FUN-2", "100");
        when(masterRepository.findById(1)).thenReturn(Optional.of(ficha));
        when(productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(1)).thenReturn(List.of(uno, dos));

        service.guardar(1, compartida("150", 30, true, null), "root");

        assertThat(List.of(uno, dos)).allSatisfy(p -> assertThat(p.getPreciopub()).isEqualByComparingTo("150"));
        verify(productoService).actualizarMaster(eq(1), any());
        verifyNoInteractions(separador);
    }

    @Test
    @DisplayName("al tocar la ficha de un solo código, primero se separa y los cambios van a la ficha nueva")
    void separaAntesDeCambiarLaFicha() {
        ProductoMaster ficha = master(1, "Funda A15", "Negro", TipoProducto.ACCESORIO);
        ProductoMaster nueva = master(7, "Funda A15", "Negro", TipoProducto.ACCESORIO);
        nueva.setNombreBase("Funda A15 Negro (FUN-1)");
        Tienda zocalo = tienda(2, "Zocalo");
        Producto uno = fila(ficha, zocalo, "FUN-1", "100"), dos = fila(ficha, zocalo, "FUN-2", "100");
        when(masterRepository.findById(1)).thenReturn(Optional.of(ficha));
        when(masterRepository.findById(7)).thenReturn(Optional.of(nueva));
        when(productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(1)).thenReturn(List.of(uno, dos));
        when(productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(7)).thenReturn(List.of(uno));
        when(separador.separar(ficha, "FUN-1")).thenReturn(nueva);
        // el nombre lo arma actualizarMaster cuando cambia la descripción o el color
        when(productoService.actualizarMaster(eq(7), any())).thenAnswer(x -> {
            nueva.setNombreBase("Fundas A25 Negro");
            return null;
        });

        ArticuloEdicionService.Resultado r = service.guardar(1, compartida("150", 30, false, null), "root");

        assertThat(r.separado()).isTrue();
        assertThat(r.ficha().idprodmaster()).isEqualTo(7);
        assertThat(uno.getPreciopub()).isEqualByComparingTo("150");
        assertThat(dos.getPreciopub()).isEqualByComparingTo("100");
        verify(productoService, never()).actualizarMaster(eq(1), any());
    }

    @Test
    @DisplayName("separar sin otro cambio arma el nombre; si ya lo usa otro artículo, no se separa")
    void separarSinMasCambios() {
        ProductoMaster ficha = master(1, "Funda A15 Pro", "Negro", TipoProducto.ACCESORIO);
        ficha.setNombreProducto("A15");
        ficha.setCompatibilidad("A15");
        ProductoMaster nueva = master(7, "Funda A15 Pro", "Negro", TipoProducto.ACCESORIO);
        nueva.setNombreBase("Funda A15 Pro Negro (FUN-1)");
        nueva.setNombreProducto("A15");
        Categoria raiz = new Categoria();
        raiz.setIdcat((short) 1);
        raiz.setNombre("Accesorios");
        raiz.setIncluirEnNombre(false);
        nueva.getCategoria().setCategoriaSuperior(raiz);
        Tienda zocalo = tienda(2, "Zocalo");
        when(masterRepository.findById(1)).thenReturn(Optional.of(ficha));
        when(masterRepository.findById(7)).thenReturn(Optional.of(nueva));
        when(productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(1))
                .thenReturn(List.of(fila(ficha, zocalo, "FUN-1", "100"), fila(ficha, zocalo, "FUN-2", "100")));
        when(separador.separar(ficha, "FUN-1")).thenReturn(nueva);

        ArticuloEdicionService.Resultado r = service.guardar(1, compartida(null, null, false, true), "root");

        assertThat(r.separado()).isTrue();
        assertThat(nueva.getNombreBase()).isEqualTo("Fundas A15 Negro");
        verify(masterRepository).save(nueva);

        nueva.setNombreBase("Funda A15 Pro Negro (FUN-1)");
        when(masterRepository.existsByNombreBaseIgnoreCaseAndActivoTrueAndIdprodmasterNot("Fundas A15 Negro", 7)).thenReturn(true);
        assertThatThrownBy(() -> service.guardar(1, compartida(null, null, false, true), "root"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("necesita un nombre");
    }

    @Test
    @DisplayName("con «todos los colores» llegan el precio y la garantía, pero el color solo cambia en el editado")
    void todosLosColoresSinTocarSuColor() {
        ProductoMaster negra = master(1, "Funda A15", "Negro", TipoProducto.ACCESORIO);
        ProductoMaster roja = master(2, "Funda A15", "Rojo", TipoProducto.ACCESORIO);
        ProductoMaster otra = master(3, "Funda A25", "Negro", TipoProducto.ACCESORIO);
        Tienda zocalo = tienda(2, "Zocalo");
        Producto n = fila(negra, zocalo, "FUN-1", "100"), ro = fila(roja, zocalo, "FUN-2", "120");
        when(masterRepository.findById(1)).thenReturn(Optional.of(negra));
        when(masterRepository.findByActivoTrue()).thenReturn(List.of(negra, roja, otra));
        when(productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(1)).thenReturn(List.of(n));
        when(productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(2)).thenReturn(List.of(ro));

        ArticuloEdicionService.Resultado r = service.guardar(1, cambios(null, "99", 30, (short) 9, true), "root");

        assertThat(r.articulos()).isEqualTo(2);
        assertThat(List.of(n, ro)).allSatisfy(p -> assertThat(p.getPreciopub()).isEqualByComparingTo("99"));
        ArgumentCaptor<ProductoMasterUpdateDTO> editado = ArgumentCaptor.forClass(ProductoMasterUpdateDTO.class);
        ArgumentCaptor<ProductoMasterUpdateDTO> hermano = ArgumentCaptor.forClass(ProductoMasterUpdateDTO.class);
        verify(productoService).actualizarMaster(eq(1), editado.capture());
        verify(productoService).actualizarMaster(eq(2), hermano.capture());
        verify(productoService, never()).actualizarMaster(eq(3), any());
        assertThat(editado.getValue().getIdColor()).isEqualTo((short) 9);
        assertThat(hermano.getValue().getIdColor()).isNull();
        assertThat(hermano.getValue().getDiasGarantia()).isEqualTo(30);
    }

    @Test
    @DisplayName("el costo no se muestra ni se cambia sin permiso para ver costos")
    void sinPermisoDeCostos() {
        ProductoMaster negra = master(1, "Funda A15", "Negro", TipoProducto.ACCESORIO);
        Producto p = fila(negra, tienda(2, "Zocalo"), "FUN-1", "100");
        when(productoRepository.findAllByCodpro("FUN-1")).thenReturn(List.of(p));
        when(masterRepository.findByActivoTrue()).thenReturn(List.of(negra));
        when(productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(1)).thenReturn(List.of(p));
        when(masterRepository.findById(1)).thenReturn(Optional.of(negra));

        assertThat(service.buscar(" fun-1 ").sucursales().get(0).costoMaximo()).isNull();

        service.guardar(1, new ArticuloEdicionService.Cambios(null, null, null, null, null, null, null, null, false, null,
                new BigDecimal("1"), null, null, null, null, "FUN-1", null, null, null, null, null), "root");
        assertThat(p.getPreciopro()).isEqualByComparingTo("40");
    }

    @Test
    @DisplayName("un código o IMEI que no existe, un precio en cero y una sección sin sucursal se rechazan")
    void rechazos() {
        assertThatThrownBy(() -> service.buscar("NADA")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("NADA");
        assertThatThrownBy(() -> service.buscar("  ")).isInstanceOf(ResponseStatusException.class);

        ProductoMaster negra = master(1, "Funda A15", "Negro", TipoProducto.ACCESORIO);
        when(masterRepository.findById(1)).thenReturn(Optional.of(negra));
        assertThatThrownBy(() -> service.guardar(1, cambios(null, "0", null, null, false), "root"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("mayor a $0");

        Seccion s = new Seccion();
        s.setIdseccion((short) 4);
        s.setTienda(tienda(2, "Zocalo"));
        when(seccionRepository.findById((short) 4)).thenReturn(Optional.of(s));
        assertThatThrownBy(() -> service.guardar(1, new ArticuloEdicionService.Cambios(null, null, null, null, null, null, null, null,
                false, null, null, null, null, null, (short) 4, "FUN-1", null, null, null, null, null), "root"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("sección");
        verify(productoRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("un artículo eliminado no se abre ni por el IMEI de uno de sus equipos")
    void articuloEliminado() {
        ProductoMaster viejo = master(1, "Galaxy A15", "Negro", TipoProducto.CELULAR);
        viejo.setActivo(false);
        ProductoImei unidad = new ProductoImei();
        unidad.setImei("351111111111119");
        unidad.setProductoMaster(viejo);
        when(imeiRepository.findByImei("351111111111119")).thenReturn(Optional.of(unidad));
        when(masterRepository.findById(1)).thenReturn(Optional.of(viejo));

        assertThatThrownBy(() -> service.buscar("351111111111119")).hasMessageContaining("eliminado");
        assertThatThrownBy(() -> service.guardar(1, cambios(null, "99", null, null, false), "root")).hasMessageContaining("eliminado");
    }
}
