package com.skycel.backend.service;

import com.skycel.backend.domain.entity.Color;
import com.skycel.backend.domain.entity.ProductoMaster;
import com.skycel.backend.dto.traspaso.TraspasoLineaResponseDto;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TraspasoOrdenTest {

    private static TraspasoLineaResponseDto linea(String modelo, String color, int cantidad) {
        return TraspasoLineaResponseDto.builder().modelo(modelo).nombreProducto(modelo + " " + color)
                .cantidad(BigDecimal.valueOf(cantidad)).build();
    }

    @Test
    void juntaPorModeloYDeMayorAMenorCantidad() {
        List<TraspasoLineaResponseDto> orden = TraspasoService.ordenadas(List.of(
                linea("Mica A15", "Negro", 2), linea("Funda A15", "Rojo", 1), linea("Mica A15", "Verde", 9),
                linea("funda a15", "Azul", 5), linea("Audífonos", "Blanco", 3), linea("Funda A15", "Negro", 5)));
        assertThat(orden).extracting(TraspasoLineaResponseDto::getNombreProducto).containsExactly(
                "Audífonos Blanco", "funda a15 Azul", "Funda A15 Negro", "Funda A15 Rojo", "Mica A15 Verde", "Mica A15 Negro");
    }

    @Test
    void elModeloEsElNombreSinElColor() {
        Color azul = new Color();
        azul.setNombre("Azul");
        assertThat(TraspasoService.modeloDe(ProductoMaster.builder().nombreBase("Funda A15 Azul").color(azul).build())).isEqualTo("Funda A15");
        assertThat(TraspasoService.modeloDe(ProductoMaster.builder().nombreBase("Funda A15").build())).isEqualTo("Funda A15");
        assertThat(TraspasoService.modeloDe(ProductoMaster.builder().nombreBase("Funda Azulazul").color(azul).build())).isEqualTo("Funda Azulazul");
    }
}
