package com.skycel.backend.dto.comision;

import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Un abono posterior a una venta a crédito del encargado: cuánto se pagó, el total de la venta y la parte de esa venta
 * que cuenta para su comisión (equipos y accesorios, sin PayJoy ni regalos), para contar solo esa parte del abono.
 */
@Getter
public class PagoBaseEncargadoRow {

    private final Integer idventa;
    private final LocalDateTime fechaVenta;
    private final BigDecimal monto;
    private final BigDecimal totalVenta;
    private final BigDecimal elegibleVenta;

    public PagoBaseEncargadoRow(Integer idventa, LocalDateTime fechaVenta, BigDecimal monto, BigDecimal totalVenta, BigDecimal elegibleVenta) {
        this.idventa = idventa;
        this.fechaVenta = fechaVenta;
        this.monto = monto;
        this.totalVenta = totalVenta;
        this.elegibleVenta = elegibleVenta;
    }
}
