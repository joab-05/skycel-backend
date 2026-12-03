package com.skycel.backend.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.*;

/**
 * El módulo «Eliminar registros»: quita lo mal capturado, repetido o que ya no sirve (artículos, equipos capturados por error y
 * catálogos sin uso) <b>sin borrar nada de la base</b>: lo eliminado deja de verse y de venderse, el historial (ventas, compras,
 * movimientos) se conserva, y se puede restaurar. Las piezas que se quitan así no cuentan como merma: son una corrección de la
 * captura. No se elimina lo que tiene documentos sin terminar (traspasos, órdenes de taller, inventarios físicos abiertos).
 */
@Service
@RequiredArgsConstructor
public class EliminacionService {

    /** El tipo de movimiento del kardex: no es merma ni ajuste (ver {@link MermaService#TIPOS}). */
    public static final String MOVIMIENTO = "ANULACION";
    public static final String ANULADO = "ANULADO";
    private static final List<String> MOVIMIENTOS_DE_VENTA = List.of("VENTA", "CANCELACION_VENTA", "DEVOLUCION", "GARANTIA_VITRINA");
    private static final int MAXIMO_RESULTADOS = 60;

    private final ProductoMasterRepository masterRepository;
    private final ProductoRepository productoRepository;
    private final ProductoImeiRepository imeiRepository;
    private final VentaDetalleRepository ventaDetalleRepository;
    private final GarantiaRepository garantiaRepository;
    private final MovimientoInventarioRepository movimientoRepository;
    private final TraspasoDetalleRepository traspasoDetalleRepository;
    private final OrdenServicioDetalleRepository ordenDetalleRepository;
    private final InventarioAuditoriaDetalleRepository auditoriaDetalleRepository;
    private final InventarioAuditoriaUnidadRepository auditoriaUnidadRepository;
    private final ColorRepository colorRepository;
    private final SeccionRepository seccionRepository;
    private final DescripcionProductoRepository descripcionRepository;
    private final CategoriaRepository categoriaRepository;
    private final ProveedorRepository proveedorRepository;
    private final CompraRepository compraRepository;
    private final UsuarioRepository usuarioRepository;
    private final RegistroEliminadoRepository registroRepository;
    private final MovimientoInventarioService movimientoInventarioService;

    private final ObjectMapper json = new ObjectMapper();

    // ── Lo que ve la pantalla ────────────────────────────────────────────────

    public record Renglon(Integer idprodmaster, String tipo, boolean equipo, String nombre, String codigos, int sucursales,
                          BigDecimal existencia) {}

    /** @param imei el IMEI o serie que se buscó, si la búsqueda fue por un equipo. */
    public record Busqueda(String imei, List<Renglon> articulos) {}

    /** El artículo en una sucursal. {@code porQueNo} dice por qué no se puede quitar de ahí (null = se puede). */
    public record EnSucursal(Integer codti, String tienda, String codigo, BigDecimal existencia, String porQueNo) {}

    /** Una unidad de equipo que todavía cuenta como existencia (o en camino, o en garantía). */
    public record Unidad(String imei, Integer codti, String tienda, String condicion, String estado, String porQueNo) {}

    /** @param impedimentos por qué no se puede eliminar el artículo completo (vacío = se puede). */
    public record Ficha(Integer idprodmaster, String tipo, boolean equipo, String nombre, List<EnSucursal> sucursales,
                        List<Unidad> unidades, long vecesVendido, BigDecimal existencia, List<String> impedimentos) {}

    public record Sobrante(String tipo, Integer id, String nombre, String detalle) {}

    public record Elemento(String tipo, Integer id) {}

    public record Registro(Long id, String tipo, String nombre, String codigo, String motivo, BigDecimal piezas, String usuario,
                           LocalDateTime fecha, String restauradoPor, LocalDateTime fechaRestauracion) {}

    // Lo que se guarda para restaurar (clases con campos públicos para Jackson)
    public static class Fila { public Integer idproducto; public BigDecimal stock; }
    public static class Equipo { public Long id; public String imei; }
    public static class Detalle {
        public boolean articuloDesactivado;
        public List<Fila> filas = new ArrayList<>();
        public List<Equipo> equipos = new ArrayList<>();
        public List<Integer> descripciones = new ArrayList<>();
    }

    // ── Buscar ───────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public Busqueda buscar(String texto) {
        String buscado = texto == null ? "" : texto.trim();
        if (buscado.length() < 2) throw mal("Escribe o escanea el código, el IMEI o parte del nombre.");
        String mayus = buscado.toUpperCase(Locale.ROOT);
        Map<Integer, ProductoMaster> exactos = new LinkedHashMap<>();
        for (Producto p : productoRepository.findAllByCodpro(mayus)) {
            if (vigente(p.getProductoMaster())) exactos.put(p.getProductoMaster().getIdprodmaster(), p.getProductoMaster());
        }
        if (!exactos.isEmpty()) return new Busqueda(null, exactos.values().stream().map(this::renglon).toList());
        Optional<ProductoImei> unidad = imeiRepository.findByImei(mayus);
        if (unidad.isPresent() && vigente(unidad.get().getProductoMaster())) {
            return new Busqueda(unidad.get().getImei(), List.of(renglon(unidad.get().getProductoMaster())));
        }
        String[] palabras = normalizar(buscado).split("\\s+");
        List<Renglon> porNombre = masterRepository.findByActivoTrue().stream()
                .filter(m -> {
                    String nombre = normalizar(m.getNombreBase());
                    return Arrays.stream(palabras).allMatch(nombre::contains);
                })
                .sorted(Comparator.comparing(ProductoMaster::getNombreBase, String.CASE_INSENSITIVE_ORDER))
                .limit(MAXIMO_RESULTADOS)
                .map(this::renglon).toList();
        return new Busqueda(null, porNombre);
    }

    private Renglon renglon(ProductoMaster m) {
        boolean equipo = esEquipo(m.getTipo());
        List<Producto> filas = filasActivas(m);
        BigDecimal existencia;
        int sucursales;
        if (equipo) {
            List<ProductoImei> us = imeiRepository.findByProductoMaster_IdprodmasterAndEstado(m.getIdprodmaster(), ProductoImei.DISPONIBLE);
            existencia = BigDecimal.valueOf(us.size());
            sucursales = (int) us.stream().filter(u -> u.getTienda() != null).map(u -> u.getTienda().getCodti()).distinct().count();
        } else {
            existencia = suma(filas);
            sucursales = (int) filas.stream().map(p -> p.getTienda().getCodti()).distinct().count();
        }
        String codigos = String.join(", ", filas.stream().map(Producto::getCodpro).distinct().toList());
        return new Renglon(m.getIdprodmaster(), m.getTipo().name(), equipo, m.getNombreBase(), equipo ? null : codigos, sucursales, existencia);
    }

    @Transactional(readOnly = true)
    public Ficha ficha(Integer idprodmaster) {
        ProductoMaster m = articulo(idprodmaster);
        boolean equipo = esEquipo(m.getTipo());
        List<EnSucursal> sucursales = new ArrayList<>();
        List<Unidad> unidades = new ArrayList<>();
        BigDecimal existencia = BigDecimal.ZERO;
        if (equipo) {
            for (ProductoImei u : unidadesVivas(m)) {
                String no = porQueNoAnular(u);
                unidades.add(new Unidad(u.getImei(), u.getTienda() != null ? u.getTienda().getCodti() : null,
                        u.getTienda() != null ? u.getTienda().getNombre() : null, u.getCondicion(), u.getEstado(), no));
                existencia = existencia.add(BigDecimal.ONE);
            }
        } else {
            for (Producto p : filasActivas(m).stream().sorted(Comparator.comparing((Producto x) -> x.getTienda().getCodti())).toList()) {
                List<String> no = impedimentos(m, p.getTienda().getCodti());
                sucursales.add(new EnSucursal(p.getTienda().getCodti(), p.getTienda().getNombre(), p.getCodpro(), p.getStock(),
                        no.isEmpty() ? null : String.join(" ", no)));
                existencia = existencia.add(p.getStock() != null ? p.getStock() : BigDecimal.ZERO);
            }
        }
        List<String> impedimentos = new ArrayList<>(impedimentos(m, null));
        long sinPermiso = unidades.stream().filter(u -> u.porQueNo() != null).count();
        if (sinPermiso > 0) {
            impedimentos.add(sinPermiso + " de sus equipos no se pueden anular (ya se vendieron, van en camino o están en garantía).");
        }
        return new Ficha(m.getIdprodmaster(), m.getTipo().name(), equipo, m.getNombreBase(), sucursales, unidades,
                ventaDetalleRepository.countByProductoMaster_Idprodmaster(m.getIdprodmaster()), existencia, impedimentos);
    }

    /** Los documentos sin terminar que usan el artículo (en toda la tienda, o solo en una sucursal). */
    private List<String> impedimentos(ProductoMaster m, Integer codti) {
        List<Producto> filas = productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(m.getIdprodmaster());
        Set<String> codigos = new LinkedHashSet<>();
        filas.forEach(p -> codigos.add(p.getCodpro()));
        Collection<String> buscar = codigos.isEmpty() ? List.of("-") : codigos;
        List<String> r = new ArrayList<>();

        Set<Integer> traspasos = new TreeSet<>();
        List<TraspasoDetalle> pendientes = new ArrayList<>(traspasoDetalleRepository.sinTerminar(buscar, m.getIdprodmaster()));
        traspasoDetalleRepository.faltantesPendientes(codti).stream()
                .filter(d -> (d.getCodpro() != null && codigos.contains(d.getCodpro()))
                        || (d.getProductoMaster() != null && m.getIdprodmaster().equals(d.getProductoMaster().getIdprodmaster())))
                .forEach(pendientes::add);
        for (TraspasoDetalle d : pendientes) {
            Traspaso t = d.getTraspaso();
            if (codti == null || toca(t.getTiendaOrigen(), codti) || toca(t.getTiendaDestino(), codti)) traspasos.add(t.getIdtraspaso());
        }
        if (!traspasos.isEmpty()) r.add("Tiene traspasos sin terminar (" + unir(traspasos.stream().map(i -> "#" + i).toList()) + ").");

        Set<String> ordenes = new TreeSet<>();
        for (OrdenServicioDetalle d : ordenDetalleRepository.enOrdenesAbiertas(m.getIdprodmaster())) {
            Tienda sale = d.getTiendaStock() != null ? d.getTiendaStock() : d.getOrden().getTienda();
            if (codti == null || toca(sale, codti)) ordenes.add(d.getOrden().getFolio());
        }
        if (!ordenes.isEmpty()) r.add("Está en órdenes de servicio abiertas (" + unir(List.copyOf(ordenes)) + ").");

        Set<String> inventarios = new TreeSet<>();
        auditoriaDetalleRepository.enInventariosAbiertos(buscar).stream()
                .map(InventarioAuditoriaDetalle::getInventarioAuditoria)
                .filter(a -> codti == null || toca(a.getTienda(), codti))
                .forEach(a -> inventarios.add(a.getTienda().getNombre()));
        auditoriaUnidadRepository.enInventariosAbiertos(m.getIdprodmaster()).stream()
                .map(InventarioAuditoriaUnidad::getInventarioAuditoria)
                .filter(a -> codti == null || toca(a.getTienda(), codti))
                .forEach(a -> inventarios.add(a.getTienda().getNombre()));
        if (!inventarios.isEmpty()) r.add("Se contó en un inventario físico sin cerrar (" + unir(List.copyOf(inventarios)) + ").");
        return r;
    }

    private String porQueNoAnular(ProductoImei u) {
        if (ProductoImei.EN_GARANTIA.equals(u.getEstado())) return "Está en garantía.";
        if (!ProductoImei.DISPONIBLE.equals(u.getEstado())) {
            return "No está disponible (" + String.valueOf(u.getEstado()).replace('_', ' ').toLowerCase(Locale.ROOT) + ").";
        }
        if (!ventaDetalleRepository.findByImei(u.getImei()).isEmpty()
                || !garantiaRepository.findByImei(u.getImei()).isEmpty()
                || movimientoRepository.existsByImeiAndTipoIn(u.getImei(), MOVIMIENTOS_DE_VENTA)) {
            return "Ya se vendió alguna vez: si ya no está, dalo de baja en Ajuste de existencias.";
        }
        return null;
    }

    private List<ProductoImei> unidadesVivas(ProductoMaster m) {
        List<ProductoImei> r = new ArrayList<>();
        for (String estado : List.of(ProductoImei.DISPONIBLE, "TRASPASADO", ProductoImei.EN_GARANTIA, "FALTANTE")) {
            r.addAll(imeiRepository.findByProductoMaster_IdprodmasterAndEstado(m.getIdprodmaster(), estado));
        }
        return r;
    }

    // ── Eliminar ─────────────────────────────────────────────────────────────

    /** El artículo completo: sale del catálogo y de todas las sucursales, con sus piezas o equipos. */
    @Transactional
    public Registro eliminarArticulo(Integer idprodmaster, String motivo, String username) {
        String porque = exigirMotivo(motivo);
        ProductoMaster m = articulo(idprodmaster);
        exigirSinImpedimentos(m, null);
        List<ProductoImei> unidades = esEquipo(m.getTipo()) ? unidadesVivas(m) : List.of();
        for (ProductoImei u : unidades) {
            String no = porQueNoAnular(u);
            if (no != null) throw conflicto("El equipo " + u.getImei() + " no se puede anular. " + no);
        }
        Detalle d = new Detalle();
        d.articuloDesactivado = true;
        BigDecimal piezas = BigDecimal.ZERO;
        List<Producto> filas = filasActivas(m);
        String codigos = unir(filas.stream().map(Producto::getCodpro).distinct().toList());
        for (Producto p : filas) piezas = piezas.add(quitarFila(p, porque, d));
        for (ProductoImei u : unidades) {
            d.equipos.add(anular(u, porque));
            piezas = piezas.add(BigDecimal.ONE);
        }
        m.setActivo(false);
        masterRepository.save(m);
        String codigo = esEquipo(m.getTipo()) ? unir(d.equipos.stream().map(e -> e.imei).toList()) : codigos;
        return registrar("ARTICULO", m.getIdprodmaster().longValue(), m.getNombreBase(), codigo, porque, piezas, d, username);
    }

    /** El artículo en una sola sucursal (accesorios, refacciones y servicios). Si era la única, sale también del catálogo. */
    @Transactional
    public Registro quitarDeSucursal(Integer idprodmaster, Integer codti, String motivo, String username) {
        String porque = exigirMotivo(motivo);
        ProductoMaster m = articulo(idprodmaster);
        if (esEquipo(m.getTipo())) throw mal("Los equipos se anulan uno por uno, por su IMEI o serie.");
        List<Producto> activas = filasActivas(m);
        List<Producto> deLaTienda = activas.stream().filter(p -> p.getTienda().getCodti().equals(codti)).toList();
        if (deLaTienda.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "El artículo no está en esa sucursal.");
        exigirSinImpedimentos(m, codti);
        Detalle d = new Detalle();
        BigDecimal piezas = BigDecimal.ZERO;
        for (Producto p : deLaTienda) piezas = piezas.add(quitarFila(p, porque, d));
        if (deLaTienda.size() == activas.size()) {
            d.articuloDesactivado = true;
            m.setActivo(false);
            masterRepository.save(m);
        }
        String nombre = m.getNombreBase() + " (en " + deLaTienda.get(0).getTienda().getNombre() + ")";
        return registrar("SUCURSAL", m.getIdprodmaster().longValue(), nombre,
                unir(deLaTienda.stream().map(Producto::getCodpro).distinct().toList()), porque, piezas, d, username);
    }

    /** Un celular o tablet capturado por error: deja de existir y su IMEI o serie queda libre para capturarlo bien. */
    @Transactional
    public Registro anularEquipo(String imei, String motivo, String username) {
        String porque = exigirMotivo(motivo);
        String buscado = imei == null ? "" : imei.trim().toUpperCase(Locale.ROOT);
        ProductoImei u = imeiRepository.findByImei(buscado)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "El IMEI o serie «" + buscado + "» no está registrado."));
        String no = porQueNoAnular(u);
        if (no != null) throw conflicto("El equipo " + u.getImei() + " no se puede anular. " + no
                + ("DEBAJA".equals(u.getEstado()) ? " Si la baja fue por una mala captura, reactívalo en Equipos y vuelve a anularlo." : ""));
        if (u.getProductoMaster() != null) {
            List<String> pendientes = impedimentosDeEquipo(u);
            if (!pendientes.isEmpty()) throw conflicto(String.join(" ", pendientes));
        }
        String nombre = u.getProductoMaster() != null ? u.getProductoMaster().getNombreBase() : "Equipo sin artículo";
        if (u.getTienda() != null) nombre += " (en " + u.getTienda().getNombre() + ")";
        Detalle d = new Detalle();
        Long idUnidad = u.getId();
        d.equipos.add(anular(u, porque));
        return registrar("EQUIPO", idUnidad, nombre, buscado, porque, BigDecimal.ONE, d, username);
    }

    private List<String> impedimentosDeEquipo(ProductoImei u) {
        boolean contado = auditoriaUnidadRepository.enInventariosAbiertos(u.getProductoMaster().getIdprodmaster()).stream()
                .anyMatch(x -> u.getImei().equals(x.getImei()));
        return contado ? List.of("El equipo " + u.getImei() + " se contó en un inventario físico sin cerrar.") : List.of();
    }

    /** Deja la fila sin existencias (como corrección, no como merma) y fuera de las listas. Devuelve las piezas que tenía. */
    private BigDecimal quitarFila(Producto p, String motivo, Detalle d) {
        BigDecimal antes = p.getStock() != null ? p.getStock() : BigDecimal.ZERO;
        p.setStock(BigDecimal.ZERO);
        p.setActivo(false);
        productoRepository.save(p);
        movimientoInventarioService.registrar(p, antes, MOVIMIENTO, "Registro eliminado: " + motivo, null);
        Fila f = new Fila();
        f.idproducto = p.getIdproducto();
        f.stock = antes;
        d.filas.add(f);
        return antes;
    }

    /** El IMEI se guarda en el registro y la unidad toma uno ficticio: así el verdadero queda libre. */
    private Equipo anular(ProductoImei u, String motivo) {
        Equipo e = new Equipo();
        e.id = u.getId();
        e.imei = u.getImei();
        u.setEstado(ANULADO);
        imeiRepository.save(u);
        movimientoInventarioService.registrarEquipo(u, -1, MOVIMIENTO, "Registro eliminado: " + motivo, null);
        u.setImei("ANUL-" + u.getId());
        imeiRepository.save(u);
        return e;
    }

    private Registro registrar(String tipo, Long idReferencia, String nombre, String codigo, String motivo, BigDecimal piezas,
                               Detalle d, String username) {
        try {
            RegistroEliminado r = registroRepository.save(RegistroEliminado.builder()
                    .tipo(tipo).idReferencia(idReferencia).nombre(recortar(nombre, 255)).codigo(recortar(codigo, 120))
                    .motivo(recortar(motivo, 255)).piezas(piezas).detalle(json.writeValueAsString(d))
                    .usuario(recortar(nombreDe(username), 120)).fecha(LocalDateTime.now()).build());
            return dto(r);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo guardar el detalle de la eliminación", e);
        }
    }

    // ── Catálogos sin uso ────────────────────────────────────────────────────

    /** Colores, secciones, descripciones, categorías y proveedores que ningún artículo activo usa. */
    @Transactional(readOnly = true)
    public List<Sobrante> sinUso() {
        List<Sobrante> r = new ArrayList<>();
        for (Categoria c : categoriaRepository.findByActivoTrue()) {
            // las categorías principales son la estructura del catálogo: no se ofrecen
            if (c.getCategoriaSuperior() == null) continue;
            if (categoriaRepository.countByCategoriaSuperiorIdcatAndActivoTrue(c.getIdcat()) > 0) continue;
            if (masterRepository.countByCategoria_IdcatAndActivoTrue(c.getIdcat()) > 0) continue;
            r.add(new Sobrante("CATEGORIA", (int) c.getIdcat(), c.getNombre(), ruta(c.getCategoriaSuperior())));
        }
        for (DescripcionProducto d : descripcionRepository.findAll()) {
            if (!Boolean.TRUE.equals(d.getActivo())) continue;
            if (masterRepository.countByDescripcion_IddescripcionAndActivoTrue(d.getIddescripcion()) > 0) continue;
            r.add(new Sobrante("DESCRIPCION", d.getIddescripcion(), d.getNombre(), d.getCategoria() != null ? ruta(d.getCategoria()) : ""));
        }
        for (Color c : colorRepository.findByActivoTrue()) {
            if (productoRepository.countByColor_IdcolorAndActivoTrue(c.getIdcolor()) > 0) continue;
            if (masterRepository.countByColor_IdcolorAndActivoTrue(c.getIdcolor()) > 0) continue;
            r.add(new Sobrante("COLOR", (int) c.getIdcolor(), c.getNombre(), ""));
        }
        for (Proveedor p : proveedorRepository.findByActivoTrue()) {
            if (productoRepository.countByProveedor_IdproveedorAndActivoTrue(p.getIdproveedor()) > 0) continue;
            if (imeiRepository.countByProveedor_IdproveedorAndEstado(p.getIdproveedor(), ProductoImei.DISPONIBLE) > 0) continue;
            if (compraRepository.existsByProveedor_Idproveedor(p.getIdproveedor())) continue;
            r.add(new Sobrante("PROVEEDOR", (int) p.getIdproveedor(), p.getNombreCorto() != null ? p.getNombreCorto() : p.getNombreFiscal(), ""));
        }
        for (Seccion s : seccionRepository.findByActivoTrue()) {
            if (!productoRepository.findByTienda_CodtiAndSeccion_IdseccionAndActivoTrue(s.getTienda().getCodti(), s.getIdseccion()).isEmpty()) continue;
            if (imeiRepository.countBySeccion_IdseccionAndEstado(s.getIdseccion(), ProductoImei.DISPONIBLE) > 0) continue;
            r.add(new Sobrante("SECCION", (int) s.getIdseccion(), s.getNombre(), s.getTienda().getNombre()));
        }
        r.sort(Comparator.comparing(Sobrante::tipo).thenComparing(Sobrante::detalle, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Sobrante::nombre, String.CASE_INSENSITIVE_ORDER));
        return r;
    }

    @CacheEvict(value = {"coloresCache", "proveedoresCache", "seccionesCache", "categoriasCache"}, allEntries = true)
    @Transactional
    public int eliminarCatalogos(List<Elemento> elementos, String motivo, String username) {
        if (elementos == null || elementos.isEmpty()) throw mal("Marca al menos un elemento.");
        Map<String, Sobrante> libres = new HashMap<>();
        sinUso().forEach(s -> libres.put(s.tipo() + ":" + s.id(), s));
        List<Sobrante> elegidos = new ArrayList<>();
        for (Elemento e : new LinkedHashSet<>(elementos)) {
            Sobrante s = e == null ? null : libres.get(e.tipo() + ":" + e.id());
            if (s == null) throw conflicto("Alguno de los elegidos ya está en uso o ya se eliminó: actualiza la lista.");
            elegidos.add(s);
        }
        // las categorías al final: al quitarlas se van también sus descripciones, y las marcadas aparte ya habrán salido
        elegidos.sort(Comparator.comparing((Sobrante s) -> "CATEGORIA".equals(s.tipo())));
        String porque = motivo == null || motivo.isBlank() ? "Sin uso" : motivo.trim();
        for (Sobrante s : elegidos) {
            Detalle d = new Detalle();
            switch (s.tipo()) {
                case "COLOR" -> {
                    Color c = colorRepository.findById(s.id().shortValue()).orElseThrow();
                    c.setActivo(false);
                    colorRepository.save(c);
                }
                case "SECCION" -> {
                    Seccion x = seccionRepository.findById(s.id().shortValue()).orElseThrow();
                    x.setActivo(false);
                    seccionRepository.save(x);
                }
                case "PROVEEDOR" -> {
                    Proveedor p = proveedorRepository.findById(s.id().shortValue()).orElseThrow();
                    p.setActivo(false);
                    proveedorRepository.save(p);
                }
                case "DESCRIPCION" -> {
                    DescripcionProducto x = descripcionRepository.findById(s.id()).orElseThrow();
                    x.setActivo(false);
                    descripcionRepository.save(x);
                }
                case "CATEGORIA" -> {
                    Categoria c = categoriaRepository.findById(s.id().shortValue()).orElseThrow();
                    c.setActivo(false);
                    categoriaRepository.save(c);
                    for (DescripcionProducto x : descripcionRepository.findByCategoria_IdcatAndActivoTrueOrderByNombreAsc(c.getIdcat())) {
                        x.setActivo(false);
                        descripcionRepository.save(x);
                        d.descripciones.add(x.getIddescripcion());
                    }
                }
                default -> throw mal("Catálogo no reconocido: " + s.tipo());
            }
            String nombre = s.detalle().isBlank() ? s.nombre() : s.nombre() + " (" + s.detalle() + ")";
            registrar(s.tipo(), s.id().longValue(), nombre, null, porque, BigDecimal.ZERO, d, username);
        }
        return elegidos.size();
    }

    // ── Lo eliminado ─────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<Registro> registros() {
        return registroRepository.findTop500ByOrderByIdDesc().stream().map(EliminacionService::dto).toList();
    }

    @CacheEvict(value = {"coloresCache", "proveedoresCache", "seccionesCache", "categoriasCache"}, allEntries = true)
    @Transactional
    public Registro restaurar(Long idregistro, String username) {
        RegistroEliminado r = registroRepository.findById(idregistro)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró ese registro."));
        if (r.getFechaRestauracion() != null) throw conflicto("Ya se había restaurado.");
        Detalle d = leer(r.getDetalle());
        switch (r.getTipo()) {
            case "ARTICULO", "SUCURSAL" -> restaurarArticulo(r, d);
            case "EQUIPO" -> {
                for (Equipo e : d.equipos) restaurarEquipo(e, true);
            }
            case "COLOR" -> {
                Color c = colorRepository.findById(r.getIdReferencia().shortValue()).orElseThrow(() -> noExiste(r));
                if (colorRepository.findByActivoTrue().stream().anyMatch(o -> !o.getIdcolor().equals(c.getIdcolor())
                        && o.getNombre().equalsIgnoreCase(c.getNombre()))) throw conflicto("Ya hay otro color «" + c.getNombre() + "».");
                c.setActivo(true);
                colorRepository.save(c);
            }
            case "SECCION" -> {
                Seccion x = seccionRepository.findById(r.getIdReferencia().shortValue()).orElseThrow(() -> noExiste(r));
                x.setActivo(true);
                seccionRepository.save(x);
            }
            case "PROVEEDOR" -> {
                Proveedor p = proveedorRepository.findById(r.getIdReferencia().shortValue()).orElseThrow(() -> noExiste(r));
                p.setActivo(true);
                proveedorRepository.save(p);
            }
            case "DESCRIPCION" -> {
                DescripcionProducto x = descripcionRepository.findById(r.getIdReferencia().intValue()).orElseThrow(() -> noExiste(r));
                exigirCategoriaActiva(x.getCategoria());
                x.setActivo(true);
                descripcionRepository.save(x);
            }
            case "CATEGORIA" -> {
                Categoria c = categoriaRepository.findById(r.getIdReferencia().shortValue()).orElseThrow(() -> noExiste(r));
                exigirCategoriaActiva(c.getCategoriaSuperior());
                c.setActivo(true);
                categoriaRepository.save(c);
                for (Integer id : d.descripciones) {
                    descripcionRepository.findById(id).ifPresent(x -> {
                        x.setActivo(true);
                        descripcionRepository.save(x);
                    });
                }
            }
            default -> throw mal("No se sabe restaurar «" + r.getTipo() + "».");
        }
        r.setFechaRestauracion(LocalDateTime.now());
        r.setRestauradoPor(recortar(nombreDe(username), 120));
        return dto(registroRepository.save(r));
    }

    private void restaurarArticulo(RegistroEliminado r, Detalle d) {
        ProductoMaster m = masterRepository.findById(r.getIdReferencia().intValue()).orElseThrow(() -> noExiste(r));
        if (d.articuloDesactivado) {
            Optional<ProductoMaster> otro = masterRepository.findByNombreBaseIgnoreCaseAndActivoTrue(m.getNombreBase());
            if (otro.isPresent() && !otro.get().getIdprodmaster().equals(m.getIdprodmaster())) {
                throw conflicto("Ya hay otro artículo «" + m.getNombreBase() + "»: se volvió a capturar. No se puede restaurar este.");
            }
            exigirCategoriaActiva(m.getCategoria());
            m.setActivo(true);
            masterRepository.save(m);
        } else if (!vigente(m)) {
            throw conflicto("Primero restaura el artículo completo, que se eliminó después.");
        }
        for (Fila f : d.filas) {
            Producto p = productoRepository.findById(f.idproducto).orElseThrow(() -> noExiste(r));
            BigDecimal antes = p.getStock() != null ? p.getStock() : BigDecimal.ZERO;
            p.setActivo(true);
            p.setStock(antes.add(f.stock != null ? f.stock : BigDecimal.ZERO));
            productoRepository.save(p);
            movimientoInventarioService.registrar(p, antes, MOVIMIENTO, "Registro restaurado", null);
        }
        for (Equipo e : d.equipos) restaurarEquipo(e, false);
    }

    private void restaurarEquipo(Equipo e, boolean exigirArticulo) {
        ProductoImei u = imeiRepository.findById(e.id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "La unidad " + e.imei + " ya no existe."));
        if (!ANULADO.equals(u.getEstado())) throw conflicto("El equipo " + e.imei + " ya no está anulado.");
        if (imeiRepository.findByImei(e.imei).isPresent()) {
            throw conflicto("El IMEI o serie " + e.imei + " ya se volvió a capturar: no se puede restaurar el anterior.");
        }
        if (exigirArticulo && !vigente(u.getProductoMaster())) throw conflicto("Primero restaura el artículo del equipo.");
        u.setImei(e.imei);
        u.setEstado(ProductoImei.DISPONIBLE);
        imeiRepository.save(u);
        movimientoInventarioService.registrarEquipo(u, +1, MOVIMIENTO, "Registro restaurado", null);
    }

    private static void exigirCategoriaActiva(Categoria c) {
        if (c != null && Boolean.FALSE.equals(c.getActivo())) {
            throw conflicto("Primero restaura la categoría «" + c.getNombre() + "».");
        }
    }

    // ── Piezas internas ──────────────────────────────────────────────────────

    private ProductoMaster articulo(Integer id) {
        ProductoMaster m = masterRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Artículo no encontrado: " + id));
        if (!vigente(m)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "El artículo «" + m.getNombreBase() + "» ya está eliminado.");
        return m;
    }

    private void exigirSinImpedimentos(ProductoMaster m, Integer codti) {
        List<String> no = impedimentos(m, codti);
        if (!no.isEmpty()) throw conflicto("No se puede eliminar todavía. " + String.join(" ", no));
    }

    private List<Producto> filasActivas(ProductoMaster m) {
        return productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(m.getIdprodmaster()).stream()
                .filter(p -> Boolean.TRUE.equals(p.getActivo())).toList();
    }

    private static BigDecimal suma(List<Producto> filas) {
        return filas.stream().map(Producto::getStock).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static boolean vigente(ProductoMaster m) {
        return m != null && !Boolean.FALSE.equals(m.getActivo());
    }

    private static boolean esEquipo(TipoProducto t) {
        return t == TipoProducto.CELULAR || t == TipoProducto.TABLET;
    }

    private static boolean toca(Tienda t, Integer codti) {
        return t != null && codti.equals(t.getCodti());
    }

    private static String ruta(Categoria c) {
        List<Categoria> ruta = c.ruta();
        return String.join(" › ", ruta.stream().map(Categoria::getNombre).toList());
    }

    private String nombreDe(String username) {
        return usuarioRepository.findByUsername(username).map(Usuario::getNombreCompleto).orElse(username);
    }

    private static String unir(List<String> cosas) {
        if (cosas.size() <= 6) return String.join(", ", cosas);
        return String.join(", ", cosas.subList(0, 6)) + " y " + (cosas.size() - 6) + " más";
    }

    private static String exigirMotivo(String motivo) {
        if (motivo == null || motivo.trim().length() < 3) throw mal("Escribe el motivo (por ejemplo: error de captura, repetido, ya no se maneja).");
        return motivo.trim();
    }

    private static String recortar(String s, int max) {
        if (s == null || s.isBlank()) return s == null ? null : "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String normalizar(String s) {
        return s == null ? "" : Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).trim();
    }

    private Detalle leer(String detalle) {
        try {
            return detalle == null ? new Detalle() : json.readValue(detalle, Detalle.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo leer el detalle de la eliminación", e);
        }
    }

    private static Registro dto(RegistroEliminado r) {
        return new Registro(r.getId(), r.getTipo(), r.getNombre(), r.getCodigo(), r.getMotivo(), r.getPiezas(), r.getUsuario(),
                r.getFecha(), r.getRestauradoPor(), r.getFechaRestauracion());
    }

    private static ResponseStatusException mal(String mensaje) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensaje);
    }

    private static ResponseStatusException conflicto(String mensaje) {
        return new ResponseStatusException(HttpStatus.CONFLICT, mensaje);
    }

    private static ResponseStatusException noExiste(RegistroEliminado r) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Ya no existe en la base: " + r.getNombre());
    }
}
