package com.skycel.backend.repository;

import com.skycel.backend.domain.entity.CorteServiciosLinea;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

@Repository
public interface CorteServiciosLineaRepository extends JpaRepository<CorteServiciosLinea, Integer> {

    List<CorteServiciosLinea> findByCorte_IdcorteOrderByIdlinea(Integer idcorte);

    void deleteByCorte_Idcorte(Integer idcorte);

    boolean existsByTipo_Idtipo(Integer idtipo);

    /** Lo capturado como «Pagos PayJoy» en los cortes de servicios del rango. Columnas: fecha, codti, tienda, operaciones, monto. */
    @Query("""
            SELECT l.corte.fecha, l.corte.tienda.codti, l.corte.tienda.nombre, l.operaciones, l.monto
            FROM CorteServiciosLinea l
            WHERE LOWER(l.nombreTipo) LIKE '%payjoy%' AND l.corte.fecha BETWEEN :desde AND :hasta
            AND l.corte.tienda.codti IN :codtis
            ORDER BY l.corte.fecha, l.corte.tienda.nombre
            """)
    List<Object[]> pagosPayjoyDelPeriodo(@Param("desde") LocalDate desde, @Param("hasta") LocalDate hasta,
                                         @Param("codtis") List<Integer> codtis);
}
