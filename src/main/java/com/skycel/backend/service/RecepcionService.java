package com.skycel.backend.service;

import com.skycel.backend.domain.dto.request.ProductoRequestDTO;
import com.skycel.backend.domain.dto.request.StockAjusteDTO;
import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Recibir mercancía: se registra una lista de una sola vez. Lo que la sucursal ya tiene suma existencia (sin tocar su precio
 * ni su costo); lo demás se da de alta. O entra toda la lista o no entra nada. Cada renglón trae su propio identificador, que
 * queda en el historial: si la misma lista llega dos veces (se cortó la conexión), no se duplica.
 */
@Service
@RequiredArgsConstructor
public class RecepcionService {

    private static final BigDecimal CANTIDAD_MAXIMA = new BigDecimal("100000");
    private static final int RENGLONES_MAXIMOS = 200;
    private static final String MOTIVO = "Recepción de mercancía";

    private final ProductoRepository             productoRepository;
    private final TiendaRepository               tiendaRepository;
    private final UsuarioRepository              usuarioRepository;
    private final MovimientoInventarioRepository movimientoRepository;
    private final ProductoService                productoService;

    /** Un renglón: {@code codpro} si es un artículo que se escaneó; si no, categoría, descripción y color de lo que llegó. */
    public record Linea(String id, String codpro, Short idCategoria, String descripcion, Short idColor,
                        BigDecimal cantidad, BigDecimal costo, BigDecimal precio) {}

    public record Solicitud(Integer codti, Short idProveedor, List<Linea> lineas) {}

    /** Cómo quedó un renglón: su código (para la etiqueta y los envíos), el precio vigente y lo que hay ahora. */
    public record Registrado(String id, String codpro, String nombre, BigDecimal precio, BigDecimal cantidad,
                             BigDecimal existencia, boolean nuevo) {}

    public record Resultado(List<Registrado> articulos) {}

    @Transactional
    public Resultado registrar(Solicitud s, String username) {
        Tienda tienda = tienda(s.codti(), username);
        if (s.lineas() == null || s.lineas().isEmpty()) throw error("La lista está vacía.");
        if (s.lineas().size() > RENGLONES_MAXIMOS) throw error("Son demasiados renglones; regístralos en partes de " + RENGLONES_MAXIMOS + ".");

        List<Registrado> resultado = new ArrayList<>();
        int n = 0;
        for (Linea l : s.lineas()) {
            n++;
            try {
                resultado.add(registrar(tienda, s.idProveedor(), l));
            } catch (ResponseStatusException e) {
                throw new ResponseStatusException(e.getStatusCode(), "No se registró nada. Renglón " + n + ": " + e.getReason());
            }
        }
        return new Resultado(resultado);
    }

    private Registrado registrar(Tienda tienda, Short idProveedor, Linea l) {
        String id = l.id() == null ? "" : l.id().trim();
        if (id.length() < 8 || id.length() > 40) throw error("Falta el identificador del renglón.");
        String referencia = "Recepción " + id;
        MovimientoInventario ya = movimientoRepository.findFirstByReferencia(referencia).orElse(null);
        if (ya != null) {
            Producto p = ya.getProducto();
            return registrado(id, p.getCodpro(), p.getProductoMaster().getNombreBase(), p.getPreciopub(), ya.getCantidad(),
                    p.getStock(), "ALTA".equals(ya.getTipo()));
        }
        BigDecimal cantidad = l.cantidad();
        if (cantidad == null || cantidad.signum() <= 0 || cantidad.compareTo(CANTIDAD_MAXIMA) > 0) {
            throw error("La cantidad debe ser mayor a 0.");
        }

        String codpro = l.codpro() == null ? "" : l.codpro().trim().toUpperCase(java.util.Locale.ROOT);
        Integer codti = tienda.getCodti();
        ProductoRequestDTO alta = new ProductoRequestDTO();
        alta.setCodti(codti);
        alta.setStock(cantidad);

        if (!codpro.isEmpty()) {
            Producto aqui = productoRepository.findByCodproAndTienda_Codti(codpro, codti).orElse(null);
            if (aqui != null) {
                if (Boolean.FALSE.equals(aqui.getActivo())) {
                    throw error("El código «" + codpro + "» está eliminado en " + tienda.getNombre() + ": restáuralo primero.");
                }
                return sumar(id, aqui, cantidad, referencia);
            }
            // Se maneja en otra sucursal: se da de alta aquí con el mismo código y los mismos datos
            Producto origen = productoRepository.findAllByCodpro(codpro).stream()
                    .filter(p -> Boolean.TRUE.equals(p.getActivo())).findFirst()
                    .orElseThrow(() -> error("El código «" + codpro + "» no existe."));
            exigirContable(origen.getProductoMaster());
            alta.setCodpro(codpro);
            alta.setIdProductoMaster(origen.getProductoMaster().getIdprodmaster().longValue());
            alta.setPrecioCompra(origen.getPreciopro());
            alta.setPrecioVenta(origen.getPreciopub());
            alta.setIdColor(origen.getColor() != null ? origen.getColor().getIdcolor() : null);
            alta.setIdProveedor(origen.getProveedor() != null ? origen.getProveedor().getIdproveedor() : idProveedor);
        } else {
            if (l.idCategoria() == null) throw error("Elige la categoría.");
            if (idProveedor == null) throw error("Elige el proveedor.");
            if (l.precio() == null || l.precio().signum() <= 0) throw error("Falta el precio de venta.");
            if (l.costo() != null && l.costo().signum() < 0) throw error("El costo no puede ser negativo.");
            alta.setIdCategoria(l.idCategoria());
            alta.setNombreProducto(l.descripcion());
            alta.setIdColor(l.idColor());
            ProductoMaster articulo = productoService.resolverMasterDelArbol(alta);
            exigirContable(articulo);

            // ¿Ya se tiene aquí? Mismo artículo y mismo color; si hay varios códigos, el del mismo proveedor
            List<Producto> iguales = productoRepository
                    .findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(articulo.getIdprodmaster(), codti).stream()
                    .filter(p -> Objects.equals(l.idColor(), p.getColor() != null ? p.getColor().getIdcolor() : null))
                    .toList();
            if (!iguales.isEmpty()) {
                Producto elegido = iguales.stream()
                        .filter(p -> p.getProveedor() != null && idProveedor.equals(p.getProveedor().getIdproveedor()))
                        .findFirst().orElse(iguales.get(0));
                return sumar(id, elegido, cantidad, referencia);
            }
            alta.setIdProductoMaster(articulo.getIdprodmaster().longValue());
            alta.setPrecioCompra(l.costo() != null ? l.costo() : BigDecimal.ZERO);
            alta.setPrecioVenta(l.precio());
            alta.setIdProveedor(idProveedor);
        }

        var creado = productoService.crearProducto(alta, referencia);
        return registrado(id, creado.getCodpro(), creado.getNombreProductoMaster(), creado.getPreciopub(), cantidad, creado.getStock(), true);
    }

    private Registrado sumar(String id, Producto p, BigDecimal cantidad, String referencia) {
        exigirContable(p.getProductoMaster());
        StockAjusteDTO entrada = new StockAjusteDTO();
        entrada.setTipo("ENTRADA");
        entrada.setCantidad(cantidad);
        entrada.setComentario(MOTIVO);
        var despues = productoService.ajustarStock(p.getCodpro(), p.getTienda().getCodti(), entrada, referencia);
        return registrado(id, p.getCodpro(), p.getProductoMaster().getNombreBase(), p.getPreciopub(), cantidad, despues.getStock(), false);
    }

    private static Registrado registrado(String id, String codpro, String nombre, BigDecimal precio, BigDecimal cantidad,
                                         BigDecimal existencia, boolean nuevo) {
        return new Registrado(id, codpro, nombre, precio, cantidad, existencia, nuevo);
    }

    /** Lo que se recibe por pieza: ni servicios (sin existencia) ni equipos (van por IMEI). */
    private static void exigirContable(ProductoMaster m) {
        if (m.getTipo() == TipoProducto.SERVICIO) throw error("«" + m.getNombreBase() + "» es un servicio: no lleva existencias.");
        if (m.getTipo() == TipoProducto.CELULAR || m.getTipo() == TipoProducto.TABLET) {
            throw error("«" + m.getNombreBase() + "» es un equipo: regístralo por su IMEI en Equipos.");
        }
    }

    /** La sucursal donde entra; quien no es administrador solo recibe en la suya. */
    private Tienda tienda(Integer codti, String username) {
        if (codti == null) throw error("Elige la sucursal.");
        Usuario u = usuarioRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario autenticado no encontrado"));
        if (u.getRol() != Rol.ROOT && u.getRol() != Rol.ADMIN && (u.getTienda() == null || !codti.equals(u.getTienda().getCodti()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo puedes recibir mercancía en tu sucursal.");
        }
        return tiendaRepository.findById(codti).orElseThrow(() -> error("Sucursal no encontrada: " + codti));
    }

    private static ResponseStatusException error(String mensaje) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
    }
}
