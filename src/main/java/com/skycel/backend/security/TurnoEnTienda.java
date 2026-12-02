package com.skycel.backend.security;

import com.skycel.backend.domain.entity.Tienda;
import com.skycel.backend.domain.entity.Usuario;
import com.skycel.backend.domain.enums.Rol;

/**
 * «Encargado de turno»: quien entra en la computadora de una sucursal (un encargado o un vendedor) trabaja como encargado de esa
 * sucursal mientras dure su sesión, sin importar en qué tienda esté dado de alta. El encargado oficial (el de Configuración →
 * Sucursales) sigue siendo quien responde por el inventario y cobra la comisión: nada de esto cambia la ficha del empleado.
 *
 * <p>El turno vale solo para la petición en curso: lo pone {@link JwtAuthenticationFilter} según la sesión y lo quita al terminar.
 * Al cargar de la base al usuario de la sesión, la entidad toma el puesto y la tienda de turno (ver {@code Usuario.getRol()}).
 */
public final class TurnoEnTienda {

    private record Turno(String username, Tienda tienda) {}

    private static final ThreadLocal<Turno> ACTUAL = new ThreadLocal<>();

    private TurnoEnTienda() {}

    /** ¿Esta persona puede tomar el turno de esa sucursal? Solo encargados y vendedores, y solo en una tienda (ni almacén ni taller). */
    public static boolean admite(Usuario u, Tienda t) {
        if (u == null || t == null) return false;
        Rol rol = u.getRolPropio();
        if (rol != Rol.ENCARGADO_TIENDA && rol != Rol.VENDEDOR) return false;
        return !Boolean.FALSE.equals(t.getActivo()) && !Boolean.TRUE.equals(t.getEsAlmacen()) && !Boolean.TRUE.equals(t.getEsTaller());
    }

    /** La petición en curso es de esta persona y su computadora está en esta sucursal. */
    public static void iniciar(String username, Tienda tienda) {
        ACTUAL.set(new Turno(username, tienda));
    }

    public static void terminar() {
        ACTUAL.remove();
    }

    /** Se llama al cargar un usuario: si es el de la sesión en curso y le corresponde, queda como encargado de turno. */
    public static void aplicar(Usuario u) {
        Turno t = ACTUAL.get();
        if (t == null || u == null || !t.username().equalsIgnoreCase(u.getUsername()) || !admite(u, t.tienda())) return;
        u.entrarDeTurno(t.tienda());
    }
}
