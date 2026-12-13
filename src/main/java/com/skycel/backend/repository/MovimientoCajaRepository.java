package com.skycel.backend.repository;

import com.skycel.backend.domain.entity.MovimientoCaja;
import com.skycel.backend.dto.reporte.CajaTiendaRow;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface MovimientoCajaRepository extends JpaRepository<MovimientoCaja, Integer> {

    /** Último movimiento registrado en una caja (para saber si está abierta y desde cuándo) */
    Optional<MovimientoCaja> findTopByCaja_IdCajaOrderByFechaMovDesc(Integer idCaja);

    Optional<MovimientoCaja> findFirstByClaveOffline(String claveOffline);

    /** El movimiento ligado a otro (por ejemplo, la entrada que el sistema registra en la bodega por un traslado). */
    Optional<MovimientoCaja> findFirstByIdmovRefAndMotivo_Nombre(Integer idmovRef, String nombreMotivo);

    /** Movimientos de una caja desde una fecha/hora en adelante (turno actual), en orden cronológico */
    List<MovimientoCaja> findByCaja_IdCajaAndFechaMovGreaterThanEqualOrderByFechaMovAsc(Integer idCaja, LocalDateTime desde);

    List<MovimientoCaja> findByCaja_IdCajaOrderByFechaMovDesc(Integer idCaja);

    List<MovimientoCaja> findByCaja_IdCajaAndFechaMovBetweenOrderByFechaMovDesc(
            Integer idCaja, LocalDateTime desde, LocalDateTime hasta);

    /** Movimiento automático generado por una operación (ej. observaciones = "Venta #12"). */
    Optional<MovimientoCaja> findFirstByMotivo_IdmotivoAndObservaciones(Integer idmotivo, String observaciones);

    /** Suma de los movimientos de una caja de un tipo (1 = entradas, 2 = salidas). */
    @Query("SELECT COALESCE(SUM(m.monto), 0) FROM MovimientoCaja m " +
           "WHERE m.caja.idCaja = :idCaja AND m.tipo = :tipo")
    BigDecimal totalPorTipo(@Param("idCaja") Integer idCaja, @Param("tipo") Byte tipo);

    /** Totales de entradas/salidas (histórico y de hoy) de TODAS las cajas de cada sucursal, en una sola consulta. */
    @Query("""
            SELECT new com.skycel.backend.dto.reporte.CajaTiendaRow(
                c.tienda.codti, c.tienda.nombre, COUNT(DISTINCT c.idCaja),
                COALESCE(SUM(CASE WHEN m.tipo = 1 THEN m.monto ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN m.tipo = 2 THEN m.monto ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN m.tipo = 1 AND m.fechaMov >= :hoyInicio THEN m.monto ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN m.tipo = 2 AND m.fechaMov >= :hoyInicio THEN m.monto ELSE 0 END), 0))
            FROM Caja c LEFT JOIN MovimientoCaja m ON m.caja = c
            WHERE c.tienda.codti IN :codtis
            GROUP BY c.tienda.codti, c.tienda.nombre
            """)
    List<CajaTiendaRow> consolidadoPorTienda(@Param("codtis") List<Integer> codtis, @Param("hoyInicio") LocalDateTime hoyInicio);

    /** Lo que las cajas de una sucursal sacaron con alguno de esos motivos en un rango de fechas (p. ej. lo que se llevó a Bodega en un día). */
    @Query("""
            SELECT COALESCE(SUM(m.monto), 0) FROM MovimientoCaja m
            WHERE m.tipo = 2 AND m.motivo.nombre IN :motivos AND m.caja.tienda.codti = :codti
              AND m.fechaMov >= :desde AND m.fechaMov < :hasta
            """)
    BigDecimal totalSalidasDeMotivos(@Param("codti") Integer codti, @Param("motivos") java.util.Collection<String> motivos,
                                    @Param("desde") LocalDateTime desde, @Param("hasta") LocalDateTime hasta);

    /** Lo que se movió en las cajas de las sucursales en un rango, por motivo. Filas: motivo, cat_sat, monto. */
    @Query("""
            SELECT m.motivo.nombre, m.motivo.catSat, COALESCE(SUM(m.monto), 0)
            FROM MovimientoCaja m
            WHERE m.tipo = :tipo AND m.fechaMov BETWEEN :desde AND :hasta AND m.caja.tienda.codti IN :codtis
            GROUP BY m.motivo.nombre, m.motivo.catSat
            """)
    List<Object[]> totalesPorMotivo(@Param("tipo") Byte tipo, @Param("desde") LocalDateTime desde,
                                    @Param("hasta") LocalDateTime hasta, @Param("codtis") List<Integer> codtis);
}
