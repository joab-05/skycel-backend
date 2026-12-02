package com.skycel.backend.service;

import com.skycel.backend.domain.entity.Usuario;
import com.skycel.backend.domain.entity.UsuarioSesion;
import com.skycel.backend.dto.auth.LoginRequestDto;
import com.skycel.backend.dto.auth.LoginResponseDto;
import com.skycel.backend.repository.UsuarioSesionRepository;
import com.skycel.backend.security.JwtUtil;
import com.skycel.backend.security.UserDetailsImpl;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final JwtUtil jwtUtil;
    private final UsuarioSesionRepository usuarioSesionRepository;
    private final PermisoService permisoService;
    private final com.skycel.backend.repository.TiendaRepository tiendaRepository;

    @Transactional
    public LoginResponseDto authenticate(LoginRequestDto requestDto, HttpServletRequest request) {
        // Autentica internamente con Spring Security usando BCrypt (Falla con Exception si no existe/no coincide)
        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(requestDto.getUsername(), requestDto.getPassword())
        );

        UserDetailsImpl userDetails = (UserDetailsImpl) authentication.getPrincipal();
        Usuario usuario = userDetails.getUsuario();

        // Encargado de turno: un encargado o vendedor que entra en la computadora de una tienda trabaja como encargado de ESA tienda
        com.skycel.backend.domain.entity.Tienda delEquipo = requestDto.getCodtiEquipo() == null ? null
                : tiendaRepository.findById(requestDto.getCodtiEquipo()).orElse(null);
        boolean deTurno = com.skycel.backend.security.TurnoEnTienda.admite(usuario, delEquipo);
        if (deTurno) usuario.entrarDeTurno(delEquipo);

        // Generamos un UUID único para encapsularlo en el JWT
        String tokenUuid = UUID.randomUUID().toString();

        // Registramos la sesión física en MySQL (Para poder denegar remotamente después si es necesario)
        UsuarioSesion sesion = UsuarioSesion.builder()
                .usuario(usuario)
                // quien no tiene tienda (un administrador o un vendedor) inicia sesión desde la primera sucursal: es solo el registro de la sesión
                .tiendaTerminal(delEquipo != null ? delEquipo
                        : usuario.getTienda() != null ? usuario.getTienda() : tiendaRepository.findAll().stream().findFirst().orElse(null))
                .codtiOperacion(deTurno ? delEquipo.getCodti() : null)
                .tokenUuid(tokenUuid)
                .ipPublica(getClientIP(request))
                .userAgent(request.getHeader("User-Agent"))
                .dispositivoInfo("WEB-BROWSER") // Provisional, luego podrá pasarlo la GUI JavaFX/Movil
                .build();
        usuarioSesionRepository.save(sesion);

        // Fabricamos el Token final pasándole el UUID
        String jwtToken = jwtUtil.generateToken(userDetails, tokenUuid);

        return LoginResponseDto.builder()
                .token(jwtToken)
                .idusuario(usuario.getIdusuario())
                .username(usuario.getUsername())
                .nombreCompleto(usuario.getNombreCompleto())
                .rol(usuario.getRol().name())
                .codti(usuario.getTienda() != null ? usuario.getTienda().getCodti() : null)
                .tecnicoEncargado(Boolean.TRUE.equals(usuario.getTecnicoEncargado()))
                .permisos(permisoService.deUsuario(usuario))
                .deTurno(deTurno)
                .rolPropio(usuario.getRolPropio().name())
                .build();
    }

    private String getClientIP(HttpServletRequest request) {
        String xfHeader = request.getHeader("X-Forwarded-For");
        if (xfHeader == null || xfHeader.isEmpty()) {
            return request.getRemoteAddr();
        }
        return xfHeader.split(",")[0];
    }
}