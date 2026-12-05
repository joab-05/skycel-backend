package com.skycel.backend.service;

import com.skycel.backend.config.ServiciosTallerInitializer;
import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.Permiso;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.dto.ordenservicio.*;
import com.skycel.backend.dto.venta.VentaDetalleRequestDto;
import com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto;
import com.skycel.backend.dto.venta.VentaRequestDto;
import com.skycel.backend.dto.venta.VentaResponseDto;
import com.skycel.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Órdenes de servicio del taller.
 *
 * Ciclo: Recibida → En reparación → Lista para entrega → Entregada (o Cancelada antes de entregar).
 *  - Al recibir el equipo se puede dejar un anticipo; solo el efectivo entra a la caja.
 *  - El técnico (rol TECNICO) trabaja únicamente las órdenes que se le asignaron.
 *  - Al entregar se genera una venta con los servicios y las refacciones (que descuentan stock ahí). El anticipo
 *    ya cobrado figura en el desglose de esa venta como una línea de pago ANTICIPO, sin mover la caja otra vez.
 *  - Se calcula la garantía del trabajo con los días de garantía de los servicios.
 */
@Service
@RequiredArgsConstructor
public class OrdenServicioService {

    public static final byte RECIBIDA      = 1;
    public static final byte EN_REPARACION = 2;
    public static final byte LISTA         = 3;
    public static final byte ENTREGADA     = 4;
    public static final byte CANCELADA     = 5;

    /** Contador reservado para los folios de las órdenes (categoria_folio no tiene FK real). */
    private static final short FOLIO_ORDENES = -1;
    private static final byte METODO_EFECTIVO = 1;
    private static final byte METODO_TRANSFERENCIA = 3;
    private static final byte METODO_MIXTO    = 4;
    private static final byte METODO_ANTICIPO = 6;
    private static final String DEVOLVER = "DEVOLVER";
    private static final String CARGO_REVISION = "CARGO_REVISION";
    private static final Set<Byte> METODOS_ANTICIPO = Set.of((byte) 1, (byte) 2, (byte) 3);
    private static final Set<Byte> METODOS_SALDO    = Set.of((byte) 1, (byte) 2, (byte) 3, (byte) 5);

    private final OrdenServicioRepository          ordenRepository;
    private final OrdenServicioDetalleRepository   detalleRepository;
    private final OrdenServicioAnticipoRepository  anticipoRepository;
    private final com.skycel.backend.repository.ProductoMasterRepository productoMasterRepository;
    private final OrdenServicioHistorialRepository historialRepository;
    private final TiendaRepository                 tiendaRepository;
    private final ClienteRepository                clienteRepository;
    private final UsuarioRepository                usuarioRepository;
    private final ProductoRepository               productoRepository;
    private final VentaRepository                  ventaRepository;
    private final CategoriaFolioRepository         categoriaFolioRepository;
    private final MovimientoCajaService            movimientoCajaService;
    private final VentaService                     ventaService;
    private final ClienteService                   clienteService;
    private final NotificacionService              notificacionService;
    private final ConfiguracionNegocioRepository   negocioRepository;
    private final OrdenServicioFotoRepository      fotoRepository;
    private final ProductoService                  productoService;
    private final CategoriaService                 categoriaService;
    private final CategoriaRepository              categoriaRepository;
    private final PermisoService                   permisoService;
    private final IntentosDeConsulta intentosDeConsulta = new IntentosDeConsulta();

    /** Dirección pública del servidor: va en el enlace de seguimiento que se manda al cliente. */
    @org.springframework.beans.factory.annotation.Value("${skycel.publico.url:https://skycelsys.ddns.net}")
    private String urlPublica;

    /** Autorización del cliente a la cotización (orden_servicio.autorizacion_estado). */
    /** Por qué una reparación no quedó (código → texto que ven el cliente y la tienda). Los códigos se guardan; los textos se pueden afinar. */
    public static final Map<String, String> MOTIVOS_NO_QUEDO;
    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("SIN_REFACCION", "no se consiguió la refacción");
        m.put("PLACA_DANADA", "daño en la tarjeta madre (placa)");
        m.put("HUMEDAD", "daño por humedad");
        m.put("PANTALLA_DANADA", "daño mayor en pantalla o carcasa");
        m.put("SOFTWARE", "falla de software que no se pudo resolver");
        m.put("NO_CONVIENE", "no conviene repararlo (costo mayor al valor del equipo)");
        m.put("CLIENTE_DESISTE", "el cliente decidió no repararlo");
        m.put("OTRO", "otro motivo");
        MOTIVOS_NO_QUEDO = java.util.Collections.unmodifiableMap(m);
    }

    public static final byte AUT_PENDIENTE  = 1;
    public static final byte AUT_AUTORIZADA = 2;
    public static final byte AUT_RECHAZADA  = 3;
    private static final Set<String> MEDIOS_AUTORIZACION = Set.of("EN_PERSONA", "LLAMADA", "WHATSAPP", "OTRO");

    // ── Recibir el equipo ────────────────────────────────────────────────────

    @Transactional
    public OrdenServicioResponseDto crear(OrdenServicioRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        if (usuario.getRol() == Rol.TECNICO && !esDelTaller(usuario)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Un técnico solo recibe equipos en el taller: en las tiendas lo hace su personal.");
        }
        String clave = dto.getClaveOffline() != null && !dto.getClaveOffline().isBlank() ? dto.getClaveOffline().trim() : null;
        if (clave != null) {
            // Reenvio de una recepcion ya registrada: se devuelve la misma orden
            var existente = ordenRepository.findByClaveOffline(clave);
            if (existente.isPresent()) return toDto(existente.get());
        }
        java.time.LocalDateTime fechaRecepcion = null;
        if (clave != null && dto.getFechaRecepcion() != null) {
            fechaRecepcion = dto.getFechaRecepcion();
            if (fechaRecepcion.isAfter(java.time.LocalDateTime.now().plusMinutes(10))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha de recepción no puede ser futura.");
            }
            if (fechaRecepcion.isBefore(java.time.LocalDateTime.now().minusDays(45))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La recepción es de hace más de 45 días: regístrela manualmente.");
            }
        }
        Integer codti = dto.getCodti() != null ? dto.getCodti() : (usuario.getTienda() != null ? usuario.getTienda().getCodti() : null);
        if (codti == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique la tienda (codti).");
        }
        validarGestionaTienda(usuario, codti);
        Tienda tienda = tiendaRepository.findById(codti)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tienda no encontrada: " + codti));
        Cliente cliente;
        if (dto.getIdcliente() != null) {
            cliente = clienteRepository.findById(dto.getIdcliente())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cliente no encontrado: " + dto.getIdcliente()));
        } else if (clave != null && dto.getClienteTelefono() != null && !dto.getClienteTelefono().isBlank()
                && dto.getClienteNombre() != null && !dto.getClienteNombre().isBlank()) {
            // Cliente que no estaba registrado al recibir sin conexion: se busca por telefono y, si no existe, se crea
            cliente = clienteRepository.findByTelefono(dto.getClienteTelefono().trim()).orElseGet(() -> {
                com.skycel.backend.dto.cliente.ClienteRequestDto nuevo = new com.skycel.backend.dto.cliente.ClienteRequestDto();
                nuevo.setNombreCompleto(dto.getClienteNombre().trim());
                nuevo.setTelefono(dto.getClienteTelefono().trim());
                return clienteRepository.findById(clienteService.crear(nuevo).getIdcliente()).orElseThrow();
            });
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El cliente es obligatorio.");
        }
        validarFechaPromesa(dto.getFechaPromesa());
        Integer horas = validarHoras(dto.getHorasEstimadas());
        LocalDateTime promesaHora = horas != null ? (fechaRecepcion != null ? fechaRecepcion : LocalDateTime.now()).plusHours(horas) : null;
        String imei = validarImei(dto.getImei());
        if (dto.getIdTecnico() != null && !esSuperior(usuario)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "La reparación la asigna el técnico encargado: deje el técnico sin asignar al recibir el equipo.");
        }
        Usuario tecnico = dto.getIdTecnico() != null ? tecnicoValido(dto.getIdTecnico()) : null;

        OrdenServicio orden = ordenRepository.save(OrdenServicio.builder()
                .folio(siguienteFolio())
                .tienda(tienda).cliente(cliente).usuarioRecibe(usuario).tecnico(tecnico)
                .marca(dto.getMarca().trim()).modelo(dto.getModelo().trim()).imei(imei)
                .accesoriosDejados(trimOrNull(dto.getAccesoriosDejados()))
                .estadoFisico(trimOrNull(dto.getEstadoFisico()))
                .checklistRecepcion(OrdenChecklist.aJson(OrdenChecklist.validar(dto.getChecklist())))
                .codigoDesbloqueo(trimOrNull(dto.getCodigoDesbloqueo()))
                .fallaReportada(dto.getFallaReportada().trim())
                .fechaPromesa(promesaHora != null ? promesaHora.toLocalDate() : dto.getFechaPromesa())
                .horasEstimadas(horas)
                .fechaPromesaHora(promesaHora)
                .estado(RECIBIDA)
                .claveOffline(clave)
                .folioLocal(clave != null ? trimOrNull(dto.getFolioLocal()) : null)
                .fechaIngreso(fechaRecepcion)
                .build());
        registrar(orden, usuario, (orden.getFolioLocal() != null ? "Equipo recibido sin conexión (" + orden.getFolioLocal() + ")" : "Equipo recibido") + (tecnico != null ? ". Técnico asignado: " + tecnico.getNombreCompleto() : ""));
        notificacionService.notificarRol(Rol.TECNICO, "ORDEN_NUEVA",
                "Nuevo equipo en el taller: " + orden.getMarca() + " " + orden.getModelo() + " (" + orden.getFolio() + ")",
                "#/orden/" + orden.getIdorden());

        if (dto.getLineas() != null) {
            for (OrdenLineaRequestDto l : dto.getLineas()) nuevaLinea(orden, l, usuario);
        }
        if (dto.getAnticipo() != null) {
            registrarAnticipoInterno(orden, dto.getAnticipo(), usuario, fechaRecepcion);
        }
        return toDto(orden);
    }

    // ── Trabajo del taller ───────────────────────────────────────────────────

    @Transactional
    public OrdenServicioResponseDto actualizar(Integer id, OrdenActualizarDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirPuedeTrabajar(usuario, orden);
        exigirEstado(orden, "modificar", RECIBIDA, EN_REPARACION, LISTA);
        if (dto.getDiagnostico() != null) exigirTaller(usuario, orden);

        if (dto.getMarca() != null && !dto.getMarca().isBlank()) orden.setMarca(dto.getMarca().trim());
        if (dto.getModelo() != null && !dto.getModelo().isBlank()) orden.setModelo(dto.getModelo().trim());
        if (dto.getImei() != null) orden.setImei(validarImei(dto.getImei()));
        if (dto.getAccesoriosDejados() != null) orden.setAccesoriosDejados(trimOrNull(dto.getAccesoriosDejados()));
        if (dto.getEstadoFisico() != null) orden.setEstadoFisico(trimOrNull(dto.getEstadoFisico()));
        if (dto.getFallaReportada() != null && !dto.getFallaReportada().isBlank()) orden.setFallaReportada(dto.getFallaReportada().trim());
        if (dto.getDiagnostico() != null) orden.setDiagnostico(trimOrNull(dto.getDiagnostico()));
        if (dto.getChecklist() != null) orden.setChecklistRecepcion(OrdenChecklist.aJson(OrdenChecklist.validar(dto.getChecklist())));
        if (dto.getCodigoDesbloqueo() != null) orden.setCodigoDesbloqueo(trimOrNull(dto.getCodigoDesbloqueo()));
        Integer horas = validarHoras(dto.getHorasEstimadas());
        if (horas != null) {
            // Un nuevo estimado se cuenta desde ahora (por ejemplo, tras el diagnóstico)
            LocalDateTime promesaHora = LocalDateTime.now().plusHours(horas);
            orden.setHorasEstimadas(horas);
            orden.setFechaPromesaHora(promesaHora);
            orden.setFechaPromesa(promesaHora.toLocalDate());
        } else if (dto.getFechaPromesa() != null) {
            validarFechaPromesa(dto.getFechaPromesa());
            orden.setFechaPromesa(dto.getFechaPromesa());
            orden.setHorasEstimadas(null);
            orden.setFechaPromesaHora(null);
        }
        registrar(orden, usuario, dto.getDiagnostico() != null ? "Diagnóstico registrado" : "Datos de la orden actualizados");
        return toDto(ordenRepository.save(orden));
    }

    /**
     * Un técnico toma una orden que nadie ha tomado: pasa a la tienda por el equipo y lo lleva al taller. Queda asignada a él y
     * en la bitácora consta la recolección. Sirve también cuando el técnico encargado no está: cualquier técnico puede tomar
     * una orden libre y luego iniciarla.
     */
    @Transactional
    public OrdenServicioResponseDto tomar(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        if (usuario.getRol() != Rol.TECNICO) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo un técnico toma órdenes; un administrador las asigna.");
        }
        if (!Boolean.TRUE.equals(usuario.getActivo())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Su usuario está inactivo.");
        }
        OrdenServicio orden = orden(id);
        exigirEstado(orden, "tomar", RECIBIDA);
        if (orden.getTecnico() != null) {
            String quien = orden.getTecnico().getIdusuario().equals(usuario.getIdusuario()) ? "usted" : orden.getTecnico().getNombreCompleto();
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La orden " + orden.getFolio() + " ya la tomó " + quien + ".");
        }
        orden.setTecnico(usuario);
        registrar(orden, usuario, "Equipo recibido en el taller por " + usuario.getNombreCompleto() + " (lo envió " + orden.getTienda().getNombre() + ")");
        return toDto(ordenRepository.save(orden));
    }

    /**
     * Las órdenes abiertas del taller, de todas las sucursales. Un administrador y el técnico encargado ven todas; un técnico,
     * las que aún nadie ha tomado y las suyas.
     */
    @Transactional(readOnly = true)
    public List<OrdenServicioResponseDto> taller(String username) {
        Usuario usuario = usuarioPorUsername(username);
        List<OrdenServicio> lista;
        if (esSuperior(usuario) || esTecnicoEncargado(usuario)) lista = ordenRepository.abiertasDeTodas();
        else if (usuario.getRol() == Rol.TECNICO) {
            lista = new ArrayList<>(ordenRepository.abiertasPorTomarODelTecnico(usuario.getIdusuario()));
            if (esDelTaller(usuario)) {
                java.util.Set<Integer> ya = lista.stream().map(OrdenServicio::getIdorden).collect(Collectors.toSet());
                ordenRepository.buscar(usuario.getTienda().getCodti(), null, null).stream()
                        .filter(o -> o.getEstado() != null && o.getEstado() <= LISTA && !ya.contains(o.getIdorden()))
                        .forEach(lista::add);
            }
        }
        else throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo un administrador o un técnico consulta el taller.");
        return lista.stream().map(this::resumen).collect(Collectors.toList());
    }

    /** Agrega una observación a la bitácora de la orden (sin cambiar su estado). */
    @Transactional
    public OrdenServicioResponseDto agregarNota(Integer id, ComentarioRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirTaller(usuario, orden);
        exigirEstado(orden, "agregar observaciones", RECIBIDA, EN_REPARACION, LISTA);
        registrar(orden, usuario, "Observación: " + dto.getComentario().trim());
        return toDto(orden);
    }

    @Transactional
    public OrdenServicioResponseDto asignarTecnico(Integer id, AsignarTecnicoDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        // Asignar la reparación es del técnico encargado o de un administrador (el taller atiende a todas las sucursales)
        if (!(esSuperior(usuario) || esTecnicoEncargado(usuario))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo el técnico encargado o un administrador asigna la reparación a un técnico.");
        }
        exigirEstado(orden, "asignar técnico", RECIBIDA, EN_REPARACION, LISTA);
        Usuario tecnico = tecnicoValido(dto.getIdTecnico());
        orden.setTecnico(tecnico);
        registrar(orden, usuario, "Técnico asignado: " + tecnico.getNombreCompleto());
        return toDto(ordenRepository.save(orden));
    }

    @Transactional
    public OrdenServicioResponseDto agregarLinea(Integer id, OrdenLineaRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirTaller(usuario, orden);
        exigirEstado(orden, "agregar renglones", RECIBIDA, EN_REPARACION);
        OrdenServicioDetalle linea = nuevaLinea(orden, dto, usuario);
        registrar(orden, usuario, "Se agregó: " + linea.getProductoMaster().getNombreBase() + " ×" + linea.getCantidad()
                + " ($" + linea.getPrecioUnitario() + ")");
        alCambiarElTotal(orden, usuario);
        return toDto(orden);
    }

    /**
     * Una pieza que el técnico compró para esta orden y que el taller no tenía: se da de alta en el inventario del taller (categoría
     * Refacciones, con la cantidad comprada y su costo) y se agrega a la orden como cualquier refacción, de modo que al entregar sale del
     * inventario y la venta lleva su costo real. El nombre lleva el folio de la orden para no mezclarla con otra pieza parecida.
     */
    @Transactional
    public OrdenServicioResponseDto agregarPiezaComprada(Integer id, PiezaCompradaRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirTaller(usuario, orden);
        exigirEstado(orden, "agregar renglones", RECIBIDA, EN_REPARACION);
        Tienda deDonde = tiendaDeInventario(orden, usuario);
        short cantidad = dto.getCantidad() != null ? dto.getCantidad() : 1;
        exigirCantidadRazonable(cantidad);
        if (dto.getCosto() == null || dto.getCosto().signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Una pieza comprada lleva lo que costó. Si no compraste nada (revisión, liberación, limpieza...), es un servicio: elígelo en la lista de «Producto».");
        }
        String descripcion = dto.getDescripcion().trim().replaceAll("\\s+", " ");
        String nombrePieza = descripcion + " (" + orden.getFolio() + ")";
        boolean yaAgregada = detalleRepository.findByOrden_IdordenOrderByIddetalle(id).stream()
                .anyMatch(d -> d.getProductoMaster() != null && nombrePieza.equalsIgnoreCase(d.getProductoMaster().getNombreBase()));
        if (yaAgregada) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Ya agregaste «" + descripcion + "» a esta orden: quita ese renglón y vuelve a agregarla con la cantidad correcta, o descríbela distinto.");
        }

        com.skycel.backend.domain.dto.request.ProductoRequestDTO alta = new com.skycel.backend.domain.dto.request.ProductoRequestDTO();
        alta.setIdCategoria(categoriaRefacciones());
        alta.setNombreProducto(nombrePieza);
        alta.setCodti(deDonde.getCodti());
        alta.setStock(BigDecimal.valueOf(cantidad));
        alta.setPrecioCompra(dto.getCosto());
        alta.setPrecioVenta(dto.getPrecio());
        com.skycel.backend.domain.dto.response.ProductoResponseDTO pieza;
        try {
            pieza = productoService.crearProducto(alta);
        } catch (ResponseStatusException e) {
            if (e.getStatusCode() == HttpStatus.CONFLICT) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya agregaste «" + descripcion + "» a esta orden: cambia su cantidad o descríbela distinto.");
            }
            throw e;
        }

        OrdenLineaRequestDto linea = new OrdenLineaRequestDto();
        linea.setCodpro(pieza.getCodpro());
        linea.setCantidad(cantidad);
        linea.setPrecioUnitario(dto.getPrecio());
        OrdenServicioDetalle detalle = nuevaLinea(orden, linea, usuario);
        registrar(orden, usuario, "Se agregó una pieza comprada para la orden: " + descripcion + " ×" + cantidad
                + " (se cobra $" + detalle.getPrecioUnitario() + ")");   // el costo no va en la bitácora: la ven vendedores y encargados
        notificacionService.notificarRol(Rol.ADMIN, "AJUSTE_INVENTARIO", recortar250(usuario.getNombreCompleto() + " compró una pieza para "
                + orden.getFolio() + ": " + descripcion + " ×" + cantidad + " a $" + dto.getCosto() + " c/u"), "#/taller");
        alCambiarElTotal(orden, usuario);
        return toDto(orden);
    }

    /** Tope por renglón: sirve para atrapar el error de escribir el importe en «Cantidad» (1750 piezas de $1). */
    static final int CANTIDAD_MAXIMA = 20;

    private static void exigirCantidadRazonable(int cantidad) {
        if (cantidad > CANTIDAD_MAXIMA) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La cantidad (" + cantidad + ") no parece correcta: el máximo por renglón es "
                    + CANTIDAD_MAXIMA + ". Si es el precio, escríbelo en «Precio» y deja la cantidad en 1.");
        }
    }

    /**
     * La pieza que se dio de alta para esta orden (su nombre lleva el folio) deja de existir al quitar su renglón: sin existencias y
     * desactivada, para que no quede en el inventario ni impida volver a agregarla con el dato corregido.
     */
    private void retirarPiezaComprada(OrdenServicio orden, OrdenServicioDetalle linea) {
        ProductoMaster master = linea.getProductoMaster();
        if (master == null || master.getNombreBase() == null || !master.getNombreBase().endsWith("(" + orden.getFolio() + ")")) return;
        boolean enOtroRenglon = detalleRepository.findByOrden_IdordenOrderByIddetalle(orden.getIdorden()).stream()
                .anyMatch(d -> !d.getIddetalle().equals(linea.getIddetalle()) && d.getProductoMaster() != null
                        && java.util.Objects.equals(d.getProductoMaster().getIdprodmaster(), master.getIdprodmaster()));
        if (enOtroRenglon || linea.getTiendaStock() == null) return;
        productoRepository.findByCodproAndTienda_Codti(linea.getCodpro(), linea.getTiendaStock().getCodti()).ifPresent(p -> {
            p.setStock(BigDecimal.ZERO);
            p.setActivo(false);
            productoRepository.save(p);
        });
        master.setActivo(false);
        // Por si la pieza sí se compró y solo no se usó: administración lo ve y puede volver a darla de alta
        notificacionService.notificarRol(Rol.ADMIN, "AJUSTE_INVENTARIO", recortar250("Se quitó de " + orden.getFolio() + " la pieza comprada «"
                + master.getNombreBase() + "» y salió del inventario. Si la pieza sí se compró, revisa dónde quedó."), "#/taller");
    }

    private static String recortar250(String s) { return s.length() <= 250 ? s : s.substring(0, 250); }

    /**
     * La categoría «Refacciones › General» (de tipo Refacción) donde se dan de alta las piezas que compra el técnico; se crea la primera vez
     * que hace falta, junto con la principal «Refacciones».
     */
    private Short categoriaRefacciones() {
        Categoria raiz = categoriaRepository.findByNombreIgnoreCaseAndCategoriaSuperiorIsNull("Refacciones")
                .filter(c -> c.getTipo() == TipoProducto.REFACCION && Boolean.TRUE.equals(c.getActivo()))
                .orElseGet(() -> {
                    com.skycel.backend.domain.dto.request.CategoriaRequestDTO principal = new com.skycel.backend.domain.dto.request.CategoriaRequestDTO();
                    principal.setNombreCat("Refacciones");
                    principal.setTipo("REFACCION");
                    principal.setIncluirEnNombre(false);
                    return categoriaRepository.findById(categoriaService.crear(principal).getIdcat()).orElseThrow();
                });
        return categoriaRepository.findByNombreIgnoreCaseAndCategoriaSuperiorIdcat("General", raiz.getIdcat())
                .filter(c -> Boolean.TRUE.equals(c.getActivo())).map(Categoria::getIdcat)
                .orElseGet(() -> {
                    com.skycel.backend.domain.dto.request.CategoriaRequestDTO nueva = new com.skycel.backend.domain.dto.request.CategoriaRequestDTO();
                    nueva.setNombreCat("General");
                    nueva.setIdCategoriaSuperior(raiz.getIdcat());
                    nueva.setCodigo(java.util.stream.Stream.of("REF", "RREF", "REFA", "REFB")
                            .filter(c -> !categoriaRepository.existsByCodigoIgnoreCase(c)).findFirst().orElse(null));
                    nueva.setIncluirEnNombre(false);   // el nombre del artículo es solo lo que escribe el técnico
                    return categoriaService.crear(nueva).getIdcat();
                });
    }

    @Transactional
    public OrdenServicioResponseDto eliminarLinea(Integer id, Integer iddetalle, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirTaller(usuario, orden);
        exigirEstado(orden, "quitar renglones", RECIBIDA, EN_REPARACION);
        OrdenServicioDetalle linea = detalleRepository.findById(iddetalle)
                .filter(d -> d.getOrden().getIdorden().equals(id))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "El renglón " + iddetalle + " no existe en la orden " + orden.getFolio() + "."));
        detalleRepository.delete(linea);
        retirarPiezaComprada(orden, linea);
        registrar(orden, usuario, "Se quitó: " + linea.getProductoMaster().getNombreBase());
        alCambiarElTotal(orden, usuario);
        return toDto(orden);
    }

    // ── Autorización del cliente a la cotización ─────────────────────────────

    /** El técnico terminó de cotizar: queda esperando que el cliente autorice el total. */
    @Transactional
    public OrdenServicioResponseDto solicitarAutorizacion(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirTaller(usuario, orden);
        exigirEstado(orden, "pedir autorización", RECIBIDA, EN_REPARACION);
        List<OrdenServicioDetalle> lineas = detalleRepository.findByOrden_IdordenOrderByIddetalle(id);
        if (lineas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Agregue al menos un servicio antes de cotizar al cliente.");
        }
        BigDecimal total = total(lineas);
        if (orden.getAutorizacionEstado() != null && orden.getAutorizacionEstado() == AUT_AUTORIZADA
                && total.compareTo(orden.getAutorizacionTotal()) == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El cliente ya autorizó este total ($" + total + ").");
        }
        orden.setAutorizacionEstado(AUT_PENDIENTE);
        orden.setAutorizacionTotal(total);
        orden.setAutorizacionTotalPrevio(null);
        orden.setAutorizacionMedio(null);
        orden.setAutorizacionNota(null);
        orden.setAutorizacionPor(null);
        orden.setAutorizacionFecha(null);
        registrar(orden, usuario, "Cotización de $" + total + " lista: falta que el cliente la autorice");
        ordenRepository.save(orden);
        notificarCambioOrden(orden, "Cotización de $" + total + " lista: avisa al cliente y registra su respuesta");
        return toDto(orden);
    }

    /** La sucursal registra lo que respondió el cliente (autorizó o no) y por qué medio lo dijo. */
    @Transactional
    public OrdenServicioResponseDto registrarAutorizacion(Integer id, AutorizacionRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirGestiona(usuario, orden);
        exigirEstado(orden, "registrar la respuesta del cliente", RECIBIDA, EN_REPARACION);
        if (orden.getAutorizacionEstado() == null || orden.getAutorizacionEstado() != AUT_PENDIENTE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No hay una cotización esperando la respuesta del cliente.");
        }
        String medio = dto.getMedio().trim().toUpperCase().replace(' ', '_');
        if (!MEDIOS_AUTORIZACION.contains(medio)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique cómo respondió el cliente: EN_PERSONA, LLAMADA, WHATSAPP u OTRO.");
        }
        boolean autoriza = Boolean.TRUE.equals(dto.getAutorizada());
        orden.setAutorizacionEstado(autoriza ? AUT_AUTORIZADA : AUT_RECHAZADA);
        orden.setAutorizacionMedio(medio);
        orden.setAutorizacionNota(trimOrNull(dto.getNota()));
        orden.setAutorizacionPor(usuario.getNombreCompleto());
        orden.setAutorizacionFecha(LocalDateTime.now());
        if (autoriza) orden.setAutorizacionTotalPrevio(null);
        registrar(orden, usuario, (autoriza ? "El cliente AUTORIZÓ el total de $" : "El cliente NO autorizó el total de $") + orden.getAutorizacionTotal()
                + " (" + medioLegible(medio) + ")" + (orden.getAutorizacionNota() != null ? ": " + orden.getAutorizacionNota() : ""));
        ordenRepository.save(orden);
        String aviso = (autoriza ? "El cliente autorizó $" : "El cliente NO autorizó $") + orden.getAutorizacionTotal();
        notificarCambioOrden(orden, aviso);
        if (orden.getTecnico() != null) {
            notificacionService.notificarUsuario(orden.getTecnico(), "ORDEN_AVANCE",
                    "Orden " + orden.getFolio() + " (" + orden.getMarca() + " " + orden.getModelo() + "): " + aviso, "#/orden/" + orden.getIdorden());
        }
        return toDto(orden);
    }

    /** Si ya había cotización, cambiar los renglones cambia el total: lo autorizado deja de valer y hay que avisar al cliente otra vez. */
    private void alCambiarElTotal(OrdenServicio orden, Usuario usuario) {
        Byte e = orden.getAutorizacionEstado();
        if (e == null) return;
        BigDecimal total = total(detalleRepository.findByOrden_IdordenOrderByIddetalle(orden.getIdorden()));
        if (e == AUT_AUTORIZADA && total.compareTo(orden.getAutorizacionTotal()) != 0) {
            BigDecimal antes = orden.getAutorizacionTotal();
            orden.setAutorizacionTotalPrevio(antes);
            orden.setAutorizacionTotal(total);
            orden.setAutorizacionEstado(AUT_PENDIENTE);
            orden.setAutorizacionMedio(null);
            orden.setAutorizacionNota(null);
            orden.setAutorizacionPor(null);
            orden.setAutorizacionFecha(null);
            registrar(orden, usuario, "El total cambió de $" + antes + " a $" + total + ": falta que el cliente autorice el nuevo precio");
            notificarCambioOrden(orden, "Cambió el precio de $" + antes + " a $" + total + ": avisa al cliente y registra su respuesta");
        } else if (e == AUT_PENDIENTE || e == AUT_RECHAZADA) {
            // La cotización que sigue abierta (o que el cliente rechazó) se reajusta al total actual y vuelve a pedirse
            orden.setAutorizacionEstado(AUT_PENDIENTE);
            orden.setAutorizacionTotal(total);
        }
        ordenRepository.save(orden);
    }

    private static String medioLegible(String medio) {
        return switch (medio) {
            case "EN_PERSONA" -> "en persona";
            case "LLAMADA" -> "por llamada";
            case "WHATSAPP" -> "por WhatsApp";
            default -> "otro medio";
        };
    }

    /** No se termina ni se entrega con una cotización sin respuesta o rechazada. */
    private void exigirAutorizacionVigente(OrdenServicio orden) {
        Byte e = orden.getAutorizacionEstado();
        if (e == null || e == AUT_AUTORIZADA) return;
        if (e == AUT_PENDIENTE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta que el cliente autorice el total de $" + orden.getAutorizacionTotal()
                    + ". Avísale por WhatsApp o llámale y registra su respuesta.");
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El cliente no autorizó la reparación. Cancela la orden o vuelve a cotizar y pide su autorización.");
    }

    // ── Avisos al cliente por WhatsApp ───────────────────────────────────────

    /**
     * Arma el mensaje de WhatsApp para el cliente (ya escrito, para que el empleado solo lo envíe) y deja constancia en la bitácora de
     * qué se le avisó. Sin tipo, elige el que corresponde al momento de la orden.
     */
    @Transactional
    public Map<String, Object> avisoWhatsapp(Integer id, String tipoPedido, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirPuedeTrabajar(usuario, orden);
        if (orden.getEstado() == CANCELADA) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La orden está cancelada: no hay nada que avisar.");
        }
        OrdenAvisos.Tipo tipo;
        if (tipoPedido == null || tipoPedido.isBlank()) {
            tipo = tipoSugerido(orden);
        } else {
            try { tipo = OrdenAvisos.Tipo.valueOf(tipoPedido.trim().toUpperCase()); }
            catch (IllegalArgumentException ex) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tipo de aviso no válido: " + tipoPedido); }
        }
        if (regresoPendiente(orden) && (tipo == OrdenAvisos.Tipo.LISTA || tipo == OrdenAvisos.Tipo.RECORDATORIO || tipo == OrdenAvisos.Tipo.SIN_REPARACION)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El equipo aún no regresa de " + tallerDe(orden).getNombre() + " a " + orden.getTienda().getNombre()
                    + ": avísale al cliente que ya puede recogerlo cuando llegue (pulsa «Regresó a la tienda»).");
        }
        String telefono = OrdenAvisos.telefonoWhatsApp(orden.getCliente().getTelefono());
        if (telefono == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El cliente no tiene un teléfono válido de 10 dígitos. Corrígelo en Clientes para poder avisarle.");
        }
        List<OrdenServicioDetalle> lineas = detalleRepository.findByOrden_IdordenOrderByIddetalle(id);
        BigDecimal total = total(lineas);
        BigDecimal pagado = anticipoRepository.findByOrden_IdordenOrderByIdanticipo(id).stream()
                .map(OrdenServicioAnticipo::getMonto).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal saldo = total.subtract(pagado).max(BigDecimal.ZERO);
        if (tipo == OrdenAvisos.Tipo.SIN_REPARACION && orden.getNoQuedoMotivo() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Esta orden no tiene reportado que no quedó: el técnico lo reporta primero.");
        }
        if ((tipo == OrdenAvisos.Tipo.LISTA || tipo == OrdenAvisos.Tipo.RECORDATORIO) && orden.getNoQuedoMotivo() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La reparación no quedó: avísale con «No se pudo reparar», no con «Equipo listo».");
        }
        if ((tipo == OrdenAvisos.Tipo.COTIZACION || tipo == OrdenAvisos.Tipo.PRECIO_CAMBIO) && total.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La orden no tiene servicios ni refacciones: agrégalos antes de avisarle la cotización al cliente.");
        }
        String negocio = negocioRepository.findAll().stream().findFirst().map(ConfiguracionNegocio::getNombreComercial).orElse("Skycel");
        String base = urlPublica != null ? urlPublica : "https://skycelsys.ddns.net";
        OrdenAvisos.Datos datos = new OrdenAvisos.Datos(negocio, orden.getTienda().getNombre(), orden.getTienda().getTelefono(),
                orden.getTienda().getUbicacion(), orden.getCliente().getNombreCompleto(), orden.getMarca() + " " + orden.getModelo(),
                orden.getFolio(), orden.getDiagnostico(), total, orden.getAutorizacionTotalPrevio(), pagado, saldo,
                orden.getFechaPromesaHora(), orden.getFechaPromesa(), orden.getFechaLista(), orden.getDiasGarantia(), orden.getFechaGarantiaHasta(),
                base + "/seguimiento/?f=" + orden.getFolio(), orden.getEsperaMotivo(), motivoNoQuedo(orden), orden.getGarantiaNota());
        String texto = OrdenAvisos.texto(tipo, datos);
        registrar(orden, usuario, "Aviso por WhatsApp al cliente: " + tipo.etiqueta());
        if (tipo == OrdenAvisos.Tipo.RECORDATORIO) {
            orden.setUltimoRecordatorio(LocalDateTime.now());
            ordenRepository.save(orden);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("tipo", tipo.name());
        r.put("tipoDisplay", tipo.etiqueta());
        r.put("telefono", telefono);
        r.put("texto", texto);
        r.put("url", OrdenAvisos.enlaceWhatsApp(telefono, texto));
        return r;
    }

    /** «Daño en la placa: ya no enciende»: el motivo y, si lo hay, lo que contó el técnico. null si sí se reparó. */
    private static String motivoNoQuedo(OrdenServicio o) {
        if (o.getNoQuedoMotivo() == null) return null;
        String base = MOTIVOS_NO_QUEDO.getOrDefault(o.getNoQuedoMotivo(), o.getNoQuedoMotivo());
        return o.getNoQuedoDetalle() != null ? base + " (" + o.getNoQuedoDetalle() + ")" : base;
    }

    private OrdenAvisos.Tipo tipoSugerido(OrdenServicio o) {
        if (o.getEstado() == ENTREGADA) return OrdenAvisos.Tipo.ENTREGADA;
        if (o.getEstado() == LISTA && o.getNoQuedoMotivo() != null) return OrdenAvisos.Tipo.SIN_REPARACION;
        if (o.getEstado() == LISTA) {
            return o.getUltimoRecordatorio() == null && diasSinRecoger(o) < DIAS_PARA_RECORDAR ? OrdenAvisos.Tipo.LISTA : OrdenAvisos.Tipo.RECORDATORIO;
        }
        if (o.getAutorizacionEstado() != null && o.getAutorizacionEstado() == AUT_PENDIENTE) {
            return o.getAutorizacionTotalPrevio() != null ? OrdenAvisos.Tipo.PRECIO_CAMBIO : OrdenAvisos.Tipo.COTIZACION;
        }
        if (o.getEsperaDesde() != null) return OrdenAvisos.Tipo.ESPERA_REFACCION;
        return OrdenAvisos.Tipo.RECIBIDA;
    }

    /** A partir de cuántos días sin recoger conviene recordárselo al cliente (el comprobante le da 30 antes de deslindar a la tienda). */
    public static final int DIAS_PARA_RECORDAR = 7;
    public static final int DIAS_PLAZO_RECOGER = 30;

    static int diasSinRecoger(OrdenServicio o) {
        LocalDateTime desde = o.getFechaRegresoTienda() != null ? o.getFechaRegresoTienda() : o.getFechaLista();   // el cliente espera desde que el equipo está en la tienda
        if (o.getEstado() == null || o.getEstado() != LISTA || desde == null) return 0;
        return (int) Math.max(0, java.time.temporal.ChronoUnit.DAYS.between(desde.toLocalDate(), LocalDate.now()));
    }

    // ── Equipos listos que nadie recoge ──────────────────────────────────────

    /** Los equipos listos de una tienda, los que llevan más días sin recoger primero. {@code codti} null = todas (solo administradores). */
    @Transactional(readOnly = true)
    public List<OrdenServicioResponseDto> porRecoger(Integer codti, String username) {
        Usuario usuario = usuarioPorUsername(username);
        if (codti == null) {
            if (!(esSuperior(usuario) || esTecnicoEncargado(usuario))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique la tienda (codti).");
            }
        } else if (!esTecnicoEncargado(usuario)) {
            validarGestionaTienda(usuario, codti);
        }
        return ordenRepository.listasSinRecoger(codti).stream().map(this::resumen).collect(Collectors.toList());
    }

    /** El técnico (o el personal) empieza la reparación. Requiere un técnico asignado. */
    @Transactional
    public OrdenServicioResponseDto iniciar(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirTaller(usuario, orden);
        exigirEstado(orden, "iniciar la reparación", RECIBIDA);
        exigirSinEspera(orden, "iniciar la reparación");
        if (orden.getTecnico() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Asigne un técnico antes de iniciar la reparación.");
        }
        orden.setEstado(EN_REPARACION);
        registrar(orden, usuario, "Reparación iniciada");
        OrdenServicioResponseDto resultado = toDto(ordenRepository.save(orden));
        notificarCambioOrden(orden, "Se inició la reparación");
        return resultado;
    }

    /** La reparación terminó: el equipo queda listo para entregar. Exige renglones y refacciones con stock. */
    @Transactional
    public OrdenServicioResponseDto marcarLista(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirTaller(usuario, orden);
        exigirEstado(orden, "marcar como lista", EN_REPARACION);
        exigirSinEspera(orden, "marcarla como lista");
        exigirAutorizacionVigente(orden);

        List<OrdenServicioDetalle> lineas = detalleRepository.findByOrden_IdordenOrderByIddetalle(id);
        if (lineas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Agregue al menos un servicio antes de marcar la orden como lista.");
        }
        java.util.Map<String, Integer> pedidas = new java.util.HashMap<>();
        for (OrdenServicioDetalle l : lineas) {
            if (l.getProductoMaster().getTipo() == TipoProducto.ACCESORIO || l.getProductoMaster().getTipo() == TipoProducto.REFACCION) {
                Tienda deDonde = l.getTiendaStock() != null ? l.getTiendaStock() : orden.getTienda();
                BigDecimal hay = productoRepository.findByCodproAndTienda_Codti(l.getCodpro(), deDonde.getCodti())
                        .map(p -> p.getStock() != null ? p.getStock() : BigDecimal.ZERO).orElse(BigDecimal.ZERO);
                int necesarias = pedidas.merge(deDonde.getCodti() + "|" + l.getCodpro(), (int) l.getCantidad(), Integer::sum);
                if (hay.compareTo(BigDecimal.valueOf(necesarias)) < 0) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta stock de la refacción '"
                            + l.getProductoMaster().getNombreBase() + "' en " + deDonde.getNombre() + ": se necesitan " + necesarias + " y hay " + hay + ".");
                }
            }
        }
        orden.setEstado(LISTA);
        orden.setFechaLista(LocalDateTime.now());
        boolean enElTaller = requiereRegreso(orden);
        orden.setFechaRegresoTienda(enElTaller ? null : LocalDateTime.now());   // si se repara donde se cobra, ya está en la tienda
        registrar(orden, usuario, enElTaller ? "Equipo listo en " + tallerDe(orden).getNombre() + ": falta que regrese a " + orden.getTienda().getNombre()
                : "Equipo listo para entrega");
        OrdenServicioResponseDto resultado = toDto(ordenRepository.save(orden));
        notificarCambioOrden(orden, enElTaller ? "El equipo ya está listo en " + tallerDe(orden).getNombre() + ": debe regresar a " + orden.getTienda().getNombre()
                + " y ahí se confirma con «Regresó a la tienda»" : "El equipo ya está listo para entrega");
        return resultado;
    }

    /**
     * El equipo ya regresó del taller a la sucursal que lo recibió: desde aquí se le puede avisar al cliente y cobrar. Lo confirma el
     * personal de esa sucursal (o el taller, que lo llevó).
     */
    @Transactional
    public OrdenServicioResponseDto regresoATienda(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        if (!puedeGestionarTienda(usuario, orden.getTienda().getCodti()) && !puedeTrabajarTaller(usuario, orden)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo el personal de " + orden.getTienda().getNombre() + " o el taller confirma que el equipo regresó.");
        }
        exigirEstado(orden, "marcar como regresado a la tienda", LISTA);
        if (orden.getFechaRegresoTienda() != null) return toDto(orden);   // ya estaba confirmado
        orden.setFechaRegresoTienda(LocalDateTime.now());
        registrar(orden, usuario, "El equipo regresó a " + orden.getTienda().getNombre() + " (recibido por " + usuario.getNombreCompleto() + ")");
        return toDto(ordenRepository.save(orden));
    }

    /**
     * El técnico reporta que la reparación <b>no quedó</b> y por qué. La orden pasa a «lista» sin reparación: el equipo regresa a la
     * sucursal (si se trabajó en otra) y ahí se le avisa al cliente y se le entrega; el motivo queda en la orden, en la bitácora y en el reporte.
     */
    @Transactional
    public OrdenServicioResponseDto noQuedo(Integer id, NoQuedoRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirTaller(usuario, orden);
        exigirEstado(orden, "reportar que no quedó", RECIBIDA, EN_REPARACION);
        String codigo = dto.getMotivo() == null ? "" : dto.getMotivo().trim().toUpperCase();
        if (!MOTIVOS_NO_QUEDO.containsKey(codigo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Motivo no válido: " + dto.getMotivo() + ". Elige uno de la lista.");
        }
        String detalle = trimOrNull(dto.getDetalle());
        if ("OTRO".equals(codigo) && (detalle == null || detalle.length() < 5)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Si el motivo es «otro», cuenta qué pasó (al menos unas palabras).");
        }
        cerrarEspera(orden);
        orden.setNoQuedoMotivo(codigo);
        orden.setNoQuedoDetalle(detalle);
        orden.setNoQuedoFecha(LocalDateTime.now());
        orden.setNoQuedoPor(usuario.getNombreCompleto());
        orden.setEstado(LISTA);
        orden.setFechaLista(LocalDateTime.now());
        boolean enElTaller = requiereRegreso(orden);
        orden.setFechaRegresoTienda(enElTaller ? null : LocalDateTime.now());
        String resumen = MOTIVOS_NO_QUEDO.get(codigo) + (detalle != null ? " — " + detalle : "");
        registrar(orden, usuario, "NO QUEDÓ la reparación: " + resumen
                + (enElTaller ? ". El equipo debe regresar a " + orden.getTienda().getNombre() : ". Listo para devolverlo al cliente sin reparación"));
        OrdenServicioResponseDto resultado = toDto(ordenRepository.save(orden));
        notificarCambioOrden(orden, "No se pudo reparar (" + resumen + ")" + (enElTaller ? ": el equipo debe regresar a " + orden.getTienda().getNombre() : ": avísale al cliente"));
        return resultado;
    }

    private void limpiarNoQuedo(OrdenServicio orden) {
        orden.setNoQuedoMotivo(null);
        orden.setNoQuedoDetalle(null);
        orden.setNoQuedoFecha(null);
        orden.setNoQuedoPor(null);
    }

    /** Vuelve a reparación una orden ya marcada como lista (p. ej. el cliente detectó otra falla). */
    @Transactional
    public OrdenServicioResponseDto reabrir(Integer id, ComentarioRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirTaller(usuario, orden);
        exigirEstado(orden, "reabrir", LISTA);
        orden.setEstado(EN_REPARACION);
        orden.setFechaLista(null);
        orden.setFechaRegresoTienda(null);
        limpiarNoQuedo(orden);   // si se había reportado que no quedó, se vuelve a intentar
        registrar(orden, usuario, "Reabierta: " + dto.getComentario().trim());
        OrdenServicioResponseDto resultado = toDto(ordenRepository.save(orden));
        notificarCambioOrden(orden, "Se reabrió la reparación: " + dto.getComentario().trim());
        return resultado;
    }

    // ── Espera de refacción ──────────────────────────────────────────────────

    /** Deja la reparación detenida mientras llega una refacción: el cliente la ve como «esperando una refacción». */
    @Transactional
    public OrdenServicioResponseDto esperarRefaccion(Integer id, ComentarioRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirTaller(usuario, orden);
        exigirEstado(orden, "detener por una refacción", RECIBIDA, EN_REPARACION);
        if (orden.getEsperaDesde() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La orden " + orden.getFolio() + " ya está esperando una refacción: " + orden.getEsperaMotivo() + ".");
        }
        String motivo = dto.getComentario().trim();
        if (motivo.length() > 255) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Describe la refacción en menos de 255 caracteres.");
        orden.setEsperaMotivo(motivo);
        orden.setEsperaDesde(LocalDateTime.now());
        registrar(orden, usuario, "Esperando una refacción: " + motivo);
        ordenRepository.save(orden);
        notificarCambioOrden(orden, "Esperando una refacción: " + motivo);
        return toDto(orden);
    }

    /** Llegó la refacción: la reparación sigue. El tiempo detenido queda anotado para no contarlo como tardanza del taller. */
    @Transactional
    public OrdenServicioResponseDto reanudarEspera(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirTaller(usuario, orden);
        if (orden.getEsperaDesde() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La orden " + orden.getFolio() + " no está esperando ninguna refacción.");
        }
        cerrarEspera(orden);
        registrar(orden, usuario, "Llegó la refacción: la reparación continúa");
        ordenRepository.save(orden);
        notificarCambioOrden(orden, "Llegó la refacción: la reparación continúa");
        return toDto(orden);
    }

    /** Suma lo que duró la espera al acumulado y deja la orden sin espera. */
    private void cerrarEspera(OrdenServicio orden) {
        if (orden.getEsperaDesde() == null) return;
        long minutos = Math.max(0, java.time.Duration.between(orden.getEsperaDesde(), LocalDateTime.now()).toMinutes());
        orden.setEsperaMinutos((int) Math.min(Integer.MAX_VALUE, (orden.getEsperaMinutos() == null ? 0 : orden.getEsperaMinutos()) + minutos));
        orden.setEsperaDesde(null);
        orden.setEsperaMotivo(null);
    }

    private void exigirSinEspera(OrdenServicio orden, String accion) {
        if (orden.getEsperaDesde() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La orden " + orden.getFolio() + " está esperando una refacción (" + orden.getEsperaMotivo()
                    + "). Cuando llegue, registra «Llegó la refacción» antes de " + accion + ".");
        }
    }

    // ── Dinero ───────────────────────────────────────────────────────────────

    @Transactional
    public OrdenServicioResponseDto registrarAnticipo(Integer id, AnticipoRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirGestiona(usuario, orden);
        exigirEstado(orden, "recibir anticipos", RECIBIDA, EN_REPARACION, LISTA);
        registrarAnticipoInterno(orden, dto, usuario);
        return toDto(orden);
    }

    /**
     * Entrega el equipo y cobra el saldo. Genera la venta de la orden (servicios y refacciones): las refacciones
     * descuentan stock ahí, y el anticipo ya cobrado entra en el desglose como línea ANTICIPO sin mover la caja.
     */
    @Transactional
    public OrdenServicioResponseDto entregar(Integer id, EntregaRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirGestiona(usuario, orden);
        exigirEstado(orden, "entregar", LISTA);
        if (regresoPendiente(orden)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El equipo de la orden " + orden.getFolio() + " sigue en " + tallerDe(orden).getNombre()
                    + ". Cuando llegue a " + orden.getTienda().getNombre() + ", pulsa «Regresó a la tienda» y entonces se puede cobrar.");
        }
        exigirAutorizacionVigente(orden);

        List<OrdenServicioDetalle> lineas = detalleRepository.findByOrden_IdordenOrderByIddetalle(id);
        BigDecimal total = total(lineas);
        BigDecimal pagado = anticipoRepository.findByOrden_IdordenOrderByIdanticipo(id).stream()
                .map(OrdenServicioAnticipo::getMonto).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (pagado.compareTo(total) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Los anticipos ($" + pagado + ") superan el total de la orden ($"
                    + total + "). Ajuste los renglones o cancele la orden devolviendo el anticipo.");
        }
        if (orden.getNoQuedoMotivo() != null && total.signum() == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La reparación de la orden " + orden.getFolio()
                    + " no quedó y no tiene nada que cobrar: usa «Solo entregar», que no genera una venta en $0.");
        }
        BigDecimal saldo = total.subtract(pagado);
        Caja caja = movimientoCajaService.cajaParaTienda(dto.getIdCaja(), orden.getTienda());

        VentaRequestDto venta = new VentaRequestDto();
        venta.setCodti(orden.getTienda().getCodti());
        venta.setIdCaja(caja.getIdCaja());
        venta.setIdcliente(orden.getCliente().getIdcliente());
        venta.setTipoComprobante((byte) 1);
        venta.setObservaciones("Orden de servicio " + orden.getFolio() + (trimOrNull(dto.getObservaciones()) != null ? ". " + dto.getObservaciones().trim() : ""));
        venta.setDetalles(lineas.stream().map(this::lineaDeVenta).collect(Collectors.toList()));

        if (pagado.signum() == 0) {
            venta.setMetodoPago(metodoDelSaldo(dto));
            if (dto.getMontoRecibido() != null) venta.setMontoAbonado(dto.getMontoRecibido());
        } else {
            venta.setMetodoPago(METODO_MIXTO);
            List<VentaPagoDetalleRequestDto> pagos = new ArrayList<>();
            pagos.add(lineaDePago(METODO_ANTICIPO, pagado, null));
            if (saldo.signum() > 0) pagos.add(lineaDePago(metodoDelSaldo(dto), saldo, trimOrNull(dto.getFolioOperacion())));
            venta.setPagos(pagos);
        }

        VentaResponseDto creada = ventaService.crearDesdeOrdenServicio(venta, usuario.getIdusuario());
        orden.setVenta(ventaRepository.findById(creada.getIdventa())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "No se encontró la venta generada.")));
        orden.setEstado(ENTREGADA);
        orden.setFechaEntrega(LocalDateTime.now());
        orden.setCodigoDesbloqueo(null);   // ya no hace falta y no se debe quedar guardado

        // Una garantía puesta a mano manda sobre la del catálogo; si la reparación no quedó, la de mano ya no aplica
        if (orden.getNoQuedoMotivo() != null && Boolean.TRUE.equals(orden.getGarantiaManual())) borrarGarantia(orden);
        int dias = Boolean.TRUE.equals(orden.getGarantiaManual()) && orden.getDiasGarantia() != null ? orden.getDiasGarantia()
                : lineas.stream().map(l -> l.getProductoMaster().getDiasGarantia()).filter(Objects::nonNull).max(Integer::compare).orElse(0);
        if (dias > 0) {
            orden.setDiasGarantia(dias);
            orden.setFechaGarantiaHasta(LocalDate.now().plusDays(dias));
        }
        registrar(orden, usuario, "Equipo entregado. Venta #" + creada.getIdventa() + ", saldo cobrado $" + saldo
                + (dias > 0 ? ". Garantía hasta " + orden.getFechaGarantiaHasta() : ""));
        OrdenServicioResponseDto resultado = toDto(ordenRepository.save(orden));
        notificarCambioOrden(orden, "El equipo fue entregado");
        return resultado;
    }

    /**
     * Solo entregar: devolverle al cliente el equipo que no se pudo reparar, sin cobrar y sin generar una venta (una venta en $0
     * solo ensucia los reportes). Es para las órdenes que el técnico reportó como «no quedó» y no tienen nada que cobrar; si se
     * acordó cobrar algo (la revisión), se deja como renglón y se usa «Entregar y cobrar». Un anticipo en efectivo se devuelve.
     */
    @Transactional
    public OrdenServicioResponseDto entregarSinReparar(Integer id, SoloEntregarRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirGestiona(usuario, orden);
        exigirEstado(orden, "entregar", LISTA);
        if (orden.getNoQuedoMotivo() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Solo se entrega sin cobrar una orden que el técnico reportó como «no quedó». "
                    + "Para una reparación hecha, usa «Entregar y cobrar».");
        }
        if (regresoPendiente(orden)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El equipo de la orden " + orden.getFolio() + " sigue en " + tallerDe(orden).getNombre()
                    + ". Cuando llegue a " + orden.getTienda().getNombre() + ", pulsa «Regresó a la tienda» y entonces se puede entregar.");
        }
        BigDecimal total = total(detalleRepository.findByOrden_IdordenOrderByIddetalle(id));
        if (total.signum() > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La orden tiene servicios o refacciones por $" + total
                    + ": cóbralos con «Entregar y cobrar» o quítalos si no se van a cobrar.");
        }
        List<OrdenServicioAnticipo> anticipos = anticipoRepository.findByOrden_IdordenOrderByIdanticipo(id);
        BigDecimal pagado = anticipos.stream().map(OrdenServicioAnticipo::getMonto).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal devuelto = BigDecimal.ZERO;
        if (pagado.signum() > 0) {
            if (!Boolean.TRUE.equals(dto.getDevolverAnticipo())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "La orden tiene anticipos por $" + pagado
                        + " y no se va a cobrar nada: hay que devolvérselos al cliente.");
            }
            for (OrdenServicioAnticipo a : anticipos) {
                if (a.getMetodoPago() == METODO_EFECTIVO && a.getIdmovimientoCaja() != null) {
                    movimientoCajaService.registrarDevolucionAnticipo(orden, a, usuario);
                    devuelto = devuelto.add(a.getMonto());
                }
            }
        }
        orden.setEstado(ENTREGADA);
        orden.setFechaEntrega(LocalDateTime.now());
        orden.setCodigoDesbloqueo(null);   // ya no hace falta y no se debe quedar guardado
        borrarGarantia(orden);             // no hay trabajo que garantizar
        registrar(orden, usuario, "Equipo entregado SIN REPARAR y sin cobro (no se generó venta)"
                + (devuelto.signum() > 0 ? ". Anticipo devuelto en efectivo: $" + devuelto : "")
                + (pagado.subtract(devuelto).signum() > 0 ? ". Anticipo no efectivo por $" + pagado.subtract(devuelto) + ": devolverlo por el mismo medio" : "")
                + (trimOrNull(dto.getObservaciones()) != null ? ". " + dto.getObservaciones().trim() : ""));
        OrdenServicioResponseDto resultado = toDto(ordenRepository.save(orden));
        notificarCambioOrden(orden, "El equipo se entregó sin reparar");
        return resultado;
    }

    @Transactional
    public OrdenServicioResponseDto cancelar(Integer id, CancelarOrdenRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirGestiona(usuario, orden);
        exigirEstado(orden, "cancelar", RECIBIDA, EN_REPARACION, LISTA);

        // Con dinero del cliente de por medio hay que decir qué pasa con él: no se puede quedar en la caja sin explicación
        List<OrdenServicioAnticipo> anticipos = anticipoRepository.findByOrden_IdordenOrderByIdanticipo(id);
        BigDecimal pagado = anticipos.stream().map(OrdenServicioAnticipo::getMonto).reduce(BigDecimal.ZERO, BigDecimal::add);
        String destino = dto.getDestinoAnticipo() != null ? dto.getDestinoAnticipo()
                : Boolean.TRUE.equals(dto.getDevolverAnticipo()) ? DEVOLVER : null;
        if (pagado.signum() > 0 && destino == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La orden tiene anticipos por $" + pagado
                    + ": indica si se devuelven al cliente o se quedan como cargo por revisión. (Si no ves esa opción, cierra JSystem y ábrelo de nuevo.)");
        }
        String queFue = "";
        if (pagado.signum() > 0 && CARGO_REVISION.equals(destino)) {
            Integer idventa = cobrarRevision(orden, pagado, dto.getIdCaja(), usuario);
            queFue = ". El anticipo de $" + pagado + " se queda como cargo por revisión (venta #" + idventa + ")";
        } else if (pagado.signum() > 0) {
            BigDecimal devuelto = BigDecimal.ZERO;
            for (OrdenServicioAnticipo a : anticipos) {
                if (a.getMetodoPago() == METODO_EFECTIVO && a.getIdmovimientoCaja() != null) {
                    movimientoCajaService.registrarDevolucionAnticipo(orden, a, usuario);
                    devuelto = devuelto.add(a.getMonto());
                }
            }
            BigDecimal porFuera = pagado.subtract(devuelto);
            if (devuelto.signum() > 0) queFue = ". Anticipo devuelto en efectivo: $" + devuelto;
            if (porFuera.signum() > 0) {
                queFue += ". Anticipo no efectivo por $" + porFuera + ": devolverlo por el mismo medio";
                notificacionService.notificarAdministradores("ANTICIPO_POR_DEVOLVER", recortar250("Orden " + orden.getFolio() + " cancelada en "
                        + orden.getTienda().getNombre() + ": falta devolver " + VentaService.dineroAviso(porFuera) + " al cliente por tarjeta o transferencia"
                        + " · canceló " + usuario.getNombreCompleto()), "#/orden/" + orden.getIdorden());
            }
        }
        orden.setEstado(CANCELADA);
        cerrarEspera(orden);
        orden.setCodigoDesbloqueo(null);
        orden.setMotivoCancelacion(dto.getMotivo().trim());
        registrar(orden, usuario, "Cancelada: " + dto.getMotivo().trim() + queFue);
        OrdenServicioResponseDto resultado = toDto(ordenRepository.save(orden));
        notificarCambioOrden(orden, "Se canceló: " + dto.getMotivo().trim());
        return resultado;
    }

    /**
     * El anticipo que no se devuelve se registra como una venta de «Revisión y diagnóstico» pagada con ese anticipo: así cuenta como
     * ingreso (ventas, utilidad y finanzas del taller) sin volver a mover la caja.
     */
    private Integer cobrarRevision(OrdenServicio orden, BigDecimal monto, Integer idCaja, Usuario usuario) {
        Integer codti = orden.getTienda().getCodti();
        Producto revision = productoMasterRepository.findByNombreBaseIgnoreCaseAndActivoTrue(ServiciosTallerInitializer.SERVICIO_REVISION)
                .flatMap(m -> productoRepository.findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(m.getIdprodmaster(), codti).stream().findFirst())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Falta el servicio «" + ServiciosTallerInitializer.SERVICIO_REVISION
                        + "» en el catálogo de " + orden.getTienda().getNombre() + ": pide al administrador que lo dé de alta (con ese nombre) o devuelve el anticipo."));
        Caja caja = movimientoCajaService.cajaParaTienda(idCaja, orden.getTienda());

        VentaDetalleRequestDto linea = new VentaDetalleRequestDto();
        linea.setIdprodmaster(revision.getProductoMaster().getIdprodmaster());
        linea.setCodpro(revision.getCodpro());
        linea.setCantidad((short) 1);
        linea.setPrecioUnitarioFinal(monto);
        linea.setEsRegalo(false);

        VentaRequestDto venta = new VentaRequestDto();
        venta.setCodti(codti);
        venta.setIdCaja(caja.getIdCaja());
        venta.setIdcliente(orden.getCliente().getIdcliente());
        venta.setTipoComprobante((byte) 1);
        venta.setObservaciones("Cargo por revisión · orden de servicio " + orden.getFolio() + " cancelada");
        venta.setDetalles(List.of(linea));
        venta.setMetodoPago(METODO_MIXTO);
        venta.setPagos(List.of(lineaDePago(METODO_ANTICIPO, monto, null)));

        VentaResponseDto creada = ventaService.crearDesdeOrdenServicio(venta, usuario.getIdusuario());
        orden.setVenta(ventaRepository.findById(creada.getIdventa())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "No se encontró la venta generada.")));
        return creada.getIdventa();
    }

    private void notificarCambioOrden(OrdenServicio orden, String mensaje) {
        notificacionService.notificarTienda(orden.getTienda().getCodti(), "ORDEN_AVANCE",
                "Orden " + orden.getFolio() + " (" + orden.getMarca() + " " + orden.getModelo() + "): " + mensaje,
                "#/orden/" + orden.getIdorden());
    }

    // ── Garantía del trabajo ─────────────────────────────────────────────────

    /**
     * Pone (o cambia) la garantía de una reparación. Antes de entregar empieza a contar el día de la entrega; en una orden
     * ya entregada cuenta desde la fecha en que se entregó.
     */
    @Transactional
    public OrdenServicioResponseDto ponerGarantia(Integer id, GarantiaOrdenRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirPuedeDarGarantia(usuario, orden);

        Integer antes = orden.getDiasGarantia();
        String nota = trimOrNull(dto.getNota());
        orden.setDiasGarantia(dto.getDias());
        orden.setGarantiaNota(nota);
        orden.setGarantiaManual(true);
        orden.setFechaGarantiaHasta(orden.getEstado() == ENTREGADA ? orden.getFechaEntrega().toLocalDate().plusDays(dto.getDias()) : null);
        registrar(orden, usuario, (antes == null ? "Garantía registrada: " : "Garantía cambiada de " + antes + " a ") + dto.getDias()
                + (dto.getDias() == 1 ? " día" : " días")
                + (orden.getFechaGarantiaHasta() != null ? ", hasta " + orden.getFechaGarantiaHasta() : ", a partir de la entrega")
                + (nota != null ? ". Nota: " + nota : ""));
        return toDto(ordenRepository.save(orden));
    }

    /** Quita la garantía. Si la orden sigue abierta, al entregar vuelve a aplicar la del catálogo (si el servicio tiene). */
    @Transactional
    public OrdenServicioResponseDto quitarGarantia(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirPuedeDarGarantia(usuario, orden);
        if (orden.getDiasGarantia() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La orden " + orden.getFolio() + " no tiene garantía que quitar.");
        }
        Integer antes = orden.getDiasGarantia();
        borrarGarantia(orden);
        registrar(orden, usuario, "Se quitó la garantía de " + antes + (antes == 1 ? " día" : " días"));
        return toDto(ordenRepository.save(orden));
    }

    private void borrarGarantia(OrdenServicio orden) {
        orden.setDiasGarantia(null);
        orden.setFechaGarantiaHasta(null);
        orden.setGarantiaNota(null);
        orden.setGarantiaManual(null);
    }

    /**
     * La registra quien trabaja la orden o quien la atiende en la tienda. Una garantía que el cliente ya se llevó (orden
     * entregada) solo la cambian o quitan un administrador o el técnico encargado.
     */
    private void exigirPuedeDarGarantia(Usuario u, OrdenServicio o) {
        if (!puedeTrabajarTaller(u, o) && !puedeGestionarTienda(u, o.getTienda().getCodti())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No tiene acceso a la orden " + o.getFolio() + ".");
        }
        if (o.getEstado() == CANCELADA) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La orden " + o.getFolio() + " está cancelada: no lleva garantía.");
        }
        if (o.getNoQuedoMotivo() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La reparación de la orden " + o.getFolio()
                    + " no quedó: no hay un trabajo que garantizar.");
        }
        if (o.getEstado() == ENTREGADA && o.getFechaGarantiaHasta() != null && !(esSuperior(u) || esTecnicoEncargado(u))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "El cliente ya se llevó esta garantía: solo un administrador o el técnico encargado la cambian o la quitan.");
        }
    }

    /** Reparaciones todavía en garantía del equipo (por IMEI) o del cliente (por teléfono), para avisarlo al recibir. */
    @Transactional(readOnly = true)
    public List<GarantiaVigenteDto> garantiasVigentes(String telefono, String imei) {
        String tel = telefono == null ? "" : telefono.replaceAll("\\D", "");
        String serie = trimOrNull(imei);
        String telBuscado = tel.length() >= 7 ? tel : null;
        String serieBuscada = serie != null && serie.length() >= 5 ? serie : null;
        if (telBuscado == null && serieBuscada == null) return List.of();
        return ordenRepository.enGarantia(LocalDate.now(), serieBuscada, telBuscado).stream()
                .map(o -> new GarantiaVigenteDto(o.getIdorden(), o.getFolio(), o.getMarca() + " " + o.getModelo(), o.getTienda().getNombre(),
                        o.getFechaEntrega(), o.getDiasGarantia(), o.getFechaGarantiaHasta(), o.getGarantiaNota(),
                        serieBuscada != null && serieBuscada.equalsIgnoreCase(o.getImei())))
                .collect(Collectors.toList());
    }

    // ── Consultas ────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public OrdenServicioResponseDto obtener(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirPuedeTrabajar(usuario, orden);
        return toDto(orden);
    }

    @Transactional(readOnly = true)
    public OrdenServicioResponseDto obtenerPorFolio(String folio, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = ordenRepository.findByFolio(folio.trim().toUpperCase())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Orden no encontrada: " + folio));
        exigirPuedeTrabajar(usuario, orden);
        return toDto(orden);
    }

    /** Las órdenes de todas las sucursales (cualquier estado): el personal administrativo y el técnico encargado. */
    @Transactional(readOnly = true)
    public List<OrdenServicioResponseDto> listarTodas(Byte estado, Integer idTecnico, String username) {
        Usuario usuario = usuarioPorUsername(username);
        if (usuario.getRol() != Rol.ROOT && usuario.getRol() != Rol.ADMIN && !esTecnicoEncargado(usuario)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo la administración o el técnico encargado ven las órdenes de todas las sucursales.");
        }
        return ordenRepository.buscar(null, estado, idTecnico).stream().map(this::resumen).collect(Collectors.toList());
    }

    /** Órdenes de una tienda (para el personal). Un técnico usa misOrdenes. */
    @Transactional(readOnly = true)
    public List<OrdenServicioResponseDto> listar(Integer codti, Byte estado, Integer idTecnico, String username) {
        Usuario usuario = usuarioPorUsername(username);
        if (!esTecnicoEncargado(usuario)) validarGestionaTienda(usuario, codti);
        return ordenRepository.buscar(codti, estado, idTecnico).stream().map(this::resumen).collect(Collectors.toList());
    }

    /**
     * La orden de un cliente que consulta sin iniciar sesión: folio + últimos 4 dígitos de su teléfono. Cualquier falla (folio
     * que no existe, teléfono que no coincide o cliente sin teléfono) da la misma respuesta 404, y un folio con demasiadas
     * fallas seguidas deja de contestar un rato.
     */
    private OrdenServicio ordenDelCliente(String folio, String telefono) {
        String buscado = folio == null ? "" : folio.trim().toUpperCase();
        intentosDeConsulta.exigirDisponible(buscado);
        String ultimos = ultimosCuatro(telefono);
        OrdenServicio o = ordenRepository.findByFolio(buscado)
                .filter(x -> ultimos != null && ultimos.equals(ultimosCuatro(x.getCliente().getTelefono())))
                .orElse(null);
        if (o == null) {
            intentosDeConsulta.fallo(buscado);
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No encontramos una orden con ese folio y teléfono.");
        }
        return o;
    }

    /** Una foto del equipo, para el cliente que consulta su orden. */
    @Transactional(readOnly = true)
    public OrdenServicioFoto fotoPublica(String folio, String telefono, Integer idfoto) {
        return fotoDeLaOrden(ordenDelCliente(folio, telefono).getIdorden(), idfoto);
    }

    /**
     * Consulta del cliente. De la bitácora solo se muestran los cambios de estado, nunca sus anotaciones internas; tampoco
     * técnico, refacciones, costos, datos del cliente ni código de desbloqueo.
     */
    @Transactional(readOnly = true)
    public OrdenServicioPublicaResponseDto consultaPublica(String folio, String telefono) {
        OrdenServicio o = ordenDelCliente(folio, telefono);

        List<OrdenServicioPublicaResponseDto.PasoDto> avance = new ArrayList<>();
        Byte anterior = null;
        for (OrdenServicioHistorial h : historialRepository.findByOrden_IdordenOrderByIdhistorial(o.getIdorden())) {
            if (!h.getEstado().equals(anterior)) {
                avance.add(OrdenServicioPublicaResponseDto.PasoDto.builder().estado(estadoDisplay(h.getEstado())).fecha(h.getFecha()).build());
                anterior = h.getEstado();
            }
        }
        String imei = o.getImei() == null ? null
                : (o.getImei().length() > 4 ? "•".repeat(o.getImei().length() - 4) + o.getImei().substring(o.getImei().length() - 4) : o.getImei());
        boolean entregada = o.getEstado() == ENTREGADA;

        // Importes: no se muestran en una orden cancelada, sin reparación o con el precio rechazado por el cliente
        Byte autorizacion = o.getAutorizacionEstado();
        boolean hayPrecio = o.getEstado() != CANCELADA && o.getNoQuedoMotivo() == null
                && (autorizacion == null || autorizacion != AUT_RECHAZADA);
        BigDecimal total = hayPrecio ? total(detalleRepository.findByOrden_IdordenOrderByIddetalle(o.getIdorden())) : BigDecimal.ZERO;
        BigDecimal pagado = o.getEstado() == CANCELADA ? BigDecimal.ZERO
                : anticipoRepository.findByOrden_IdordenOrderByIdanticipo(o.getIdorden()).stream()
                        .map(OrdenServicioAnticipo::getMonto).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean conTotal = total.signum() > 0;

        return OrdenServicioPublicaResponseDto.builder()
                .folio(o.getFolio()).equipo(o.getMarca() + " " + o.getModelo()).imei(imei)
                .sucursal(o.getTienda().getNombre())
                .sucursalTelefono(trimOrNull(o.getTienda().getTelefono()))
                .sucursalDireccion(trimOrNull(o.getTienda().getUbicacion()))
                .fallaReportada(trimOrNull(o.getFallaReportada()))
                .accesorios(trimOrNull(o.getAccesoriosDejados()))
                .diagnostico(trimOrNull(o.getDiagnostico()))
                .total(conTotal ? total : null)
                .anticipo(pagado.signum() > 0 ? pagado : null)
                .saldo(conTotal && !entregada ? total.subtract(pagado).max(BigDecimal.ZERO) : null)
                .cotizacionPendiente(conTotal && !entregada && autorizacion != null && autorizacion == AUT_PENDIENTE)
                .fotos(fotoRepository.findByOrden_IdordenOrderByIdfoto(o.getIdorden()).stream()
                        .map(f -> OrdenServicioPublicaResponseDto.FotoDto.builder()
                                .idfoto(f.getIdfoto()).descripcion(f.getDescripcion()).fecha(f.getFecha()).build())
                        .collect(Collectors.toList()))
                .estado(estadoDisplay(o.getEstado())).mensaje(o.getEsperaDesde() != null && o.getEstado() != LISTA && o.getEstado() != ENTREGADA && o.getEstado() != CANCELADA
                        ? "Estamos esperando una refacción para terminar la reparación de tu equipo. En cuanto llegue seguimos y te avisamos."
                        : o.getEstado() == LISTA && o.getNoQuedoMotivo() != null
                                ? "No fue posible reparar tu equipo (" + MOTIVOS_NO_QUEDO.getOrDefault(o.getNoQuedoMotivo(), "ver detalles")
                                        + "). " + (regresoPendiente(o) ? "Va de regreso a la sucursal; te avisamos cuando puedas recogerlo." : "Pasa a recogerlo a la sucursal: ahí te dan los detalles.")
                        : o.getEstado() == ENTREGADA && o.getNoQuedoMotivo() != null ? "Tu equipo se te entregó sin reparación."
                        : regresoPendiente(o) ? "Tu equipo ya está reparado y va de regreso a la sucursal. Te avisamos en cuanto puedas recogerlo."
                        : mensajeParaElCliente(o.getEstado()))
                .fechaIngreso(o.getFechaIngreso()).fechaPromesa(o.getFechaPromesa()).fechaPromesaHora(o.getFechaPromesaHora())
                .fechaLista(o.getFechaLista()).fechaEntrega(o.getFechaEntrega())
                .diasGarantia(entregada ? o.getDiasGarantia() : null).garantiaHasta(entregada ? o.getFechaGarantiaHasta() : null)
                .garantiaNota(entregada && o.getFechaGarantiaHasta() != null ? o.getGarantiaNota() : null)
                .avance(avance)
                .build();
    }

    /** Las órdenes abiertas asignadas al técnico que consulta. */
    @Transactional(readOnly = true)
    public List<OrdenServicioResponseDto> misOrdenes(String username) {
        Usuario usuario = usuarioPorUsername(username);
        if (usuario.getRol() != Rol.TECNICO) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo un técnico tiene órdenes asignadas.");
        }
        return ordenRepository.abiertasDelTecnico(usuario.getIdusuario()).stream().map(this::resumen).collect(Collectors.toList());
    }

    // ── Fotos del equipo ─────────────────────────────────────────────────────

    public static final int MAX_FOTOS = 8;
    public static final int MAX_BYTES_FOTO = 1_500_000;

    @Transactional(readOnly = true)
    public List<Map<String, Object>> fotos(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirPuedeTrabajar(usuario, orden);
        return listaDeFotos(id);
    }

    /** Guarda una foto (JPEG o PNG ya reducida por la pantalla). Devuelve las fotos de la orden. */
    @Transactional
    public List<Map<String, Object>> agregarFoto(Integer id, byte[] contenido, String descripcion, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirPuedeTrabajar(usuario, orden);
        exigirEstado(orden, "agregar fotos", RECIBIDA, EN_REPARACION, LISTA);
        if (contenido == null || contenido.length == 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La foto viene vacía.");
        if (contenido.length > MAX_BYTES_FOTO) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "La foto pesa demasiado (máximo " + MAX_BYTES_FOTO / 1_000_000.0 + " MB). Reduzca su tamaño.");
        }
        String tipo = tipoDeImagen(contenido);
        if (tipo == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Solo se aceptan fotos JPEG o PNG.");
        if (fotoRepository.countByOrden_Idorden(id) >= MAX_FOTOS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Una orden admite hasta " + MAX_FOTOS + " fotos. Borre alguna antes de agregar otra.");
        }
        String desc = trimOrNull(descripcion);
        if (desc != null && desc.length() > 120) desc = desc.substring(0, 120);
        fotoRepository.save(OrdenServicioFoto.builder().orden(orden).usuario(usuario).descripcion(desc).tipo(tipo).contenido(contenido).build());
        registrar(orden, usuario, "Foto agregada" + (desc != null ? ": " + desc : ""));
        return listaDeFotos(id);
    }

    @Transactional(readOnly = true)
    public OrdenServicioFoto foto(Integer id, Integer idfoto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirPuedeTrabajar(usuario, orden);
        return fotoDeLaOrden(id, idfoto);
    }

    @Transactional
    public List<Map<String, Object>> eliminarFoto(Integer id, Integer idfoto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        OrdenServicio orden = orden(id);
        exigirPuedeTrabajar(usuario, orden);
        exigirEstado(orden, "borrar fotos", RECIBIDA, EN_REPARACION, LISTA);
        OrdenServicioFoto f = fotoDeLaOrden(id, idfoto);
        fotoRepository.delete(f);
        registrar(orden, usuario, "Foto eliminada" + (f.getDescripcion() != null ? ": " + f.getDescripcion() : ""));
        return listaDeFotos(id);
    }

    private OrdenServicioFoto fotoDeLaOrden(Integer id, Integer idfoto) {
        return fotoRepository.findById(idfoto).filter(f -> f.getOrden().getIdorden().equals(id))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "La foto no existe en esta orden."));
    }

    private List<Map<String, Object>> listaDeFotos(Integer id) {
        return fotoRepository.findByOrden_IdordenOrderByIdfoto(id).stream().map(f -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("idfoto", f.getIdfoto());
            m.put("descripcion", f.getDescripcion());
            m.put("tipo", f.getTipo());
            m.put("fecha", f.getFecha());
            return m;
        }).collect(Collectors.toList());
    }

    /** image/jpeg o image/png según los primeros bytes (no se confía en lo que diga el cliente); null si no es ninguna. */
    static String tipoDeImagen(byte[] b) {
        if (b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return "image/jpeg";
        if (b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "image/png";
        return null;
    }

    // ── Reporte de tiempos ───────────────────────────────────────────────────

    /** Cuánto tarda el taller en un periodo (por defecto, los últimos 30 días). {@code codti} null = todas las sucursales. */
    @Transactional(readOnly = true)
    public Map<String, Object> reporte(Integer codti, LocalDate desde, LocalDate hasta, String username) {
        Usuario usuario = usuarioPorUsername(username);
        if (codti == null) {
            if (!(esSuperior(usuario) || esTecnicoEncargado(usuario))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "El reporte de todas las sucursales es del administrador o del técnico encargado.");
            }
        } else if (!esTecnicoEncargado(usuario)) {
            validarGestionaTienda(usuario, codti);
        }
        LocalDate fin = hasta != null ? hasta : LocalDate.now();
        LocalDate ini = desde != null ? desde : fin.minusDays(29);
        if (ini.isAfter(fin)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha inicial no puede ser posterior a la final.");
        if (java.time.temporal.ChronoUnit.DAYS.between(ini, fin) > 366) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El periodo del reporte no puede pasar de un año.");
        }
        List<OrdenServicio> ordenes = ordenRepository.recibidasEntre(ini.atStartOfDay(), fin.plusDays(1).atStartOfDay(), codti);
        Map<String, Object> r = OrdenReporte.calcular(ordenes, LocalDateTime.now());
        // Los equipos que esperan hoy en la tienda, sin importar cuándo se recibieron
        List<OrdenServicio> listas = ordenRepository.listasSinRecoger(codti);
        // Las que no quedaron: cuántas y por qué (y quién las reportó)
        List<OrdenServicio> noQuedaron = ordenes.stream().filter(o -> o.getNoQuedoMotivo() != null).collect(java.util.stream.Collectors.toList());
        r.put("noQuedaron", noQuedaron.size());
        List<Map<String, Object>> porMotivo = new ArrayList<>();
        noQuedaron.stream().collect(java.util.stream.Collectors.groupingBy(OrdenServicio::getNoQuedoMotivo, LinkedHashMap::new, java.util.stream.Collectors.counting()))
                .forEach((codigo, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("motivo", codigo);
                    m.put("etiqueta", MOTIVOS_NO_QUEDO.getOrDefault(codigo, codigo));
                    m.put("cantidad", n);
                    porMotivo.add(m);
                });
        porMotivo.sort((a, b) -> Long.compare((Long) b.get("cantidad"), (Long) a.get("cantidad")));
        r.put("noQuedaronPorMotivo", porMotivo);
        r.put("listasSinRecoger", listas.size());
        r.put("listasMasDe30Dias", listas.stream().filter(o -> diasSinRecoger(o) >= DIAS_PLAZO_RECOGER).count());
        r.put("desde", ini);
        r.put("hasta", fin);
        r.put("codti", codti);
        return r;
    }

    // ── Piezas internas ──────────────────────────────────────────────────────

    private OrdenServicioDetalle nuevaLinea(OrdenServicio orden, OrdenLineaRequestDto l, Usuario usuario) {
        String codpro = l.getCodpro().trim();
        Tienda deDonde = tiendaDeInventario(orden, usuario);
        // Un servicio (mano de obra) no ocupa inventario: si el taller no lo tiene dado de alta, vale el de la sucursal de la orden
        Producto p = productoRepository.findByCodproAndTienda_Codti(codpro, deDonde.getCodti())
                .filter(x -> Boolean.TRUE.equals(x.getActivo()))
                .or(() -> productoRepository.findByCodproAndTienda_Codti(codpro, orden.getTienda().getCodti())
                        .filter(x -> Boolean.TRUE.equals(x.getActivo()) && x.getProductoMaster().getTipo() == TipoProducto.SERVICIO))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El producto '" + codpro + "' no existe en el inventario de " + deDonde.getNombre() + "."));
        ProductoMaster master = p.getProductoMaster();
        if (master.getTipo() == TipoProducto.SERVICIO && !Boolean.TRUE.equals(master.getParaReparacion())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "'" + master.getNombreBase() + "' es un servicio de la tienda y se cobra en caja: no se agrega a una orden de reparación.");
        }
        if (master.getTipo() == TipoProducto.CELULAR || master.getTipo() == TipoProducto.TABLET) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Un equipo no se agrega a una orden de servicio: solo servicios y refacciones (accesorios).");
        }
        short cantidad = l.getCantidad() != null ? l.getCantidad() : 1;
        exigirCantidadRazonable(cantidad);

        boolean regalo = Boolean.TRUE.equals(l.getEsRegalo());
        BigDecimal precio;
        if (regalo) {
            if (l.getPrecioUnitario() != null && l.getPrecioUnitario().signum() > 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Un artículo de regalo debe tener precio $0: '" + master.getNombreBase() + "'.");
            }
            if (usuario.getRol() == Rol.VENDEDOR || usuario.getRol() == Rol.TECNICO) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo un encargado o un administrador puede autorizar un regalo.");
            }
            precio = BigDecimal.ZERO;
        } else {
            precio = l.getPrecioUnitario() != null ? l.getPrecioUnitario() : p.getPreciopub();
            if (precio.signum() == 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Un precio de $0 solo se permite en artículos marcados como regalo (esRegalo): '" + master.getNombreBase() + "'.");
            }
        }
        return detalleRepository.save(OrdenServicioDetalle.builder()
                .orden(orden).productoMaster(master).codpro(codpro).cantidad(cantidad)
                .tiendaStock(p.getTienda())   // de dónde se tomó: sus códigos pueden no ser los de la sucursal que cobra
                .precioUnitario(precio.setScale(2, java.math.RoundingMode.HALF_UP)).esRegalo(regalo).build());
    }

    private OrdenServicioAnticipo registrarAnticipoInterno(OrdenServicio orden, AnticipoRequestDto dto, Usuario usuario) {
        return registrarAnticipoInterno(orden, dto, usuario, null);
    }

    /** {@code fecha} solo se usa al recibir un equipo sin conexión: el anticipo conserva el momento real, no el de la sincronización. */
    private OrdenServicioAnticipo registrarAnticipoInterno(OrdenServicio orden, AnticipoRequestDto dto, Usuario usuario, LocalDateTime fecha) {
        if (dto.getMetodoPago() == null || !METODOS_ANTICIPO.contains(dto.getMetodoPago())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Método del anticipo no válido: " + dto.getMetodoPago() + " (use 1 Efectivo, 2 Tarjeta o 3 Transferencia).");
        }
        OrdenServicioAnticipo anticipo = anticipoRepository.save(OrdenServicioAnticipo.builder()
                .orden(orden).monto(dto.getMonto()).metodoPago(dto.getMetodoPago())
                .folioOperacion(trimOrNull(dto.getFolioOperacion())).usuario(usuario).fecha(fecha).build());
        if (dto.getMetodoPago() == METODO_EFECTIVO) {
            // Solo el efectivo entra a la caja; se guarda el movimiento para poder devolverlo si se cancela
            Integer idMovimiento = movimientoCajaService.registrarAnticipoServicio(dto.getIdCaja(), orden, anticipo, usuario);
            anticipo.setIdmovimientoCaja(idMovimiento);
            anticipoRepository.save(anticipo);
        } else if (dto.getMetodoPago() == METODO_TRANSFERENCIA) {
            // La transferencia no entra al cajón: se le avisa a la administración para que la pueda cotejar con el banco
            String referencia = anticipo.getFolioOperacion() != null ? " (referencia " + anticipo.getFolioOperacion() + ")" : "";
            notificacionService.notificarAdministradores("ANTICIPO_TRANSFERENCIA", recortar250("Anticipo por transferencia de "
                    + VentaService.dineroAviso(dto.getMonto()) + referencia + " · orden " + orden.getFolio() + " · " + orden.getTienda().getNombre()
                    + " · registró " + usuario.getNombreCompleto()), "#/orden/" + orden.getIdorden());
        }
        registrar(orden, usuario, "Anticipo de $" + dto.getMonto() + " (" + descripcionMetodo(dto.getMetodoPago()) + ")");
        return anticipo;
    }

    private Byte metodoDelSaldo(EntregaRequestDto dto) {
        if (dto.getMetodoPago() == null || !METODOS_SALDO.contains(dto.getMetodoPago())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Indique cómo se paga el saldo (metodoPago: 1 Efectivo, 2 Tarjeta, 3 Transferencia o 5 PayJoy).");
        }
        return dto.getMetodoPago();
    }

    private VentaDetalleRequestDto lineaDeVenta(OrdenServicioDetalle l) {
        VentaDetalleRequestDto d = new VentaDetalleRequestDto();
        d.setIdprodmaster(l.getProductoMaster().getIdprodmaster());
        d.setCodpro(l.getCodpro());
        // La refacción sale del taller; la venta es de la sucursal. Solo se indica cuando son distintas.
        boolean deOtraSucursal = l.getTiendaStock() != null && !l.getTiendaStock().getCodti().equals(l.getOrden().getTienda().getCodti());
        d.setCodtiStock(deOtraSucursal ? l.getTiendaStock().getCodti() : null);
        d.setCantidad(l.getCantidad());
        d.setPrecioUnitarioFinal(l.getPrecioUnitario());
        d.setEsRegalo(Boolean.TRUE.equals(l.getEsRegalo()));
        return d;
    }

    private VentaPagoDetalleRequestDto lineaDePago(Byte metodo, BigDecimal monto, String folio) {
        VentaPagoDetalleRequestDto p = new VentaPagoDetalleRequestDto();
        p.setMetodoPago(metodo);
        p.setMonto(monto);
        p.setFolioOperacion(folio);
        return p;
    }

    private BigDecimal total(List<OrdenServicioDetalle> lineas) {
        return lineas.stream().map(l -> l.getPrecioUnitario().multiply(BigDecimal.valueOf(l.getCantidad())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private void registrar(OrdenServicio orden, Usuario usuario, String comentario) {
        historialRepository.save(OrdenServicioHistorial.builder()
                .orden(orden).usuario(usuario).estado(orden.getEstado()).comentario(comentario).build());
    }

    private String siguienteFolio() {
        categoriaFolioRepository.incrementar(FOLIO_ORDENES);
        return "OS-" + String.format("%06d", categoriaFolioRepository.obtenerUltimoFolioGenerado(FOLIO_ORDENES));
    }

    private OrdenServicio orden(Integer id) {
        return ordenRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Orden de servicio no encontrada: " + id));
    }

    private void exigirEstado(OrdenServicio orden, String accion, byte... permitidos) {
        for (byte e : permitidos) {
            if (orden.getEstado() == e) return;
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT,
                "La orden " + orden.getFolio() + " está " + estadoDisplay(orden.getEstado()).toLowerCase() + ": no se puede " + accion + ".");
    }

    private Usuario tecnicoValido(Integer idTecnico) {
        Usuario t = usuarioRepository.findById(idTecnico)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Técnico no encontrado: " + idTecnico));
        if (t.getRol() != Rol.TECNICO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El usuario " + t.getUsername() + " no tiene el rol TECNICO.");
        }
        if (!Boolean.TRUE.equals(t.getActivo())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El técnico " + t.getUsername() + " está inactivo.");
        }
        return t;
    }

    /** Horas estimadas de entrega: de 1 a 720 (30 días); vacío = sin estimado. */
    private Integer validarHoras(Integer horas) {
        if (horas == null) return null;
        if (horas < 1 || horas > 720) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El tiempo estimado de entrega debe ser de 1 a 720 horas.");
        }
        return horas;
    }

    private void validarFechaPromesa(LocalDate fecha) {
        if (fecha != null && fecha.isBefore(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha prometida no puede ser anterior a hoy.");
        }
    }

    private String validarImei(String imei) {
        String v = trimOrNull(imei);
        if (v != null && !v.matches("[A-Za-z0-9]{5,20}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El IMEI o número de serie debe tener entre 5 y 20 caracteres alfanuméricos.");
        }
        return v;
    }

    private String trimOrNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private Usuario usuarioPorUsername(String username) {
        return usuarioRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario autenticado no encontrado"));
    }

    // ── Permisos ─────────────────────────────────────────────────────────────
    // ROOT/ADMIN: todo. Encargado y vendedor: las órdenes de su tienda. Técnico: solo las que tiene asignadas.

    private boolean esSuperior(Usuario u) {
        return u.getRol() == Rol.ROOT || u.getRol() == Rol.ADMIN;
    }

    private boolean mismaTienda(Usuario u, Integer codti) {
        return u.getTienda() != null && u.getTienda().getCodti().equals(codti);
    }

    // Un vendedor no tiene tienda fija (rota día a día); un encargado sí, solo la suya.
    private boolean puedeGestionarTienda(Usuario u, Integer codti) {
        return esSuperior(u) || u.getRol() == Rol.VENDEDOR || (u.getRol() == Rol.ENCARGADO_TIENDA && mismaTienda(u, codti))
                // En el taller son los técnicos quienes reciben equipos, cobran anticipos y entregan (con el permiso de recibir)
                || (u.getRol() == Rol.TECNICO && esDelTaller(u) && mismaTienda(u, codti));
    }

    /** ¿La sucursal de este usuario es el taller? */
    private boolean esDelTaller(Usuario u) {
        return u.getTienda() != null && Boolean.TRUE.equals(u.getTienda().getEsTaller());
    }

    /** El técnico encargado del equipo: ve todas las órdenes de su tienda y asigna las reparaciones. */
    private boolean esTecnicoEncargado(Usuario u) {
        return u.getRol() == Rol.TECNICO && Boolean.TRUE.equals(u.getTecnicoEncargado());
    }

    /**
     * El trabajo del taller (cambiar el estado, diagnosticar, agregar servicios u observaciones): un administrador, el técnico
     * asignado o el técnico encargado (de cualquier sucursal: el taller atiende a todas). El personal de mostrador no.
     */
    private boolean puedeTrabajarTaller(Usuario u, OrdenServicio o) {
        return esSuperior(u) || esTecnicoAsignado(u, o) || esTecnicoEncargado(u);
    }

    private void exigirTaller(Usuario u, OrdenServicio o) {
        if (!puedeTrabajarTaller(u, o)) {
            if (u.getRol() == Rol.TECNICO && o.getTecnico() == null) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "La orden " + o.getFolio() + " no tiene técnico: primero tómela (recoja el equipo) para trabajarla.");
            }
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Los estados, el diagnóstico, los servicios y las observaciones de la orden " + o.getFolio()
                            + " los registran un administrador o los técnicos.");
        }
    }

    /** ¿Se repara en otra sucursal que la que cobra? Entonces el equipo tiene que regresar antes de avisar al cliente y de cobrar. */
    private boolean requiereRegreso(OrdenServicio o) {
        Tienda taller = tallerDe(o);
        return taller != null && !taller.getCodti().equals(o.getTienda().getCodti());
    }

    /** Lista, pero todavía en el taller. */
    static boolean regresoPendiente(OrdenServicio o) {
        if (o.getEstado() == null || o.getEstado() != LISTA || o.getFechaRegresoTienda() != null) return false;
        Tienda taller = o.getTecnico() != null ? o.getTecnico().getTienda() : null;
        return taller != null && !taller.getCodti().equals(o.getTienda().getCodti());
    }

    /** El taller de la orden: la sucursal del técnico asignado, o null mientras nadie la ha tomado. */
    private Tienda tallerDe(OrdenServicio o) {
        return o.getTecnico() != null ? o.getTecnico().getTienda() : null;
    }

    /**
     * De qué inventario sale lo que se agrega a la orden. Las refacciones están en el taller (el equipo viaja de la sucursal que lo
     * recibió al taller y regresa a cobrarse), así que sale de la sucursal del técnico asignado; si aún no hay técnico, de la del
     * técnico que está cotizando; y si ninguno, de la sucursal de la orden.
     */
    private Tienda tiendaDeInventario(OrdenServicio orden, Usuario usuario) {
        Tienda taller = tallerDe(orden);
        if (taller == null && usuario.getRol() == Rol.TECNICO) taller = usuario.getTienda();
        return taller != null ? taller : orden.getTienda();
    }

    private boolean esTecnicoAsignado(Usuario u, OrdenServicio o) {
        return u.getRol() == Rol.TECNICO && o.getTecnico() != null && o.getTecnico().getIdusuario().equals(u.getIdusuario());
    }

    private void validarGestionaTienda(Usuario u, Integer codti) {
        if (!puedeGestionarTienda(u, codti)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No tiene permiso para operar las órdenes de la tienda " + codti + ".");
        }
    }

    /** Recibir dinero, entregar y cancelar: el personal de la tienda, no el técnico. */
    private void exigirGestiona(Usuario u, OrdenServicio o) {
        validarGestionaTienda(u, o.getTienda().getCodti());
    }

    /** Ver y trabajar la orden: el personal de la tienda o el técnico asignado. */
    private void exigirPuedeTrabajar(Usuario u, OrdenServicio o) {
        // un técnico también ve las órdenes libres (para decidir cuál tomar)
        boolean libreParaTecnico = u.getRol() == Rol.TECNICO && o.getTecnico() == null;
        if (!puedeGestionarTienda(u, o.getTienda().getCodti()) && !puedeTrabajarTaller(u, o) && !libreParaTecnico) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No tiene acceso a la orden " + o.getFolio() + ".");
        }
    }

    // ── Mapeo ────────────────────────────────────────────────────────────────

    /** Para los listados: igual que el detalle, pero sin el código de desbloqueo (solo se ve al abrir la orden). */
    private OrdenServicioResponseDto resumen(OrdenServicio o) {
        OrdenServicioResponseDto d = toDto(o);
        d.setCodigoDesbloqueo(null);
        return d;
    }

    private OrdenServicioResponseDto toDto(OrdenServicio o) {
        List<OrdenServicioDetalle> lineas = detalleRepository.findByOrden_IdordenOrderByIddetalle(o.getIdorden());
        List<OrdenServicioAnticipo> anticipos = anticipoRepository.findByOrden_IdordenOrderByIdanticipo(o.getIdorden());
        boolean veCostos = veCostosDeOrden();
        BigDecimal total = total(lineas);
        BigDecimal pagado = anticipos.stream().map(OrdenServicioAnticipo::getMonto).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal saldo = total.subtract(pagado);
        if (saldo.signum() < 0) saldo = BigDecimal.ZERO;

        return OrdenServicioResponseDto.builder()
                .idorden(o.getIdorden()).folio(o.getFolio())
                .codti(o.getTienda().getCodti()).nombreTienda(o.getTienda().getNombre())
                .idcliente(o.getCliente().getIdcliente()).nombreCliente(o.getCliente().getNombreCompleto())
                .telefonoCliente(o.getCliente().getTelefono())
                .idusuarioRecibe(o.getUsuarioRecibe().getIdusuario()).nombreRecibe(o.getUsuarioRecibe().getNombreCompleto())
                .idTecnico(o.getTecnico() != null ? o.getTecnico().getIdusuario() : null)
                .nombreTecnico(o.getTecnico() != null ? o.getTecnico().getNombreCompleto() : null)
                .codtiTaller(tallerDe(o) != null ? tallerDe(o).getCodti() : null).nombreTaller(tallerDe(o) != null ? tallerDe(o).getNombre() : null)
                .marca(o.getMarca()).modelo(o.getModelo()).imei(o.getImei())
                .accesoriosDejados(o.getAccesoriosDejados()).estadoFisico(o.getEstadoFisico())
                .fallaReportada(o.getFallaReportada()).diagnostico(o.getDiagnostico())
                .estado(o.getEstado()).estadoDisplay(o.getNoQuedoMotivo() != null && o.getEstado() == LISTA ? "Sin reparación"
                        : o.getNoQuedoMotivo() != null && o.getEstado() == ENTREGADA ? "Entregada sin reparar" : estadoDisplay(o.getEstado()))
                .noQuedoMotivo(o.getNoQuedoMotivo()).noQuedoMotivoDisplay(o.getNoQuedoMotivo() == null ? null : MOTIVOS_NO_QUEDO.getOrDefault(o.getNoQuedoMotivo(), o.getNoQuedoMotivo()))
                .noQuedoDetalle(o.getNoQuedoDetalle()).noQuedoFecha(o.getNoQuedoFecha()).noQuedoPor(o.getNoQuedoPor())
                .folioLocal(o.getFolioLocal()).fechaIngreso(o.getFechaIngreso()).fechaPromesa(o.getFechaPromesa()).horasEstimadas(o.getHorasEstimadas()).fechaPromesaHora(o.getFechaPromesaHora())
                .fechaLista(o.getFechaLista()).fechaRegresoTienda(o.getFechaRegresoTienda()).regresoPendiente(regresoPendiente(o)).fechaEntrega(o.getFechaEntrega())
                .diasGarantia(o.getDiasGarantia()).fechaGarantiaHasta(o.getFechaGarantiaHasta()).garantiaNota(o.getGarantiaNota())
                .idventa(o.getVenta() != null ? o.getVenta().getIdventa() : null)
                .motivoCancelacion(o.getMotivoCancelacion())
                .total(total).totalAnticipos(pagado).saldo(saldo)
                .autorizacionEstado(o.getAutorizacionEstado()).autorizacionDisplay(autorizacionDisplay(o.getAutorizacionEstado()))
                .autorizacionTotal(o.getAutorizacionTotal()).autorizacionTotalPrevio(o.getAutorizacionTotalPrevio())
                .autorizacionMedio(o.getAutorizacionMedio()).autorizacionNota(o.getAutorizacionNota())
                .autorizacionPor(o.getAutorizacionPor()).autorizacionFecha(o.getAutorizacionFecha())
                .esperaMotivo(o.getEsperaMotivo()).esperaDesde(o.getEsperaDesde()).esperaMinutos(o.getEsperaMinutos())
                .diasListaSinRecoger(o.getEstado() == LISTA ? diasSinRecoger(o) : null).ultimoRecordatorio(o.getUltimoRecordatorio())
                .checklist(OrdenChecklist.deJson(o.getChecklistRecepcion())).codigoDesbloqueo(o.getCodigoDesbloqueo())
                .totalFotos((int) fotoRepository.countByOrden_Idorden(o.getIdorden()))
                .lineas(lineas.stream().map(l -> OrdenServicioResponseDto.OrdenLineaResponseDto.builder()
                        .iddetalle(l.getIddetalle()).codpro(l.getCodpro())
                        .nombre(l.getProductoMaster().getNombreBase()).tipoProducto(l.getProductoMaster().getTipo().name())
                        .cantidad(l.getCantidad()).precioUnitario(l.getPrecioUnitario())
                        .subtotal(l.getPrecioUnitario().multiply(BigDecimal.valueOf(l.getCantidad())))
                        .costoUnitario(veCostos ? costoDe(l) : null)
                        .esRegalo(l.getEsRegalo())
                        .codtiStock(l.getTiendaStock() != null ? l.getTiendaStock().getCodti() : null)
                        .nombreTiendaStock(l.getTiendaStock() != null ? l.getTiendaStock().getNombre() : null).build()).collect(Collectors.toList()))
                .anticipos(anticipos.stream().map(a -> OrdenServicioResponseDto.AnticipoResponseDto.builder()
                        .idanticipo(a.getIdanticipo()).monto(a.getMonto()).metodoPago(a.getMetodoPago())
                        .descripcionMetodoPago(descripcionMetodo(a.getMetodoPago())).folioOperacion(a.getFolioOperacion())
                        .nombreUsuario(a.getUsuario().getNombreCompleto()).fecha(a.getFecha())
                        .idmovimientoCaja(a.getIdmovimientoCaja()).build()).collect(Collectors.toList()))
                .historial(historialRepository.findByOrden_IdordenOrderByIdhistorial(o.getIdorden()).stream()
                        .map(h -> OrdenServicioResponseDto.HistorialResponseDto.builder()
                                .estado(h.getEstado()).estadoDisplay(estadoDisplay(h.getEstado()))
                                .comentario(h.getComentario())
                                .nombreUsuario(h.getUsuario() != null ? h.getUsuario().getNombreCompleto() : null)
                                .fecha(h.getFecha()).build()).collect(Collectors.toList()))
                .build();
    }

    /** El costo de las refacciones de una orden lo ve solo el técnico encargado (y quien tenga COSTOS_VER, por omisión el administrador). */
    private boolean veCostosDeOrden() {
        if (permisoService != null && permisoService.tiene(Permiso.COSTOS_VER.name())) return true;
        org.springframework.security.core.Authentication a = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.isAuthenticated()
                && usuarioRepository.findByUsername(a.getName()).map(this::esTecnicoEncargado).orElse(false);
    }

    /** Lo que costó una unidad de la refacción en la sucursal de donde sale; null en la mano de obra o si ya no se encuentra. */
    private BigDecimal costoDe(OrdenServicioDetalle l) {
        if (l.getTiendaStock() == null) return null;
        return productoRepository.findByCodproAndTienda_Codti(l.getCodpro(), l.getTiendaStock().getCodti())
                .map(Producto::getPreciopro).orElse(null);
    }

    private String estadoDisplay(Byte estado) {
        return switch (estado) {
            case RECIBIDA      -> "Recibida";
            case EN_REPARACION -> "En reparación";
            case LISTA         -> "Lista para entrega";
            case ENTREGADA     -> "Entregada";
            case CANCELADA     -> "Cancelada";
            default            -> "Desconocido";
        };
    }

    private String autorizacionDisplay(Byte e) {
        if (e == null) return "Sin cotizar";
        return switch (e) {
            case AUT_PENDIENTE -> "Esperando respuesta del cliente";
            case AUT_AUTORIZADA -> "Autorizada por el cliente";
            case AUT_RECHAZADA -> "No autorizada por el cliente";
            default -> "";
        };
    }

    private String mensajeParaElCliente(Byte estado) {
        return switch (estado) {
            case RECIBIDA      -> "Recibimos tu equipo y lo revisaremos pronto.";
            case EN_REPARACION -> "Tu equipo está en reparación.";
            case LISTA         -> "Tu equipo está listo. Pasa a recogerlo a la sucursal.";
            case ENTREGADA     -> "Tu equipo ya fue entregado.";
            case CANCELADA     -> "Tu orden fue cancelada. Pasa a la sucursal si tienes dudas.";
            default            -> "";
        };
    }

    /** Los últimos 4 dígitos de un teléfono, o null si tiene menos de 4. */
    private String ultimosCuatro(String telefono) {
        String digitos = telefono == null ? "" : telefono.replaceAll("\\D", "");
        return digitos.length() < 4 ? null : digitos.substring(digitos.length() - 4);
    }

    private String descripcionMetodo(Byte metodo) {
        return switch (metodo) {
            case 2 -> "Tarjeta";
            case 3 -> "Transferencia";
            case 5 -> "PayJoy";
            case 6 -> "Anticipo";
            default -> "Efectivo";
        };
    }
}
