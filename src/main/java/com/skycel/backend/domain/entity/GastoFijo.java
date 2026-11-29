package com.skycel.backend.domain.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Un gasto que se paga todos los meses sin importar lo que se venda (renta, luz, internet, sueldos de oficina...). Alimenta el estado de
 * resultados: de cada mes se toma la parte proporcional a los días del periodo que se consulta. Sin sucursal ({@code codti} nulo) es un
 * gasto general de la empresa; con sucursal, es de esa sucursal.
 */
@Entity
@Table(name = "gasto_fijo", indexes = @Index(name = "idx_gasto_fijo_codti", columnList = "codti"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GastoFijo {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idgasto")
    private Integer idgasto;

    /** La sucursal a la que pertenece; nulo = gasto general de la empresa. */
    @Column(name = "codti")
    private Integer codti;

    @Column(name = "concepto", nullable = false, length = 100)
    private String concepto;

    /** Lo que cuesta cada mes. */
    @Column(name = "monto_mensual", nullable = false, precision = 12, scale = 2)
    private BigDecimal montoMensual;

    /** Primer día en que se cuenta. */
    @Column(name = "desde", nullable = false)
    private LocalDate desde;

    /** Último día en que se cuenta; nulo = sigue vigente. */
    @Column(name = "hasta")
    private LocalDate hasta;

    @Column(name = "notas", length = 255)
    private String notas;

    @Column(name = "modificado_por", length = 50)
    private String modificadoPor;

    @CreationTimestamp
    @Column(name = "creado_el", updatable = false)
    private LocalDateTime creadoEl;

    @UpdateTimestamp
    @Column(name = "modificado_el")
    private LocalDateTime modificadoEl;
}
