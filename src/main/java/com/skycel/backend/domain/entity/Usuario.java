package com.skycel.backend.domain.entity;

import com.skycel.backend.domain.enums.Rol;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.envers.Audited;

import java.time.LocalDateTime;

@Entity
@Audited
@Table(name = "usuario")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Usuario {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idusuario")
    private Integer idusuario;

    @Column(name = "username", nullable = false, length = 50, unique = true)
    private String username;

    @Column(name = "password", nullable = false, length = 255)
    private String password;

    @Column(name = "nombre_completo", nullable = false, length = 150)
    private String nombreCompleto;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "codti")
    private Tienda tienda;   // el encargado, la de su tienda; los técnicos, el taller; vendedores y administradores nuevos, ninguna

    @Enumerated(EnumType.ORDINAL)
    @Column(name = "rol", nullable = false, columnDefinition = "TINYINT")
    private Rol rol;

    @Column(name = "telefono", length = 20)
    private String telefono;

    @Column(name = "email", length = 100)
    private String email;

    /**
     * Solo para el rol TECNICO: el técnico encargado del equipo. Ve todas las órdenes de su tienda y es quien asigna la
     * reparación a cada técnico.
     */
    @Column(name = "tecnico_encargado", columnDefinition = "TINYINT(1) DEFAULT 0")
    @Builder.Default
    private Boolean tecnicoEncargado = false;

    /** Puede cambiar qué hace cada tipo de usuario (Permisos) aunque no sea ROOT: lo da root a quien de verdad lo necesita. */
    @Column(name = "administra_permisos", columnDefinition = "TINYINT(1) DEFAULT 0")
    @Builder.Default
    private Boolean administraPermisos = false;

    @Column(name = "activo", columnDefinition = "TINYINT DEFAULT 1")
    private Boolean activo;

    @CreationTimestamp
    @Column(name = "fecha_alta", updatable = false)
    private LocalDateTime fechaAlta;

    @Version
    @Column(name = "version")
    private Integer version;

    // ── Encargado de turno (ver TurnoEnTienda): no se guarda en la base ────────

    @Transient
    @lombok.Setter(AccessLevel.NONE)
    @lombok.Getter(AccessLevel.NONE)
    private Tienda tiendaDeTurno;

    @PostLoad
    void aplicarTurno() {
        com.skycel.backend.security.TurnoEnTienda.aplicar(this);
    }

    /** Desde ahora (solo en esta petición) actúa como encargado de esa sucursal. */
    public void entrarDeTurno(Tienda t) {
        this.tiendaDeTurno = t;
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean enTurno() {
        return tiendaDeTurno != null;
    }

    /** El puesto con el que trabaja ahora: de turno en una tienda es encargado. La base de datos conserva el suyo. */
    public Rol getRol() {
        return tiendaDeTurno != null ? Rol.ENCARGADO_TIENDA : rol;
    }

    /** La sucursal en la que trabaja ahora. */
    public Tienda getTienda() {
        return tiendaDeTurno != null ? tiendaDeTurno : tienda;
    }

    /** El puesto de su ficha (para nómina, descansos y listados). */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Rol getRolPropio() {
        return rol;
    }

    /** La sucursal de su ficha. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Tienda getTiendaPropia() {
        return tienda;
    }
}
