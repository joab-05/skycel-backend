package com.skycel.backend.security;

import com.skycel.backend.domain.entity.UsuarioSesion;
import com.skycel.backend.repository.UsuarioSesionRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;
    private final UserDetailsServiceImpl userDetailsService;
    private final UsuarioSesionRepository usuarioSesionRepository;
    private final com.skycel.backend.repository.TiendaRepository tiendaRepository;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/swagger-ui") || 
               path.startsWith("/v3/api-docs") || 
               path.startsWith("/api-docs") ||
               path.startsWith("/swagger-resources") ||
               path.startsWith("/webjars");
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {

        final String authHeader = request.getHeader("Authorization");
        final String jwt;
        final String username;
        final String uuid;

        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        jwt = authHeader.substring(7);
        try {
            username = jwtUtil.extractUsername(jwt);
            uuid = jwtUtil.extractUuid(jwt);

            if (username != null && SecurityContextHolder.getContext().getAuthentication() == null) {
                // Verify that the logical session is still valid in MySQL and token is valid
                Optional<UsuarioSesion> sesion = usuarioSesionRepository.findByTokenUuidAndFechaSalidaIsNull(uuid);
                boolean isSessionValid = sesion.isPresent();

                // antes de cargar al usuario: si la sesión es de una computadora de tienda, queda como encargado de turno
                Integer codtiTurno = isSessionValid ? sesion.get().getCodtiOperacion() : null;
                if (codtiTurno != null) {
                    tiendaRepository.findById(codtiTurno).ifPresent(t -> TurnoEnTienda.iniciar(username, t));
                }
                UserDetails userDetails = this.userDetailsService.loadUserByUsername(username);

                if (isSessionValid && jwtUtil.validateToken(jwt, userDetails)) {
                    UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                            userDetails, null, userDetails.getAuthorities()
                    );
                    authToken.setDetails(new SesionWebDetails(request, sesion.get().getIdsesion()));
                    SecurityContextHolder.getContext().setAuthentication(authToken);
                }
            }
        } catch (Exception e) {
            // Ignored, token either expired or invalid. SecurityContext will remain null.
        }

        try {
            filterChain.doFilter(request, response);
        } finally {
            TurnoEnTienda.terminar();
        }
    }
}
