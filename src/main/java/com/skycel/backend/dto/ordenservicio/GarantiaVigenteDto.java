package com.skycel.backend.dto.ordenservicio;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Una reparación anterior que todavía está en garantía; se avisa al recibir un equipo del mismo IMEI o cliente. */
public record GarantiaVigenteDto(Integer idorden, String folio, String equipo, String sucursal, LocalDateTime fechaEntrega,
                                 Integer diasGarantia, LocalDate garantiaHasta, String nota, boolean mismoEquipo) {}
