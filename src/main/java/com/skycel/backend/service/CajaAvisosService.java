package com.skycel.backend.service;

import com.skycel.backend.domain.entity.MovimientoCaja;
import com.skycel.backend.domain.entity.SesionCaja;
import com.skycel.backend.repository.MovimientoCajaRepository;
import com.skycel.backend.repository.SesionCajaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Los avisos de caja para la administración: un corte con una diferencia grande, una apertura con un dinero distinto al que se dejó
 * en el cajón y cajas que siguen abiertas de un día para otro. Solo avisan: no cambian ni bloquean nada.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CajaAvisosService {

    private static final Set<String> MOTIVOS_DE_TURNO =
            Set.of(MotivoCajaService.FONDO_APERTURA, MotivoCajaService.AJUSTE_APERTURA, MotivoCajaService.RETIRO_CIERRE);
    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM");

    private final SesionCajaRepository     sesionCajaRepository;
    private final MovimientoCajaRepository movimientoCajaRepository;
    private final NotificacionService      notificacionService;

    /** Desde cuánto de faltante o sobrante al cerrar se avisa. */
    @Value("${skycel.caja.aviso-diferencia:200}")
    private BigDecimal diferenciaQueAvisa = new BigDecimal("200");

    /** Desde cuánto de diferencia entre lo que se dejó y con lo que se abre se avisa. */
    @Value("${skycel.caja.aviso-apertura:50}")
    private BigDecimal aperturaQueAvisa = new BigDecimal("50");

    /** Al cerrar la caja: si el faltante o el sobrante es grande. */
    @Transactional
    public void alCerrar(SesionCaja s) {
        BigDecimal dif = s.getDiferencia();
        if (dif == null || dif.abs().compareTo(diferenciaQueAvisa) < 0) return;
        avisar("CORTE_DIFERENCIA", "Corte de " + nombre(s) + ": " + (dif.signum() < 0 ? "faltan " : "sobran ") + dinero(dif.abs())
                + " (el sistema esperaba " + dinero(s.getEfectivoEsperado()) + " y se contaron " + dinero(s.getEfectivoContado()) + ")"
                + (s.getUsuarioCierre() != null ? " · cerró " + s.getUsuarioCierre().getNombreCompleto() : ""), "#/corte/" + s.getIdsesionCaja());
    }

    /**
     * Al abrir la caja: si el fondo no es lo que quedó en el cajón al cerrar (más o menos lo que se haya movido con la caja cerrada,
     * como un traslado que entra a la bodega). {@code anterior} es el último turno cerrado, o null si la caja nunca se había usado.
     */
    @Transactional
    public void alAbrir(SesionCaja nueva, SesionCaja anterior) {
        if (anterior == null || anterior.getFondoSiguiente() == null || anterior.getFechaCierre() == null) return;
        BigDecimal deberiaHaber = anterior.getFondoSiguiente().add(movidoCerrada(nueva.getCaja().getIdCaja(), anterior.getFechaCierre(), nueva.getFechaApertura()));
        BigDecimal dif = nueva.getFondoInicial().subtract(deberiaHaber);
        if (dif.abs().compareTo(aperturaQueAvisa) < 0) return;
        avisar("APERTURA_DIFERENCIA", nombre(nueva) + " abrió caja con " + dinero(nueva.getFondoInicial()) + " y debía haber " + dinero(deberiaHaber)
                + " del turno del " + anterior.getFechaCierre().format(DIA) + ": " + (dif.signum() < 0 ? "faltan " : "hay de más ") + dinero(dif.abs())
                + " · abrió " + nueva.getUsuarioApertura().getNombreCompleto(), "#/corte/" + anterior.getIdsesionCaja());
    }

    @Scheduled(cron = "${skycel.caja.aviso-sin-cerrar.cron:0 20 7 * * *}")   // antes de que las tiendas abran caja
    @Transactional   // aquí y no solo en avisarSinCerrar: llamado desde la misma clase no abre transacción
    public void programada() {
        try {
            int n = avisarSinCerrar(LocalDate.now());
            if (n > 0) log.info("Aviso de cajas sin cerrar: {}", n);
        } catch (RuntimeException e) {
            log.warn("No se pudo avisar de las cajas sin cerrar", e);
        }
    }

    /** Un solo aviso con todas las cajas abiertas desde antes de {@code hoy}. Devuelve cuántas son. */
    @Transactional
    public int avisarSinCerrar(LocalDate hoy) {
        List<SesionCaja> viejas = sesionCajaRepository.findByEstadoOrderByFechaAperturaAsc(SesionCaja.ABIERTA).stream()
                .filter(s -> s.getFechaApertura().toLocalDate().isBefore(hoy))
                .collect(Collectors.toList());
        if (viejas.isEmpty()) return 0;
        String lista = viejas.stream().map(s -> nombre(s) + " (desde el " + s.getFechaApertura().format(DIA) + ")").collect(Collectors.joining(", "));
        avisar("CAJA_SIN_CERRAR", (viejas.size() == 1 ? "Caja sin cerrar: " : viejas.size() + " cajas sin cerrar: ") + lista, "#/caja");
        return viejas.size();
    }

    /** Entradas menos salidas registradas entre el cierre anterior y la apertura, sin contar el retiro ni los ajustes de los turnos. */
    private BigDecimal movidoCerrada(Integer idCaja, LocalDateTime desde, LocalDateTime hasta) {
        BigDecimal suma = BigDecimal.ZERO;
        for (MovimientoCaja m : movimientoCajaRepository.findByCaja_IdCajaAndFechaMovBetweenOrderByFechaMovDesc(idCaja, desde, hasta)) {
            if (MOTIVOS_DE_TURNO.contains(m.getMotivo().getNombre())) continue;
            suma = m.getTipo() != null && m.getTipo() == MotivoCajaService.ENTRADA ? suma.add(m.getMonto()) : suma.subtract(m.getMonto());
        }
        return suma;
    }

    private void avisar(String tipo, String texto, String ruta) {
        notificacionService.notificarAdministradores(tipo, texto.length() <= 250 ? texto : texto.substring(0, 247) + "...", ruta);
    }

    /** La sucursal; si tiene varias cajas con otro nombre, se distingue. */
    private static String nombre(SesionCaja s) {
        String tienda = s.getCaja().getTienda().getNombre();
        String caja = s.getCaja().getNombreCaja();
        return Boolean.FALSE.equals(s.getCaja().getEsCajaPrincipal()) && caja != null ? tienda + " · " + caja : tienda;
    }

    private static String dinero(BigDecimal monto) {
        return VentaService.dineroAviso(monto != null ? monto : BigDecimal.ZERO);
    }
}
