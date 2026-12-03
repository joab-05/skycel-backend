package com.skycel.backend.service;

import com.skycel.backend.domain.dto.request.StockAjusteDTO;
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
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AjusteExistenciasServiceTest {

    private static final String FOLIO = "9f1c2b3a4d5e";

    @Mock private ProductoRepository productoRepository;
    @Mock private ProductoImeiRepository imeiRepository;
    @Mock private TiendaRepository tiendaRepository;
    @Mock private MovimientoInventarioRepository movimientoRepository;
    @Mock private ProductoService productoService;
    @Mock private EquipoService equipoService;
    @Mock private PermisoService permisoService;
    @InjectMocks private AjusteExistenciasService service;

    private Tienda zocalo;

    @BeforeEach
    void setUp() {
        zocalo = Tienda.builder().codti(2).nombre("Zocalo").build();
        lenient().when(tiendaRepository.findById(2)).thenReturn(Optional.of(zocalo));
    }

    private Producto producto(String codigo, String nombre, int stock, TipoProducto tipo) {
        ProductoMaster m = new ProductoMaster();
        m.setNombreBase(nombre);
        m.setTipo(tipo);
        m.setActivo(true);
        Producto p = Producto.builder().codpro(codigo).tienda(zocalo).stock(BigDecimal.valueOf(stock)).activo(true)
                .preciopro(new BigDecimal("40")).productoMaster(m).build();
        lenient().when(productoRepository.findByCodproAndTienda_Codti(codigo, 2)).thenReturn(Optional.of(p));
        return p;
    }

    private ProductoImei equipo(String imei, String estado, Tienda donde) {
        ProductoImei u = new ProductoImei();
        u.setImei(imei);
        u.setEstado(estado);
        u.setTienda(donde);
        lenient().when(imeiRepository.findByImei(imei)).thenReturn(Optional.of(u));
        return u;
    }

    private AjusteExistenciasService.Solicitud solicitud(String accion, String motivo, AjusteExistenciasService.Linea... lineas) {
        return new AjusteExistenciasService.Solicitud(2, accion, motivo, null, FOLIO, Arrays.asList(lineas));
    }

    private static AjusteExistenciasService.Linea pieza(String codigo, int cantidad) {
        return new AjusteExistenciasService.Linea(codigo, null, BigDecimal.valueOf(cantidad));
    }

    private static AjusteExistenciasService.Linea unidad(String imei) {
        return new AjusteExistenciasService.Linea(null, imei, BigDecimal.ONE);
    }

    @Test
    @DisplayName("descontar junta el mismo código, da de baja los equipos y deja el folio en cada movimiento")
    void descontar() {
        producto("FUN-1", "Funda A15 Negra", 5, TipoProducto.ACCESORIO);
        equipo("351111111111119", ProductoImei.DISPONIBLE, zocalo);

        AjusteExistenciasService.Resultado r = service.aplicar(
                solicitud("DESCONTAR", "Dañada", pieza("fun-1", 1), pieza("FUN-1", 2), unidad("351111111111119")), "root");

        assertThat(r.articulos()).isEqualTo(2);
        assertThat(r.piezas()).isEqualByComparingTo("4");
        ArgumentCaptor<StockAjusteDTO> dto = ArgumentCaptor.forClass(StockAjusteDTO.class);
        verify(productoService).ajustarStock(eq("FUN-1"), eq(2), dto.capture(), eq("Ajuste " + FOLIO));
        assertThat(dto.getValue().getTipo()).isEqualTo("SALIDA");
        assertThat(dto.getValue().getCantidad()).isEqualByComparingTo("3");
        assertThat(dto.getValue().getComentario()).isEqualTo("Dañada");
        verify(equipoService).darDeBaja("351111111111119", "Dañada", "root", "Ajuste " + FOLIO);
    }

    @Test
    @DisplayName("un incremento fija la nueva existencia como ajuste, para que se vea en el Control de mermas")
    void incrementar() {
        producto("FUN-1", "Funda A15 Negra", 5, TipoProducto.ACCESORIO);

        service.aplicar(solicitud("INCREMENTAR", "Sobrante en conteo", pieza("FUN-1", 3)), "root");

        ArgumentCaptor<StockAjusteDTO> dto = ArgumentCaptor.forClass(StockAjusteDTO.class);
        verify(productoService).ajustarStock(eq("FUN-1"), eq(2), dto.capture(), eq("Ajuste " + FOLIO));
        assertThat(dto.getValue().getTipo()).isEqualTo("AJUSTE");
        assertThat(dto.getValue().getCantidad()).isEqualByComparingTo("8");
    }

    @Test
    @DisplayName("si un renglón no se puede, no se aplica ninguno y se dice cuál")
    void todoONada() {
        producto("FUN-1", "Funda A15 Negra", 5, TipoProducto.ACCESORIO);
        producto("MIC-1", "Mica A15", 1, TipoProducto.ACCESORIO);
        equipo("351111111111119", "VENDIDO", zocalo);

        assertThatThrownBy(() -> service.aplicar(
                solicitud("DESCONTAR", "Obsoleta", pieza("FUN-1", 2), pieza("MIC-1", 3), unidad("351111111111119")), "root"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("No se aplicó nada")
                .hasMessageContaining("Mica A15: quieres descontar 3 y solo hay 1")
                .hasMessageContaining("351111111111119 no está disponible");
        verifyNoInteractions(productoService, equipoService);
    }

    @Test
    @DisplayName("una lista que ya se aplicó no se aplica otra vez")
    void sinRepetir() {
        when(movimientoRepository.existsByReferencia("Ajuste " + FOLIO)).thenReturn(true);
        assertThatThrownBy(() -> service.aplicar(solicitud("INCREMENTAR", "Sobrante en conteo", pieza("FUN-1", 1)), "root"))
                .hasMessageContaining("ya se había aplicado");
        verifyNoInteractions(productoService, equipoService);
    }

    @Test
    @DisplayName("marcar rezagado no mueve existencias ni pide motivo")
    void marcarRezagado() {
        producto("FUN-1", "Funda A15 Negra", 5, TipoProducto.ACCESORIO);
        equipo("351111111111119", ProductoImei.DISPONIBLE, zocalo);

        service.aplicar(new AjusteExistenciasService.Solicitud(2, "MARCAR_REZAGADO", null, null, null,
                List.of(pieza("FUN-1", 1), unidad("351111111111119"))), "root");

        verify(productoService).marcarRezagado("FUN-1", 2, true);
        verify(equipoService).marcarRezagado("351111111111119", true, "root");
        verify(productoService, never()).ajustarStock(anyString(), any(), any(), any());
        verify(equipoService, never()).darDeBaja(any(), any(), any(), any());
    }

    @Test
    @DisplayName("los equipos no se suman por cantidad, y mover existencias exige motivo")
    void rechazos() {
        equipo("351111111111119", ProductoImei.DISPONIBLE, zocalo);
        assertThatThrownBy(() -> service.aplicar(solicitud("INCREMENTAR", "Error de captura", unidad("351111111111119")), "root"))
                .hasMessageContaining("Equipos");
        assertThatThrownBy(() -> service.aplicar(solicitud("DESCONTAR", " ", pieza("FUN-1", 1)), "root")).hasMessageContaining("motivo");
        assertThatThrownBy(() -> service.aplicar(solicitud("BORRAR", "Dañada", pieza("FUN-1", 1)), "root")).hasMessageContaining("qué hacer");
        verifyNoInteractions(productoService, equipoService);
    }

    @Test
    @DisplayName("un escaneo encuentra por código; un servicio se rechaza y el costo solo lo ve quien puede")
    void buscar() {
        producto("FUN-1", "Funda A15 Negra", 5, TipoProducto.ACCESORIO);
        producto("SER-1", "Liberación", 0, TipoProducto.SERVICIO);

        AjusteExistenciasService.Busqueda b = service.buscar(2, " fun-1 ");
        assertThat(b.exacto()).isTrue();
        assertThat(b.articulos().get(0).existencia()).isEqualByComparingTo("5");
        assertThat(b.articulos().get(0).costo()).isNull();
        assertThatThrownBy(() -> service.buscar(2, "SER-1")).hasMessageContaining("servicio");
    }

    @Test
    @DisplayName("por nombre busca todas las palabras, sin importar acentos, solo en lo que se cuenta")
    void buscarPorNombre() {
        Producto funda = producto("FUN-1", "Funda Audífono Negra", 5, TipoProducto.ACCESORIO);
        Producto servicio = producto("SER-1", "Funda audifono a domicilio", 0, TipoProducto.SERVICIO);
        when(productoRepository.findActivosConDetalleByTienda(2)).thenReturn(List.of(funda, servicio));

        AjusteExistenciasService.Busqueda b = service.buscar(2, "audifono funda");

        assertThat(b.exacto()).isFalse();
        assertThat(b.articulos()).extracting(AjusteExistenciasService.Articulo::codigo).containsExactly("FUN-1");
    }
}
