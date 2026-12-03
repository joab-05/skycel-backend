package com.skycel.backend.controller;

import com.skycel.backend.service.EliminacionService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/articulos/eliminar")
@RequiredArgsConstructor
@Tag(name = "Eliminar registros", description = "Quitar artículos, equipos mal capturados y catálogos sin uso, conservando el historial")
@SecurityRequirement(name = "Bearer Authentication")
@PreAuthorize("hasAnyRole('ROOT','ADMIN') and @permisos.tiene('INVENTARIO_EDITAR')")
public class EliminacionController {

    public record Motivo(String motivo) {}
    public record Equipo(String imei, String motivo) {}
    public record Catalogos(List<EliminacionService.Elemento> elementos, String motivo) {}

    private final EliminacionService service;

    @GetMapping("/buscar")
    public EliminacionService.Busqueda buscar(@RequestParam String texto) {
        return service.buscar(texto);
    }

    @GetMapping("/articulo/{id}")
    public EliminacionService.Ficha ficha(@PathVariable Integer id) {
        return service.ficha(id);
    }

    @PostMapping("/articulo/{id}")
    public EliminacionService.Registro eliminar(@PathVariable Integer id, @RequestBody Motivo cuerpo,
                                                @AuthenticationPrincipal UserDetails user) {
        return service.eliminarArticulo(id, cuerpo.motivo(), user.getUsername());
    }

    @PostMapping("/articulo/{id}/sucursal/{codti}")
    public EliminacionService.Registro quitarDeSucursal(@PathVariable Integer id, @PathVariable Integer codti,
                                                        @RequestBody Motivo cuerpo, @AuthenticationPrincipal UserDetails user) {
        return service.quitarDeSucursal(id, codti, cuerpo.motivo(), user.getUsername());
    }

    @PostMapping("/equipo")
    public EliminacionService.Registro anularEquipo(@RequestBody Equipo cuerpo, @AuthenticationPrincipal UserDetails user) {
        return service.anularEquipo(cuerpo.imei(), cuerpo.motivo(), user.getUsername());
    }

    @GetMapping("/catalogos")
    public List<EliminacionService.Sobrante> sinUso() {
        return service.sinUso();
    }

    @PostMapping("/catalogos")
    @PreAuthorize("hasAnyRole('ROOT','ADMIN') and @permisos.tiene('CATALOGOS_EDITAR')")
    public Map<String, Integer> eliminarCatalogos(@RequestBody Catalogos cuerpo, @AuthenticationPrincipal UserDetails user) {
        return Map.of("eliminados", service.eliminarCatalogos(cuerpo.elementos(), cuerpo.motivo(), user.getUsername()));
    }

    @GetMapping("/registros")
    public List<EliminacionService.Registro> registros() {
        return service.registros();
    }

    @PostMapping("/registros/{id}/restaurar")
    public EliminacionService.Registro restaurar(@PathVariable Long id, @AuthenticationPrincipal UserDetails user) {
        return service.restaurar(id, user.getUsername());
    }
}
