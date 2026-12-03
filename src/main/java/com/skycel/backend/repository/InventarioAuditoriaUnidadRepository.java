package com.skycel.backend.repository;

import com.skycel.backend.domain.entity.InventarioAuditoriaUnidad;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface InventarioAuditoriaUnidadRepository extends JpaRepository<InventarioAuditoriaUnidad, Long> {

    List<InventarioAuditoriaUnidad> findByInventarioAuditoria_IdinventarioOrderByIdAsc(Integer idinventario);

    Optional<InventarioAuditoriaUnidad> findByInventarioAuditoria_IdinventarioAndImei(Integer idinventario, String imei);

    /** Los equipos de ese artículo, contados en inventarios físicos que siguen abiertos o en revisión. */
    @org.springframework.data.jpa.repository.Query("SELECT u FROM InventarioAuditoriaUnidad u JOIN FETCH u.inventarioAuditoria a " +
            "WHERE a.estado IN (0, 1) AND u.productoMaster.idprodmaster = :master")
    List<InventarioAuditoriaUnidad> enInventariosAbiertos(@org.springframework.data.repository.query.Param("master") Integer master);
}
