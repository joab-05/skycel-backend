package com.skycel.backend.service;

import com.skycel.backend.domain.dto.request.ProductoRequestDTO;
import com.skycel.backend.domain.dto.request.StockAjusteDTO;
import com.skycel.backend.domain.dto.response.ProductoResponseDTO;
import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.Rol;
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
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RecepcionServiceTest {

    private static final String ID = "a1b2c3d4e5f60718";
    private static final Short PROVEEDOR = 3, CATEGORIA = 12, NEGRO = 1, AZUL = 2;

    @Mock private ProductoRepository productoRepository;
    @Mock private TiendaRepository tiendaRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private MovimientoInventarioRepository movimientoRepository;
    @Mock private ProductoService productoService;
    @InjectMocks private RecepcionService service;

    private Tienda bodega;
    private Usuario admin;

    @BeforeEach
    void setUp() {
        bodega = Tienda.builder().codti(1).nombre("Bodega").build();
        admin = new Usuario();
        admin.setRol(Rol.ADMIN);
        lenient().when(tiendaRepository.findById(1)).thenReturn(Optional.of(bodega));
        lenient().when(usuarioRepository.findByUsername("root")).thenReturn(Optional.of(admin));
    }

    private ProductoMaster articulo(int id, String nombre, TipoProducto tipo) {
        ProductoMaster m = new ProductoMaster();
        m.setIdprodmaster(id);
        m.setNombreBase(nombre);
        m.setTipo(tipo);
        m.setActivo(true);
        return m;
    }

    private Producto producto(String codigo, ProductoMaster m, Short idColor, int stock) {
        Color color = null;
        if (idColor != null) {
            color = new Color();
            color.setIdcolor(idColor);
        }
        Producto p = Producto.builder().codpro(codigo).tienda(bodega).productoMaster(m).color(color).activo(true)
                .stock(BigDecimal.valueOf(stock)).preciopro(new BigDecimal("30")).preciopub(new BigDecimal("90")).build();
        lenient().when(productoRepository.findByCodproAndTienda_Codti(codigo, 1)).thenReturn(Optional.of(p));
        return p;
    }

    private ProductoResponseDTO respuesta(String codigo, String nombre, String precio, int stock) {
        ProductoResponseDTO dto = new ProductoResponseDTO();
        dto.setCodpro(codigo);
        dto.setNombreProductoMaster(nombre);
        dto.setPreciopub(new BigDecimal(precio));
        dto.setStock(BigDecimal.valueOf(stock));
        return dto;
    }

    private static RecepcionService.Linea nuevo(Short color, int cantidad) {
        return new RecepcionService.Linea(ID, null, CATEGORIA, "iPhone 13", color, BigDecimal.valueOf(cantidad),
                new BigDecimal("35"), new BigDecimal("100"));
    }

    private static RecepcionService.Linea escaneado(String codigo, int cantidad) {
        return new RecepcionService.Linea(ID, codigo, null, null, null, BigDecimal.valueOf(cantidad), null, null);
    }

    private RecepcionService.Registrado registrar(RecepcionService.Linea linea) {
        return service.registrar(new RecepcionService.Solicitud(1, PROVEEDOR, List.of(linea)), "root").articulos().get(0);
    }

    @Test
    @DisplayName("lo que no existe se da de alta con el precio capturado y el identificador del renglón en el historial")
    void altaNueva() {
        when(productoService.resolverMasterDelArbol(any())).thenReturn(articulo(7, "Protector iPhone 13 Azul", TipoProducto.ACCESORIO));
        when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(7, 1)).thenReturn(List.of());
        when(productoService.crearProducto(any(), eq("Recepción " + ID))).thenReturn(respuesta("PRO-000010", "Protector iPhone 13 Azul", "100", 20));

        RecepcionService.Registrado r = registrar(nuevo(AZUL, 20));

        assertThat(r.codpro()).isEqualTo("PRO-000010");
        assertThat(r.nuevo()).isTrue();
        ArgumentCaptor<ProductoRequestDTO> alta = ArgumentCaptor.forClass(ProductoRequestDTO.class);
        verify(productoService).crearProducto(alta.capture(), anyString());
        assertThat(alta.getValue().getStock()).isEqualByComparingTo("20");
        assertThat(alta.getValue().getPrecioVenta()).isEqualByComparingTo("100");
        assertThat(alta.getValue().getIdProveedor()).isEqualTo(PROVEEDOR);
        assertThat(alta.getValue().getIdProductoMaster()).isEqualTo(7L);
    }

    @Test
    @DisplayName("lo que ya se tiene del mismo color solo suma existencia: no se crea otro código ni se cambia el precio")
    void yaExisteSuma() {
        ProductoMaster m = articulo(7, "Protector iPhone 13 Negro", TipoProducto.ACCESORIO);
        Producto p = producto("PRO-000001", m, NEGRO, 3);
        when(productoService.resolverMasterDelArbol(any())).thenReturn(m);
        when(productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(7, 1)).thenReturn(List.of(p));
        when(productoService.ajustarStock(eq("PRO-000001"), eq(1), any(), eq("Recepción " + ID)))
                .thenReturn(respuesta("PRO-000001", "x", "90", 23));

        RecepcionService.Registrado r = registrar(nuevo(NEGRO, 20));

        assertThat(r.nuevo()).isFalse();
        assertThat(r.precio()).isEqualByComparingTo("90");
        assertThat(r.existencia()).isEqualByComparingTo("23");
        ArgumentCaptor<StockAjusteDTO> entrada = ArgumentCaptor.forClass(StockAjusteDTO.class);
        verify(productoService).ajustarStock(eq("PRO-000001"), eq(1), entrada.capture(), anyString());
        assertThat(entrada.getValue().getTipo()).isEqualTo("ENTRADA");
        verify(productoService, never()).crearProducto(any(), any());
    }

    @Test
    @DisplayName("un código escaneado suma a ese código")
    void escaneadoSuma() {
        producto("PRO-000001", articulo(7, "Protector", TipoProducto.ACCESORIO), NEGRO, 3);
        when(productoService.ajustarStock(eq("PRO-000001"), eq(1), any(), anyString())).thenReturn(respuesta("PRO-000001", "x", "90", 5));

        assertThat(registrar(escaneado("pro-000001", 2)).codpro()).isEqualTo("PRO-000001");
    }

    @Test
    @DisplayName("un renglón que ya se había registrado no se aplica otra vez")
    void sinRepetir() {
        Producto p = producto("PRO-000001", articulo(7, "Protector", TipoProducto.ACCESORIO), NEGRO, 23);
        MovimientoInventario mov = MovimientoInventario.builder().producto(p).tipo("ENTRADA").cantidad(BigDecimal.valueOf(20)).build();
        when(movimientoRepository.findFirstByReferencia("Recepción " + ID)).thenReturn(Optional.of(mov));

        RecepcionService.Registrado r = registrar(nuevo(NEGRO, 20));

        assertThat(r.codpro()).isEqualTo("PRO-000001");
        assertThat(r.cantidad()).isEqualByComparingTo("20");
        verifyNoInteractions(productoService);
    }

    @Test
    @DisplayName("si un renglón no se puede, se rechaza toda la lista diciendo cuál")
    void diceQueRenglon() {
        assertThatThrownBy(() -> registrar(nuevo(AZUL, 0)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("No se registró nada. Renglón 1");
    }

    @Test
    @DisplayName("un equipo no se recibe por cantidad")
    void equipoNo() {
        when(productoService.resolverMasterDelArbol(any())).thenReturn(articulo(7, "Samsung A16", TipoProducto.CELULAR));

        assertThatThrownBy(() -> registrar(nuevo(null, 1))).hasMessageContaining("IMEI");
    }

    @Test
    @DisplayName("quien no es administrador solo recibe en su sucursal")
    void soloSuSucursal() {
        admin.setRol(Rol.VENDEDOR);
        admin.setTienda(Tienda.builder().codti(2).nombre("Otra").build());

        assertThatThrownBy(() -> registrar(nuevo(AZUL, 1))).hasMessageContaining("tu sucursal");
    }
}
