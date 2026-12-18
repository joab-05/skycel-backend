package com.skycel.backend.service;

import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.dto.traspaso.*;
import com.skycel.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.text.Collator;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Traspasos de mercancía entre tiendas.
 *
 *  - ENVIO: la tienda origen manda mercancía. Al despachar el stock sale del origen y las unidades de equipo
 *    quedan TRASPASADO (en tránsito). La tienda destino confirma la recepción física: el stock entra a su
 *    producto (que se crea si no lo tenía) y las unidades pasan a DISPONIBLE en la destino.
 *  - SOLICITUD: una tienda le pide mercancía a otra. La que surte la lee, y la acepta (elige los IMEI de los
 *    equipos y se genera el envío, ligado por idtraspasoRef) o la rechaza con un motivo.
 *  - Un envío se puede anular mientras no se reciba (el stock y las unidades vuelven al origen); una solicitud,
 *    mientras no se resuelva.
 */
@Service
@RequiredArgsConstructor
public class TraspasoService {

    public static final byte TIPO_ENVIO     = 1;
    public static final byte TIPO_SOLICITUD = 2;

    public static final byte ENVIADO   = 1;
    public static final byte RECIBIDO  = 2;
    public static final byte LEIDO     = 3;
    public static final byte ACEPTADA  = 4;
    public static final byte RECHAZADA = 5;

    private static final String IMEI_EN_TRANSITO = "TRASPASADO";
    private static final String IMEI_DISPONIBLE  = "DISPONIBLE";
    private static final String IMEI_FALTANTE    = "FALTANTE";
    private static final String IMEI_DE_BAJA     = "DEBAJA";

    private static final String ACCION_REPORTADO = "REPORTADO";
    private static final String ACCION_TARDE     = "RECIBIDO_TARDE";
    private static final String ACCION_REINTEGRO = "REINTEGRADO_ORIGEN";
    private static final String ACCION_BAJA      = "BAJA";

    private final TraspasoRepository        traspasoRepository;
    private final TraspasoDetalleRepository detalleRepository;
    private final TraspasoFaltanteMovRepository faltanteMovRepository;
    private final TiendaRepository          tiendaRepository;
    private final UsuarioRepository         usuarioRepository;
    private final ProductoRepository        productoRepository;
    private final ProductoMasterRepository  productoMasterRepository;
    private final ProductoImeiRepository    productoImeiRepository;
    private final ProductoService           productoService;
    private final MovimientoInventarioService movimientoInventarioService;
    private final NotificacionService       notificacionService;

    /** Renglón ya resuelto para despachar: producto de la tienda origen (sin código en un equipo), cantidad y, en equipos, sus IMEI. */
    private record LineaDespacho(String codpro, BigDecimal cantidad, List<String> imeis) {}

    private static boolean sinCodigo(String codpro) {
        return codpro == null || codpro.isBlank();
    }

    private static boolean esEquipo(TipoProducto tipo) {
        return tipo == TipoProducto.CELULAR || tipo == TipoProducto.TABLET;
    }

    /** Identifica un renglón: el código (accesorios) o, en un equipo, su artículo. */
    private static String claveDe(TraspasoDetalle d) {
        return d.getCodpro() != null ? d.getCodpro()
                : (d.getProductoMaster() != null ? "M" + d.getProductoMaster().getIdprodmaster() : "?");
    }

    // ── Crear ────────────────────────────────────────────────────────────────

    @Transactional
    public TraspasoResponseDto crearEnvio(EnvioRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        Tienda origen = tiendaQueOpera(dto.getCodtiOrigen(), usuario, "origen");
        Tienda destino = tienda(dto.getCodtiDestino());
        validarDistintas(origen, destino);

        return toDto(despachar(origen, destino, usuario, lineasDe(dto), null));
    }

    @Transactional
    public TraspasoResponseDto crearSolicitud(SolicitudRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        Tienda solicitante = tiendaQueOpera(dto.getCodtiOrigen(), usuario, "que pide");
        Tienda surte = tienda(dto.getCodtiDestino());
        validarDistintas(solicitante, surte);

        Traspaso solicitud = traspasoRepository.save(Traspaso.builder()
                .tipo(TIPO_SOLICITUD).tiendaOrigen(solicitante).tiendaDestino(surte)
                .usuarioCrea(usuario).estado(ENVIADO).activo(true).build());

        cargarLineasDeSolicitud(solicitud, surte, dto.getLineas());
        notificacionService.notificarTienda(surte.getCodti(), "TRASPASO_SOLICITUD",
                solicitante.getNombre() + " te pidió mercancía (traspaso #" + solicitud.getIdtraspaso() + ")",
                "#/traspaso/" + solicitud.getIdtraspaso());
        return toDto(solicitud);
    }

    /** Valida y guarda los renglones de una solicitud (al crearla y al editarla): lo que se pide debe existir en la tienda que surte. */
    private void cargarLineasDeSolicitud(Traspaso solicitud, Tienda surte, List<TraspasoLineaRequestDto> lineas) {
        Set<String> vistos = new HashSet<>();
        for (TraspasoLineaRequestDto l : lineas) {
            if (sinCodigo(l.getCodpro())) {   // un equipo se pide por artículo y cantidad
                if (l.getIdprodmaster() == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique el código del producto o, si es un equipo, su artículo.");
                }
                ProductoMaster master = productoMasterRepository.findById(l.getIdprodmaster())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Artículo no encontrado: " + l.getIdprodmaster()));
                if (!esEquipo(master.getTipo())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'" + master.getNombreBase() + "' no es un equipo: pídalo por su código.");
                }
                if (!vistos.add("M" + master.getIdprodmaster())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El artículo '" + master.getNombreBase() + "' está repetido en la solicitud.");
                }
                List<String> imeis = l.getImeis() == null ? List.of() : l.getImeis().stream()
                        .filter(x -> x != null && !x.isBlank()).map(x -> x.trim().toUpperCase()).collect(Collectors.toList());
                if (!imeis.isEmpty()) {
                    // se piden unidades concretas (IMEI o serie): una por renglón, y tienen que estar disponibles en la tienda que surte
                    if (new HashSet<>(imeis).size() != imeis.size()) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Hay un IMEI repetido en la solicitud de '" + master.getNombreBase() + "'.");
                    }
                    for (String imei : imeis) {
                        ProductoImei u = productoImeiRepository.findByImei(imei)
                                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "El IMEI o serie '" + imei + "' no está registrado."));
                        if (u.getProductoMaster() == null || !master.getIdprodmaster().equals(u.getProductoMaster().getIdprodmaster())) {
                            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El IMEI o serie '" + imei + "' no es de '" + master.getNombreBase() + "'.");
                        }
                        if (!IMEI_DISPONIBLE.equals(u.getEstado()) || u.getTienda() == null || !surte.getCodti().equals(u.getTienda().getCodti())) {
                            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                    "El IMEI o serie '" + imei + "' no está disponible en " + surte.getNombre() + ".");
                        }
                        detalleRepository.save(TraspasoDetalle.builder().traspaso(solicitud).productoMaster(master)
                                .cantidad(BigDecimal.ONE).imei(imei).build());
                    }
                    continue;
                }
                // sin IMEI (clientes anteriores): se pide el artículo y la cantidad, sin pasar de lo que tiene quien surte
                int pedida = enteroPositivo(l.getCantidad(), master.getNombreBase());
                long disponibles = productoImeiRepository.countByProductoMaster_IdprodmasterAndTienda_CodtiAndEstado(
                        master.getIdprodmaster(), surte.getCodti(), IMEI_DISPONIBLE);
                if (pedida > disponibles) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, surte.getNombre() + " solo tiene " + disponibles
                            + " disponible(s) de '" + master.getNombreBase() + "'; no se pueden pedir " + pedida + ".");
                }
                detalleRepository.save(TraspasoDetalle.builder().traspaso(solicitud).productoMaster(master)
                        .cantidad(BigDecimal.valueOf(pedida)).build());
                continue;
            }
            String codpro = l.getCodpro().trim();
            if (!vistos.add(codpro)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El producto '" + codpro + "' está repetido en la solicitud.");
            }
            if (l.getImeis() != null && !l.getImeis().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "En una solicitud no se indican los IMEI: los elige la tienda que surte.");
            }
            Producto p = productoDe(codpro, surte.getCodti(), "la tienda que surte");
            if (p.getProductoMaster().getTipo() == TipoProducto.SERVICIO) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Un servicio no se puede traspasar: '" + codpro + "'.");
            }
            if (esEquipo(p.getProductoMaster().getTipo())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'" + p.getProductoMaster().getNombreBase() + "' es un equipo: pídalo por su artículo, sin código.");
            }
            if (l.getCantidad() == null || l.getCantidad().signum() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La cantidad de '" + codpro + "' debe ser mayor a 0.");
            }
            if (l.getCantidad().compareTo(stockDe(p)) > 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, surte.getNombre() + " solo tiene " + stockDe(p).stripTrailingZeros().toPlainString()
                        + " de '" + codpro + "'; no se pueden pedir " + l.getCantidad().stripTrailingZeros().toPlainString() + ".");
            }
            detalleRepository.save(TraspasoDetalle.builder().traspaso(solicitud).codpro(codpro).cantidad(l.getCantidad()).build());
        }
    }

    /**
     * Quien pidió corrige su solicitud mientras la otra tienda no la haya aceptado ni rechazado: cambia lo que pide (productos y
     * cantidades) o a quién se lo pide. Vuelve a quedar como nueva para quien surte, que recibe un aviso.
     */
    @Transactional
    public TraspasoResponseDto editarSolicitud(Integer id, SolicitudRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        Traspaso s = obtenerActivo(id);
        if (s.getTipo() != TIPO_SOLICITUD) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El traspaso " + id + " es un envío: solo se edita una solicitud.");
        }
        validarOpera(usuario, s.getTiendaOrigen().getCodti());
        if (s.getEstado() != ENVIADO && s.getEstado() != LEIDO) {
            if (!esAdministrador(usuario)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "La solicitud " + id + " ya fue resuelta: ya no se puede editar.");
            }
            s = reabrirSolicitud(s, usuario, username);   // un administrador la reinicia: se revierte lo que ya se movió y vuelve a quedar nueva
        }
        Tienda surte = tienda(dto.getCodtiDestino());
        validarDistintas(s.getTiendaOrigen(), surte);

        detalleRepository.deleteAll(detalleRepository.findByTraspaso_IdtraspasoOrderByIddetalle(id));
        detalleRepository.flush();
        cargarLineasDeSolicitud(s, surte, dto.getLineas());
        s.setTiendaDestino(surte);
        s.setEstado(ENVIADO);
        s.setUsuarioValida(null);
        Traspaso guardada = traspasoRepository.save(s);
        notificacionService.notificarTienda(surte.getCodti(), "TRASPASO_SOLICITUD",
                s.getTiendaOrigen().getNombre() + " corrigió su solicitud de mercancía (traspaso #" + folioDe(guardada) + ")",
                "#/traspaso/" + guardada.getIdtraspaso());
        return toDto(guardada);
    }

    // ── Administrador: reabrir un traspaso ya resuelto ───────────────────────

    private boolean esAdministrador(Usuario u) {
        return u.getRol() == Rol.ROOT || u.getRol() == Rol.ADMIN;
    }

    /**
     * Un administrador reabre un traspaso aunque ya se haya completado: se revierte el movimiento de mercancía (el envío queda
     * anulado y lo que llegó vuelve a la tienda origen) y, si venía de una solicitud, esta vuelve a quedar como nueva para
     * editarla (cambiar la tienda, agregar o quitar productos) y que se acepte otra vez. Un envío sin solicitud solo se anula:
     * después se crea uno nuevo.
     *
     * <p>Solo se revierte lo que todavía está donde llegó: si la tienda destino ya vendió o movió algo de lo recibido, no se puede
     * y se dice qué fue. Un envío recibido con faltantes pendientes primero se resuelve.
     */
    @Transactional
    public TraspasoResponseDto reabrir(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        if (!esAdministrador(usuario)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo un administrador puede reabrir un traspaso.");
        }
        Traspaso t = obtenerActivo(id);
        if (t.getTipo() == TIPO_SOLICITUD) return toDto(reabrirSolicitud(t, usuario, username));
        Traspaso solicitud = t.getIdtraspasoRef() != null ? traspasoRepository.findById(t.getIdtraspasoRef()).orElse(null) : null;
        if (solicitud != null) return toDto(reabrirSolicitud(solicitud, usuario, username));
        revertirEnvio(t, usuario, username, "Se reabrió el traspaso");
        return toDto(t);
    }

    /**
     * Un administrador cancela un traspaso en cualquier estado: se deshace lo que se haya movido y quedan anulados tanto el envío
     * como la solicitud de la que salió, si la hay. No se vuelve a atender; para eso está reabrir.
     */
    @Transactional
    public TraspasoResponseDto cancelar(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        if (!esAdministrador(usuario)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo un administrador puede cancelar un traspaso en este estado.");
        }
        Traspaso t = obtenerActivo(id);
        Traspaso solicitud = t.getTipo() == TIPO_SOLICITUD ? t
                : t.getIdtraspasoRef() == null ? null : traspasoRepository.findById(t.getIdtraspasoRef()).orElse(null);
        Traspaso envio = t.getTipo() == TIPO_ENVIO ? t
                : traspasoRepository.findFirstByIdtraspasoRefAndTipoAndActivoTrue(t.getIdtraspaso(), TIPO_ENVIO).orElse(null);

        if (envio != null) revertirEnvio(envio, usuario, username, "Se canceló el traspaso");
        if (solicitud != null && Boolean.TRUE.equals(solicitud.getActivo())) {
            solicitud.setActivo(false);
            traspasoRepository.save(solicitud);
        }
        for (Integer codti : new LinkedHashSet<>(List.of(t.getTiendaOrigen().getCodti(), t.getTiendaDestino().getCodti()))) {
            notificacionService.notificarTienda(codti, "TRASPASO_ENVIO",
                    "Se canceló el traspaso #" + folioDe(t) + " (" + t.getTiendaOrigen().getNombre() + " → " + t.getTiendaDestino().getNombre() + ")",
                    "#/traspaso/" + t.getIdtraspaso());
        }
        return toDto(t);
    }

    /**
     * Un administrador corrige un envío que no salió de una solicitud (a quién va, productos y cantidades) en un solo paso:
     * se regresa la mercancía a la tienda origen y se vuelve a enviar como quedó, que la destino tiene que recibir. Conserva
     * su número, salvo que se haya recibido con faltantes: ese queda anulado con su historial y el corregido lleva uno nuevo.
     */
    @Transactional
    public TraspasoResponseDto editarEnvio(Integer id, EnvioRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        if (!esAdministrador(usuario)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo un administrador puede editar un envío ya creado.");
        }
        Traspaso t = obtenerActivo(id);
        if (t.getTipo() != TIPO_ENVIO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El traspaso " + id + " es una solicitud, no un envío.");
        }
        if (t.getIdtraspasoRef() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Este envío salió de una solicitud: edite la solicitud.");
        }
        Tienda origen = t.getTiendaOrigen();
        Tienda anterior = t.getTiendaDestino();
        Tienda destino = tienda(dto.getCodtiDestino());
        validarDistintas(origen, destino);
        boolean conHistorial = Boolean.TRUE.equals(t.getConFaltantes());

        revertirEnvio(t, usuario, username, "Se reabrió el traspaso");
        if (!anterior.getCodti().equals(destino.getCodti())) {
            notificacionService.notificarTienda(anterior.getCodti(), "TRASPASO_ENVIO",
                    "El envío de " + origen.getNombre() + " (traspaso #" + folioDe(t) + ") se corrigió y ya no es para tu tienda",
                    "#/traspaso/" + t.getIdtraspaso());
        }
        if (conHistorial) return toDto(despachar(origen, destino, usuario, lineasDe(dto), null));

        detalleRepository.deleteAll(detalleRepository.findByTraspaso_IdtraspasoOrderByIddetalle(id));
        detalleRepository.flush();
        t.setActivo(true);
        t.setEstado(ENVIADO);
        t.setTiendaDestino(destino);
        t.setUsuarioValida(null);
        t.setComentarioRecepcion(null);
        Traspaso guardado = traspasoRepository.save(t);
        cargarEnvio(guardado, lineasDe(dto));
        return toDto(guardado);
    }

    private List<LineaDespacho> lineasDe(EnvioRequestDto dto) {
        return dto.getLineas().stream()
                .map(l -> new LineaDespacho(sinCodigo(l.getCodpro()) ? null : l.getCodpro().trim(), l.getCantidad(), l.getImeis()))
                .collect(Collectors.toList());
    }

    /** Deja la solicitud como nueva; si ya había generado un envío, lo revierte. Devuelve la solicitud ya guardada. */
    private Traspaso reabrirSolicitud(Traspaso s, Usuario usuario, String username) {
        traspasoRepository.findFirstByIdtraspasoRefAndTipoAndActivoTrue(s.getIdtraspaso(), TIPO_ENVIO)
                .ifPresent(envio -> revertirEnvio(envio, usuario, username, "Se reabrió el traspaso"));
        s.setEstado(ENVIADO);
        s.setUsuarioValida(null);
        s.setMotivoRechazo(null);
        Traspaso guardada = traspasoRepository.save(s);
        notificacionService.notificarTienda(guardada.getTiendaDestino().getCodti(), "TRASPASO_SOLICITUD",
                "Se reabrió la solicitud de " + guardada.getTiendaOrigen().getNombre() + " (traspaso #" + folioDe(guardada) + "): vuelve a estar por atender",
                "#/traspaso/" + guardada.getIdtraspaso());
        return guardada;
    }

    /**
     * Anula un envío y regresa la mercancía a la tienda origen, esté en camino o ya recibido. Con faltantes: del destino sale
     * lo que sí llegó, al origen vuelve además lo que seguía sin resolver, y lo que se dio de baja sigue perdido.
     */
    private void revertirEnvio(Traspaso envio, Usuario usuario, String username, String motivo) {
        if (envio.getEstado() == ENVIADO) {   // en camino: es lo mismo que anularlo
            anular(envio.getIdtraspaso(), username);
            return;
        }
        List<TraspasoDetalle> detalles = detalleRepository.findByTraspaso_IdtraspasoOrderByIddetalle(envio.getIdtraspaso());
        Tienda origen = envio.getTiendaOrigen();
        Tienda destino = envio.getTiendaDestino();

        // Primero se comprueba que todo lo que llegó siga ahí; si algo ya se vendió o se movió, no se toca nada
        List<String> problemas = new ArrayList<>();
        Map<String, BigDecimal> llegaronPorCodigo = new LinkedHashMap<>();
        for (TraspasoDetalle d : detalles) {
            if (llegoDe(d).signum() <= 0) continue;
            if (d.getImei() != null) {
                ProductoImei pi = imeiDe(d);
                boolean sigue = IMEI_DISPONIBLE.equals(pi.getEstado()) && pi.getTienda() != null && destino.getCodti().equals(pi.getTienda().getCodti());
                if (!sigue) problemas.add("el equipo " + d.getImei() + " ya no está disponible en " + destino.getNombre() + " (estado: " + pi.getEstado() + ")");
            } else {
                llegaronPorCodigo.merge(d.getCodpro(), llegoDe(d), BigDecimal::add);
            }
        }
        llegaronPorCodigo.forEach((codpro, llegaron) -> {
            Producto enDestino = productoRepository.findByCodproAndTienda_Codti(codpro, destino.getCodti()).orElse(null);
            BigDecimal hay = enDestino == null ? BigDecimal.ZERO : stockDe(enDestino);
            if (hay.compareTo(llegaron) < 0) {
                problemas.add(codpro + ": llegaron " + llegaron.stripTrailingZeros().toPlainString() + " y " + destino.getNombre()
                        + " solo tiene " + hay.stripTrailingZeros().toPlainString());
            }
        });
        if (!problemas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "No se puede deshacer: " + String.join("; ", problemas) + ". " + destino.getNombre() + " ya usó parte de lo que recibió.");
        }

        String ref = "Traspaso #" + folioDe(envio);
        for (TraspasoDetalle d : detalles) {
            BigDecimal llego = llegoDe(d);
            BigDecimal sinResolver = pendienteDe(d);
            if (d.getImei() != null) {
                if (llego.signum() <= 0 && sinResolver.signum() <= 0) continue;   // ya regresó al origen o se dio de baja
                ProductoImei pi = imeiDe(d);
                if (llego.signum() > 0) movimientoInventarioService.registrarEquipo(pi, -1, "TRASPASO_REVERSA", motivo, ref);
                pi.setTienda(origen);
                pi.setEstado(IMEI_DISPONIBLE);
                productoImeiRepository.save(pi);
                movimientoInventarioService.registrarEquipo(pi, +1, "TRASPASO_REVERSA", motivo, ref);
                continue;
            }
            if (llego.signum() > 0) {
                Producto enDestino = productoDe(d.getCodpro(), destino.getCodti(), "la tienda destino");
                BigDecimal antesDestino = stockDe(enDestino);
                enDestino.setStock(antesDestino.subtract(llego));
                productoRepository.save(enDestino);
                movimientoInventarioService.registrar(enDestino, antesDestino, "TRASPASO_REVERSA", motivo, ref);
            }
            BigDecimal vuelve = llego.add(sinResolver);
            if (vuelve.signum() > 0) {
                Producto enOrigen = productoDe(d.getCodpro(), origen.getCodti(), "la tienda origen");
                BigDecimal antesOrigen = stockDe(enOrigen);
                enOrigen.setStock(antesOrigen.add(vuelve));
                productoRepository.save(enOrigen);
                movimientoInventarioService.registrar(enOrigen, antesOrigen, "TRASPASO_REVERSA", motivo, ref);
            }
        }
        envio.setActivo(false);
        traspasoRepository.save(envio);
    }

    /** Lo que de verdad entró a la tienda destino de un renglón de un envío ya recibido. */
    private BigDecimal llegoDe(TraspasoDetalle d) {
        return d.getCantidadRecibida() != null ? d.getCantidadRecibida() : d.getCantidad();
    }

    // ── Envío: recibir / anular ──────────────────────────────────────────────

    /** Recibe el envío completo. */
    @Transactional
    public TraspasoResponseDto recibir(Integer id, String username) {
        return recibir(id, null, username);
    }

    /**
     * La tienda destino confirma la recepción física: lo que llegó pasa a su inventario. Lo que no llegó (dicho en
     * {@code dto.faltantes}) queda como faltante por resolver: sigue descontado del origen, las unidades quedan FALTANTE y
     * se resuelve después (llegó tarde, regresó al origen o se da de baja).
     */
    @Transactional
    public TraspasoResponseDto recibir(Integer id, RecepcionRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        Traspaso t = obtenerActivo(id);
        if (t.getTipo() != TIPO_ENVIO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Solo se recibe un envío; una solicitud se acepta o se rechaza.");
        }
        validarOpera(usuario, t.getTiendaDestino().getCodti());
        if (t.getEstado() != ENVIADO) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El envío " + id + " ya fue recibido.");
        }

        List<TraspasoDetalle> detalles = detalleRepository.findByTraspaso_IdtraspasoOrderByIddetalle(id);
        Map<Integer, BigDecimal> faltaPorDetalle = faltantesDeLaRecepcion(detalles, dto);
        boolean hayFaltantes = !faltaPorDetalle.isEmpty();
        String comentario = dto == null || dto.getComentario() == null ? "" : dto.getComentario().trim();
        if (hayFaltantes && comentario.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique en el comentario qué pasó con lo que no llegó.");
        }
        BigDecimal totalEnviado = detalles.stream().map(TraspasoDetalle::getCantidad).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalFalta = faltaPorDetalle.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (totalFalta.compareTo(totalEnviado) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "No llegó nada del envío: si no se va a recibir, anúlelo desde la tienda origen.");
        }

        Map<Integer, Producto> destinoPorOrigen = new LinkedHashMap<>();
        for (TraspasoDetalle d : detalles) {
            BigDecimal falta = faltaPorDetalle.getOrDefault(d.getIddetalle(), BigDecimal.ZERO);
            BigDecimal llego = d.getCantidad().subtract(falta);
            d.setCantidadRecibida(llego);
            detalleRepository.save(d);

            if (falta.signum() > 0) {
                registrarMov(d, ACCION_REPORTADO, falta, usuario, comentario);
            }
            if (d.getImei() != null) {   // un equipo: la unidad cambia de sucursal
                ProductoImei pi = imeiDe(d);
                if (llego.signum() > 0) {
                    pi.setTienda(t.getTiendaDestino());
                    pi.setEstado(IMEI_DISPONIBLE);
                    productoImeiRepository.save(pi);
                    movimientoInventarioService.registrarEquipo(pi, +1, "TRASPASO_ENTRADA", null, "Traspaso #" + folioDe(t));
                } else {
                    pi.setEstado(IMEI_FALTANTE);
                    productoImeiRepository.save(pi);
                }
                continue;
            }
            Producto enOrigen = productoDe(d.getCodpro(), t.getTiendaOrigen().getCodti(), "la tienda origen");
            if (llego.signum() > 0) {
                Producto enDestino = destinoPorOrigen.computeIfAbsent(enOrigen.getIdproducto(),
                        k -> productoEnDestino(enOrigen, t.getTiendaDestino()));
                BigDecimal antes = stockDe(enDestino);
                enDestino.setStock(antes.add(llego));
                movimientoInventarioService.registrar(enDestino, antes, "TRASPASO_ENTRADA", null, "Traspaso #" + folioDe(t));
            }
        }
        destinoPorOrigen.values().forEach(productoRepository::save);

        t.setEstado(RECIBIDO);
        t.setUsuarioValida(usuario);
        t.setConFaltantes(hayFaltantes);
        t.setComentarioRecepcion(comentario.isEmpty() ? null : comentario);
        return toDto(traspasoRepository.save(t));
    }

    /** Traduce lo que reportó la tienda (por código, cantidad o IMEI) a lo que falta de cada renglón. */
    private Map<Integer, BigDecimal> faltantesDeLaRecepcion(List<TraspasoDetalle> detalles, RecepcionRequestDto dto) {
        Map<Integer, BigDecimal> falta = new LinkedHashMap<>();
        if (dto == null || dto.getFaltantes() == null) return falta;
        Set<String> imeisYaReportados = new HashSet<>();
        for (RecepcionRequestDto.FaltanteDto f : dto.getFaltantes()) {
            String codpro = f.getCodpro() == null ? "" : f.getCodpro().trim();
            if (f.getImeis() != null && !f.getImeis().isEmpty()) {   // equipos: se reportan por IMEI
                for (String crudo : f.getImeis()) {
                    String imei = crudo == null ? "" : crudo.trim().toUpperCase();
                    TraspasoDetalle d = detalles.stream().filter(x -> imei.equals(x.getImei())).findFirst()
                            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                    "El IMEI '" + crudo + "' no viene en el envío."));
                    if (!imeisYaReportados.add(imei)) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El IMEI '" + imei + "' está repetido.");
                    }
                    falta.put(d.getIddetalle(), d.getCantidad());
                }
            } else {
                List<TraspasoDetalle> delProducto = detalles.stream().filter(d -> codpro.equals(d.getCodpro())).toList();
                if (delProducto.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "El producto '" + codpro + "' no está en el envío (un equipo se reporta por sus IMEI).");
                }
                if (delProducto.get(0).getImei() != null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique los IMEI que no llegaron de '" + codpro + "'.");
                }
                if (f.getCantidad() == null || f.getCantidad().signum() <= 0) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique la cantidad que no llegó de '" + codpro + "'.");
                }
                BigDecimal restante = f.getCantidad();
                for (TraspasoDetalle d : delProducto) {
                    BigDecimal yaFalta = falta.getOrDefault(d.getIddetalle(), BigDecimal.ZERO);
                    BigDecimal toma = restante.min(d.getCantidad().subtract(yaFalta));
                    if (toma.signum() > 0) {
                        falta.put(d.getIddetalle(), yaFalta.add(toma));
                        restante = restante.subtract(toma);
                    }
                }
                if (restante.signum() > 0) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Lo que no llegó de '" + codpro + "' es más de lo que se envió.");
                }
            }
        }
        return falta;
    }

    // ── Faltantes: resolver / consultar ──────────────────────────────────────

    /**
     * Resuelve (total o parcialmente) lo que faltó en un envío recibido:
     *  RECIBIDO_TARDE — llegó después; entra al inventario del destino (lo confirma el destino);
     *  REINTEGRADO_ORIGEN — nunca salió; regresa al inventario del origen (lo confirma el origen);
     *  BAJA — se perdió o se dañó; solo ROOT o ADMIN, con nota.
     */
    @Transactional
    public FaltanteResponseDto resolverFaltante(Integer iddetalle, ResolverFaltanteRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        TraspasoDetalle d = detalleRepository.findById(iddetalle)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Renglón no encontrado: " + iddetalle));
        Traspaso t = d.getTraspaso();
        BigDecimal pendiente = pendienteDe(d);
        if (t.getTipo() != TIPO_ENVIO || !Boolean.TRUE.equals(t.getActivo()) || pendiente.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este renglón no tiene faltantes por resolver.");
        }
        String accion = dto.getAccion() == null ? "" : dto.getAccion().trim().toUpperCase();
        BigDecimal cantidad = dto.getCantidad() != null ? dto.getCantidad() : pendiente;
        if (cantidad.signum() <= 0 || cantidad.compareTo(pendiente) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La cantidad debe ser mayor a 0 y no exceder lo pendiente (" + pendiente + ").");
        }
        if (d.getImei() != null && cantidad.compareTo(d.getCantidad()) != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Un equipo se resuelve completo (1 unidad).");
        }
        String nota = dto.getNota() == null ? null : dto.getNota().trim();
        boolean esUnidad = d.getImei() != null;
        Producto enOrigen = esUnidad ? null : productoDe(d.getCodpro(), t.getTiendaOrigen().getCodti(), "la tienda origen");

        switch (accion) {
            case ACCION_TARDE -> {
                validarOpera(usuario, t.getTiendaDestino().getCodti());
                if (esUnidad) {
                    ProductoImei pi = imeiDe(d);
                    pi.setTienda(t.getTiendaDestino());
                    pi.setEstado(IMEI_DISPONIBLE);
                    productoImeiRepository.save(pi);
                    movimientoInventarioService.registrarEquipo(pi, +1, "TRASPASO_FALTANTE", "Llegó tarde. " + (nota == null ? "" : nota), "Traspaso #" + folioDe(t));
                } else {
                    Producto enDestino = productoEnDestino(enOrigen, t.getTiendaDestino());
                    BigDecimal antes = stockDe(enDestino);
                    enDestino.setStock(antes.add(cantidad));
                    productoRepository.save(enDestino);
                    movimientoInventarioService.registrar(enDestino, antes, "TRASPASO_FALTANTE", "Llegó tarde. " + (nota == null ? "" : nota), "Traspaso #" + folioDe(t));
                }
                d.setCantidadRecibida(d.getCantidadRecibida().add(cantidad));
            }
            case ACCION_REINTEGRO -> {
                validarOpera(usuario, t.getTiendaOrigen().getCodti());
                if (esUnidad) {
                    ProductoImei pi = imeiDe(d);
                    pi.setEstado(IMEI_DISPONIBLE);
                    productoImeiRepository.save(pi);
                    movimientoInventarioService.registrarEquipo(pi, +1, "TRASPASO_FALTANTE", "Regresó al origen. " + (nota == null ? "" : nota), "Traspaso #" + folioDe(t));
                } else {
                    BigDecimal antes = stockDe(enOrigen);
                    enOrigen.setStock(antes.add(cantidad));
                    productoRepository.save(enOrigen);
                    movimientoInventarioService.registrar(enOrigen, antes, "TRASPASO_FALTANTE", "Regresó al origen. " + (nota == null ? "" : nota), "Traspaso #" + folioDe(t));
                }
                d.setCantidadReintegrada(d.getCantidadReintegrada().add(cantidad));
            }
            case ACCION_BAJA -> {
                if (usuario.getRol() != Rol.ROOT && usuario.getRol() != Rol.ADMIN) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo un administrador puede dar de baja un faltante.");
                }
                if (nota == null || nota.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique en la nota el motivo de la baja.");
                }
                d.setCantidadBaja(d.getCantidadBaja().add(cantidad));
                if (d.getImei() != null) {
                    ProductoImei pi = imeiDe(d);
                    pi.setEstado(IMEI_DE_BAJA);
                    productoImeiRepository.save(pi);
                }
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Acción no válida. Use RECIBIDO_TARDE, REINTEGRADO_ORIGEN o BAJA.");
        }
        detalleRepository.save(d);
        registrarMov(d, accion, cantidad, usuario, nota);
        return toFaltanteDto(d);
    }

    /** Faltantes sin resolver. Un administrador ve todas las tiendas (o una); un encargado, solo los de la suya. */
    @Transactional(readOnly = true)
    public List<FaltanteResponseDto> listarFaltantes(Integer codti, String username) {
        Usuario usuario = usuarioPorUsername(username);
        boolean admin = usuario.getRol() == Rol.ROOT || usuario.getRol() == Rol.ADMIN;
        Integer filtro = codti;
        if (!admin) {
            Integer suya = usuario.getTienda() != null ? usuario.getTienda().getCodti() : null;
            if (suya == null || (codti != null && !codti.equals(suya))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No tiene acceso a los faltantes de otras tiendas.");
            }
            filtro = suya;
        }
        return detalleRepository.faltantesPendientes(filtro).stream().map(this::toFaltanteDto).collect(Collectors.toList());
    }

    /** Lo que sigue sin resolverse de un renglón (0 si el envío se recibió completo). */
    private BigDecimal pendienteDe(TraspasoDetalle d) {
        if (d.getCantidadRecibida() == null || !Boolean.TRUE.equals(d.getTraspaso().getConFaltantes())) return BigDecimal.ZERO;
        return d.getCantidad().subtract(d.getCantidadRecibida()).subtract(d.getCantidadBaja()).subtract(d.getCantidadReintegrada());
    }

    private ProductoImei imeiDe(TraspasoDetalle d) {
        return productoImeiRepository.findByImei(d.getImei())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "La unidad '" + d.getImei() + "' del envío ya no existe."));
    }

    private void registrarMov(TraspasoDetalle d, String accion, BigDecimal cantidad, Usuario usuario, String nota) {
        faltanteMovRepository.save(TraspasoFaltanteMov.builder()
                .detalle(d).accion(accion).cantidad(cantidad).usuario(usuario)
                .nota(nota == null || nota.isEmpty() ? null : nota).build());
    }

    private FaltanteResponseDto toFaltanteDto(TraspasoDetalle d) {
        Traspaso t = d.getTraspaso();
        String nombre;
        if (d.getImei() != null) {
            nombre = productoImeiRepository.findByImei(d.getImei()).map(u -> u.getProductoMaster().getNombreBase()).orElse(null);
        } else {
            nombre = productoRepository.findByCodproAndTienda_Codti(d.getCodpro(), t.getTiendaOrigen().getCodti())
                    .map(x -> x.getProductoMaster().getNombreBase()).orElse(null);
        }
        return FaltanteResponseDto.builder()
                .iddetalle(d.getIddetalle()).idtraspaso(t.getIdtraspaso()).folio(folioDe(t))
                .codtiOrigen(t.getTiendaOrigen().getCodti()).nombreTiendaOrigen(t.getTiendaOrigen().getNombre())
                .codtiDestino(t.getTiendaDestino().getCodti()).nombreTiendaDestino(t.getTiendaDestino().getNombre())
                .codpro(d.getCodpro())
                .nombreProducto(nombre)
                .imei(d.getImei())
                .cantidadEnviada(d.getCantidad()).cantidadRecibida(d.getCantidadRecibida())
                .cantidadBaja(d.getCantidadBaja()).cantidadReintegrada(d.getCantidadReintegrada())
                .pendiente(pendienteDe(d))
                .comentarioRecepcion(t.getComentarioRecepcion())
                .historial(faltanteMovRepository.findByDetalle_IddetalleOrderByIdmov(d.getIddetalle()).stream()
                        .map(m -> FaltanteResponseDto.MovimientoDto.builder().accion(m.getAccion()).cantidad(m.getCantidad())
                                .usuario(m.getUsuario().getNombreCompleto()).nota(m.getNota()).fecha(m.getFecha()).build())
                        .collect(Collectors.toList()))
                .build();
    }

    /**
     * Anula un envío que aún no se recibió (el stock y las unidades regresan al origen) o una solicitud
     * que aún no se resuelve. Lo hace la tienda que lo creó.
     */
    @Transactional
    public TraspasoResponseDto anular(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        Traspaso t = traspasoRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Traspaso no encontrado: " + id));
        validarOpera(usuario, t.getTiendaOrigen().getCodti());
        if (!Boolean.TRUE.equals(t.getActivo())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El traspaso " + id + " ya está anulado.");
        }

        if (t.getTipo() == TIPO_ENVIO) {
            if (t.getEstado() != ENVIADO) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Un envío ya recibido no se puede anular.");
            }
            for (TraspasoDetalle d : detalleRepository.findByTraspaso_IdtraspasoOrderByIddetalle(id)) {
                if (d.getImei() != null) {
                    productoImeiRepository.findByImei(d.getImei()).ifPresent(pi -> {
                        if (IMEI_EN_TRANSITO.equals(pi.getEstado())) {
                            pi.setEstado(IMEI_DISPONIBLE);
                            productoImeiRepository.save(pi);
                            movimientoInventarioService.registrarEquipo(pi, +1, "TRASPASO_ANULADO", null, "Traspaso #" + folioDe(t));
                        }
                    });
                    continue;
                }
                Producto p = productoDe(d.getCodpro(), t.getTiendaOrigen().getCodti(), "la tienda origen");
                BigDecimal antes = stockDe(p);
                p.setStock(antes.add(d.getCantidad()));
                productoRepository.save(p);
                movimientoInventarioService.registrar(p, antes, "TRASPASO_ANULADO", null, "Traspaso #" + folioDe(t));
            }
        } else if (t.getEstado() != ENVIADO && t.getEstado() != LEIDO) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Una solicitud ya resuelta no se puede anular.");
        }

        t.setActivo(false);
        if (t.getTipo() == TIPO_ENVIO && t.getIdtraspasoRef() != null) {
            // sin esto la solicitud se quedaba como «Aceptada» sin nada en camino y ya no se podía volver a atender
            traspasoRepository.findById(t.getIdtraspasoRef())
                    .filter(s -> s.getEstado() == ACEPTADA && Boolean.TRUE.equals(s.getActivo()))
                    .ifPresent(s -> {
                        s.setEstado(ENVIADO);
                        s.setUsuarioValida(null);
                        traspasoRepository.save(s);
                    });
        }
        return toDto(traspasoRepository.save(t));
    }

    // ── Solicitud: leer / aceptar / rechazar ─────────────────────────────────

    /** La tienda que surte marca la solicitud como leída. */
    @Transactional
    public TraspasoResponseDto leer(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        Traspaso s = solicitudPendiente(id, usuario);
        if (s.getEstado() == ENVIADO) {
            s.setEstado(LEIDO);
            s.setUsuarioValida(usuario);
            s = traspasoRepository.save(s);
        }
        return toDto(s);
    }

    /** Acepta la solicitud: elige las unidades de los equipos, despacha el envío ligado y la cierra como Aceptada. */
    @Transactional
    public TraspasoResponseDto aceptar(Integer id, AceptarSolicitudRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        Traspaso s = solicitudPendiente(id, usuario);

        // un equipo pedido por IMEI son varios renglones de una unidad: se agrupan por artículo
        Map<String, List<TraspasoDetalle>> pedidos = new LinkedHashMap<>();
        for (TraspasoDetalle d : detalleRepository.findByTraspaso_IdtraspasoOrderByIddetalle(id))
            pedidos.computeIfAbsent(claveDe(d), k -> new ArrayList<>()).add(d);
        Map<String, List<String>> elegidas = new HashMap<>();
        if (dto != null && dto.getEquipos() != null) {
            for (AceptarSolicitudRequestDto.UnidadesElegidasDto e : dto.getEquipos()) {
                String clave = !sinCodigo(e.getCodpro()) ? e.getCodpro().trim()
                        : (e.getIdprodmaster() != null ? "M" + e.getIdprodmaster() : "");
                elegidas.put(clave, e.getImeis() == null ? List.of() : e.getImeis());
            }
        }
        for (String clave : elegidas.keySet()) {
            if (!pedidos.containsKey(clave)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'" + clave + "' no está en la solicitud.");
            }
        }

        List<LineaDespacho> lineas = new ArrayList<>();
        for (Map.Entry<String, List<TraspasoDetalle>> e : pedidos.entrySet()) {
            TraspasoDetalle d = e.getValue().get(0);
            BigDecimal total = e.getValue().stream().map(TraspasoDetalle::getCantidad).reduce(BigDecimal.ZERO, BigDecimal::add);
            List<String> imeis = elegidas.getOrDefault(e.getKey(), List.of());
            if (d.getCodpro() == null && imeis.isEmpty()) {
                // si se pidieron unidades concretas, esas viajan salvo que quien surte elija otras
                imeis = e.getValue().stream().map(TraspasoDetalle::getImei).filter(Objects::nonNull).collect(Collectors.toList());
            }
            if (d.getCodpro() == null && imeis.size() != total.intValue()) {
                String nombre = d.getProductoMaster() != null ? d.getProductoMaster().getNombreBase() : "el equipo";
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Elija los " + total.intValue() + " IMEI que envía de '" + nombre + "'.");
            }
            lineas.add(new LineaDespacho(d.getCodpro(), total, imeis));
        }
        // quien surte (destino de la solicitud) es el origen del envío, y quien pidió (origen) lo recibe
        Traspaso envio = despachar(s.getTiendaDestino(), s.getTiendaOrigen(), usuario, lineas, s.getIdtraspaso());

        s.setEstado(ACEPTADA);
        s.setUsuarioValida(usuario);
        traspasoRepository.save(s);
        return toDto(envio);
    }

    @Transactional
    public TraspasoResponseDto rechazar(Integer id, RechazoRequestDto dto, String username) {
        Usuario usuario = usuarioPorUsername(username);
        Traspaso s = solicitudPendiente(id, usuario);
        s.setEstado(RECHAZADA);
        s.setUsuarioValida(usuario);
        s.setMotivoRechazo(dto.getMotivo().trim());
        Traspaso guardada = traspasoRepository.save(s);
        notificacionService.notificarTienda(s.getTiendaOrigen().getCodti(), "TRASPASO_RECHAZO",
                s.getTiendaDestino().getNombre() + " rechazó tu solicitud (traspaso #" + s.getIdtraspaso() + "): " + s.getMotivoRechazo(),
                "#/traspaso/" + s.getIdtraspaso());
        return toDto(guardada);
    }

    // ── Consultas ────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public TraspasoResponseDto obtener(Integer id, String username) {
        Usuario usuario = usuarioPorUsername(username);
        Traspaso t = traspasoRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Traspaso no encontrado: " + id));
        if (!puedeOperar(usuario, t.getTiendaOrigen().getCodti()) && !puedeOperar(usuario, t.getTiendaDestino().getCodti())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No tiene acceso a los traspasos de otras tiendas.");
        }
        return toDto(t);
    }

    /** Traspasos que entran o salen de una tienda. */
    @Transactional(readOnly = true)
    public List<TraspasoResponseDto> listar(Integer codti, Byte tipo, Byte estado, boolean incluirAnulados, String username) {
        validarOpera(usuarioPorUsername(username), codti);
        return traspasoRepository.buscar(codti, tipo, estado, incluirAnulados).stream().map(this::toDto).collect(Collectors.toList());
    }

    /** Lo que la tienda tiene por atender: envíos por recibir y solicitudes por leer o resolver. */
    @Transactional(readOnly = true)
    public List<TraspasoResponseDto> pendientes(Integer codti, String username) {
        validarOpera(usuarioPorUsername(username), codti);
        return traspasoRepository.pendientesDeLaTienda(codti).stream().map(this::toDto).collect(Collectors.toList());
    }

    // ── Despacho (compartido por el envío directo y por aceptar una solicitud) ─

    private Traspaso despachar(Tienda origen, Tienda destino, Usuario usuario, List<LineaDespacho> lineas, Integer idRef) {
        Traspaso envio = traspasoRepository.save(Traspaso.builder()
                .tipo(TIPO_ENVIO).tiendaOrigen(origen).tiendaDestino(destino)
                .usuarioCrea(usuario).estado(ENVIADO).activo(true).idtraspasoRef(idRef).build());
        cargarEnvio(envio, lineas);
        return envio;
    }

    /** Saca del origen lo que va en el envío, lo anota como sus renglones y avisa a la tienda que lo va a recibir. */
    private void cargarEnvio(Traspaso envio, List<LineaDespacho> lineas) {
        Tienda origen = envio.getTiendaOrigen();
        Tienda destino = envio.getTiendaDestino();
        Set<String> imeisEnElEnvio = new HashSet<>();
        for (LineaDespacho l : lineas) {
            List<String> imeis = l.imeis() == null ? List.of() : l.imeis();

            if (sinCodigo(l.codpro())) {   // equipos: viaja cada unidad, con su IMEI
                if (imeis.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique los IMEI de los equipos que se envían.");
                }
                if (l.cantidad() != null && imeis.size() != enteroPositivo(l.cantidad(), "los equipos")) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Debe indicar exactamente " + l.cantidad().intValue() + " IMEI (uno por unidad).");
                }
                for (String crudo : imeis) {
                    String imei = crudo == null ? "" : crudo.trim().toUpperCase();
                    if (!imeisEnElEnvio.add(imei)) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El IMEI '" + imei + "' está repetido en el envío.");
                    }
                    ProductoImei pi = productoImeiRepository.findByImei(imei)
                            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "El IMEI '" + imei + "' no está registrado."));
                    if (pi.getTienda() == null || !pi.getTienda().getCodti().equals(origen.getCodti())) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El IMEI '" + imei + "' no está en la tienda origen.");
                    }
                    if (!IMEI_DISPONIBLE.equals(pi.getEstado())) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "El IMEI '" + imei + "' no está disponible (estado: " + pi.getEstado() + ").");
                    }
                    pi.setEstado(IMEI_EN_TRANSITO);
                    productoImeiRepository.save(pi);
                    detalleRepository.save(TraspasoDetalle.builder().traspaso(envio).productoMaster(pi.getProductoMaster())
                            .cantidad(BigDecimal.ONE).imei(imei).build());
                    movimientoInventarioService.registrarEquipo(pi, -1, "TRASPASO_SALIDA", null, "Traspaso #" + folioDe(envio));
                }
                continue;
            }

            Producto p = productoDe(l.codpro(), origen.getCodti(), "la tienda origen");
            TipoProducto tipo = p.getProductoMaster().getTipo();
            BigDecimal stock = stockDe(p);

            if (tipo == TipoProducto.SERVICIO) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Un servicio no se puede traspasar: '" + l.codpro() + "'.");
            }
            if (esEquipo(tipo)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "'" + p.getProductoMaster().getNombreBase() + "' es un equipo: envíelo por sus IMEI, sin código.");
            }
            if (!imeis.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'" + l.codpro() + "' es un accesorio: no lleva IMEI.");
            }
            if (l.cantidad() == null || l.cantidad().signum() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La cantidad de '" + l.codpro() + "' debe ser mayor a 0.");
            }
            detalleRepository.save(TraspasoDetalle.builder().traspaso(envio).codpro(l.codpro()).cantidad(l.cantidad()).build());

            BigDecimal cantidad = l.cantidad();
            if (stock.compareTo(cantidad) < 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Stock insuficiente de '" + l.codpro() + "' en la tienda origen. Disponible: " + stock + ", solicitado: " + cantidad);
            }
            p.setStock(stock.subtract(cantidad));
            productoRepository.save(p);
            movimientoInventarioService.registrar(p, stock, "TRASPASO_SALIDA", null, "Traspaso #" + folioDe(envio));
        }
        notificacionService.notificarTienda(destino.getCodti(), "TRASPASO_ENVIO",
                origen.getNombre() + (envio.getIdtraspasoRef() != null ? " aceptó tu solicitud y te envió mercancía" : " te envió mercancía")
                        + " (traspaso #" + folioDe(envio) + "): confírmala al recibirla",
                "#/traspaso/" + envio.getIdtraspaso());
    }

    /**
     * El producto de la tienda destino con el MISMO CÓDIGO que el del origen; si no lo tiene, se crea con los datos
     * del origen y ese mismo código. El código es la identidad del artículo (es el que trae la etiqueta pegada al
     * producto y el que se escanea en la venta), así que nunca se mezcla con otro código aunque sea el mismo modelo
     * y color, ni cambia al pasar de una sucursal a otra.
     */
    private Producto productoEnDestino(Producto enOrigen, Tienda destino) {
        return productoRepository.findByCodproAndTienda_Codti(enOrigen.getCodpro(), destino.getCodti())
                .map(p -> {
                    p.setActivo(true);   // si la tienda lo había dado de baja, vuelve a existir al llegar mercancía
                    return p;
                })
                .orElseGet(() -> productoRepository.save(Producto.builder()
                        .codpro(enOrigen.getCodpro())
                        .tienda(destino)
                        .productoMaster(enOrigen.getProductoMaster())
                        .magnitud(enOrigen.getMagnitud())
                        .color(enOrigen.getColor())
                        .proveedor(enOrigen.getProveedor())
                        .stock(BigDecimal.ZERO)
                        .stockMinimo(BigDecimal.ZERO)
                        .preciopro(enOrigen.getPreciopro())
                        .preciopub(enOrigen.getPreciopub())
                        .activo(true).publico(true).rezagado(false)
                        .build()));
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private Traspaso obtenerActivo(Integer id) {
        Traspaso t = traspasoRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Traspaso no encontrado: " + id));
        if (!Boolean.TRUE.equals(t.getActivo())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El traspaso " + id + " está anulado.");
        }
        return t;
    }

    /** Una solicitud activa, por leer o resolver, que la tienda que surte (el usuario) puede atender. */
    private Traspaso solicitudPendiente(Integer id, Usuario usuario) {
        Traspaso s = obtenerActivo(id);
        if (s.getTipo() != TIPO_SOLICITUD) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El traspaso " + id + " es un envío, no una solicitud.");
        }
        validarOpera(usuario, s.getTiendaDestino().getCodti());
        if (s.getEstado() != ENVIADO && s.getEstado() != LEIDO) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La solicitud " + id + " ya fue resuelta.");
        }
        return s;
    }

    private Producto productoDe(String codpro, Integer codti, String donde) {
        return productoRepository.findByCodproAndTienda_Codti(codpro, codti)
                .filter(p -> Boolean.TRUE.equals(p.getActivo()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El producto '" + codpro + "' no existe en " + donde + "."));
    }

    private BigDecimal stockDe(Producto p) {
        return p.getStock() != null ? p.getStock() : BigDecimal.ZERO;
    }

    /** Cantidad entera positiva (los equipos se cuentan por unidad). */
    private int enteroPositivo(BigDecimal cantidad, String codpro) {
        try {
            int n = cantidad.intValueExact();
            if (n > 0) return n;
        } catch (ArithmeticException ignorada) {
            // no es entera: cae al error de abajo
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La cantidad de '" + codpro + "' debe ser un número entero mayor a 0.");
    }

    private Tienda tienda(Integer codti) {
        return tiendaRepository.findById(codti)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tienda no encontrada: " + codti));
    }

    /** La tienda con la que actúa el usuario: la indicada o, si se omite, la suya. Debe poder operarla. */
    private Tienda tiendaQueOpera(Integer codtiSolicitado, Usuario usuario, String rol) {
        Integer codti = codtiSolicitado != null ? codtiSolicitado
                : (usuario.getTienda() != null ? usuario.getTienda().getCodti() : null);
        if (codti == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique la tienda " + rol + ".");
        }
        validarOpera(usuario, codti);
        return tienda(codti);
    }

    private void validarDistintas(Tienda a, Tienda b) {
        if (a.getCodti().equals(b.getCodti())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La tienda origen y la destino no pueden ser la misma.");
        }
    }

    private Usuario usuarioPorUsername(String username) {
        return usuarioRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario autenticado no encontrado"));
    }

    /** ROOT/ADMIN operan cualquier tienda; un encargado, solo la suya. */
    /**
     * Los administradores operan cualquier tienda; un encargado de tienda, la suya; y el técnico encargado, el taller al que pertenece
     * (para pedir y recibir refacciones). Un técnico que no es el encargado no opera traspasos.
     */
    private boolean puedeOperar(Usuario u, Integer codti) {
        if (u.getRol() == Rol.ROOT || u.getRol() == Rol.ADMIN) return true;
        boolean encargadoDeSuTienda = u.getRol() == Rol.ENCARGADO_TIENDA
                || (u.getRol() == Rol.TECNICO && Boolean.TRUE.equals(u.getTecnicoEncargado()));
        return encargadoDeSuTienda && u.getTienda() != null && u.getTienda().getCodti().equals(codti);
    }

    private void validarOpera(Usuario u, Integer codti) {
        if (!puedeOperar(u, codti)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No tiene permiso para operar traspasos de la tienda " + codti + ".");
        }
    }

    // ── Mapeo ────────────────────────────────────────────────────────────────

    private TraspasoResponseDto toDto(Traspaso t) {
        // El código de cada renglón es de la tienda que tiene el producto: el origen en un envío, el destino en una solicitud.
        Integer tiendaDelProducto = t.getTipo() == TIPO_ENVIO ? t.getTiendaOrigen().getCodti() : t.getTiendaDestino().getCodti();

        Map<String, TraspasoLineaResponseDto> lineas = new LinkedHashMap<>();
        Map<String, List<String>> imeisPorCodigo = new LinkedHashMap<>();
        Map<String, BigDecimal> cantidadPorCodigo = new LinkedHashMap<>();
        Map<String, BigDecimal> recibidaPorCodigo = new LinkedHashMap<>();
        Map<String, BigDecimal> pendientePorCodigo = new LinkedHashMap<>();
        Map<String, ProductoMaster> maestroPorClave = new HashMap<>();
        for (TraspasoDetalle d : detalleRepository.findByTraspaso_IdtraspasoOrderByIddetalle(t.getIdtraspaso())) {
            String clave = claveDe(d);
            if (d.getCodpro() == null && d.getProductoMaster() != null) maestroPorClave.put(clave, d.getProductoMaster());
            cantidadPorCodigo.merge(clave, d.getCantidad(), BigDecimal::add);
            if (t.getTipo() == TIPO_ENVIO && t.getEstado() == RECIBIDO) {
                BigDecimal recibida = d.getCantidadRecibida() != null ? d.getCantidadRecibida() : d.getCantidad();
                recibidaPorCodigo.merge(clave, recibida, BigDecimal::add);
                pendientePorCodigo.merge(clave, pendienteDe(d), BigDecimal::add);
            }
            if (d.getImei() != null) imeisPorCodigo.computeIfAbsent(clave, k -> new ArrayList<>()).add(d.getImei());
        }
        for (Map.Entry<String, BigDecimal> e : cantidadPorCodigo.entrySet()) {
            ProductoMaster equipo = maestroPorClave.get(e.getKey());
            Optional<Producto> p = equipo != null ? Optional.empty()
                    : productoRepository.findByCodproAndTienda_Codti(e.getKey(), tiendaDelProducto);
            lineas.put(e.getKey(), TraspasoLineaResponseDto.builder()
                    .codpro(equipo != null ? null : e.getKey())
                    .idprodmaster(equipo != null ? equipo.getIdprodmaster() : null)
                    .nombreProducto(equipo != null ? equipo.getNombreBase() : p.map(x -> x.getProductoMaster().getNombreBase()).orElse(null))
                    .modelo(equipo != null ? modeloDe(equipo) : p.map(x -> modeloDe(x.getProductoMaster())).orElse(null))
                    .tipoProducto(equipo != null ? equipo.getTipo().name() : p.map(x -> x.getProductoMaster().getTipo().name()).orElse(null))
                    .cantidad(e.getValue())
                    .imeis(imeisPorCodigo.get(e.getKey()))
                    .cantidadRecibida(recibidaPorCodigo.get(e.getKey()))
                    .faltantePendiente(pendientePorCodigo.get(e.getKey()))
                    .build());
        }

        return TraspasoResponseDto.builder()
                .idtraspaso(t.getIdtraspaso())
                .folio(folioDe(t))
                .tipo(t.getTipo())
                .tipoDisplay(t.getTipo() == TIPO_ENVIO ? "Envío" : "Solicitud")
                .codtiOrigen(t.getTiendaOrigen().getCodti())
                .nombreTiendaOrigen(t.getTiendaOrigen().getNombre())
                .codtiDestino(t.getTiendaDestino().getCodti())
                .nombreTiendaDestino(t.getTiendaDestino().getNombre())
                .idusuarioCrea(t.getUsuarioCrea().getIdusuario())
                .nombreCrea(t.getUsuarioCrea().getNombreCompleto())
                .idusuarioValida(t.getUsuarioValida() != null ? t.getUsuarioValida().getIdusuario() : null)
                .nombreValida(t.getUsuarioValida() != null ? t.getUsuarioValida().getNombreCompleto() : null)
                .estado(t.getEstado())
                .estadoDisplay(Boolean.TRUE.equals(t.getActivo()) ? estadoDisplay(t.getEstado()) : "Anulado")
                .activo(t.getActivo())
                .idtraspasoRef(t.getIdtraspasoRef())
                .fechaCreacion(t.getFechaCreacion())
                .fechaActualizacion(t.getFechaActualizacion())
                .motivoRechazo(t.getMotivoRechazo())
                .conFaltantes(Boolean.TRUE.equals(t.getConFaltantes()))
                .comentarioRecepcion(t.getComentarioRecepcion())
                .lineas(ordenadas(lineas.values()))
                .build();
    }

    /** Juntos los del mismo modelo, en orden alfabético y, dentro de cada modelo, de mayor a menor cantidad. */
    static List<TraspasoLineaResponseDto> ordenadas(Collection<TraspasoLineaResponseDto> lineas) {
        Collator alfabetico = Collator.getInstance(Locale.forLanguageTag("es-MX"));
        alfabetico.setStrength(Collator.PRIMARY);
        List<TraspasoLineaResponseDto> orden = new ArrayList<>(lineas);
        orden.sort(Comparator.comparing((TraspasoLineaResponseDto l) -> Objects.toString(l.getModelo(), ""), alfabetico::compare)
                .thenComparing(TraspasoLineaResponseDto::getCantidad, Comparator.reverseOrder())
                .thenComparing(l -> Objects.toString(l.getNombreProducto(), ""), alfabetico::compare));
        return orden;
    }

    /** El nombre completo termina en el color (ver NombreArticulo): quitándolo queda el modelo. */
    static String modeloDe(ProductoMaster m) {
        String nombre = m.getNombreBase();
        String color = m.getColor() != null ? m.getColor().getNombre() : null;
        if (nombre == null || color == null || color.isBlank()) return nombre;
        nombre = nombre.trim();
        color = color.trim();
        int corte = nombre.length() - color.length();
        return corte > 0 && nombre.regionMatches(true, corte, color, 0, color.length()) && nombre.charAt(corte - 1) == ' '
                ? nombre.substring(0, corte).trim() : nombre;
    }

    /** El folio de un traspaso: el de la solicitud de la que viene (si la hubo) o el suyo. */
    static Integer folioDe(Traspaso t) {
        return t.getIdtraspasoRef() != null ? t.getIdtraspasoRef() : t.getIdtraspaso();
    }

    private String estadoDisplay(Byte estado) {
        return switch (estado) {
            case ENVIADO   -> "Enviado";
            case RECIBIDO  -> "Recibido";
            case LEIDO     -> "Leído";
            case ACEPTADA  -> "Aceptada";
            case RECHAZADA -> "Rechazada";
            default        -> "Desconocido";
        };
    }
}
