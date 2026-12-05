package com.skycel.backend.dto.ordenservicio;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Lo que ve el cliente al consultar su orden con el folio, sin iniciar sesión: seguimiento, lo que dejó, el diagnóstico, lo que
 * debe pagar y las fotos de su equipo. Nunca técnico ni otros empleados, datos del cliente, código de desbloqueo, refacciones,
 * costos ni las anotaciones internas de la bitácora.
 */
@Data
@Builder
public class OrdenServicioPublicaResponseDto {
    private String  folio;
    /** Marca y modelo del equipo. */
    private String  equipo;
    /** IMEI o serie enmascarado: solo los últimos 4 caracteres. */
    private String  imei;
    private String  sucursal;
    private String  sucursalTelefono;
    private String  sucursalDireccion;
    private String  estado;
    /** Explicación del estado en lenguaje para el cliente. */
    private String  mensaje;
    private LocalDateTime fechaIngreso;
    private LocalDate     fechaPromesa;
    private java.time.LocalDateTime fechaPromesaHora;
    private LocalDateTime fechaLista;
    private LocalDateTime fechaEntrega;
    /** Garantía del trabajo, una vez entregado. */
    private Integer   diasGarantia;
    private LocalDate garantiaHasta;
    private String    garantiaNota;
    private String    fallaReportada;
    private String    accesorios;
    private String    diagnostico;
    /** Precio de la reparación; null mientras no haya nada que cobrar. */
    private BigDecimal total;
    private BigDecimal anticipo;
    /** Lo que falta pagar al recoger; null si ya se entregó. */
    private BigDecimal saldo;
    /** El precio todavía espera que el cliente lo autorice. */
    private boolean    cotizacionPendiente;
    /** Fotos del equipo; cada una se pide aparte con el mismo folio y teléfono. */
    private List<FotoDto> fotos;
    /** Solo los cambios de estado, sin anotaciones internas. */
    private List<PasoDto> avance;

    @Data
    @Builder
    public static class PasoDto {
        private String        estado;
        private LocalDateTime fecha;
    }

    @Data
    @Builder
    public static class FotoDto {
        private Integer       idfoto;
        private String        descripcion;
        private LocalDateTime fecha;
    }
}
