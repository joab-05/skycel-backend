package com.skycel.backend.service;

import com.skycel.backend.domain.entity.GastoFijo;
import com.skycel.backend.domain.entity.Tienda;
import com.skycel.backend.domain.entity.Usuario;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.dto.reporte.GastoFijoDtos.GastoFijoDto;
import com.skycel.backend.dto.reporte.GastoFijoDtos.GastoFijoRequest;
import com.skycel.backend.repository.GastoFijoRepository;
import com.skycel.backend.repository.TiendaRepository;
import com.skycel.backend.repository.UsuarioRepository;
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
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

/** Pruebas unitarias de los gastos fijos: la parte que le toca a un periodo y quién puede manejarlos (sin Spring ni base de datos). */
@ExtendWith(MockitoExtension.class)
class GastoFijoServiceTest {

    @Mock private GastoFijoRepository repository;
    @Mock private TiendaRepository tiendaRepository;
    @Mock private UsuarioRepository usuarioRepository;

    @InjectMocks
    private GastoFijoService service;

    private Tienda zocalo, otra, bodega;

    @BeforeEach
    void setUp() {
        zocalo = Tienda.builder().codti(2).nombre("Zócalo").esAlmacen(false).build();
        otra = Tienda.builder().codti(3).nombre("Centro").esAlmacen(false).build();
        bodega = Tienda.builder().codti(9).nombre("Corpo").esAlmacen(true).build();
        lenient().when(tiendaRepository.findById(2)).thenReturn(Optional.of(zocalo));
        lenient().when(tiendaRepository.findById(3)).thenReturn(Optional.of(otra));
        lenient().when(tiendaRepository.findById(9)).thenReturn(Optional.of(bodega));
        lenient().when(tiendaRepository.findAll()).thenReturn(List.of(zocalo, otra, bodega));
        lenient().when(usuarioRepository.findByUsername("admin")).thenReturn(Optional.of(
                Usuario.builder().idusuario(1).username("admin").rol(Rol.ADMIN).build()));
        lenient().when(usuarioRepository.findByUsername("enc2")).thenReturn(Optional.of(
                Usuario.builder().idusuario(2).username("enc2").rol(Rol.ENCARGADO_TIENDA).tienda(zocalo).build()));
        lenient().when(repository.save(any(GastoFijo.class))).thenAnswer(i -> {
            GastoFijo g = i.getArgument(0);
            if (g.getIdgasto() == null) g.setIdgasto(70);
            return g;
        });
    }

    private static GastoFijo gasto(String monto, LocalDate desde, LocalDate hasta) {
        return GastoFijo.builder().idgasto(1).concepto("Renta").montoMensual(new BigDecimal(monto)).desde(desde).hasta(hasta).build();
    }

    private static GastoFijoRequest peticion(Integer codti, String concepto, String monto, LocalDate desde, LocalDate hasta) {
        return new GastoFijoRequest(codti, concepto, monto == null ? null : new BigDecimal(monto), desde, hasta, null);
    }

    // ── Cuánto le toca a un periodo ───────────────────────────────────────────

    @Test
    @DisplayName("un mes completo cuenta exactamente el monto mensual")
    void mesCompleto() {
        GastoFijo g = gasto("6000", LocalDate.of(2026, 1, 1), null);
        assertThat(GastoFijoService.prorratear(g, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))).isEqualByComparingTo("6000.00");
        assertThat(GastoFijoService.prorratear(g, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28))).isEqualByComparingTo("6000.00");
    }

    @Test
    @DisplayName("una parte del mes cuenta lo proporcional a sus días: 10 de 30 días = la tercera parte")
    void parteDelMes() {
        GastoFijo g = gasto("6000", LocalDate.of(2026, 1, 1), null);
        assertThat(GastoFijoService.prorratear(g, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 10))).isEqualByComparingTo("2000.00");
        assertThat(GastoFijoService.prorratear(g, LocalDate.of(2026, 11, 15), LocalDate.of(2026, 11, 15))).isEqualByComparingTo("200.00");
    }

    @Test
    @DisplayName("un periodo que cruza meses suma la parte de cada mes con sus propios días")
    void periodoQueCruzaMeses() {
        GastoFijo g = gasto("3100", LocalDate.of(2026, 1, 1), null);
        // 16 al 31 de octubre (16 de 31 días) + 1 al 15 de noviembre (15 de 30 días)
        BigDecimal esperado = new BigDecimal("3100").multiply(new BigDecimal("16")).divide(new BigDecimal("31"), 6, java.math.RoundingMode.HALF_UP)
                .add(new BigDecimal("3100").multiply(new BigDecimal("15")).divide(new BigDecimal("30"), 6, java.math.RoundingMode.HALF_UP))
                .setScale(2, java.math.RoundingMode.HALF_UP);
        assertThat(GastoFijoService.prorratear(g, LocalDate.of(2026, 10, 16), LocalDate.of(2026, 11, 15))).isEqualByComparingTo(esperado);
    }

    @Test
    @DisplayName("solo cuenta dentro de su vigencia: empieza en «desde» y termina en «hasta»")
    void vigencia() {
        GastoFijo empiezaALaMitad = gasto("3000", LocalDate.of(2026, 11, 16), null);
        assertThat(GastoFijoService.prorratear(empiezaALaMitad, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))).isEqualByComparingTo("1500.00");   // 15 de 30 días
        GastoFijo terminaAntes = gasto("3000", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 11, 15));
        assertThat(GastoFijoService.prorratear(terminaAntes, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))).isEqualByComparingTo("1500.00");
        assertThat(GastoFijoService.prorratear(terminaAntes, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))).isEqualByComparingTo("0");
        assertThat(GastoFijoService.prorratear(empiezaALaMitad, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31))).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("prorrateados: deja fuera lo que no toca ningún día del periodo")
    void prorrateadosSinCero() {
        GastoFijo vigente = gasto("6000", LocalDate.of(2026, 1, 1), null);
        GastoFijo futuro = gasto("900", LocalDate.of(2027, 1, 1), null);
        when(repository.vigentesEn(any(), any(), anyCollection(), anyBoolean())).thenReturn(List.of(vigente, futuro));

        List<GastoFijoService.Prorrateado> r = service.prorrateados(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), List.of(2), true);

        assertThat(r).hasSize(1);
        assertThat(r.get(0).monto()).isEqualByComparingTo("6000.00");
    }

    // ── Alta, cambio y baja ───────────────────────────────────────────────────

    @Test
    @DisplayName("un administrador da de alta un gasto general (sin sucursal) y uno de sucursal")
    void adminCreaGeneralYDeSucursal() {
        GastoFijoDto general = service.crear(peticion(null, "  Contador  ", "4500", LocalDate.of(2026, 11, 1), null), "admin");
        assertThat(general.ambito()).isEqualTo("Empresa");
        assertThat(general.concepto()).isEqualTo("Contador");
        assertThat(general.vigente()).isTrue();

        GastoFijoDto deSucursal = service.crear(peticion(2, "Renta", "8000", LocalDate.of(2026, 11, 1), null), "admin");
        assertThat(deSucursal.ambito()).isEqualTo("Zócalo");
        assertThat(deSucursal.montoMensual()).isEqualByComparingTo("8000.00");
    }

    @Test
    @DisplayName("un encargado maneja los de su sucursal, pero no los de otra ni los generales")
    void encargadoSoloLosSuyos() {
        service.crear(peticion(2, "Internet", "600", LocalDate.of(2026, 11, 1), null), "enc2");

        assertThatThrownBy(() -> service.crear(peticion(3, "Internet", "600", LocalDate.of(2026, 11, 1), null), "enc2"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.crear(peticion(null, "Contador", "4500", LocalDate.of(2026, 11, 1), null), "enc2"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.listar(3, "enc2"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    @DisplayName("un encargado no puede editar ni quitar el gasto de otra sucursal")
    void encargadoNoTocaLoAjeno() {
        GastoFijo ajeno = GastoFijo.builder().idgasto(5).codti(3).concepto("Renta").montoMensual(new BigDecimal("1000")).desde(LocalDate.of(2026, 1, 1)).build();
        when(repository.findById(5)).thenReturn(Optional.of(ajeno));

        assertThatThrownBy(() -> service.actualizar(5, peticion(2, "Renta", "1", LocalDate.of(2026, 1, 1), null), "enc2"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.eliminar(5, "enc2"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(repository, never()).delete(any());
    }

    @Test
    @DisplayName("el administrador cambia monto y vigencia, y lo puede quitar")
    void adminActualizaYElimina() {
        GastoFijo g = GastoFijo.builder().idgasto(5).codti(2).concepto("Renta").montoMensual(new BigDecimal("8000")).desde(LocalDate.of(2026, 1, 1)).build();
        when(repository.findById(5)).thenReturn(Optional.of(g));

        GastoFijoDto r = service.actualizar(5, peticion(2, "Renta local", "9000", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)), "admin");
        assertThat(r.concepto()).isEqualTo("Renta local");
        assertThat(r.montoMensual()).isEqualByComparingTo("9000.00");
        assertThat(r.hasta()).isEqualTo(LocalDate.of(2026, 12, 31));

        service.eliminar(5, "admin");
        verify(repository).delete(g);
    }

    @Test
    @DisplayName("validaciones: concepto, monto, fechas y almacén")
    void validaciones() {
        LocalDate hoy = LocalDate.of(2026, 11, 1);
        assertBadRequest(peticion(2, " ", "100", hoy, null), "concepto");
        assertBadRequest(peticion(2, "Renta", null, hoy, null), "monto");
        assertBadRequest(peticion(2, "Renta", "0", hoy, null), "monto");
        assertBadRequest(peticion(2, "Renta", "-5", hoy, null), "monto");
        assertBadRequest(peticion(2, "Renta", "100", null, null), "desde");
        assertBadRequest(peticion(2, "Renta", "100", hoy, hoy.minusDays(1)), "anterior");
        assertBadRequest(peticion(9, "Renta", "100", hoy, null), "almacén");
        assertBadRequest(peticion(77, "Renta", "100", hoy, null), "Sucursal no encontrada");
        verify(repository, never()).save(any());
    }

    private void assertBadRequest(GastoFijoRequest r, String mensaje) {
        assertThatThrownBy(() -> service.crear(r, "admin"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getReason()).containsIgnoringCase(mensaje);
                });
    }
}
