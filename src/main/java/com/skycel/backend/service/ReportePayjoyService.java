package com.skycel.backend.service;

import com.skycel.backend.repository.CorteServiciosLineaRepository;
import com.skycel.backend.repository.DevolucionDetalleRepository;
import com.skycel.backend.repository.VentaDetalleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

/**
 * Reporte semanal de PayJoy: los equipos que se vendieron a crédito PayJoy y, por separado, los pagos que los clientes
 * hicieron en las tiendas (lo que se captura como «Pagos PayJoy» en el corte de servicios). Por omisión cubre la última
 * semana completa de martes a lunes; el rango y las sucursales se pueden elegir. Un encargado solo ve su sucursal.
 */
@Service
@RequiredArgsConstructor
public class ReportePayjoyService {

    private final ReporteService reporteService;
    private final VentaDetalleRepository ventaDetalleRepository;
    private final CorteServiciosLineaRepository corteLineaRepository;
    private final DevolucionDetalleRepository devolucionDetalleRepository;

    /** La última semana completa de martes a lunes: la que terminó en el lunes más reciente anterior a {@code hoy}. */
    static LocalDate[] ultimaSemanaMartesALunes(LocalDate hoy) {
        LocalDate lunes = hoy.minusDays(1);
        while (lunes.getDayOfWeek() != DayOfWeek.MONDAY) lunes = lunes.minusDays(1);
        return new LocalDate[]{lunes.minusDays(6), lunes};
    }

    @Transactional(readOnly = true)
    public Map<String, Object> semanal(LocalDate desde, LocalDate hasta, Integer codti, String username) {
        ReporteService.Alcance alc = reporteService.alcance(codti, username);
        List<Integer> codtis = alc.codtis();

        LocalDate[] semana = ultimaSemanaMartesALunes(LocalDate.now());
        LocalDate fDesde = desde != null ? desde : semana[0];
        LocalDate fHasta = hasta != null ? hasta : (desde != null ? fDesde : semana[1]);
        if (fDesde.isAfter(fHasta))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha 'desde' no puede ser posterior a 'hasta'.");

        // ── Equipos vendidos a crédito PayJoy ──
        List<Map<String, Object>> equipos = new ArrayList<>();
        Map<Integer, BigDecimal[]> ventasPorTienda = new LinkedHashMap<>();   // [equipos, precio, enganche]
        int devueltos = 0;
        for (Object[] f : ventaDetalleRepository.equiposPayjoyDelPeriodo(fDesde.atStartOfDay(), fHasta.atTime(LocalTime.of(23, 59, 59)), codtis)) {
            Integer iddetalle = (Integer) f[0];
            Integer idtienda = (Integer) f[3];
            BigDecimal precio = (BigDecimal) f[9];
            BigDecimal enganche = (BigDecimal) f[10];
            Long enTramite = devolucionDetalleRepository.cantidadEnTramiteOProcesada(iddetalle);
            boolean devuelto = enTramite != null && enTramite > 0;

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("idventa", f[1]);
            m.put("fecha", f[2]);
            m.put("codti", idtienda);
            m.put("nombreTienda", f[4]);
            m.put("vendedor", f[5]);
            m.put("cliente", f[6]);
            m.put("equipo", f[7]);
            m.put("imei", f[8]);
            m.put("precio", precio);
            m.put("enganche", enganche);
            m.put("plazoMeses", f[11]);
            m.put("devuelto", devuelto);
            equipos.add(m);

            if (devuelto) { devueltos++; continue; }   // una devolución ya no es una venta de PayJoy: no suma
            BigDecimal[] acum = ventasPorTienda.computeIfAbsent(idtienda, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            acum[0] = acum[0].add(BigDecimal.ONE);
            acum[1] = acum[1].add(precio);
            acum[2] = acum[2].add(enganche);
        }
        List<Map<String, Object>> ventasTiendas = new ArrayList<>();
        BigDecimal totEquipos = BigDecimal.ZERO, totPrecio = BigDecimal.ZERO, totEnganche = BigDecimal.ZERO;
        for (Integer id : codtis) {
            BigDecimal[] a = ventasPorTienda.getOrDefault(id, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("codti", id);
            m.put("nombreTienda", alc.nombrePorCodti().get(id));
            m.put("equipos", a[0].longValue());
            m.put("precio", a[1]);
            m.put("enganche", a[2]);
            ventasTiendas.add(m);
            totEquipos = totEquipos.add(a[0]); totPrecio = totPrecio.add(a[1]); totEnganche = totEnganche.add(a[2]);
        }
        ventasTiendas.sort((x, y) -> Long.compare((Long) y.get("equipos"), (Long) x.get("equipos")));

        // ── Pagos recibidos de clientes (corte de servicios) ──
        List<Map<String, Object>> pagosDias = new ArrayList<>();
        Map<Integer, BigDecimal[]> pagosPorTienda = new LinkedHashMap<>();   // [operaciones, monto]
        for (Object[] f : corteLineaRepository.pagosPayjoyDelPeriodo(fDesde, fHasta, codtis)) {
            Integer idtienda = (Integer) f[1];
            BigDecimal ops = BigDecimal.valueOf((Integer) f[3]);
            BigDecimal monto = (BigDecimal) f[4];
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("fecha", f[0]);
            m.put("codti", idtienda);
            m.put("nombreTienda", f[2]);
            m.put("operaciones", f[3]);
            m.put("monto", monto);
            pagosDias.add(m);
            BigDecimal[] acum = pagosPorTienda.computeIfAbsent(idtienda, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            acum[0] = acum[0].add(ops);
            acum[1] = acum[1].add(monto);
        }
        List<Map<String, Object>> pagosTiendas = new ArrayList<>();
        BigDecimal totOps = BigDecimal.ZERO, totMonto = BigDecimal.ZERO;
        for (Integer id : codtis) {
            BigDecimal[] a = pagosPorTienda.getOrDefault(id, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("codti", id);
            m.put("nombreTienda", alc.nombrePorCodti().get(id));
            m.put("operaciones", a[0].longValue());
            m.put("monto", a[1]);
            pagosTiendas.add(m);
            totOps = totOps.add(a[0]); totMonto = totMonto.add(a[1]);
        }
        pagosTiendas.sort((x, y) -> ((BigDecimal) y.get("monto")).compareTo((BigDecimal) x.get("monto")));

        Map<String, Object> ventas = new LinkedHashMap<>();
        ventas.put("totalEquipos", totEquipos.longValue());
        ventas.put("totalPrecio", totPrecio);
        ventas.put("totalEnganche", totEnganche);
        ventas.put("devueltos", devueltos);
        ventas.put("porTienda", ventasTiendas);
        ventas.put("equipos", equipos);

        Map<String, Object> pagos = new LinkedHashMap<>();
        pagos.put("totalOperaciones", totOps.longValue());
        pagos.put("totalMonto", totMonto);
        pagos.put("porTienda", pagosTiendas);
        pagos.put("porDia", pagosDias);

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("desde", fDesde);
        r.put("hasta", fHasta);
        r.put("comparativo", codtis.size() > 1);
        r.put("ventas", ventas);
        r.put("pagos", pagos);
        return r;
    }
}
