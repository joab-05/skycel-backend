package com.skycel.backend.controller;

import com.skycel.backend.service.ArticuloEdicionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

/** El módulo «Editar artículos»: solo administradores, porque el nombre y el código cambian en todas las sucursales. */
@RestController
@RequestMapping("/api/articulos/edicion")
@RequiredArgsConstructor
@Tag(name = "Editar artículos", description = "Buscar un artículo por código o IMEI y corregirlo en una sucursal o en todas")
@SecurityRequirement(name = "Bearer Authentication")
@PreAuthorize("hasAnyRole('ROOT','ADMIN') and @permisos.tiene('INVENTARIO_EDITAR')")
public class ArticuloEdicionController {

    private final ArticuloEdicionService service;

    @Operation(summary = "El artículo de un código (o el equipo de un IMEI o serie), con sus datos en cada sucursal")
    @GetMapping
    public ResponseEntity<ArticuloEdicionService.Ficha> buscar(@RequestParam String codigo) {
        return ResponseEntity.ok(service.buscar(codigo));
    }

    @Operation(summary = "Guarda los cambios de un artículo; solo cambia lo que se manda")
    @PutMapping("/{idprodmaster}")
    public ResponseEntity<ArticuloEdicionService.Resultado> guardar(@PathVariable Integer idprodmaster,
                                                                    @RequestBody ArticuloEdicionService.Cambios cambios,
                                                                    @AuthenticationPrincipal UserDetails user) {
        return ResponseEntity.ok(service.guardar(idprodmaster, cambios, user.getUsername()));
    }
}
