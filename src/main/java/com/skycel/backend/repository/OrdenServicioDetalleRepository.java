package com.skycel.backend.repository;

import com.skycel.backend.domain.entity.OrdenServicioDetalle;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface OrdenServicioDetalleRepository extends JpaRepository<OrdenServicioDetalle, Integer> {

    List<OrdenServicioDetalle> findByOrden_IdordenOrderByIddetalle(Integer idorden);

    /** Los renglones de ese artículo en órdenes sin entregar ni cancelar. */
    @org.springframework.data.jpa.repository.Query("SELECT d FROM OrdenServicioDetalle d JOIN FETCH d.orden o " +
            "WHERE d.productoMaster.idprodmaster = :master AND o.estado IN (1, 2, 3)")
    List<OrdenServicioDetalle> enOrdenesAbiertas(@org.springframework.data.repository.query.Param("master") Integer master);
}
