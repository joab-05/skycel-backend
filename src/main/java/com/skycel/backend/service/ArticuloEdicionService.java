package com.skycel.backend.service;

import com.skycel.backend.domain.dto.request.ProductoMasterUpdateDTO;
import com.skycel.backend.domain.dto.request.ProductoUpdateDTO;
import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.dto.equipo.EquipoUpdateDto;
import com.skycel.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;

/**
 * El módulo «Editar artículos»: se busca un artículo por su código (o un equipo por su IMEI o serie) y se corrige con los mismos
 * campos del alta. Lo que es del artículo (código, categoría, descripción, color, garantía) vale para todas las sucursales; lo que
 * es de cada sucursal (precio, costo, proveedor, sección, mínimo) se cambia en una o en todas. Con «todos los colores» el cambio
 * llega a los artículos del mismo modelo. Todo se guarda de una sola vez: si algo no se puede, no cambia nada.
 *
 * <p>Varios códigos pueden compartir una ficha. Salvo que se pida «toda la ficha», aquí se cambia solo el código buscado: lo de
 * sucursal va a sus filas, y si se toca algo de la ficha (o se pide separarlo) antes se le da una ficha propia.</p>
 */
@Service
@RequiredArgsConstructor
public class ArticuloEdicionService {

    private final ProductoMasterRepository masterRepository;
    private final ProductoRepository productoRepository;
    private final ProductoImeiRepository imeiRepository;
    private final TiendaRepository tiendaRepository;
    private final ProveedorRepository proveedorRepository;
    private final SeccionRepository seccionRepository;
    private final UsuarioRepository usuarioRepository;
    private final ProductoService productoService;
    private final EquipoService equipoService;
    private final PermisoService permisoService;
    private final SeparadorDeFicha separador;

    /** Cómo está el artículo en una sucursal. En equipos, de sus unidades disponibles: por eso hay mínimo y máximo. */
    public record EnSucursal(Integer codti, String tienda, String codigo, BigDecimal precioMinimo, BigDecimal precioMaximo,
                             BigDecimal costoMinimo, BigDecimal costoMaximo, BigDecimal stockMinimo, Integer idProveedor,
                             Integer idSeccion, BigDecimal existencia) {}

    /** Otro color del mismo modelo. */
    public record Hermano(Integer idprodmaster, String color, String nombre) {}

    /** El equipo cuyo IMEI o serie se buscó. */
    public record Unidad(String imei, String condicion, String estado, Integer codti, String tienda) {}

    public record Ficha(Integer idprodmaster, String tipo, boolean equipo, String nombre, String codigo, Integer idCategoria,
                        Integer idDescripcion, String nombreProducto, Integer idColor, String color, Integer diasGarantia,
                        boolean paraReparacion, List<EnSucursal> sucursales, List<Hermano> otrosColores, Unidad unidad,
                        List<String> compartidoCon) {}

    /**
     * Solo se manda lo que cambia. {@code codti} dice en qué sucursal cambian los datos de sucursal (null = en todas);
     * {@code nombreProducto} vacío quita la descripción. Si el código comparte ficha, {@code todaLaFicha} aplica el cambio a todos
     * los que la comparten y {@code separar} le da su propia ficha aunque no cambie nada más de ella.
     */
    public record Cambios(String nuevoCodigo, Short idCategoria, Integer idDescripcion, String nombreProducto, Short idColor,
                          Boolean sinColor, Integer diasGarantia, Boolean paraReparacion, boolean todosLosColores,
                          Integer codti, BigDecimal costo, BigDecimal precio, BigDecimal stockMinimo, Short idProveedor,
                          Short idSeccion, String codigo, String imei, String nuevoImei, String condicion, Boolean todaLaFicha,
                          Boolean separar) {}

    public record Resultado(int articulos, int registros, Ficha ficha, boolean separado) {}

    // ── Buscar ───────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public Ficha buscar(String codigo) {
        String buscado = codigo == null ? "" : codigo.trim().toUpperCase(Locale.ROOT);
        if (buscado.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe o escanea el código del artículo.");
        List<Producto> filas = productoRepository.findAllByCodpro(buscado).stream()
                .filter(p -> Boolean.TRUE.equals(p.getProductoMaster().getActivo())).toList();
        if (!filas.isEmpty()) {
            // si por datos viejos dos artículos comparten el código, el que esté activo en alguna sucursal
            Producto primera = filas.stream().filter(p -> Boolean.TRUE.equals(p.getActivo())).findFirst().orElse(filas.get(0));
            return ficha(primera.getProductoMaster(), buscado, null);
        }
        ProductoImei unidad = imeiRepository.findByImei(buscado)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No hay ningún artículo con el código, IMEI o serie «" + buscado + "»."));
        if (unidad.getProductoMaster() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El equipo «" + buscado + "» no tiene artículo asignado.");
        }
        exigirVigente(unidad.getProductoMaster());
        return ficha(unidad.getProductoMaster(), null, unidad);
    }

    private static void exigirVigente(ProductoMaster m) {
        if (Boolean.FALSE.equals(m.getActivo())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "El artículo «" + m.getNombreBase() + "» está eliminado.");
        }
    }

    private Ficha ficha(ProductoMaster m, String codigo, ProductoImei unidad) {
        boolean equipo = esEquipo(m.getTipo());
        boolean verCostos = permisoService.tiene("COSTOS_VER");
        List<EnSucursal> sucursales = equipo ? porSucursalEquipos(m, verCostos) : porSucursalProductos(m, codigo, verCostos);
        List<Hermano> otros = hermanos(m).stream()
                .map(h -> new Hermano(h.getIdprodmaster(), h.getColor() != null ? h.getColor().getNombre() : null, h.getNombreBase()))
                .sorted(Comparator.comparing(Hermano::nombre, String.CASE_INSENSITIVE_ORDER)).toList();
        Unidad u = unidad == null ? null : new Unidad(unidad.getImei(), unidad.getCondicion(), unidad.getEstado(),
                unidad.getTienda() != null ? unidad.getTienda().getCodti() : null,
                unidad.getTienda() != null ? unidad.getTienda().getNombre() : null);
        return new Ficha(m.getIdprodmaster(), m.getTipo().name(), equipo, m.getNombreBase(), codigo,
                m.getCategoria() != null ? (int) m.getCategoria().getIdcat() : null,
                m.getDescripcion() != null ? m.getDescripcion().getIddescripcion() : null, m.getNombreProducto(),
                m.getColor() != null ? (int) m.getColor().getIdcolor() : null, m.getColor() != null ? m.getColor().getNombre() : null,
                m.getDiasGarantia(), Boolean.TRUE.equals(m.getParaReparacion()), sucursales, otros, u,
                equipo || codigo == null ? List.of() : otrosCodigos(m, codigo));
    }

    /** Las filas del artículo que cuentan: las activas, o todas si no le queda ninguna. */
    private List<Producto> filasVigentes(ProductoMaster m) {
        List<Producto> filas = productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(m.getIdprodmaster());
        List<Producto> activas = filas.stream().filter(p -> Boolean.TRUE.equals(p.getActivo())).toList();
        return activas.isEmpty() ? filas : activas;
    }

    /** Los otros códigos que comparten la ficha con este. */
    private List<String> otrosCodigos(ProductoMaster m, String codigo) {
        return filasVigentes(m).stream().map(Producto::getCodpro).filter(x -> x != null && !x.equals(codigo))
                .distinct().sorted().toList();
    }

    private List<EnSucursal> porSucursalProductos(ProductoMaster m, String codigo, boolean verCostos) {
        return filasVigentes(m).stream()
                .filter(p -> codigo == null || codigo.equals(p.getCodpro()))
                .sorted(Comparator.comparing((Producto p) -> p.getTienda().getCodti()))
                .map(p -> new EnSucursal(p.getTienda().getCodti(), p.getTienda().getNombre(), p.getCodpro(), p.getPreciopub(), p.getPreciopub(),
                        verCostos ? p.getPreciopro() : null, verCostos ? p.getPreciopro() : null, p.getStockMinimo(),
                        p.getProveedor() != null ? (int) p.getProveedor().getIdproveedor() : null,
                        p.getSeccion() != null ? (int) p.getSeccion().getIdseccion() : null, p.getStock()))
                .toList();
    }

    private List<EnSucursal> porSucursalEquipos(ProductoMaster m, boolean verCostos) {
        Map<Integer, List<ProductoImei>> porTienda = new TreeMap<>();
        for (ProductoImei u : imeiRepository.findByProductoMaster_IdprodmasterAndEstado(m.getIdprodmaster(), ProductoImei.DISPONIBLE)) {
            if (u.getTienda() != null) porTienda.computeIfAbsent(u.getTienda().getCodti(), k -> new ArrayList<>()).add(u);
        }
        List<EnSucursal> lista = new ArrayList<>();
        porTienda.forEach((codti, us) -> lista.add(new EnSucursal(codti, us.get(0).getTienda().getNombre(), null,
                extremo(us, ProductoImei::getPrecioVenta, false), extremo(us, ProductoImei::getPrecioVenta, true),
                verCostos ? extremo(us, ProductoImei::getCosto, false) : null, verCostos ? extremo(us, ProductoImei::getCosto, true) : null,
                null, comun(us, u -> u.getProveedor() != null ? (int) u.getProveedor().getIdproveedor() : null),
                comun(us, u -> u.getSeccion() != null ? (int) u.getSeccion().getIdseccion() : null), BigDecimal.valueOf(us.size()))));
        return lista;
    }

    private static BigDecimal extremo(List<ProductoImei> us, Function<ProductoImei, BigDecimal> dato, boolean mayor) {
        return us.stream().map(dato).filter(Objects::nonNull)
                .reduce((a, b) -> (a.compareTo(b) >= 0) == mayor ? a : b).orElse(null);
    }

    /** El valor que comparten todas las unidades, o null si no coinciden. */
    private static Integer comun(List<ProductoImei> us, Function<ProductoImei, Integer> dato) {
        Integer primero = dato.apply(us.get(0));
        return us.stream().allMatch(u -> Objects.equals(primero, dato.apply(u))) ? primero : null;
    }

    /** Los demás colores del modelo: mismo tipo, misma categoría y mismo nombre quitando el color (como en la pantalla de Precios). */
    private List<ProductoMaster> hermanos(ProductoMaster m) {
        String modelo = claveModelo(m);
        return masterRepository.findByActivoTrue().stream()
                .filter(o -> !o.getIdprodmaster().equals(m.getIdprodmaster()))
                .filter(o -> o.getTipo() == m.getTipo() && Objects.equals(idCategoria(o), idCategoria(m)))
                .filter(o -> claveModelo(o).equals(modelo))
                .toList();
    }

    private static Short idCategoria(ProductoMaster m) {
        return m.getCategoria() != null ? m.getCategoria().getIdcat() : null;
    }

    private static String claveModelo(ProductoMaster m) {
        String nombre = m.getNombreBase() != null ? m.getNombreBase() : "";
        return Normalizer.normalize(PrecioService.sinColor(nombre, m), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).trim();
    }

    private static boolean esEquipo(TipoProducto t) {
        return t == TipoProducto.CELULAR || t == TipoProducto.TABLET;
    }

    // ── Guardar ──────────────────────────────────────────────────────────────

    @Transactional
    public Resultado guardar(Integer idprodmaster, Cambios c, String username) {
        ProductoMaster m = masterRepository.findById(idprodmaster)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Artículo no encontrado: " + idprodmaster));
        exigirVigente(m);
        boolean equipo = esEquipo(m.getTipo());
        validar(c, equipo);

        Tienda soloEn = c.codti() == null ? null : tiendaRepository.findById(c.codti())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sucursal no encontrada: " + c.codti()));
        Proveedor proveedor = c.idProveedor() == null ? null : proveedorRepository.findById(c.idProveedor())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Proveedor no encontrado: " + c.idProveedor()));
        Seccion seccion = null;
        if (c.idSeccion() != null) {
            seccion = seccionRepository.findById(c.idSeccion())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sección no encontrada: " + c.idSeccion()));
            if (soloEn == null || !soloEn.getCodti().equals(seccion.getTienda().getCodti())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La sección es de una sucursal: elige esa sucursal en «Aplicar en».");
            }
        }

        String codigo = c.codigo() == null ? null : c.codigo().trim().toUpperCase(Locale.ROOT);
        List<String> demas = equipo || Boolean.TRUE.equals(c.todaLaFicha()) ? List.of() : otrosCodigos(m, codigo);
        boolean soloEsteCodigo = codigo == null ? demas.size() > 1 : !demas.isEmpty();
        if (soloEsteCodigo) {
            if (codigo == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica qué código del artículo se está editando.");
            if (filasVigentes(m).stream().noneMatch(p -> codigo.equals(p.getCodpro()))) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "El artículo ya no tiene el código " + codigo + ".");
            }
        }

        // los hermanos se buscan antes de renombrar: después ya no comparten el nombre
        List<ProductoMaster> otrosColores = c.todosLosColores() ? hermanos(m) : List.of();

        // 0. Si comparte ficha y se toca algo de ella, este código se va primero a la suya
        boolean separado = soloEsteCodigo && (Boolean.TRUE.equals(c.separar()) || cambiaAlgo(datosDeFicha(c, true)));
        ProductoMaster editado = separado ? separador.separar(m, codigo) : m;
        List<ProductoMaster> articulos = new ArrayList<>(List.of(editado));
        articulos.addAll(otrosColores);

        // 1. Lo que es del artículo (el color solo cambia en el que se está editando)
        String descripcionAntes = editado.getNombreProducto(), nombreProvisional = editado.getNombreBase();
        for (ProductoMaster a : articulos) {
            boolean esElEditado = a == editado;
            ProductoMasterUpdateDTO dto = datosDeFicha(c, esElEditado);
            if (!cambiaAlgo(dto)) continue;
            try {
                productoService.actualizarMaster(a.getIdprodmaster(), dto);
            } catch (ResponseStatusException e) {
                if (separado && esElEditado && e.getStatusCode().value() == HttpStatus.CONFLICT.value()) throw sinNombrePropio(m);
                throw e;
            }
        }
        if (separado) nombrar(editado, m, nombreProvisional);
        // la compatibilidad que solo repetía la descripción sigue a la nueva
        if (descripcionAntes != null && descripcionAntes.equalsIgnoreCase(editado.getCompatibilidad())
                && !descripcionAntes.equals(editado.getNombreProducto())) {
            editado.setCompatibilidad(editado.getNombreProducto());
        }

        // 2. Lo que es de cada sucursal
        int registros = 0;
        if (c.precio() != null || c.costo() != null || c.stockMinimo() != null || proveedor != null || seccion != null) {
            boolean verCostos = permisoService.tiene("COSTOS_VER");
            BigDecimal costo = verCostos ? c.costo() : null;
            Usuario usuario = usuarioRepository.findByUsername(username).orElse(null);
            for (ProductoMaster a : articulos) {
                String soloCodigo = soloEsteCodigo && a == editado ? codigo : null;
                registros += equipo ? guardarUnidades(a, c, costo, proveedor, seccion)
                        : guardarProductos(a, soloCodigo, c, costo, proveedor, seccion, usuario);
            }
        }

        // 3. El equipo que se buscó: su IMEI o serie y su condición
        String imei = c.imei();
        if (imei != null && (c.nuevoImei() != null || c.condicion() != null)) {
            if (!equipo) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Solo los equipos tienen IMEI y condición.");
            EquipoUpdateDto dto = new EquipoUpdateDto();
            dto.setNuevoImei(c.nuevoImei());
            dto.setCondicion(c.condicion());
            imei = equipoService.editar(imei, dto, username).getImei();
            registros++;
        }

        // 4. El código, al final (cambia también en las ventas, traspasos y demás documentos que lo guardan)
        String codigoFinal = codigo;
        if (c.nuevoCodigo() != null && !c.nuevoCodigo().isBlank()) {
            if (equipo || codigo == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Los equipos no llevan código: se identifican por su IMEI o serie.");
            final String actual = codigo;
            Producto fila = productoRepository.findAllByCodpro(actual).stream()
                    .filter(p -> p.getProductoMaster().getIdprodmaster().equals(editado.getIdprodmaster())).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "El artículo ya no tiene el código " + actual + "."));
            ProductoUpdateDTO dto = new ProductoUpdateDTO();
            dto.setNuevoCodpro(c.nuevoCodigo());
            productoService.actualizar(actual, fila.getTienda().getCodti(), dto);
            codigoFinal = c.nuevoCodigo().trim().toUpperCase(Locale.ROOT);
            registros++;
        }

        ProductoMaster despues = masterRepository.findById(editado.getIdprodmaster()).orElse(editado);
        ProductoImei unidad = imei == null ? null : imeiRepository.findByImei(imei.trim().toUpperCase(Locale.ROOT)).orElse(null);
        return new Resultado(articulos.size(), registros, ficha(despues, equipo ? null : codigoFinal, unidad), separado);
    }

    /** Lo que se pide cambiar de la ficha; el color solo va al artículo que se está editando. */
    private static ProductoMasterUpdateDTO datosDeFicha(Cambios c, boolean conColor) {
        ProductoMasterUpdateDTO dto = new ProductoMasterUpdateDTO();
        dto.setIdCategoria(c.idCategoria());
        dto.setIdDescripcion(c.idDescripcion());
        dto.setNombreProducto(c.idDescripcion() == null ? c.nombreProducto() : null);
        dto.setDiasGarantia(c.diasGarantia());
        dto.setParaReparacion(c.paraReparacion());
        if (conColor) {
            dto.setIdColor(c.idColor());
            dto.setSinColor(c.sinColor());
        }
        return dto;
    }

    /** El nombre de la ficha recién separada, si los cambios no le dieron ya uno: el de su categoría, descripción y color. */
    private void nombrar(ProductoMaster nueva, ProductoMaster origen, String provisional) {
        if (!Objects.equals(nueva.getNombreBase(), provisional)) return;
        String nombre = nueva.getCategoria() != null && nueva.getCategoria().nivel() >= 2 ? nueva.nombreCompleto() : origen.getNombreBase();
        if (masterRepository.existsByNombreBaseIgnoreCaseAndActivoTrueAndIdprodmasterNot(nombre, nueva.getIdprodmaster())) {
            throw sinNombrePropio(origen);
        }
        nueva.setNombreBase(nombre);
        masterRepository.save(nueva);
    }

    private static ResponseStatusException sinNombrePropio(ProductoMaster origen) {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Para separarlo, este código necesita un nombre que no tenga otro artículo "
                + "(ahora comparte «" + origen.getNombreBase() + "»): cambia la descripción o el color. "
                + "Si el cambio es para todos los que comparten la ficha, elígelo en «Aplicar a».");
    }

    private void validar(Cambios c, boolean equipo) {
        if (c.precio() != null && c.precio().signum() <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El precio de venta debe ser mayor a $0.");
        if (c.costo() != null && c.costo().signum() < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El precio de compra no puede ser negativo.");
        if (c.stockMinimo() != null && c.stockMinimo().signum() < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El stock mínimo no puede ser negativo.");
        if (equipo && c.stockMinimo() != null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El mínimo de los equipos se pone en Equipos.");
    }

    private static boolean cambiaAlgo(ProductoMasterUpdateDTO d) {
        return d.getIdCategoria() != null || d.getIdDescripcion() != null || d.getNombreProducto() != null || d.getIdColor() != null
                || Boolean.TRUE.equals(d.getSinColor()) || d.getDiasGarantia() != null || d.getParaReparacion() != null;
    }

    private int guardarProductos(ProductoMaster a, String soloCodigo, Cambios c, BigDecimal costo, Proveedor proveedor, Seccion seccion,
                                 Usuario usuario) {
        List<Producto> filas = productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(a.getIdprodmaster()).stream()
                .filter(p -> soloCodigo == null || soloCodigo.equals(p.getCodpro()))
                .filter(p -> c.codti() == null || c.codti().equals(p.getTienda().getCodti())).toList();
        for (Producto p : filas) {
            if (c.precio() != null) p.setPreciopub(c.precio());
            if (costo != null) p.setPreciopro(costo);
            if (c.stockMinimo() != null && a.getTipo() != TipoProducto.SERVICIO) p.setStockMinimo(c.stockMinimo());
            if (proveedor != null) p.setProveedor(proveedor);
            if (seccion != null) p.setSeccion(seccion);
            p.setFechaModificacion(LocalDateTime.now());
            if (usuario != null) p.setUsuarioModificador(usuario);
        }
        productoRepository.saveAll(filas);
        return filas.size();
    }

    private int guardarUnidades(ProductoMaster a, Cambios c, BigDecimal costo, Proveedor proveedor, Seccion seccion) {
        List<ProductoImei> unidades = c.codti() == null
                ? imeiRepository.findByProductoMaster_IdprodmasterAndEstado(a.getIdprodmaster(), ProductoImei.DISPONIBLE)
                : imeiRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndEstado(a.getIdprodmaster(), c.codti(), ProductoImei.DISPONIBLE);
        for (ProductoImei u : unidades) {
            if (c.precio() != null) u.setPrecioVenta(c.precio());
            if (costo != null) u.setCosto(costo);
            if (proveedor != null) u.setProveedor(proveedor);
            if (seccion != null) u.setSeccion(seccion);
        }
        imeiRepository.saveAll(unidades);
        return unidades.size();
    }
}
