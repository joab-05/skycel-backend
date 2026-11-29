package com.skycel.backend.repository;

import com.skycel.backend.domain.entity.GastoFijo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

@Repository
public interface GastoFijoRepository extends JpaRepository<GastoFijo, Integer> {

    List<GastoFijo> findAllByOrderByConceptoAsc();

    List<GastoFijo> findByCodtiOrderByConceptoAsc(Integer codti);

    /**
     * Los que se cuentan en algún día del periodo: de las sucursales indicadas y, si {@code generales} es verdadero, también los de la
     * empresa (sin sucursal).
     */
    @Query("select g from GastoFijo g where g.desde <= :hasta and (g.hasta is null or g.hasta >= :desde) "
            + "and (g.codti in :codtis or (:generales = true and g.codti is null)) order by g.concepto")
    List<GastoFijo> vigentesEn(@Param("desde") LocalDate desde, @Param("hasta") LocalDate hasta,
                               @Param("codtis") Collection<Integer> codtis, @Param("generales") boolean generales);
}
