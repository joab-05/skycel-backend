package com.skycel.backend.security;

import com.skycel.backend.domain.entity.Tienda;
import com.skycel.backend.domain.entity.Usuario;
import com.skycel.backend.domain.enums.Rol;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TurnoEnTiendaTest {

    private final Tienda zocalo = Tienda.builder().codti(2).nombre("Zócalo").activo(true).build();
    private final Tienda mina = Tienda.builder().codti(3).nombre("Mina").activo(true).build();
    private final Tienda almacen = Tienda.builder().codti(1).nombre("Administración").activo(true).esAlmacen(true).build();
    private final Tienda taller = Tienda.builder().codti(7).nombre("Taller").activo(true).esTaller(true).build();

    @AfterEach
    void limpiar() {
        TurnoEnTienda.terminar();
    }

    private Usuario usuario(String username, Rol rol, Tienda tienda) {
        return Usuario.builder().idusuario(1).username(username).rol(rol).tienda(tienda).build();
    }

    @Test
    @DisplayName("un vendedor que entra en la computadora de una tienda es el encargado de turno de esa tienda; su ficha no cambia")
    void vendedorDeTurno() {
        Usuario ana = usuario("ana", Rol.VENDEDOR, null);
        TurnoEnTienda.iniciar("ana", mina);
        TurnoEnTienda.aplicar(ana);

        assertThat(ana.enTurno()).isTrue();
        assertThat(ana.getRol()).isEqualTo(Rol.ENCARGADO_TIENDA);
        assertThat(ana.getTienda()).isSameAs(mina);
        assertThat(ana.getRolPropio()).isEqualTo(Rol.VENDEDOR);
        assertThat(ana.getTiendaPropia()).isNull();
        assertThat(new UserDetailsImpl(ana).getAuthorities()).extracting(Object::toString).containsExactly("ROLE_ENCARGADO_TIENDA");
    }

    @Test
    @DisplayName("el encargado de una tienda que cubre otra trabaja en la que está, no en la suya")
    void encargadoCubriendo() {
        Usuario juan = usuario("juan", Rol.ENCARGADO_TIENDA, zocalo);
        TurnoEnTienda.iniciar("Juan", mina);
        TurnoEnTienda.aplicar(juan);

        assertThat(juan.getTienda()).isSameAs(mina);
        assertThat(juan.getTiendaPropia()).isSameAs(zocalo);
    }

    @Test
    @DisplayName("no toman turno administradores ni técnicos, ni se toma en el almacén, en el taller o en una tienda desactivada")
    void quienNo() {
        for (Rol rol : new Rol[]{Rol.ROOT, Rol.ADMIN, Rol.TECNICO}) {
            assertThat(TurnoEnTienda.admite(usuario("x", rol, null), mina)).as(rol.name()).isFalse();
        }
        Usuario ana = usuario("ana", Rol.VENDEDOR, null);
        assertThat(TurnoEnTienda.admite(ana, almacen)).isFalse();
        assertThat(TurnoEnTienda.admite(ana, taller)).isFalse();
        assertThat(TurnoEnTienda.admite(ana, Tienda.builder().codti(9).activo(false).build())).isFalse();
        assertThat(TurnoEnTienda.admite(ana, null)).isFalse();
    }

    @Test
    @DisplayName("el turno solo toca al usuario de la sesión y termina con la petición")
    void soloElDeLaSesion() {
        Usuario otro = usuario("pedro", Rol.VENDEDOR, null);
        TurnoEnTienda.iniciar("ana", mina);
        TurnoEnTienda.aplicar(otro);
        assertThat(otro.enTurno()).isFalse();
        assertThat(otro.getRol()).isEqualTo(Rol.VENDEDOR);

        TurnoEnTienda.terminar();
        Usuario ana = usuario("ana", Rol.VENDEDOR, null);
        TurnoEnTienda.aplicar(ana);
        assertThat(ana.enTurno()).isFalse();
    }
}
