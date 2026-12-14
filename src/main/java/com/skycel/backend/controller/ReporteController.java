package com.skycel.backend.controller;

import com.skycel.backend.service.ReporteResultadosService;
import com.skycel.backend.service.ReporteService;
import com.skycel.backend.shared.dto.StandardApiResponse;
import com.skycel.backend.shared.response.ResponseEntityBuilder;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

/**
 * Reportes gerenciales: comparativo de ventas y utilidad entre sucursales, artículos más vendidos y valor
 * del inventario. Un encargado ve solo su propia sucursal; ROOT/ADMIN pueden comparar todas a la vez.
 */
@RestController
@RequestMapping("/api/reportes")
@RequiredArgsConstructor
@Tag(name = "Reportes", description = "Reportes gerenciales de ventas, utilidad e inventario")
public class ReporteController {

    private final ReporteService reporteService;
    private final com.skycel.backend.service.ReportePayjoyService payjoyService;
    private final ReporteResultadosService resultadosService;
    private final com.skycel.backend.service.MermaService mermaService;

    @GetMapping("/gerencial")
    @PreAuthorize("@permisos.tiene('REPORTES_GERENCIA')")
    @SecurityRequirement(name = "Bearer Authentication")
    public ResponseEntity<StandardApiResponse<Map<String, Object>>> gerencial(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) Integer codti,
            @RequestParam(defaultValue = "false") boolean soloEquipos,
            @RequestParam(required = false) Integer limite,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.ok(reporteService.gerencial(desde, hasta, codti, userDetails.getUsername(), soloEquipos, limite), "reporte");
    }

    /** Equipos vendidos a crédito PayJoy y pagos de clientes recibidos en tienda. Sin fechas: última semana martes–lunes. */
    @GetMapping("/payjoy-semanal")
    @PreAuthorize("@permisos.tiene('REPORTES_GERENCIA')")
    @SecurityRequirement(name = "Bearer Authentication")
    public ResponseEntity<StandardApiResponse<Map<String, Object>>> payjoySemanal(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) Integer codti,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.ok(payjoyService.semanal(desde, hasta, codti, userDetails.getUsername()), "reporte");
    }

    @GetMapping("/mermas")
    @PreAuthorize("@permisos.tiene('INVENTARIO_AJUSTAR')")
    @SecurityRequirement(name = "Bearer Authentication")
    public ResponseEntity<StandardApiResponse<com.skycel.backend.dto.producto.MermaReporteDto>> mermas(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) Integer codti,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.ok(mermaService.reporte(codti, desde, hasta, userDetails.getUsername()),
                "control de mermas");
    }

    @GetMapping("/equipos-rezagados")
    @PreAuthorize("@permisos.tiene('REPORTES_GERENCIA')")
    @SecurityRequirement(name = "Bearer Authentication")
    public ResponseEntity<StandardApiResponse<Map<String, Object>>> equiposRezagados(
            @RequestParam(required = false) Integer dias,
            @RequestParam(required = false) Integer codti,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.ok(reporteService.equiposRezagados(dias, codti, userDetails.getUsername()), "reporte");
    }

    @GetMapping("/caja-consolidada")
    @PreAuthorize("@permisos.tiene('REPORTES_CONSOLIDADOS')")
    @SecurityRequirement(name = "Bearer Authentication")
    public ResponseEntity<StandardApiResponse<Map<String, Object>>> cajaConsolidada(
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.ok(reporteService.cajaConsolidada(userDetails.getUsername()), "reporte");
    }

    @GetMapping("/estado-resultados")
    @PreAuthorize("@permisos.tiene('REPORTES_GERENCIA')")
    @SecurityRequirement(name = "Bearer Authentication")
    public ResponseEntity<StandardApiResponse<Map<String, Object>>> estadoResultados(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) Integer codti,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.ok(resultadosService.estadoResultados(desde, hasta, codti, userDetails.getUsername()), "reporte");
    }

    @GetMapping("/ventas-por-dia")
    @PreAuthorize("@permisos.tiene('REPORTES_GERENCIA')")
    @SecurityRequirement(name = "Bearer Authentication")
    public ResponseEntity<StandardApiResponse<Map<String, Object>>> ventasPorDia(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) Integer codti,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.ok(resultadosService.ventasPorDia(desde, hasta, codti, userDetails.getUsername()), "reporte");
    }

    @GetMapping("/ventas-por-categoria")
    @PreAuthorize("@permisos.tiene('REPORTES_GERENCIA')")
    @SecurityRequirement(name = "Bearer Authentication")
    public ResponseEntity<StandardApiResponse<Map<String, Object>>> ventasPorCategoria(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) Integer codti,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.ok(resultadosService.ventasPorCategoria(desde, hasta, codti, userDetails.getUsername()), "reporte");
    }

    @GetMapping("/sin-movimiento")
    @PreAuthorize("@permisos.tiene('REPORTES_GERENCIA')")
    @SecurityRequirement(name = "Bearer Authentication")
    public ResponseEntity<StandardApiResponse<Map<String, Object>>> sinMovimiento(
            @RequestParam(required = false) Integer dias,
            @RequestParam(required = false) Integer codti,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.ok(resultadosService.sinMovimiento(dias, codti, userDetails.getUsername()), "reporte");
    }
}
