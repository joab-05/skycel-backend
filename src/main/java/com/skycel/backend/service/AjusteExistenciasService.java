package com.skycel.backend.service;

import com.skycel.backend.domain.dto.request.StockAjusteDTO;
import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.*;

/**
 * El módulo «Ajuste de existencias»: en una sucursal se arma una lista (escaneando o capturando cantidades) y se descuenta, se
 * incrementa o se marca como rezagada toda junta. Primero se revisa la lista completa: si algo no se puede, no cambia nada.
 * Cada movimiento queda en el historial y en el Control de mermas con su motivo y el folio de la operación.
 */
@Service
@RequiredArgsConstructor
public class AjusteExistenciasService {

    public static final String DESCONTAR = "DESCONTAR", INCREMENTAR = "INCREMENTAR",
            MARCAR_REZAGADO = "MARCAR_REZAGADO", QUITAR_REZAGADO = "QUITAR_REZAGADO";
    private static final int MAX_RESULTADOS = 30;

    private final ProductoRepository productoRepository;
    private final ProductoImeiRepository imeiRepository;
    private final TiendaRepository tiendaRepository;
    private final MovimientoInventarioRepository movimientoRepository;
    private final ProductoService productoService;
    private final EquipoService equipoService;
    private final PermisoService permisoService;

    /** Un artículo de la sucursal (por su código) o un equipo (por su IMEI o serie). */
    public record Articulo(String tipo, boolean equipo, String codigo, String imei, String nombre, BigDecimal existencia,
                           BigDecimal costo, boolean rezagado) {}

    /** {@code exacto}: el texto era un código, IMEI o serie (un escaneo); si no, es una búsqueda por nombre. */
    public record Busqueda(boolean exacto, List<Articulo> articulos) {}

    public record Linea(String codigo, String imei, BigDecimal cantidad) {}

    /** {@code folio} lo pone quien envía: si la misma lista llega dos veces (se cortó la conexión), solo se aplica una. */
    public record Solicitud(Integer codti, String accion, String motivo, String notas, String folio, List<Linea> lineas) {}

    public record Resultado(int articulos, BigDecimal piezas) {}

    // ── Buscar ───────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public Busqueda buscar(Integer codti, String texto) {
        Tienda tienda = tienda(codti);
        String buscado = texto == null ? "" : texto.trim().toUpperCase(Locale.ROOT);
        if (buscado.isEmpty()) throw error("Escribe o escanea el código, IMEI o nombre del artículo.");
        boolean verCostos = permisoService.tiene("COSTOS_VER");

        Optional<Producto> fila = productoRepository.findByCodproAndTienda_Codti(buscado, codti).filter(AjusteExistenciasService::vigente);
        if (fila.isPresent()) {
            Producto p = fila.get();
            exigirContable(p.getProductoMaster());
            return new Busqueda(true, List.of(articulo(p, verCostos)));
        }
        Optional<ProductoImei> unidad = imeiRepository.findByImei(buscado);
        if (unidad.isPresent()) {
            return new Busqueda(true, List.of(articulo(exigirDisponible(unidad.get(), tienda), verCostos)));
        }
        if (!productoRepository.findAllByCodpro(buscado).isEmpty()) {
            throw error(HttpStatus.NOT_FOUND, "El código «" + buscado + "» no está registrado en " + tienda.getNombre() + ".");
        }

        List<String> palabras = Arrays.stream(plano(buscado).split("\\s+")).toList();
        List<Articulo> hallados = productoRepository.findActivosConDetalleByTienda(codti).stream()
                .filter(p -> vigente(p) && contable(p.getProductoMaster()))
                .filter(p -> {
                    String donde = plano(p.getProductoMaster().getNombreBase() + " " + p.getCodpro());
                    return palabras.stream().allMatch(donde::contains);
                })
                .sorted(Comparator.comparing((Producto p) -> p.getProductoMaster().getNombreBase(), String.CASE_INSENSITIVE_ORDER))
                .limit(MAX_RESULTADOS)
                .map(p -> articulo(p, verCostos))
                .toList();
        if (hallados.isEmpty()) {
            throw error(HttpStatus.NOT_FOUND, "En " + tienda.getNombre() + " no hay nada con «" + texto.trim()
                    + "». Los equipos se buscan por su IMEI o serie.");
        }
        return new Busqueda(false, hallados);
    }

    /** Lo que está marcado como rezagado en la sucursal. */
    @Transactional(readOnly = true)
    public List<Articulo> rezagados(Integer codti) {
        tienda(codti);
        boolean verCostos = permisoService.tiene("COSTOS_VER");
        List<Articulo> lista = new ArrayList<>();
        productoRepository.findActivosConDetalleByTienda(codti).stream()
                .filter(p -> Boolean.TRUE.equals(p.getRezagado()) && vigente(p) && contable(p.getProductoMaster()))
                .forEach(p -> lista.add(articulo(p, verCostos)));
        imeiRepository.deLaSucursal(codti, List.of(ProductoImei.DISPONIBLE)).stream()
                .filter(u -> Boolean.TRUE.equals(u.getRezagado()))
                .forEach(u -> lista.add(articulo(u, verCostos)));
        lista.sort(Comparator.comparing(Articulo::nombre, String.CASE_INSENSITIVE_ORDER));
        return lista;
    }

    // ── Aplicar ──────────────────────────────────────────────────────────────

    @Transactional
    public Resultado aplicar(Solicitud s, String username) {
        String accion = s.accion() == null ? "" : s.accion().trim().toUpperCase(Locale.ROOT);
        if (!List.of(DESCONTAR, INCREMENTAR, MARCAR_REZAGADO, QUITAR_REZAGADO).contains(accion)) throw error("Elige qué hacer con la lista.");
        boolean mueve = accion.equals(DESCONTAR) || accion.equals(INCREMENTAR);
        Tienda tienda = tienda(s.codti());
        if (s.lineas() == null || s.lineas().isEmpty()) throw error("La lista está vacía.");

        String motivo = s.motivo() == null ? "" : s.motivo().trim();
        String referencia = null;
        if (mueve) {
            if (motivo.length() < 3) throw error("Elige el motivo: queda registrado en el Control de mermas.");
            if (s.notas() != null && !s.notas().isBlank()) motivo = motivo + " - " + s.notas().trim();
            if (motivo.length() > 255) motivo = motivo.substring(0, 255);
            String folio = s.folio() == null ? "" : s.folio().trim();
            if (folio.length() < 8 || folio.length() > 40) throw error("Falta el folio de la operación.");
            referencia = "Ajuste " + folio;
            if (movimientoRepository.existsByReferencia(referencia)) {
                throw error(HttpStatus.CONFLICT, "Esta lista ya se había aplicado. Revisa las existencias antes de volver a capturarla.");
            }
        }

        // 1. Revisar todo: lo que se junta (el mismo código escaneado varias veces) y lo que no se puede
        Map<String, BigDecimal> porCodigo = new LinkedHashMap<>();
        Set<String> equipos = new LinkedHashSet<>();
        for (Linea l : s.lineas()) {
            if (l.imei() != null && !l.imei().isBlank()) {
                equipos.add(l.imei().trim().toUpperCase(Locale.ROOT));
            } else if (l.codigo() != null && !l.codigo().isBlank()) {
                BigDecimal cantidad = l.cantidad() == null ? BigDecimal.ZERO : l.cantidad();
                if (mueve && cantidad.signum() <= 0) throw error("La cantidad de «" + l.codigo() + "» debe ser mayor a 0.");
                porCodigo.merge(l.codigo().trim().toUpperCase(Locale.ROOT), cantidad, BigDecimal::add);
            } else {
                throw error("Hay un renglón sin código ni IMEI.");
            }
        }
        List<String> problemas = new ArrayList<>();
        porCodigo.forEach((codigo, cantidad) -> {
            Producto p = productoRepository.findByCodproAndTienda_Codti(codigo, s.codti()).filter(AjusteExistenciasService::vigente).orElse(null);
            if (p == null) {
                problemas.add("«" + codigo + "» no está registrado en " + tienda.getNombre() + ".");
            } else if (!contable(p.getProductoMaster())) {
                problemas.add("«" + p.getProductoMaster().getNombreBase() + "» no se maneja por cantidad.");
            } else if (accion.equals(DESCONTAR) && cantidad.compareTo(existencia(p)) > 0) {
                problemas.add(p.getProductoMaster().getNombreBase() + ": quieres descontar " + numero(cantidad)
                        + " y solo hay " + numero(existencia(p)) + ".");
            }
        });
        for (String imei : equipos) {
            if (accion.equals(INCREMENTAR)) {
                problemas.add("El equipo " + imei + " no se suma por cantidad: dalo de alta o reactívalo en Equipos.");
                continue;
            }
            ProductoImei u = imeiRepository.findByImei(imei).orElse(null);
            if (u == null) problemas.add("No hay ningún equipo con el IMEI o serie " + imei + ".");
            else if (!disponibleEn(u, tienda)) problemas.add("El equipo " + imei + " no está disponible en " + tienda.getNombre() + ".");
        }
        if (!problemas.isEmpty()) {
            throw error(HttpStatus.CONFLICT, "No se aplicó nada. " + String.join(" ", problemas.subList(0, Math.min(6, problemas.size())))
                    + (problemas.size() > 6 ? " (y " + (problemas.size() - 6) + " más)" : ""));
        }

        // 2. Aplicar
        BigDecimal piezas = BigDecimal.ZERO;
        for (Map.Entry<String, BigDecimal> e : porCodigo.entrySet()) {
            if (mueve) {
                StockAjusteDTO dto = new StockAjusteDTO();
                // un incremento se registra como AJUSTE (fija la nueva existencia) para que salga en el Control de mermas, no como entrada
                dto.setTipo(accion.equals(DESCONTAR) ? "SALIDA" : "AJUSTE");
                dto.setCantidad(accion.equals(DESCONTAR) ? e.getValue() : existencia(
                        productoRepository.findByCodproAndTienda_Codti(e.getKey(), s.codti()).orElseThrow()).add(e.getValue()));
                dto.setComentario(motivo);
                productoService.ajustarStock(e.getKey(), s.codti(), dto, referencia);
                piezas = piezas.add(e.getValue());
            } else {
                productoService.marcarRezagado(e.getKey(), s.codti(), accion.equals(MARCAR_REZAGADO));
            }
        }
        for (String imei : equipos) {
            if (accion.equals(DESCONTAR)) {
                equipoService.darDeBaja(imei, motivo, username, referencia);
                piezas = piezas.add(BigDecimal.ONE);
            } else {
                equipoService.marcarRezagado(imei, accion.equals(MARCAR_REZAGADO), username);
            }
        }
        return new Resultado(porCodigo.size() + equipos.size(), piezas);
    }

    // ── Piezas ───────────────────────────────────────────────────────────────

    private Tienda tienda(Integer codti) {
        if (codti == null) throw error("Elige la sucursal.");
        return tiendaRepository.findById(codti).orElseThrow(() -> error("Sucursal no encontrada: " + codti));
    }

    private static boolean vigente(Producto p) {
        return Boolean.TRUE.equals(p.getActivo()) && p.getProductoMaster() != null && !Boolean.FALSE.equals(p.getProductoMaster().getActivo());
    }

    /** Lo que se cuenta por pieza: ni servicios (sin existencia) ni equipos (van por IMEI). */
    private static boolean contable(ProductoMaster m) {
        return m.getTipo() != TipoProducto.SERVICIO && m.getTipo() != TipoProducto.CELULAR && m.getTipo() != TipoProducto.TABLET;
    }

    private static void exigirContable(ProductoMaster m) {
        if (m.getTipo() == TipoProducto.SERVICIO) throw error("«" + m.getNombreBase() + "» es un servicio: no tiene existencias.");
        if (!contable(m)) throw error("«" + m.getNombreBase() + "» es un equipo: escanea su IMEI o serie.");
    }

    private static boolean disponibleEn(ProductoImei u, Tienda t) {
        return ProductoImei.DISPONIBLE.equals(u.getEstado()) && u.getTienda() != null && u.getTienda().getCodti().equals(t.getCodti());
    }

    private static ProductoImei exigirDisponible(ProductoImei u, Tienda t) {
        if (!disponibleEn(u, t)) {
            throw error(HttpStatus.CONFLICT, "El equipo " + u.getImei() + " no está disponible en " + t.getNombre() + ": "
                    + EquipoService.descripcionDeUbicacion(u) + ".");
        }
        return u;
    }

    private static BigDecimal existencia(Producto p) {
        return p.getStock() != null ? p.getStock() : BigDecimal.ZERO;
    }

    private static Articulo articulo(Producto p, boolean verCostos) {
        ProductoMaster m = p.getProductoMaster();
        return new Articulo(m.getTipo().name(), false, p.getCodpro(), null, m.getNombreBase(), existencia(p),
                verCostos ? p.getPreciopro() : null, Boolean.TRUE.equals(p.getRezagado()));
    }

    private static Articulo articulo(ProductoImei u, boolean verCostos) {
        ProductoMaster m = u.getProductoMaster();
        return new Articulo(m != null ? m.getTipo().name() : TipoProducto.CELULAR.name(), true, null, u.getImei(),
                m != null ? m.getNombreBase() : u.getImei(), BigDecimal.ONE, verCostos ? u.getCosto() : null,
                Boolean.TRUE.equals(u.getRezagado()));
    }

    private static String plano(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private static String numero(BigDecimal n) {
        return n.stripTrailingZeros().toPlainString();
    }

    private static ResponseStatusException error(String mensaje) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
    }

    private static ResponseStatusException error(HttpStatus estado, String mensaje) {
        return new ResponseStatusException(estado, mensaje);
    }
}
