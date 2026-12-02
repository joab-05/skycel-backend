package com.skycel.backend.dto.auth;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class LoginRequestDto {
    @NotBlank(message = "El nombre de usuario es obligatorio")
    private String username;

    @NotBlank(message = "La contraseña es obligatoria")
    private String password;

    /** La sucursal de la computadora donde se inicia (la manda JSystem); la web no la manda. */
    private Integer codtiEquipo;
}
