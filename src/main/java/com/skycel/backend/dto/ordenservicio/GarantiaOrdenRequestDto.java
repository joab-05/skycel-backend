package com.skycel.backend.dto.ordenservicio;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** La garantía que se le da a una reparación: cuánto dura y, si hace falta, qué cubre. */
@Data
public class GarantiaOrdenRequestDto {

    @NotNull(message = "Indica cuánto dura la garantía")
    @Min(value = 1, message = "La garantía es de al menos 1 día")
    @Max(value = 1095, message = "La garantía no puede pasar de 3 años (1095 días)")
    private Integer dias;

    @Size(max = 200, message = "La nota de la garantía admite hasta 200 caracteres")
    private String nota;
}
