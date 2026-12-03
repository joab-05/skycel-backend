package com.skycel.backend.service;

import com.skycel.backend.domain.entity.Producto;
import com.skycel.backend.domain.entity.ProductoMaster;
import com.skycel.backend.repository.ProductoMasterRepository;
import com.skycel.backend.repository.ProductoRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Saca un código de la ficha que compartía con otros y le da la suya, igual a la de antes: se lleva sus filas de todas las
 * sucursales y su historial (ventas, traspasos, órdenes, compras, movimientos, garantías y conteos). El nombre queda provisional;
 * quien separa le pone el definitivo, que tiene que ser distinto del de los demás artículos.
 */
@Component
@RequiredArgsConstructor
public class SeparadorDeFicha {

    /** Documentos que guardan el artículo junto con el código; nombres fijos, nunca datos del usuario. */
    private static final String[] POR_CODIGO = {
            "venta_detalle", "traspaso_detalle", "orden_servicio_detalle", "devolucion_cambio_linea",
            "inventario_auditoria_detalle", "solicitud_descuento",
    };

    /** Documentos que guardan el artículo junto con la fila de la sucursal. */
    private static final String[] POR_PRODUCTO = {"movimiento_inventario", "compra_detalle", "garantia"};

    private final ProductoMasterRepository masterRepository;
    private final ProductoRepository productoRepository;
    private final JdbcTemplate jdbc;

    public ProductoMaster separar(ProductoMaster origen, String codigo) {
        String provisional = origen.getNombreBase() + " (" + codigo + ")";
        ProductoMaster nueva = masterRepository.save(ProductoMaster.builder()
                .nombreBase(provisional.length() > 255 ? provisional.substring(provisional.length() - 255) : provisional)
                .tipo(origen.getTipo())
                .categoria(origen.getCategoria())
                .descripcion(origen.getDescripcion())
                .nombreProducto(origen.getNombreProducto())
                .color(origen.getColor())
                .marca(origen.getMarca())
                .modelo(origen.getModelo())
                .especificaciones(origen.getEspecificaciones())
                .notaAdicional(origen.getNotaAdicional())
                .compatibilidad(origen.getCompatibilidad())
                .tiempoEstimadoMin(origen.getTiempoEstimadoMin())
                .paraReparacion(origen.getParaReparacion())
                .diasGarantia(origen.getDiasGarantia())
                .stockMinimoEquipos(origen.getStockMinimoEquipos())
                .activo(true)
                .build());

        List<Producto> filas = productoRepository.findAllByCodpro(codigo).stream()
                .filter(p -> p.getProductoMaster().getIdprodmaster().equals(origen.getIdprodmaster())).toList();
        filas.forEach(p -> p.setProductoMaster(nueva));
        productoRepository.saveAll(filas);
        productoRepository.flush();

        Integer de = origen.getIdprodmaster(), a = nueva.getIdprodmaster();
        for (String tabla : POR_CODIGO) {
            jdbc.update("UPDATE " + tabla + " SET idprodmaster = ? WHERE idprodmaster = ? AND codpro = ?", a, de, codigo);
        }
        if (!filas.isEmpty()) {
            String marcas = String.join(",", Collections.nCopies(filas.size(), "?"));
            for (String tabla : POR_PRODUCTO) {
                List<Object> datos = new ArrayList<>(List.of(a, de));
                filas.forEach(p -> datos.add(p.getIdproducto()));
                jdbc.update("UPDATE " + tabla + " SET idprodmaster = ? WHERE idprodmaster = ? AND idproducto IN (" + marcas + ")",
                        datos.toArray());
            }
        }
        return nueva;
    }
}
