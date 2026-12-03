package com.skycel.backend.repository;

import com.skycel.backend.domain.entity.TraspasoDetalle;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TraspasoDetalleRepository extends JpaRepository<TraspasoDetalle, Integer> {

    List<TraspasoDetalle> findByTraspaso_IdtraspasoOrderByIddetalle(Integer idtraspaso);

    /** Los traspasos en que viajó un equipo (por su IMEI o serie). */
    List<TraspasoDetalle> findByImei(String imei);

    /**
     * Renglones de envíos recibidos con faltantes que aún no se resuelven del todo. Filtro opcional por tienda (origen o
     * destino).
     */
    @org.springframework.data.jpa.repository.Query("SELECT d FROM TraspasoDetalle d WHERE d.traspaso.tipo = 1 AND d.traspaso.estado = 2 " +
            "AND d.traspaso.activo = true AND d.traspaso.conFaltantes = true " +
            "AND (d.cantidad - COALESCE(d.cantidadRecibida, 0) - d.cantidadBaja - d.cantidadReintegrada) > 0 " +
            "AND (:codti IS NULL OR d.traspaso.tiendaOrigen.codti = :codti OR d.traspaso.tiendaDestino.codti = :codti) " +
            "ORDER BY d.traspaso.idtraspaso, d.iddetalle")
    List<TraspasoDetalle> faltantesPendientes(@org.springframework.data.repository.query.Param("codti") Integer codti);

    /** Los renglones de envíos sin recibir y de solicitudes sin resolver que llevan ese código o ese artículo. */
    @org.springframework.data.jpa.repository.Query("SELECT d FROM TraspasoDetalle d JOIN FETCH d.traspaso t LEFT JOIN d.productoMaster m " +
            "WHERE t.activo = true AND ((t.tipo = 1 AND t.estado = 1) OR (t.tipo = 2 AND t.estado IN (1, 3))) " +
            "AND (d.codpro IN :codigos OR m.idprodmaster = :master)")
    List<TraspasoDetalle> sinTerminar(@org.springframework.data.repository.query.Param("codigos") java.util.Collection<String> codigos,
                                      @org.springframework.data.repository.query.Param("master") Integer master);
}
