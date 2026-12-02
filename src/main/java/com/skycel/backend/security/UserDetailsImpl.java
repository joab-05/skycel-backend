package com.skycel.backend.security;

import com.skycel.backend.domain.entity.Usuario;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

@AllArgsConstructor
public class UserDetailsImpl implements UserDetails {

    @Getter
    private final Usuario usuario;

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        List<GrantedAuthority> autoridades = new ArrayList<>();
        autoridades.add(new SimpleGrantedAuthority("ROLE_" + usuario.getRol().name()));
        // El técnico encargado tiene permisos de más (ver PermisoService.EXTRAS_TECNICO_ENCARGADO)
        if (usuario.getRol() == com.skycel.backend.domain.enums.Rol.TECNICO && Boolean.TRUE.equals(usuario.getTecnicoEncargado())) {
            autoridades.add(new SimpleGrantedAuthority(com.skycel.backend.service.PermisoService.TECNICO_ENCARGADO));
        }
        return autoridades;
    }

    @Override
    public String getPassword() {
        return usuario.getPassword();
    }

    @Override
    public String getUsername() {
        return usuario.getUsername();
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return usuario.getActivo();
    }
}
