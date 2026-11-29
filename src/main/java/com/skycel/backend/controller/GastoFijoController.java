package com.skycel.backend.controller;

import com.skycel.backend.dto.reporte.GastoFijoDtos.GastoFijoDto;
import com.skycel.backend.dto.reporte.GastoFijoDtos.GastoFijoRequest;
import com.skycel.backend.service.GastoFijoService;
import com.skycel.backend.shared.dto.StandardApiResponse;
import com.skycel.backend.shared.response.ResponseEntityBuilder;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Gastos fijos mensuales por sucursal y generales de la empresa (los que el estado de resultados resta de la utilidad). */
@RestController
@RequestMapping("/api/gastos-fijos")
@RequiredArgsConstructor
@SecurityRequirement(name = "Bearer Authentication")
@PreAuthorize("@permisos.tiene('REPORTES_GERENCIA')")
@Tag(name = "Gastos fijos", description = "Renta, luz, internet y demás gastos mensuales, por sucursal y de la empresa")
public class GastoFijoController {

    private final GastoFijoService service;

    @GetMapping
    public ResponseEntity<StandardApiResponse<List<GastoFijoDto>>> listar(@RequestParam(required = false) Integer codti,
                                                                          @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.ok(service.listar(codti, userDetails.getUsername()), "gastosFijos");
    }

    @PostMapping
    public ResponseEntity<StandardApiResponse<GastoFijoDto>> crear(@RequestBody GastoFijoRequest body,
                                                                   @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.created(service.crear(body, userDetails.getUsername()), "gastoFijo");
    }

    @PutMapping("/{idgasto}")
    public ResponseEntity<StandardApiResponse<GastoFijoDto>> actualizar(@PathVariable Integer idgasto, @RequestBody GastoFijoRequest body,
                                                                        @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntityBuilder.updated(service.actualizar(idgasto, body, userDetails.getUsername()), "gastoFijo");
    }

    @DeleteMapping("/{idgasto}")
    public ResponseEntity<Void> eliminar(@PathVariable Integer idgasto, @AuthenticationPrincipal UserDetails userDetails) {
        service.eliminar(idgasto, userDetails.getUsername());
        return ResponseEntity.noContent().build();
    }
}
