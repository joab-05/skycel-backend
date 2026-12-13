package com.skycel.backend.dto.servicios;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
public class CorteServiciosResponseDto {
    private Integer idcorte;
    private Integer codti;
    private String  nombreTienda;
    private LocalDate fecha;
    /** 1 Capturado, 2 Confirmado, 3 Confirmado con diferencias */
    private Byte    estado;
    private String  estadoDisplay;
    private String  nombreCaptura;
    private LocalDateTime fechaCaptura;
    private String  observaciones;
    private String  nombreConfirma;
    private LocalDateTime fechaConfirmacion;
    private String  comentarioConfirmacion;
    private BigDecimal totalMonto;
    private BigDecimal totalComision;
    /** Lo vendido (importe de los servicios, sin contar los que solo se cuentan, como PayJoy). */
    private BigDecimal totalVendido;
    /** Lo que le queda al negocio de todo el corte (sin contar los servicios que solo se cuentan). */
    private BigDecimal totalGanancia;
    /** Suma de lo que reporta el proveedor (null mientras no se confirme). */
    private BigDecimal totalProveedor;
    /** Suma de las diferencias (monto - proveedor). */
    private BigDecimal totalDiferencia;
    /** Efectivo que se entregó a Bodega ese día según el corte (null si no se capturó). No suma a los totales. */
    private BigDecimal efectivoBodega;
    /** Lo que la caja de la sucursal entregó a Bodega ese día («Traslado a bodega» y retiros por cierre de caja), para compararlo con lo capturado. */
    private BigDecimal trasladoEnCaja;
    private List<LineaDto> lineas;

    @Data
    @Builder
    public static class LineaDto {
        private Integer idlinea;
        private Integer idtipo;
        private String  nombre;
        private BigDecimal comisionPorOperacion;
        private Integer operaciones;
        private BigDecimal monto;
        private BigDecimal comision;
        private BigDecimal porcentajeGanancia;
        private BigDecimal costoPorOperacion;
        /** Lo que queda de ganancia en este servicio. */
        private BigDecimal ganancia;
        /** true = el servicio solo se cuenta (no tiene ganancia calculada). */
        private Boolean soloConteo;
        private BigDecimal saldoInicial;
        private BigDecimal fondeo;
        private BigDecimal saldoFinal;
        /** saldoInicial + fondeo - saldoFinal: lo que bajó el saldo del proveedor (solo si se capturaron los tres). */
        private BigDecimal consumoSaldo;
        /** consumoSaldo - monto: si el saldo bajó distinto a lo que se dice que se operó. */
        private BigDecimal diferenciaSaldo;
        private BigDecimal montoProveedor;
        /** monto - montoProveedor (solo después de confirmar). */
        private BigDecimal diferencia;
    }
}
