package com.skycel.backend.controller;

import com.skycel.backend.service.AjusteExistenciasService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** El módulo «Ajuste de existencias»: solo administradores, porque eligen la sucursal. */
@RestController
@RequestMapping("/api/inventario/ajustes")
@RequiredArgsConstructor
@Tag(name = "Ajuste de existencias", description = "Descontar, incrementar o marcar rezagada una lista de artículos de una sucursal")
@SecurityRequirement(name = "Bearer Authentication")
@PreAuthorize("hasAnyRole('ROOT','ADMIN') and @permisos.tiene('INVENTARIO_AJUSTAR')")
public class AjusteExistenciasController {

    private final AjusteExistenciasService service;

    @Operation(summary = "Busca en la sucursal por código, IMEI o serie (exacto) o por nombre")
    @GetMapping("/buscar")
    public ResponseEntity<AjusteExistenciasService.Busqueda> buscar(@RequestParam Integer codti, @RequestParam String texto) {
        return ResponseEntity.ok(service.buscar(codti, texto));
    }

    @Operation(summary = "Lo marcado como rezagado en la sucursal")
    @GetMapping("/rezagados")
    public ResponseEntity<List<AjusteExistenciasService.Articulo>> rezagados(@RequestParam Integer codti) {
        return ResponseEntity.ok(service.rezagados(codti));
    }

    @Operation(summary = "Aplica la lista completa; si algo no se puede, no cambia nada")
    @PostMapping
    public ResponseEntity<AjusteExistenciasService.Resultado> aplicar(@RequestBody AjusteExistenciasService.Solicitud solicitud,
                                                                      @AuthenticationPrincipal UserDetails user) {
        return ResponseEntity.ok(service.aplicar(solicitud, user.getUsername()));
    }
}
