package com.skycel.backend.repository;

import com.skycel.backend.domain.entity.UsuarioSesion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UsuarioSesionRepository extends JpaRepository<UsuarioSesion, Integer> {

    Optional<UsuarioSesion> findByTokenUuidAndFechaSalidaIsNull(String tokenUuid);

    /** Quienes hoy están (o estuvieron) de turno en la sucursal: reciben los avisos de la tienda. */
    @Query("SELECT DISTINCT s.usuario FROM UsuarioSesion s WHERE s.codtiOperacion = :codti AND s.fechaSalida IS NULL "
            + "AND s.fechaIngreso >= :desde AND s.usuario.activo = true")
    java.util.List<com.skycel.backend.domain.entity.Usuario> deTurno(@Param("codti") Integer codti,
                                                                   @Param("desde") java.time.LocalDateTime desde);

    @Modifying
    @Query("UPDATE UsuarioSesion s SET s.fechaSalida = CURRENT_TIMESTAMP WHERE s.tokenUuid = :uuid")
    int invalidateSession(@Param("uuid") String uuid);
}
