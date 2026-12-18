package com.skycel.backend.controller;

import com.skycel.backend.service.RecepcionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/inventario/recepciones")
@RequiredArgsConstructor
@Tag(name = "Recepción de mercancía")
@SecurityRequirement(name = "Bearer Authentication")
@PreAuthorize("@permisos.tiene('INVENTARIO_EDITAR') and @permisos.tiene('INVENTARIO_AJUSTAR')")
public class RecepcionController {

    private final RecepcionService service;

    @Operation(summary = "Registra la lista completa (alta o entrada); si algo no se puede, no cambia nada")
    @PostMapping
    public ResponseEntity<RecepcionService.Resultado> registrar(@RequestBody RecepcionService.Solicitud solicitud,
                                                               @AuthenticationPrincipal UserDetails user) {
        return ResponseEntity.ok(service.registrar(solicitud, user.getUsername()));
    }
}
