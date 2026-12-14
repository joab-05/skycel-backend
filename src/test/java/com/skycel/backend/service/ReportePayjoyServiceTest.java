package com.skycel.backend.service;

import com.skycel.backend.domain.entity.Tienda;
import com.skycel.backend.repository.CorteServiciosLineaRepository;
import com.skycel.backend.repository.DevolucionDetalleRepository;
import com.skycel.backend.repository.VentaDetalleRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ReportePayjoyService")
class ReportePayjoyServiceTest {

    @Mock ReporteService reporteService;
    @Mock VentaDetalleRepository ventaDetalleRepository;
    @Mock CorteServiciosLineaRepository corteLineaRepository;
    @Mock DevolucionDetalleRepository devolucionDetalleRepository;
    @InjectMocks ReportePayjoyService service;

    private void dosTiendas() {
        when(reporteService.alcance(any(), any())).thenReturn(new ReporteService.Alcance(
                List.<Tienda>of(), List.of(1, 2), Map.of(1, "Mina", 2, "Superche")));
    }

    private Object[] equipo(int iddetalle, int codti, String tienda, String precio, String enganche) {
        return new Object[]{iddetalle, 100 + iddetalle, LocalDateTime.of(2026, 12, 9, 12, 0), codti, tienda, "Vendedor", null,
                "Samsung A15", "35000000000000" + iddetalle, new BigDecimal(precio), new BigDecimal(enganche), 6};
    }

    @Test
    @DisplayName("por omisión toma la última semana completa de martes a lunes")
    void semanaPorOmision() {
        // lunes 14-dic-2026: la semana completa más reciente es martes 1 a lunes 7
        assertThat(ReportePayjoyService.ultimaSemanaMartesALunes(LocalDate.of(2026, 12, 14)))
                .containsExactly(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7));
        // martes 15: acaba de cerrar la semana del 8 al 14
        assertThat(ReportePayjoyService.ultimaSemanaMartesALunes(LocalDate.of(2026, 12, 15)))
                .containsExactly(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 14));
        // domingo 13
        assertThat(ReportePayjoyService.ultimaSemanaMartesALunes(LocalDate.of(2026, 12, 13)))
                .containsExactly(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7));
    }

    @Test
    @DisplayName("suma equipos y enganches por sucursal, deja ceros y no cuenta lo devuelto")
    @SuppressWarnings("unchecked")
    void ventasPorTienda() {
        dosTiendas();
        when(ventaDetalleRepository.equiposPayjoyDelPeriodo(any(), any(), anyList())).thenReturn(List.of(
                equipo(1, 1, "Mina", "3000.00", "500.00"),
                equipo(2, 1, "Mina", "4000.00", "800.00"),
                equipo(3, 1, "Mina", "5000.00", "900.00")));
        when(devolucionDetalleRepository.cantidadEnTramiteOProcesada(3)).thenReturn(1L);
        when(devolucionDetalleRepository.cantidadEnTramiteOProcesada(1)).thenReturn(0L);
        when(devolucionDetalleRepository.cantidadEnTramiteOProcesada(2)).thenReturn(0L);
        when(corteLineaRepository.pagosPayjoyDelPeriodo(any(), any(), anyList())).thenReturn(List.of());

        Map<String, Object> r = service.semanal(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 14), null, "admin");

        Map<String, Object> ventas = (Map<String, Object>) r.get("ventas");
        assertThat(ventas.get("totalEquipos")).isEqualTo(2L);
        assertThat((BigDecimal) ventas.get("totalPrecio")).isEqualByComparingTo("7000");
        assertThat((BigDecimal) ventas.get("totalEnganche")).isEqualByComparingTo("1300");
        assertThat(ventas.get("devueltos")).isEqualTo(1);
        assertThat((List<?>) ventas.get("equipos")).hasSize(3);
        List<Map<String, Object>> tiendas = (List<Map<String, Object>>) ventas.get("porTienda");
        assertThat(tiendas).hasSize(2);
        assertThat(tiendas.get(0).get("nombreTienda")).isEqualTo("Mina");
        assertThat(tiendas.get(1).get("equipos")).isEqualTo(0L);
    }

    @Test
    @DisplayName("los pagos recibidos salen aparte, sumados por sucursal")
    @SuppressWarnings("unchecked")
    void pagosRecibidos() {
        dosTiendas();
        when(ventaDetalleRepository.equiposPayjoyDelPeriodo(any(), any(), anyList())).thenReturn(List.of());
        when(corteLineaRepository.pagosPayjoyDelPeriodo(eq(LocalDate.of(2026, 12, 8)), eq(LocalDate.of(2026, 12, 14)), anyList()))
                .thenReturn(List.of(
                        new Object[]{LocalDate.of(2026, 12, 8), 2, "Superche", 5, new BigDecimal("2500.00")},
                        new Object[]{LocalDate.of(2026, 12, 9), 2, "Superche", 3, new BigDecimal("1500.00")},
                        new Object[]{LocalDate.of(2026, 12, 9), 1, "Mina", 2, new BigDecimal("900.00")}));

        Map<String, Object> r = service.semanal(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 14), null, "admin");

        Map<String, Object> pagos = (Map<String, Object>) r.get("pagos");
        assertThat(pagos.get("totalOperaciones")).isEqualTo(10L);
        assertThat((BigDecimal) pagos.get("totalMonto")).isEqualByComparingTo("4900");
        List<Map<String, Object>> tiendas = (List<Map<String, Object>>) pagos.get("porTienda");
        assertThat(tiendas.get(0).get("nombreTienda")).isEqualTo("Superche");
        assertThat((BigDecimal) tiendas.get(0).get("monto")).isEqualByComparingTo("4000");
        assertThat((List<?>) pagos.get("porDia")).hasSize(3);
    }

    @Test
    @DisplayName("rechaza un rango al revés")
    void rangoAlReves() {
        dosTiendas();
        assertThatThrownBy(() -> service.semanal(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 8), null, "admin"))
                .isInstanceOf(ResponseStatusException.class);
    }
}
