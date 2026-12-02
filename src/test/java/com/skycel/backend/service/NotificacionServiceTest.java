package com.skycel.backend.service;

import com.skycel.backend.domain.entity.Notificacion;
import com.skycel.backend.domain.entity.Usuario;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.repository.NotificacionRepository;
import com.skycel.backend.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Pruebas unitarias de los avisos por usuario (sin Spring ni base de datos). */
@ExtendWith(MockitoExtension.class)
class NotificacionServiceTest {

    @Mock private NotificacionRepository notificacionRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private com.skycel.backend.repository.UsuarioSesionRepository usuarioSesionRepository;

    @InjectMocks
    private NotificacionService service;

    private Usuario ana, admin, root;

    @BeforeEach
    void setUp() {
        ana = Usuario.builder().idusuario(1).username("ana").rol(Rol.VENDEDOR).build();
        admin = Usuario.builder().idusuario(2).username("admin").rol(Rol.ADMIN).build();
        root = Usuario.builder().idusuario(3).username("root").rol(Rol.ROOT).build();
        lenient().when(usuarioRepository.findByUsername("ana")).thenReturn(Optional.of(ana));
        lenient().when(usuarioRepository.findByRolAndActivoTrue(Rol.ADMIN)).thenReturn(List.of(admin));
        lenient().when(usuarioRepository.findByRolAndActivoTrue(Rol.ROOT)).thenReturn(List.of(root));
    }

    private Notificacion aviso(int id, Usuario destino, boolean leida) {
        return Notificacion.builder().idnotificacion(id).usuarioDestino(destino).tipo("X").titulo("t" + id).leida(leida).build();
    }

    @Test
    @DisplayName("notificarAdministradores: un aviso para cada ADMIN y cada ROOT activo")
    void avisaAAdministradores() {
        service.notificarAdministradores("VENTA_PAYJOY", "Venta con PayJoy", "#/caja");

        ArgumentCaptor<Notificacion> cap = ArgumentCaptor.forClass(Notificacion.class);
        verify(notificacionRepository, times(2)).save(cap.capture());
        assertThat(cap.getAllValues()).extracting(n -> n.getUsuarioDestino().getUsername()).containsExactlyInAnyOrder("admin", "root");
        assertThat(cap.getAllValues()).allSatisfy(n -> {
            assertThat(n.getTipo()).isEqualTo("VENTA_PAYJOY");
            assertThat(n.getRuta()).isEqualTo("#/caja");
            assertThat(n.getLeida()).isFalse();
        });
    }

    @Test
    @DisplayName("marcarLeidas: marca solo los avisos de la lista que son del usuario y siguen sin leer")
    void marcaSoloLaLista() {
        Notificacion pendiente1 = aviso(10, ana, false);
        Notificacion pendiente2 = aviso(11, ana, false);
        Notificacion yaLeida = aviso(12, ana, true);
        when(notificacionRepository.findByIdnotificacionInAndUsuarioDestino_Idusuario(anyCollection(), eq(1)))
                .thenReturn(List.of(pendiente1, pendiente2, yaLeida));

        int marcadas = service.marcarLeidas(List.of(10, 11, 12), "ana");

        assertThat(marcadas).isEqualTo(2);
        assertThat(pendiente1.getLeida()).isTrue();
        assertThat(pendiente1.getFechaLeida()).isNotNull();
        assertThat(pendiente2.getLeida()).isTrue();
        verify(notificacionRepository).saveAll(List.of(pendiente1, pendiente2));
    }

    @Test
    @DisplayName("marcarLeidas: una lista vacía no hace nada")
    void listaVacia() {
        assertThat(service.marcarLeidas(List.of(), "ana")).isZero();
        assertThat(service.marcarLeidas(null, "ana")).isZero();
        verifyNoInteractions(notificacionRepository);
    }

    @Test
    @DisplayName("marcarLeidas: la consulta pide solo los avisos del propio usuario (nunca toca los de otra persona)")
    void soloLosDelUsuario() {
        when(notificacionRepository.findByIdnotificacionInAndUsuarioDestino_Idusuario(any(), eq(1))).thenReturn(List.of());

        service.marcarLeidas(List.of(99), "ana");

        verify(notificacionRepository).findByIdnotificacionInAndUsuarioDestino_Idusuario(List.of(99), 1);
        verify(notificacionRepository, never()).findById(any());
    }
}
