package com.skycel.backend.dto.comision;

import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Una línea vendida por el encargado (proyección JPQL de VentaDetalle) para la base de su comisión: su monto, lo que
 * pagó el cliente en el momento ({@code montoAbonado} de {@code totalVenta}) y si la venta dejó una cuenta por cobrar
 * ({@code idcuenta} no nulo), porque solo entonces lo no abonado queda pendiente.
 */
@Getter
public class LineaBaseEncargadoRow {

    private final Integer idventa;
    private final LocalDateTime fechaVenta;
    private final BigDecimal monto;
    private final BigDecimal totalVenta;
    private final BigDecimal montoAbonado;
    private final Integer idcuenta;

    public LineaBaseEncargadoRow(Integer idventa, LocalDateTime fechaVenta, BigDecimal monto, BigDecimal totalVenta,
                                 BigDecimal montoAbonado, Integer idcuenta) {
        this.idventa = idventa;
        this.fechaVenta = fechaVenta;
        this.monto = monto;
        this.totalVenta = totalVenta;
        this.montoAbonado = montoAbonado;
        this.idcuenta = idcuenta;
    }
}
