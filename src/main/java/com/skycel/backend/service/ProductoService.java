package com.skycel.backend.service;

import com.skycel.backend.domain.dto.request.*;
import com.skycel.backend.domain.dto.response.*;
import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.domain.mapper.ProductoMapper;
import com.skycel.backend.domain.util.NombreArticulo;
import com.skycel.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ProductoService {

    private final ProductoMasterRepository productoMasterRepository;
    private final ProductoRepository       productoRepository;
    private final CategoriaRepository      categoriaRepository;
    private final TiendaRepository         tiendaRepository;
    private final ColorRepository          colorRepository;
    private final MagnitudRepository       magnitudRepository;
    private final ProveedorRepository      proveedorRepository;
    private final SeccionRepository        seccionRepository;
    private final ProductoImeiRepository   productoImeiRepository;
    private final CategoriaFolioRepository categoriaFolioRepository;
    private final DescuentoService         descuentoService;
    private final ProductoMapper           productoMapper;
    private final MovimientoInventarioService movimientoInventarioService;
    private final DescripcionService       descripcionService;
    private final RenombradorCodigoProducto renombradorCodigo;
    private final com.skycel.backend.repository.UsuarioRepository usuarioRepository;

    /** Contador reservado para los equipos (CEL-000001...). categoria_folio no tiene FK real, así que 0 no choca con ninguna categoría. */
    private static final short FOLIO_EQUIPOS = 0;
    /** Condiciones admitidas de una unidad de equipo. */
    private static final Set<String> CONDICIONES = Set.of("NUEVO", "SEMINUEVO", "REACONDICIONADO");

    // ──────────────────────────────────────────────────────────────────────────
    // PRODUCTO MASTER
    // ──────────────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<ProductoMasterResponseDTO> obtenerTodosMaster() {
        return productoMasterRepository.findByActivoTrue().stream()
                .map(productoMapper::toResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<ProductoMasterResponseDTO> buscarMaster(String query) {
        return productoMasterRepository.searchByKeyword(query).stream()
                .map(productoMapper::toResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public ProductoMasterResponseDTO crearMaster(ProductoMasterRequestDTO dto) {
        ProductoMaster master = productoMapper.toEntity(dto);
        Categoria cat = categoriaRepository.findById(dto.getIdCategoria())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Categoría no encontrada"));
        master.setCategoria(cat);

        com.skycel.backend.domain.enums.TipoProducto tipo;
        try {
            tipo = com.skycel.backend.domain.enums.TipoProducto.valueOf(dto.getTipo().toUpperCase());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tipo de producto inválido. Use CELULAR, ACCESORIO, REFACCION o SERVICIO.");
        }
        master.setTipo(tipo);

        return productoMapper.toResponse(productoMasterRepository.save(master));
    }

    @Transactional
    public void eliminarMaster(Integer id) {
        productoMasterRepository.findById(id).ifPresent(m -> {
            m.setActivo(false);
            productoMasterRepository.save(m);
        });
    }

    // ──────────────────────────────────────────────────────────────────────────
    // PRODUCTO (SKU / Stock por tienda)
    // ──────────────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<ProductoResponseDTO> obtenerStockPorTienda(Integer codti) {
        return aDtos(productoRepository.findActivosConDetalleByTienda(codti));
    }

    @Transactional(readOnly = true)
    public List<ProductoResponseDTO> obtenerStockDisponiblePorTienda(Integer codti) {
        return aDtos(productoRepository.findDisponiblesConDetalleByTienda(codti));
    }

    private List<ProductoResponseDTO> aDtos(List<Producto> productos) {
        return productos.stream().map(this::toDto).collect(Collectors.toList());
    }

    // ── Crear ─────────────────────────────────────────────────────────────────

    @Transactional
    public ProductoResponseDTO crearProducto(ProductoRequestDTO dto) {
        return crearProducto(dto, null);
    }

    /** {@code referencia}: la operación que lo origina (null si es un alta suelta). */
    @Transactional
    public ProductoResponseDTO crearProducto(ProductoRequestDTO dto, String referencia) {

        Tienda tienda = tiendaRepository.findById(dto.getCodti())   // ← usa el codti del request
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Tienda no encontrada: " + dto.getCodti()));

        // 1. Resolver o crear ProductoMaster
        ProductoMaster master;
        if (dto.getIdProductoMaster() != null) {
            master = productoMasterRepository.findById(Math.toIntExact(dto.getIdProductoMaster()))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Producto Master no encontrado"));
        } else if (dto.getIdCategoria() != null) {
            master = resolverMasterDelArbol(dto);
        } else {
            // Resolver tipo de producto primero — decide cómo se arma el nombre y qué
            // campos (marca/modelo vs descripción/descripción2) aplican.
            TipoProducto tipo = TipoProducto.ACCESORIO;
            if (dto.getTipoMaster() != null) {
                try {
                    tipo = TipoProducto.valueOf(dto.getTipoMaster().toUpperCase().trim());
                } catch (IllegalArgumentException e) {
                    // ignorar, se queda el default
                }
            }

            String nombreComputado = construirNombreBase(tipo, dto);
            if (nombreComputado == null || nombreComputado.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        esEquipoConImei(tipo)
                                ? "Debes indicar marca y modelo para registrar un equipo."
                                : "Debes indicar una descripción para registrar el producto.");
            }

            Optional<ProductoMaster> existingMaster = productoMasterRepository.findByNombreBaseIgnoreCaseAndActivoTrue(nombreComputado);
            if (existingMaster.isPresent()) {
                master = existingMaster.get();
            } else {
                // Resolver categoría (para ACCESORIO/SERVICIO, esta ES el "Tipo 2") — solo entre las de este mismo tipo
                final TipoProducto tipoFinal = tipo;
                Categoria cat = null;
                if (dto.getCategoriaMaster() != null) {
                    cat = categoriaRepository.findAll().stream()
                            .filter(c -> c.getNombre().equalsIgnoreCase(dto.getCategoriaMaster().trim()) && c.getTipo() == tipoFinal)
                            .findFirst().orElse(null);
                }
                if (cat == null) {
                    cat = categoriaRepository.findAll().stream().filter(c -> c.getTipo() == tipoFinal).findFirst()
                            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                    "No hay ninguna categoría de tipo " + tipoFinal + " registrada en el sistema."));
                }

                boolean esEquipo = esEquipoConImei(tipo);
                boolean esServicio = tipo == TipoProducto.SERVICIO;

                master = ProductoMaster.builder()
                        .nombreBase(nombreComputado)
                        .categoria(cat)
                        .tipo(tipo)
                        .marca(esEquipo ? trimOrNull(dto.getMarca()) : null)
                        .modelo(esEquipo ? trimOrNull(dto.getModelo()) : null)
                        .especificaciones(!esEquipo ? trimOrNull(dto.getDescripcion()) : null)
                        .notaAdicional(esServicio ? trimOrNull(dto.getDescripcion2()) : null)
                        .compatibilidad(!esEquipo ? trimOrNull(dto.getCompatibilidad()) : null)
                        .tiempoEstimadoMin(esServicio ? validarTiempo(dto.getTiempoEstimadoMin()) : null)
                        .paraReparacion(esServicio && Boolean.TRUE.equals(dto.getParaReparacion()))
                        .diasGarantia(validarDiasGarantia(dto.getDiasGarantia()))
                        .activo(true)
                        .build();
                master = productoMasterRepository.save(master);
            }
        }

        // 2. Resolver Magnitud
        Short idMag = dto.getIdMagnitud();
        if (idMag == null) idMag = 1; // default a 1 (Pza)
        Short finalIdMag = idMag;
        Magnitud mag = magnitudRepository.findById(idMag)
                .orElseGet(() -> magnitudRepository.findAll().stream()
                        .filter(m -> m.getIdmagnitud().equals(finalIdMag)).findFirst()
                        .orElseGet(() -> magnitudRepository.findAll().stream().findFirst()
                                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "No hay unidades de magnitud registradas."))));

        // Generar codpro si viene vacío
        String codpro = dto.getCodpro();
        if (codpro == null || codpro.trim().isEmpty()) {
            // Si otra sucursal ya tiene este artículo, se reutiliza su código: el código identifica al artículo.
            final ProductoMaster masterFinal = master;
            final Short idColorEfectivo = dto.getIdColor() != null ? dto.getIdColor()
                    : (masterFinal.getColor() != null ? masterFinal.getColor().getIdcolor() : null);
            codpro = codigoDeOtraSucursal(masterFinal, idColorEfectivo, tienda.getCodti())
                    .orElseGet(() -> generarCodigoPara(masterFinal));
        } else {
            codpro = codpro.trim();
        }

        // Validar que no exista el codpro en esa tienda
        Optional<Producto> yaEsta = productoRepository.findByCodproAndTienda_Codti(codpro, dto.getCodti());
        if (yaEsta.isPresent())
            throw new ResponseStatusException(HttpStatus.CONFLICT, Boolean.FALSE.equals(yaEsta.get().getActivo())
                    ? "El código '" + codpro + "' se eliminó en esa tienda: restáuralo en «Eliminar registros» en lugar de capturarlo otra vez."
                    : "Ya existe el código '" + codpro + "' en esa tienda.");

        // Los celulares y tablets no son productos con código: se registran por su IMEI o serie (ver EquipoService)
        exigirNoEsEquipo(master);

        Producto producto = productoMapper.toProductoEntity(dto);
        producto.setCodpro(codpro);
        producto.setProductoMaster(master);
        producto.setTienda(tienda);
        producto.setMagnitud(mag);
        producto.setActivo(true);

        // Si es servicio, forzar stock a 0
        if (master.getTipo() == com.skycel.backend.domain.enums.TipoProducto.SERVICIO) {
            producto.setStock(BigDecimal.ZERO);
        }
        producto.setStockMinimo(validarStockMinimo(dto.getStockMinimo(), master.getTipo()));

        // Opcionales
        if (dto.getIdColor()     != null) producto.setColor(colorRepository.findById(dto.getIdColor()).orElse(null));
        else if (master.getColor() != null) producto.setColor(master.getColor());   // el producto lleva el color de su artículo
        if (dto.getIdProveedor() != null) producto.setProveedor(proveedorRepository.findById(dto.getIdProveedor()).orElse(null));
        if (dto.getIdSeccion()   != null) producto.setSeccion(seccionRepository.findById(dto.getIdSeccion()).orElse(null));

        Producto saved = productoRepository.save(producto);
        movimientoInventarioService.registrar(saved, BigDecimal.ZERO, "ALTA", "Stock inicial", referencia);
        if (master.getTipo() == TipoProducto.SERVICIO) replicarServicio(saved);

        return toDto(saved);
    }

    /**
     * Un servicio no tiene stock, así que cualquier sucursal puede cobrarlo: se da de alta en todas las sucursales activas
     * (mismo código y mismo precio; el precio se cambia después por sucursal o para todas). Devuelve en cuántas sucursales lo creó.
     */
    private int replicarServicio(Producto origen) {
        int creados = 0;
        for (Tienda t : tiendaRepository.findAll()) {
            if (!Boolean.TRUE.equals(t.getActivo())) continue;
            if (productoRepository.findByCodproAndTienda_Codti(origen.getCodpro(), t.getCodti()).isPresent()) continue;
            productoRepository.save(Producto.builder()
                    .codpro(origen.getCodpro()).tienda(t).productoMaster(origen.getProductoMaster()).magnitud(origen.getMagnitud())
                    .color(origen.getColor()).proveedor(origen.getProveedor())
                    .stock(BigDecimal.ZERO).stockMinimo(BigDecimal.ZERO)
                    .preciopro(origen.getPreciopro()).preciopub(origen.getPreciopub())
                    .rezagado(false).publico(origen.getPublico()).activo(true)
                    .build());
            creados++;
        }
        return creados;
    }

    /**
     * Pone al corriente los servicios que ya existían (se registraban en una sola sucursal) y los de una sucursal nueva: cada servicio
     * activo queda en todas las sucursales activas. Es idempotente, así que corre en cada arranque.
     */
    @Transactional
    public int completarServiciosEnTodasLasSucursales() {
        int creados = 0;
        for (ProductoMaster m : productoMasterRepository.findAll()) {
            if (m.getTipo() != TipoProducto.SERVICIO || !Boolean.TRUE.equals(m.getActivo())) continue;
            List<Producto> filas = productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(m.getIdprodmaster());
            Producto origen = filas.stream().filter(p -> Boolean.TRUE.equals(p.getActivo())).findFirst().orElse(null);
            if (origen != null) creados += replicarServicio(origen);
        }
        return creados;
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @Transactional
    public void alArrancar() {
        try {
            int n = completarServiciosEnTodasLasSucursales();
            if (n > 0) org.slf4j.LoggerFactory.getLogger(ProductoService.class).info("Servicios dados de alta en las sucursales que no los tenían: {}", n);
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(ProductoService.class).error("No se pudieron completar los servicios en todas las sucursales", e);
        }
    }

    /**
     * El artículo de un alta: uno que ya existe ({@code idProductoMaster}) o el que sale del árbol de categorías
     * (categoría + nombre + color; si ya existe con ese nombre completo se reutiliza). La usan los equipos.
     */
    @Transactional
    public ProductoMaster resolverMaster(ProductoRequestDTO dto) {
        if (dto.getIdProductoMaster() != null) {
            return productoMasterRepository.findById(Math.toIntExact(dto.getIdProductoMaster()))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Artículo no encontrado: " + dto.getIdProductoMaster()));
        }
        if (dto.getIdCategoria() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Indique el artículo (idProductoMaster) o su categoría y su nombre.");
        }
        return resolverMasterDelArbol(dto);
    }

    /**
     * Registro por árbol de categorías: el artículo es "categorías + nombreProducto" (ej. Celular > Samsung > A16 4/128gb Verde).
     * Si ya existe uno con ese nombre completo se reutiliza (otra sucursal, o un alta repetida); si no, se crea.
     * El tipo (comportamiento) lo da la categoría principal.
     */
    public ProductoMaster resolverMasterDelArbol(ProductoRequestDTO dto) {
        Categoria cat = categoriaRepository.findById(dto.getIdCategoria())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Categoría no encontrada: " + dto.getIdCategoria()));
        if (!Boolean.TRUE.equals(cat.getActivo())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La categoría '" + cat.getNombre() + "' está desactivada.");
        }
        if (cat.nivel() < 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Elige al menos la subcategoría 1 (ej. Celular, Cargador, Reparación): los artículos no cuelgan de la categoría principal.");
        }
        DescripcionProducto descripcion = null;
        if (dto.getIdDescripcion() != null) {
            descripcion = descripcionService.obtenerDe(dto.getIdDescripcion(), cat);
        } else if (trimOrNull(dto.getNombreProducto()) != null) {
            descripcion = descripcionService.obtenerOCrear(cat, dto.getNombreProducto());
        }
        String nombreProducto = descripcion != null ? descripcion.getNombre() : null;
        Color colorArticulo = dto.getIdColor() == null ? null : colorRepository.findById(dto.getIdColor())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Color no encontrado: " + dto.getIdColor()));
        String nombreCompleto = NombreArticulo.construir(cat, nombreProducto, colorArticulo != null ? colorArticulo.getNombre() : null);

        Optional<ProductoMaster> existente = productoMasterRepository.findByNombreBaseIgnoreCaseAndActivoTrue(nombreCompleto);
        if (existente.isPresent()) {
            return existente.get();
        }
        TipoProducto tipo = cat.raiz().getTipo();
        boolean esServicio = tipo == TipoProducto.SERVICIO;
        return productoMasterRepository.save(ProductoMaster.builder()
                .nombreBase(nombreCompleto)
                .nombreProducto(nombreProducto)
                .descripcion(descripcion)
                .color(colorArticulo)
                .categoria(cat)
                .tipo(tipo)
                .compatibilidad(trimOrNull(dto.getCompatibilidad()))
                .tiempoEstimadoMin(esServicio ? validarTiempo(dto.getTiempoEstimadoMin()) : null)
                .paraReparacion(esServicio && Boolean.TRUE.equals(dto.getParaReparacion()))
                .diasGarantia(validarDiasGarantia(dto.getDiasGarantia()))
                .activo(true)
                .build());
    }

    // ── Actualizar precios / datos ────────────────────────────────────────────

    /**
     * El producto de un código. Como un artículo lleva el mismo código en todas las sucursales, hay que decir
     * de cuál se habla con {@code codti}; sin él solo se acepta si el código existe en una única sucursal.
     */
    private Producto porCodigo(String codpro, Integer codti) {
        if (codti != null) {
            return productoRepository.findByCodproAndTienda_Codti(codpro, codti)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                            "Producto no encontrado: " + codpro + " en la sucursal " + codti));
        }
        List<Producto> filas = productoRepository.findAllByCodpro(codpro);
        if (filas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Producto no encontrado: " + codpro);
        }
        if (filas.size() > 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El código '" + codpro + "' existe en varias sucursales; indique cuál con el parámetro codti.");
        }
        return filas.get(0);
    }

    @Transactional
    public ProductoResponseDTO actualizar(String codpro, ProductoUpdateDTO dto) {
        return actualizar(codpro, null, dto);
    }

    /**
     * Igual que {@link #actualizar(String, Integer, ProductoUpdateDTO)}; con {@code aTodasLasSucursales} el nuevo precio
     * de compra/venta se aplica también a las demás sucursales que tienen este código (mismo artículo). El resto de los
     * datos (color, proveedor, sección, stock mínimo...) solo cambian en la sucursal indicada.
     */
    @Transactional
    public ProductoResponseDTO actualizar(String codpro, Integer codti, boolean aTodasLasSucursales, ProductoUpdateDTO dto) {
        ProductoResponseDTO resultado = actualizar(codpro, codti, dto);
        if (aTodasLasSucursales && (dto.getPrecioVenta() != null || dto.getPrecioCompra() != null)) {
            String vigente = resultado.getCodpro() != null ? resultado.getCodpro() : codpro;   // por si el código se acaba de corregir
            for (Producto otro : productoRepository.findAllByCodpro(vigente)) {
                if (otro.getIdproducto().equals(resultado.getIdproducto())) continue;
                if (dto.getPrecioCompra() != null) otro.setPreciopro(dto.getPrecioCompra());
                if (dto.getPrecioVenta() != null) otro.setPreciopub(dto.getPrecioVenta());
                productoRepository.save(otro);
            }
        }
        return resultado;
    }

    @Transactional
    public ProductoResponseDTO actualizar(String codpro, Integer codti, ProductoUpdateDTO dto) {
        if (dto.getPrecioVenta() != null && dto.getPrecioVenta().signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El precio de venta debe ser mayor a $0.");
        }
        if (dto.getPrecioCompra() != null && dto.getPrecioCompra().signum() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El precio de compra no puede ser negativo.");
        }
        Producto p = porCodigo(codpro, codti);
        if (dto.getNuevoCodpro() != null && !dto.getNuevoCodpro().isBlank()) renombrarCodigo(p, dto.getNuevoCodpro());

        if (dto.getPrecioCompra() != null) p.setPreciopro(dto.getPrecioCompra());
        if (dto.getPrecioVenta()  != null) p.setPreciopub(dto.getPrecioVenta());
        if (dto.getIdColor()      != null) p.setColor(colorRepository.findById(dto.getIdColor()).orElse(null));
        if (dto.getIdProveedor()  != null) p.setProveedor(proveedorRepository.findById(dto.getIdProveedor()).orElse(null));
        if (dto.getIdSeccion()    != null) p.setSeccion(seccionRepository.findById(dto.getIdSeccion()).orElse(null));
        if (dto.getIdMagnitud()   != null) p.setMagnitud(magnitudRepository.findById(dto.getIdMagnitud())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Magnitud no encontrada")));
        if (dto.getStockMinimo()  != null) p.setStockMinimo(validarStockMinimo(dto.getStockMinimo(), p.getProductoMaster().getTipo()));

        return toDto(productoRepository.save(p));
    }

    /**
     * Cambia el código de un producto en todas las sucursales que lo tienen (el código identifica al artículo, es el mismo en
     * cada tienda) y en los documentos que lo guardan. No puede chocar con el de otro artículo.
     */
    private void renombrarCodigo(Producto p, String solicitado) {
        String nuevo = solicitado.trim().toUpperCase();
        String viejo = p.getCodpro();
        if (nuevo.equals(viejo)) return;
        if (!nuevo.matches("[A-Z0-9._-]{3,25}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El código debe tener de 3 a 25 caracteres: letras, números, punto, guion o guion bajo.");
        }
        if (!productoRepository.findAllByCodpro(nuevo).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El código '" + nuevo + "' ya lo usa otro producto.");
        }
        for (Producto fila : productoRepository.findAllByCodpro(viejo)) {
            if (!fila.getProductoMaster().getIdprodmaster().equals(p.getProductoMaster().getIdprodmaster())) continue;
            fila.setCodpro(nuevo);
            productoRepository.save(fila);
        }
        productoRepository.flush();
        renombradorCodigo.renombrar(viejo, nuevo);
    }

    /** Atributos del artículo que no dependen de la tienda: compatibilidad, tiempo estimado y garantía. */
    @Transactional
    public ProductoMasterResponseDTO actualizarMaster(Integer idprodmaster, ProductoMasterUpdateDTO dto) {
        ProductoMaster master = productoMasterRepository.findById(idprodmaster)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Producto maestro no encontrado: " + idprodmaster));

        boolean cambiaEstructura = false;
        if (dto.getIdCategoria() != null) {
            Categoria cat = categoriaRepository.findById(dto.getIdCategoria())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Categoría no encontrada."));
            if (cat.getTipo() != master.getTipo()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La categoría '" + cat.getNombre() + "' es de otro tipo de producto.");
            }
            cambiaEstructura = !cat.getIdcat().equals(master.getCategoria() != null ? master.getCategoria().getIdcat() : null);
            master.setCategoria(cat);
            if (cambiaEstructura && master.getNombreProducto() != null && dto.getIdDescripcion() == null && dto.getNombreProducto() == null
                    && cat.nivel() >= 2) {
                master.setDescripcion(descripcionService.obtenerOCrear(cat, master.getNombreProducto())); // la misma descripción, en la categoría nueva
            }
        }
        if (dto.getIdDescripcion() != null || dto.getNombreProducto() != null) {
            Categoria catDesc = master.getCategoria();
            DescripcionProducto d = null;
            if (dto.getIdDescripcion() != null) {
                d = descripcionService.obtenerDe(dto.getIdDescripcion(), catDesc);
            } else if (trimOrNull(dto.getNombreProducto()) != null) {
                d = descripcionService.obtenerOCrear(catDesc, dto.getNombreProducto());
            }
            String variante = d != null ? d.getNombre() : null;
            cambiaEstructura |= !java.util.Objects.equals(variante, master.getNombreProducto());
            master.setDescripcion(d);
            master.setNombreProducto(variante);
        }
        if (dto.getIdColor() != null || Boolean.TRUE.equals(dto.getSinColor())) {
            Color nuevo = Boolean.TRUE.equals(dto.getSinColor()) ? null : colorRepository.findById(dto.getIdColor())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Color no encontrado: " + dto.getIdColor()));
            Short idActual = master.getColor() != null ? master.getColor().getIdcolor() : null;
            if (!java.util.Objects.equals(idActual, nuevo != null ? nuevo.getIdcolor() : null)) {
                cambiaEstructura = true;
                master.setColor(nuevo);
                // el color de los productos (una fila por sucursal) sigue al del artículo
                for (Producto fila : productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(master.getIdprodmaster())) {
                    fila.setColor(nuevo);
                    productoRepository.save(fila);
                }
            }
        }
        // Si cambió la categoría o la variante y no se manda un nombre propio, el nombre completo se rearma con el árbol.
        String nombreNuevo = dto.getNombreBase() != null ? dto.getNombreBase()
                : cambiaEstructura && master.getCategoria() != null && master.getCategoria().nivel() >= 2
                        ? master.nombreCompleto() : null;
        if (nombreNuevo != null) {
            String nombre = nombreNuevo.trim().replaceAll("\\s+", " ");
            if (nombre.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre del artículo no puede quedar vacío.");
            productoMasterRepository.findByNombreBaseIgnoreCaseAndActivoTrue(nombre)
                    .filter(otro -> !otro.getIdprodmaster().equals(master.getIdprodmaster()))
                    .ifPresent(otro -> { throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya existe otro artículo llamado '" + nombre + "'."); });
            master.setNombreBase(nombre);
        }
        if (dto.getCompatibilidad() != null) master.setCompatibilidad(trimOrNull(dto.getCompatibilidad()));
        if (dto.getTiempoEstimadoMin() != null) {
            if (master.getTipo() != com.skycel.backend.domain.enums.TipoProducto.SERVICIO) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El tiempo estimado solo aplica a servicios.");
            }
            master.setTiempoEstimadoMin(validarTiempo(dto.getTiempoEstimadoMin()));
        }
        if (dto.getDiasGarantia() != null) master.setDiasGarantia(validarDiasGarantia(dto.getDiasGarantia()));
        if (dto.getParaReparacion() != null) {
            if (master.getTipo() != com.skycel.backend.domain.enums.TipoProducto.SERVICIO) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Solo un servicio puede ser de reparación.");
            }
            master.setParaReparacion(dto.getParaReparacion());
        }

        return productoMapper.toResponse(productoMasterRepository.save(master));
    }

    /** Productos de la tienda que llegaron a su umbral de reposición. */
    @Transactional(readOnly = true)
    public List<ProductoResponseDTO> obtenerBajoStock(Integer codti) {
        return productoRepository.findBajoStockByTienda(codti).stream()
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    /** Accesorios con stock de la tienda que sirven para un modelo (incluye los "Universal"). */
    @Transactional(readOnly = true)
    public List<ProductoResponseDTO> obtenerAccesoriosCompatibles(Integer codti, String modelo) {
        if (modelo == null || modelo.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique el modelo (parámetro 'con').");
        }
        return productoRepository.findAccesoriosCompatibles(codti, modelo.trim()).stream()
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    // ── Ajustar stock ─────────────────────────────────────────────────────────

    @Transactional
    public ProductoResponseDTO ajustarStock(String codpro, StockAjusteDTO dto) {
        return ajustarStock(codpro, null, dto);
    }

    @Transactional
    public ProductoResponseDTO ajustarStock(String codpro, Integer codti, StockAjusteDTO dto) {
        return ajustarStock(codpro, codti, dto, null);
    }

    /** Quien no es administrador solo ajusta o marca lo de la sucursal que le toca (la suya, o la de su turno). */
    @Transactional(readOnly = true)
    public void exigirOperaTienda(String codpro, Integer codti, String username) {
        com.skycel.backend.domain.entity.Usuario u = usuarioRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario autenticado no encontrado"));
        if (u.getRol() == com.skycel.backend.domain.enums.Rol.ROOT || u.getRol() == com.skycel.backend.domain.enums.Rol.ADMIN) return;
        Producto p = porCodigo(codpro, codti);
        if (u.getTienda() == null || p.getTienda() == null || !u.getTienda().getCodti().equals(p.getTienda().getCodti())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo puede ajustar las existencias de su sucursal.");
        }
    }

    /** {@code referencia}: la operación que lo origina (null si es un ajuste suelto). */
    @Transactional
    public ProductoResponseDTO ajustarStock(String codpro, Integer codti, StockAjusteDTO dto, String referencia) {
        // Todo cambio manual de existencias lleva su motivo: así se sabe después por qué se movió
        if (dto.getComentario() == null || dto.getComentario().trim().length() < 3) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique el motivo del movimiento (por ejemplo: robo, daño, error de captura).");
        }

        Producto p = porCodigo(codpro, codti);

        com.skycel.backend.domain.enums.TipoProducto tipoProd = p.getProductoMaster().getTipo();

        if (tipoProd == com.skycel.backend.domain.enums.TipoProducto.SERVICIO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No se puede ajustar stock en artículos de tipo SERVICIO.");
        }

        BigDecimal stockActual = p.getStock() != null ? p.getStock() : BigDecimal.ZERO;
        BigDecimal cantidad    = dto.getCantidad() != null ? dto.getCantidad() : BigDecimal.ZERO;

        if (esEquipoConImei(tipoProd)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Los celulares y tablets se manejan por su IMEI o serie (altas, bajas y correcciones en Equipos), no por cantidad.");
        }
        // Producto estándar (ACCESORIO)
        {
            switch (dto.getTipo().toUpperCase()) {
                case "ENTRADA" -> p.setStock(stockActual.add(cantidad));
                case "SALIDA"  -> {
                    BigDecimal nuevo = stockActual.subtract(cantidad);
                    if (nuevo.compareTo(BigDecimal.ZERO) < 0)
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "Stock insuficiente. Actual: " + stockActual + ", Salida solicitada: " + cantidad);
                    p.setStock(nuevo);
                }
                case "AJUSTE"  -> p.setStock(cantidad);
                default        -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Tipo inválido. Use: ENTRADA, SALIDA o AJUSTE");
            }
        }

        movimientoInventarioService.registrar(p, stockActual, dto.getTipo().toUpperCase(), dto.getComentario(), referencia);
        return toDto(productoRepository.save(p));
    }

    // ── Rezagado (marcado manual; ver también la detección automática por antigüedad en ReporteService) ──

    @Transactional
    public ProductoResponseDTO marcarRezagado(String codpro, Integer codti, boolean rezagado) {
        Producto p = porCodigo(codpro, codti);
        p.setRezagado(rezagado);
        return toDto(productoRepository.save(p));
    }

    // ── Desactivar ────────────────────────────────────────────────────────────

    @Transactional
    public void eliminarProducto(String codpro) {
        eliminarProducto(codpro, null);
    }

    @Transactional
    public void eliminarProducto(String codpro, Integer codti) {
        // Idempotente: si el código no existe no falla (igual que antes); si es ambiguo sí pide la sucursal.
        List<Producto> filas = codti != null
                ? productoRepository.findByCodproAndTienda_Codti(codpro, codti).stream().toList()
                : productoRepository.findAllByCodpro(codpro);
        if (filas.isEmpty()) return;
        Producto p = porCodigo(codpro, codti);
        p.setActivo(false);
        productoRepository.save(p);
    }

    // ── Mapeo enriquecido ─────────────────────────────────────────────────────

    private ProductoResponseDTO toDto(Producto p) {
        return toDto(p, null);
    }

    /** @param unidadesPrecargadas las unidades disponibles por producto ya leídas (null = leerlas de este producto). */
    private ProductoResponseDTO toDto(Producto p, Object sinUsar) {
        ProductoResponseDTO dto = productoMapper.toProductoResponse(p);
        // Campos adicionales que el mapper no cubre
        if (p.getTienda() != null) {
            dto.setCodti(p.getTienda().getCodti());
            dto.setNombreTienda(p.getTienda().getNombre());
        }
        if (p.getProductoMaster() != null && p.getProductoMaster().getCategoria() != null) {
            Categoria cat = p.getProductoMaster().getCategoria();
            dto.setNombreCategoria(cat.getNombre());
            dto.setIdCategoria(cat.getIdcat());
            List<Categoria> ruta = cat.ruta();
            dto.setIdCategoriaPrincipal(ruta.get(0).getIdcat());
            dto.setCategoriaPrincipal(ruta.get(0).getNombre());
            if (ruta.size() >= 2) dto.setSubcategoria1(ruta.get(1).getNombre());
            if (ruta.size() >= 3) dto.setSubcategoria2(ruta.get(2).getNombre());
        }
        if (p.getProductoMaster() != null) {
            dto.setNombreProducto(p.getProductoMaster().getNombreProducto());
            if (p.getProductoMaster().getDescripcion() != null) dto.setIdDescripcion(p.getProductoMaster().getDescripcion().getIddescripcion());
            Color colorArt = p.getProductoMaster().getColor();
            if (colorArt != null) {
                dto.setIdColorArticulo(colorArt.getIdcolor());
                dto.setColorArticulo(colorArt.getNombre());
            }
        }
        boolean esServicio = false;
        if (p.getProductoMaster() != null) {
            dto.setMarca(p.getProductoMaster().getMarca());
            dto.setModelo(p.getProductoMaster().getModelo());
            dto.setDescripcion(p.getProductoMaster().getEspecificaciones());
            dto.setDescripcion2(p.getProductoMaster().getNotaAdicional());
            dto.setCompatibilidad(p.getProductoMaster().getCompatibilidad());
            dto.setTiempoEstimadoMin(p.getProductoMaster().getTiempoEstimadoMin());
            dto.setDiasGarantia(p.getProductoMaster().getDiasGarantia());
            dto.setParaReparacion(p.getProductoMaster().getTipo() == com.skycel.backend.domain.enums.TipoProducto.SERVICIO
                    ? Boolean.TRUE.equals(p.getProductoMaster().getParaReparacion()) : null);
            esServicio = p.getProductoMaster().getTipo() == com.skycel.backend.domain.enums.TipoProducto.SERVICIO;
        }
        // Alerta de reposición: stock <= umbral, solo si hay umbral definido y no es un servicio
        BigDecimal minimo = p.getStockMinimo() != null ? p.getStockMinimo() : BigDecimal.ZERO;
        BigDecimal stock = p.getStock() != null ? p.getStock() : BigDecimal.ZERO;
        dto.setStockMinimo(minimo);
        dto.setBajoStock(!esServicio && minimo.signum() > 0 && stock.compareTo(minimo) <= 0);

        dto.setActivo(p.getActivo());

        // Descuento automático vigente ahora mismo (ver DescuentoService): nunca lo aplica un vendedor a mano,
        // el sistema decide si corresponde y cuánto. Solo sobre el precio de lista, no sobre el de un IMEI con
        // precio propio (ese ya es una excepción manual del admin, no se le encima un descuento más).
        if (dto.getPreciopub() != null) {
            BigDecimal descuento = descuentoService.calcularDescuento(p, dto.getPreciopub(), java.time.LocalDateTime.now());
            dto.setDescuentoAplicado(descuento);
            dto.setPrecioFinal(dto.getPreciopub().subtract(descuento));
        }
        return dto;
    }

    /** Un artículo de tipo celular o tablet no se registra como producto: se da de alta por IMEI o serie. */
    private void exigirNoEsEquipo(ProductoMaster master) {
        if (esEquipoConImei(master.getTipo())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "'" + master.getNombreBase() + "' es un equipo: los celulares y tablets se dan de alta por su IMEI o serie (Equipos), no como producto con código.");
        }
    }

    // ── Validaciones de atributos ─────────────────────────────────────────────

    /** Umbral de reposición: no negativo y sin sentido en servicios (siempre 0). */
    private BigDecimal validarStockMinimo(BigDecimal minimo, com.skycel.backend.domain.enums.TipoProducto tipo) {
        if (minimo == null) return BigDecimal.ZERO;
        if (minimo.signum() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El stock mínimo no puede ser negativo.");
        }
        if (tipo == com.skycel.backend.domain.enums.TipoProducto.SERVICIO && minimo.signum() > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El stock mínimo no aplica a servicios.");
        }
        return minimo;
    }

    private Integer validarTiempo(Integer minutos) {
        if (minutos != null && minutos < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El tiempo estimado debe ser de al menos 1 minuto.");
        }
        return minutos;
    }

    private Integer validarDiasGarantia(Integer dias) {
        if (dias != null && dias < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Los días de garantía no pueden ser negativos.");
        }
        return dias;
    }

    /**
     * Arma nombreBase a partir de los campos estructurados según el tipo, salvo que
     * el cliente mande un nombreMaster explícito (override manual).
     *   EQUIPO:   "{marca} {modelo}"           ej. "iPhone 17 Pro Max 8/256gb"
     *   SERVICIO: "{descripcion} — {descripcion2}" ej. "Cambio de Pantalla — Samsung A56 5G"
     *   ACCESORIO/otros: "{descripcion}"       ej. "AirPods Pro 2 Gen"
     */
    /** CELULAR y TABLET son "equipos": marca/modelo en vez de descripción, y unidades por IMEI/serie. */
    private boolean esEquipoConImei(TipoProducto tipo) {
        return tipo == TipoProducto.CELULAR || tipo == TipoProducto.TABLET;
    }

    private String construirNombreBase(TipoProducto tipo, ProductoRequestDTO dto) {
        if (dto.getNombreMaster() != null && !dto.getNombreMaster().isBlank()) {
            return dto.getNombreMaster().trim();
        }
        if (esEquipoConImei(tipo)) {
            String marca = dto.getMarca() != null ? dto.getMarca().trim() : "";
            String modelo = dto.getModelo() != null ? dto.getModelo().trim() : "";
            return (marca + " " + modelo).trim();
        }
        String descripcion = dto.getDescripcion() != null ? dto.getDescripcion().trim() : "";
        if (tipo == TipoProducto.SERVICIO
                && dto.getDescripcion2() != null && !dto.getDescripcion2().isBlank()) {
            return descripcion + " — " + dto.getDescripcion2().trim();
        }
        return descripcion;
    }

    private String trimOrNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private String generarCodigoPorCategoria(Categoria categoria) {
        if (categoria == null || categoria.getCodigo() == null || categoria.getCodigo().isBlank()) {
            String nombreCat = categoria != null ? categoria.getNombre() : "(sin categoría)";
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La categoría '" + nombreCat + "' no tiene un código corto configurado (ej. \"AUD\"). " +
                            "Un administrador debe asignárselo antes de registrar accesorios en ella.");
        }
        categoriaFolioRepository.incrementar(categoria.getIdcat());
        Long folio = categoriaFolioRepository.obtenerUltimoFolioGenerado(categoria.getIdcat());
        return categoria.getCodigo().trim().toUpperCase() + "-" + String.format("%06d", folio);
    }

    /**
     * El código con que otra sucursal ya maneja este artículo (mismo maestro y color), si lo hay y la sucursal
     * indicada no lo usa ya. Así un artículo lleva el mismo código en todas las tiendas, igual que en un traspaso.
     */
    private Optional<String> codigoDeOtraSucursal(ProductoMaster master, Short idColor, Integer codti) {
        List<Producto> filas = productoRepository.findByProductoMaster_IdprodmasterOrderByIdproductoAsc(master.getIdprodmaster());
        return filas.stream()
                .filter(p -> !codti.equals(p.getTienda().getCodti()))
                .filter(p -> java.util.Objects.equals(idColor, p.getColor() != null ? p.getColor().getIdcolor() : null))
                .map(Producto::getCodpro)
                .filter(c -> filas.stream().noneMatch(o -> codti.equals(o.getTienda().getCodti()) && c.equals(o.getCodpro())))
                .findFirst();
    }

    /**
     * Código nuevo para un producto de este maestro. Equipos: CEL-000001 (contador propio).
     * Accesorios y servicios: {código de su categoría}-000001. También lo usa el traspaso al crear
     * el producto en la tienda destino.
     */
    public String generarCodigoPara(ProductoMaster master) {
        // En el árbol de categorías el prefijo lo define la subcategoría 1 (Celular → CEL, Cargador → CAR...).
        Categoria sub1 = master.getCategoria() != null ? master.getCategoria().subcategoria1() : null;
        boolean sub1ConCodigo = sub1 != null && sub1.getCodigo() != null && !sub1.getCodigo().isBlank();
        for (int intento = 0; intento < 50; intento++) {
            String codigo;
            if (sub1ConCodigo || (sub1 != null && master.getTipo() != TipoProducto.CELULAR)) {
                codigo = generarCodigoPorCategoria(sub1);
            } else {
                codigo = master.getTipo() == TipoProducto.CELULAR
                        ? generarCodigoEquipo()
                        : generarCodigoPorCategoria(master.getCategoria());
            }
            // Dos contadores pueden compartir prefijo (CEL del árbol y el de equipos anterior): nunca se repite un código.
            if (productoRepository.findAllByCodpro(codigo).isEmpty()) return codigo;
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "No se pudo generar un código libre para '" + master.getNombreBase() + "'.");
    }

    /** Código consecutivo de un equipo (CEL-000001), con un contador propio. */
    private String generarCodigoEquipo() {
        categoriaFolioRepository.incrementar(FOLIO_EQUIPOS);
        Long folio = categoriaFolioRepository.obtenerUltimoFolioGenerado(FOLIO_EQUIPOS);
        return "CEL-" + String.format("%06d", folio);
    }
}