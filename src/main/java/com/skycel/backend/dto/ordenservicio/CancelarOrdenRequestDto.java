package com.skycel.backend.dto.ordenservicio;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CancelarOrdenRequestDto {

    @NotBlank(message = "El motivo de la cancelación es obligatorio")
    @Size(max = 255, message = "El motivo no puede exceder los 255 caracteres")
    private String motivo;

    /**
     * Obligatorio cuando la orden tiene anticipos: {@code DEVOLVER} (el efectivo sale de la caja donde entró; lo pagado con tarjeta
     * o transferencia se devuelve por fuera) o {@code CARGO_REVISION} (el anticipo se queda y se registra como venta de revisión).
     */
    @Pattern(regexp = "DEVOLVER|CARGO_REVISION", message = "El destino del anticipo es DEVOLVER o CARGO_REVISION")
    private String destinoAnticipo;

    /** Forma anterior de pedir la devolución: {@code true} equivale a DEVOLVER. */
    private Boolean devolverAnticipo;

    /** Caja de la venta del cargo por revisión; sin indicarla, la principal de la sucursal. */
    private Integer idCaja;
}
