package com.skycel.backend.dto.reporte;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Lo que entra y sale de la API de gastos fijos. */
public final class GastoFijoDtos {

    private GastoFijoDtos() {
    }

    /** Alta y cambio. {@code codti} vacío = gasto general de la empresa; {@code hasta} vacío = sigue vigente. */
    public record GastoFijoRequest(Integer codti, String concepto, BigDecimal montoMensual, LocalDate desde, LocalDate hasta, String notas) {
    }

    /** {@code ambito}: el nombre de la sucursal, o «Empresa» si es general. */
    public record GastoFijoDto(Integer idgasto, Integer codti, String ambito, String concepto, BigDecimal montoMensual,
                               LocalDate desde, LocalDate hasta, String notas, boolean vigente) {
    }
}
