package com.skycel.backend.service;

import com.skycel.backend.domain.entity.*;
import com.skycel.backend.repository.MovimientoCajaRepository;
import com.skycel.backend.repository.SesionCajaRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Los avisos de caja para la administración (sin Spring ni base de datos). */
@ExtendWith(MockitoExtension.class)
class CajaAvisosServiceTest {

    @Mock private SesionCajaRepository     sesionCajaRepository;
    @Mock private MovimientoCajaRepository movimientoCajaRepository;
    @Mock private NotificacionService      notificacionService;

    @InjectMocks
    private CajaAvisosService service;

    private final Tienda mina = Tienda.builder().codti(3).nombre("Mina").build();
    private final Caja caja = Caja.builder().idCaja(3).nombreCaja("Caja Mina").tienda(mina).esCajaPrincipal(true).build();
    private final Usuario abigail = Usuario.builder().idusuario(4).username("abigail").nombreCompleto("Abigail").build();
    private final LocalDateTime ayer = LocalDateTime.of(2026, 12, 3, 20, 0);
    private final LocalDateTime hoy = LocalDateTime.of(2026, 12, 4, 9, 0);

    private SesionCaja corte(String esperado, String contado) {
        return SesionCaja.builder().idsesionCaja(90).caja(caja).usuarioApertura(abigail).usuarioCierre(abigail)
                .fechaApertura(ayer.minusHours(10)).fechaCierre(ayer)
                .efectivoEsperado(new BigDecimal(esperado)).efectivoContado(new BigDecimal(contado))
                .diferencia(new BigDecimal(contado).subtract(new BigDecimal(esperado)))
                .fondoSiguiente(new BigDecimal("500")).estado(SesionCaja.CERRADA).build();
    }

    private SesionCaja apertura(String fondo) {
        return SesionCaja.builder().idsesionCaja(91).caja(caja).usuarioApertura(abigail).fechaApertura(hoy)
                .fondoInicial(new BigDecimal(fondo)).estado(SesionCaja.ABIERTA).build();
    }

    private MovimientoCaja mov(String motivo, byte tipo, String monto) {
        return MovimientoCaja.builder().motivo(CatMotivo.builder().nombre(motivo).build()).tipo(tipo).monto(new BigDecimal(monto)).build();
    }

    private String avisado(String tipo, String ruta) {
        ArgumentCaptor<String> texto = ArgumentCaptor.forClass(String.class);
        verify(notificacionService).notificarAdministradores(eq(tipo), texto.capture(), eq(ruta));
        return texto.getValue();
    }

    @Test
    @DisplayName("corte con un faltante o sobrante grande: avisa cuánto, con el enlace al corte")
    void corteConDiferencia() {
        service.alCerrar(corte("5000", "4600"));

        assertThat(avisado("CORTE_DIFERENCIA", "#/corte/90")).contains("Mina", "faltan $400", "$5,000", "$4,600", "Abigail");
    }

    @Test
    @DisplayName("corte con diferencia chica: no avisa")
    void corteCasiCuadrado() {
        service.alCerrar(corte("5000", "5199.50"));
        service.alCerrar(corte("5000", "4800.50"));

        verifyNoInteractions(notificacionService);
    }

    @Test
    @DisplayName("abrir con menos de lo que quedó en el cajón: avisa con el corte anterior")
    void aperturaConMenos() {
        when(movimientoCajaRepository.findByCaja_IdCajaAndFechaMovBetweenOrderByFechaMovDesc(3, ayer, hoy)).thenReturn(List.of());

        service.alAbrir(apertura("300"), corte("1000", "1000"));

        assertThat(avisado("APERTURA_DIFERENCIA", "#/corte/90")).contains("$300", "$500", "faltan $200", "03/12");
    }

    @Test
    @DisplayName("lo que se movió con la caja cerrada se toma en cuenta; el retiro y los ajustes de turno no")
    void aperturaConMovimientosEntreTurnos() {
        when(movimientoCajaRepository.findByCaja_IdCajaAndFechaMovBetweenOrderByFechaMovDesc(3, ayer, hoy)).thenReturn(List.of(
                mov("Traslado a bodega", MotivoCajaService.ENTRADA, "1000"),
                mov("Gasto operativo", MotivoCajaService.SALIDA, "200"),
                mov(MotivoCajaService.RETIRO_CIERRE, MotivoCajaService.SALIDA, "800"),
                mov(MotivoCajaService.AJUSTE_APERTURA, MotivoCajaService.ENTRADA, "99")));

        service.alAbrir(apertura("1300"), corte("1000", "1000"));   // 500 + 1000 − 200

        verifyNoInteractions(notificacionService);
    }

    @Test
    @DisplayName("la primera apertura de una caja no tiene con qué compararse")
    void primeraApertura() {
        service.alAbrir(apertura("300"), null);

        verifyNoInteractions(notificacionService, movimientoCajaRepository);
    }

    @Test
    @DisplayName("cajas abiertas desde antes de hoy: un solo aviso con todas; las de hoy no cuentan")
    void sinCerrar() {
        SesionCaja vieja = apertura("0");
        vieja.setFechaApertura(LocalDateTime.of(2026, 11, 1, 9, 0));
        SesionCaja otra = apertura("0");
        otra.setCaja(Caja.builder().idCaja(8).nombreCaja("Caja chica").esCajaPrincipal(false).tienda(Tienda.builder().codti(7).nombre("Taller").build()).build());
        otra.setFechaApertura(ayer);
        when(sesionCajaRepository.findByEstadoOrderByFechaAperturaAsc(SesionCaja.ABIERTA)).thenReturn(List.of(vieja, otra, apertura("0")));

        assertThat(service.avisarSinCerrar(LocalDate.of(2026, 12, 4))).isEqualTo(2);

        assertThat(avisado("CAJA_SIN_CERRAR", "#/caja")).contains("2 cajas sin cerrar", "Mina (desde el 01/11)", "Taller · Caja chica (desde el 03/12)");
    }

    @Test
    @DisplayName("todas cerradas o abiertas hoy: no avisa")
    void nadaPendiente() {
        when(sesionCajaRepository.findByEstadoOrderByFechaAperturaAsc(SesionCaja.ABIERTA)).thenReturn(List.of(apertura("0")));

        assertThat(service.avisarSinCerrar(LocalDate.of(2026, 12, 4))).isZero();

        verify(notificacionService, never()).notificarAdministradores(any(), any(), any());
    }
}
