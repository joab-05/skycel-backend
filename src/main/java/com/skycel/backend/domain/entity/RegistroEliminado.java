package com.skycel.backend.domain.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Lo que se quitó desde «Eliminar registros»: qué era, quién, por qué y lo necesario para restaurarlo. Nada se borra de la base:
 * el registro eliminado queda inactivo (o, en un equipo, anulado) y aquí se guarda cómo estaba.
 */
@Entity
@Table(name = "registro_eliminado")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class RegistroEliminado {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idregistro")
    private Long id;

    /** ARTICULO, SUCURSAL, EQUIPO, COLOR, SECCION, DESCRIPCION, CATEGORIA o PROVEEDOR. */
    @Column(name = "tipo", nullable = false, length = 20)
    private String tipo;

    @Column(name = "idreferencia", nullable = false)
    private Long idReferencia;

    @Column(name = "nombre", nullable = false, length = 255)
    private String nombre;

    /** El código del artículo o el IMEI/serie del equipo. */
    @Column(name = "codigo", length = 120)
    private String codigo;

    @Column(name = "motivo", length = 255)
    private String motivo;

    /** Piezas o equipos que se quitaron de las existencias. */
    @Column(name = "piezas", precision = 12, scale = 2)
    private BigDecimal piezas;

    /** Cómo estaba (JSON): lo que hay que devolver al restaurar. */
    @Column(name = "detalle", columnDefinition = "TEXT")
    private String detalle;

    @Column(name = "usuario", length = 120)
    private String usuario;

    @Column(name = "fecha", nullable = false)
    private LocalDateTime fecha;

    @Column(name = "restaurado_por", length = 120)
    private String restauradoPor;

    @Column(name = "fecha_restauracion")
    private LocalDateTime fechaRestauracion;
}
