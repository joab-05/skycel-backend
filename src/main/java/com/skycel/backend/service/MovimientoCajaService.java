package com.skycel.backend.service;

import com.skycel.backend.domain.entity.CatMotivo;
import com.skycel.backend.domain.entity.Caja;
import com.skycel.backend.domain.entity.Compra;
import com.skycel.backend.domain.entity.CuentaPorCobrar;
import com.skycel.backend.domain.entity.EmpleadoPrestamo;
import com.skycel.backend.domain.entity.MovimientoCaja;
import com.skycel.backend.domain.entity.NominaDetalle;
import com.skycel.backend.domain.entity.OrdenServicio;
import com.skycel.backend.domain.entity.OrdenServicioAnticipo;
import com.skycel.backend.domain.entity.SesionCaja;
import com.skycel.backend.domain.entity.PagoCompra;
import com.skycel.backend.domain.entity.PagoCuenta;
import com.skycel.backend.domain.entity.Tienda;
import com.skycel.backend.domain.entity.Usuario;
import com.skycel.backend.domain.entity.Venta;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.dto.caja.MovimientoCajaRequestDto;
import com.skycel.backend.dto.caja.MovimientoCajaResponseDto;
import com.skycel.backend.dto.caja.SaldoCajaResponseDto;
import com.skycel.backend.repository.CajaRepository;
import com.skycel.backend.repository.CatMotivoRepository;
import com.skycel.backend.repository.MovimientoCajaRepository;
import com.skycel.backend.repository.SesionCajaRepository;
import com.skycel.backend.repository.UsuarioRepository;
import com.skycel.backend.security.SesionActual;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import static com.skycel.backend.service.MotivoCajaService.ABONO_CUENTA;
import static com.skycel.backend.service.MotivoCajaService.EFECTIVO_SUCURSAL;
import static com.skycel.backend.service.MotivoCajaService.RETIRO_CIERRE;
import static com.skycel.backend.service.MotivoCajaService.TRASLADO_BODEGA;
import static com.skycel.backend.service.MotivoCajaService.ANTICIPO_SERVICIO;
import static com.skycel.backend.service.MotivoCajaService.CANCELACION_VENTA;
import static com.skycel.backend.service.MotivoCajaService.DEVOLUCION_ANTICIPO;
import static com.skycel.backend.service.MotivoCajaService.DEVOLUCION_VENTA;
import static com.skycel.backend.service.MotivoCajaService.PAGO_PROVEEDOR;
import static com.skycel.backend.service.MotivoCajaService.PAGO_NOMINA;
import static com.skycel.backend.service.MotivoCajaService.PRESTAMO_EMPLEADO;
import static com.skycel.backend.service.MotivoCajaService.CAT_PERSONAL;
import static com.skycel.backend.service.MotivoCajaService.ENTRADA;
import static com.skycel.backend.service.MotivoCajaService.SALIDA;
import static com.skycel.backend.service.MotivoCajaService.VENTA;

/**
 * Movimientos de efectivo de las cajas.
 *  - Automáticos: una venta en efectivo registra una entrada; cancelarla registra la salida que la revierte.
 *  - Manuales: fondo inicial, gastos, retiros, etc., con observaciones libres.
 * El saldo de una caja es la suma de sus entradas menos la suma de sus salidas.
 */
@Service
@RequiredArgsConstructor
public class MovimientoCajaService {

    private final MovimientoCajaRepository movimientoCajaRepository;
    private final CajaRepository           cajaRepository;
    private final CatMotivoRepository      catMotivoRepository;
    private final UsuarioRepository        usuarioRepository;
    private final SesionActual             sesionActual;
    private final SesionCajaRepository     sesionCajaRepository;
    private final NotificacionService      notificacionService;

    /** Para vender o mover efectivo la caja debe estar abierta (turno iniciado con su fondo). */
    public void exigirCajaAbierta(Caja caja) {
        if (!sesionCajaRepository.existsByCaja_IdCajaAndEstado(caja.getIdCaja(), SesionCaja.ABIERTA)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La caja '" + caja.getNombreCaja() + "' está cerrada: ábrela con su fondo inicial para poder cobrar o mover efectivo.");
        }
    }

    /** Movimiento que registra la apertura o el cierre de un turno (fondo, ajuste o retiro). */
    @Transactional
    public MovimientoCaja registrarDeTurno(Caja caja, Usuario usuario, String nombreMotivo, BigDecimal monto, String observaciones) {
        return registrarDeTurno(caja, usuario, nombreMotivo, monto, observaciones, null);
    }

    /** {@code fecha} null = ahora; un turno abierto o cerrado sin conexión deja sus movimientos con la fecha en que ocurrió. */
    @Transactional
    public MovimientoCaja registrarDeTurno(Caja caja, Usuario usuario, String nombreMotivo, BigDecimal monto, String observaciones,
                                           java.time.LocalDateTime fecha) {
        MovimientoCaja guardado = guardar(caja, usuario, null, motivoSistema(nombreMotivo), monto, observaciones, null, fecha);
        sincronizarTraslado(guardado);   // el retiro por cierre de caja también se lleva a la bodega
        return guardado;
    }

    // ── Movimientos manuales ─────────────────────────────────────────────────

    private final AntiDobleEnvio antiDoble = new AntiDobleEnvio();

    @Transactional
    public MovimientoCajaResponseDto registrarManual(Integer idCaja, MovimientoCajaRequestDto dto, String username) {
        // El candado es solo para lo capturado en línea; lo que viene de la cola sin conexión se distingue por su clave
        if (dto.getClaveOffline() != null && !dto.getClaveOffline().isBlank()) return registrarManualUnico(idCaja, dto, username);
        String firma = "mov:" + username + ":" + idCaja + ":" + dto.getIdmotivo() + ":" + dto.getMonto() + ":" + dto.getObservaciones();
        antiDoble.reservar(firma, null, "Este movimiento ya se registró hace un momento: revisa la lista antes de capturarlo otra vez.");
        try {
            return registrarManualUnico(idCaja, dto, username);
        } catch (RuntimeException e) {
            antiDoble.liberar(firma);
            throw e;
        }
    }

    private MovimientoCajaResponseDto registrarManualUnico(Integer idCaja, MovimientoCajaRequestDto dto, String username) {
        // Un movimiento capturado sin conexión que ya se había enviado: se devuelve el mismo, no se duplica
        if (dto.getClaveOffline() != null && !dto.getClaveOffline().isBlank()) {
            var existente = movimientoCajaRepository.findFirstByClaveOffline(dto.getClaveOffline().trim());
            if (existente.isPresent()) return toDto(existente.get());
        }
        boolean sinConexion = dto.getClaveOffline() != null && !dto.getClaveOffline().isBlank();
        Usuario usuario = usuarioPorUsername(username);
        Caja caja = buscarCaja(idCaja);
        validarAcceso(usuario, caja);
        exigirCajaAbierta(caja);

        CatMotivo motivo = catMotivoRepository.findById(dto.getIdmotivo())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Motivo no encontrado: " + dto.getIdmotivo()));
        if (!Boolean.TRUE.equals(motivo.getActivo())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El motivo '" + motivo.getNombre() + "' está desactivado.");
        }
        if (MotivoCajaService.esDelSistema(motivo.getNombre())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El motivo '" + motivo.getNombre() + "' lo registra el sistema automáticamente.");
        }

        Usuario admin = null;
        if (motivo.getCatSat() != null && motivo.getCatSat() == CAT_PERSONAL) {
            if (!esAdmin(usuario)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Los movimientos de tipo Personal solo los puede autorizar un ROOT o ADMIN.");
            }
            admin = usuario;
        }

        // Lo capturado sin conexión ya ocurrió: no se rechaza por saldo
        if (motivo.getTipoMov() == SALIDA && !sinConexion) {
            BigDecimal saldo = saldoDe(caja.getIdCaja());
            if (dto.getMonto().compareTo(saldo) > 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Saldo insuficiente en la caja. Disponible: $" + saldo + ", solicitado: $" + dto.getMonto());
            }
        }

        MovimientoCaja guardado = guardar(caja, usuario, admin, motivo, dto.getMonto(), dto.getObservaciones(), null,
                sinConexion ? fechaNoFutura(dto.getFecha()) : null);
        if (sinConexion) {
            guardado.setClaveOffline(dto.getClaveOffline().trim());
            guardado = movimientoCajaRepository.save(guardado);
        }
        sincronizarTraslado(guardado);
        return toDto(guardado);
    }

    // ── Movimientos de un corte ya cerrado (los corrige un administrador; lo llama SesionCajaService) ──

    /** El motivo de un movimiento que se captura a mano: existe, está activo y no es de los que registra el sistema. */
    @Transactional(readOnly = true)
    public CatMotivo motivoManual(Integer idmotivo) {
        if (idmotivo == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique el motivo del movimiento.");
        CatMotivo motivo = catMotivoRepository.findById(idmotivo)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Motivo no encontrado: " + idmotivo));
        if (!Boolean.TRUE.equals(motivo.getActivo()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo '" + motivo.getNombre() + "' está desactivado.");
        if (MotivoCajaService.esDelSistema(motivo.getNombre()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El motivo '" + motivo.getNombre() + "' lo registra el sistema automáticamente.");
        return motivo;
    }

    /** Agrega a mano un movimiento a un turno cerrado, con la fecha que le toca dentro del turno. */
    @Transactional
    public MovimientoCaja agregarACorteCerrado(Caja caja, Usuario admin, CatMotivo motivo, BigDecimal monto, String observaciones,
                                               java.time.LocalDateTime fecha) {
        MovimientoCaja agregado = guardar(caja, admin, admin, motivo, monto, observaciones, null, fecha);
        sincronizarTraslado(agregado);
        return agregado;
    }

    /** Cambia el motivo, el monto o la nota de un movimiento (la fecha no cambia). */
    @Transactional
    public MovimientoCaja cambiarMovimiento(MovimientoCaja m, CatMotivo motivo, BigDecimal monto, String observaciones) {
        m.setMotivo(motivo);
        m.setTipo(motivo.getTipoMov());
        m.setMonto(monto);
        m.setObservaciones(observaciones);
        MovimientoCaja guardado = movimientoCajaRepository.save(m);
        sincronizarTraslado(guardado);
        return guardado;
    }

    @Transactional
    public void quitarMovimiento(MovimientoCaja m) {
        movimientoCajaRepository.findFirstByIdmovRefAndMotivo_Nombre(m.getIdmovimiento(), EFECTIVO_SUCURSAL)
                .ifPresent(movimientoCajaRepository::delete);   // la entrada de la bodega no sobrevive a la salida que la originó
        movimientoCajaRepository.delete(m);
    }

    // ── Traslado a bodega: sale de la sucursal y entra solo a la caja de la bodega ──

    /**
     * Deja la entrada «Efectivo de sucursal» de la bodega al día con un movimiento: si es un «Traslado a bodega» o un «Retiro por
     * cierre de caja» (el efectivo del cierre también se lleva a la bodega) la crea (o ajusta su monto); si ya no lo es (se corrigió
     * su motivo) quita la entrada que había. Es idempotente.
     */
    private void sincronizarTraslado(MovimientoCaja m) {
        Optional<MovimientoCaja> espejo = movimientoCajaRepository.findFirstByIdmovRefAndMotivo_Nombre(m.getIdmovimiento(), EFECTIVO_SUCURSAL);
        if (!llevaEfectivoALaBodega(m)) {
            espejo.ifPresent(movimientoCajaRepository::delete);
            return;
        }
        if (espejo.isPresent()) {
            MovimientoCaja e = espejo.get();
            e.setMonto(m.getMonto());
            e.setObservaciones(textoDelTraslado(m));
            movimientoCajaRepository.save(e);
            return;
        }
        Optional<Caja> destino = cajaReceptoraDeTraslados();
        if (destino.isEmpty()) {
            notificacionService.notificarAdministradores("TRASLADO_SIN_CAJA",
                    "Traslado a bodega de $" + m.getMonto().stripTrailingZeros().toPlainString() + " desde " + m.getCaja().getTienda().getNombre()
                            + ": no hay una caja de bodega o Administración donde registrar la entrada. Créala en Caja o regístrala a mano.", "#/caja");
            return;
        }
        if (destino.get().getIdCaja().equals(m.getCaja().getIdCaja())) return;   // ya está en la caja de la bodega: no se duplica
        guardar(destino.get(), m.getUsuarioEncargado(), null, motivoSistema(EFECTIVO_SUCURSAL), m.getMonto(), textoDelTraslado(m),
                m.getIdmovimiento(), m.getFechaMov());
    }

    /** Un traslado a bodega y el retiro por cierre de caja sacan efectivo de la sucursal que entra a la caja de la bodega. */
    private static boolean llevaEfectivoALaBodega(MovimientoCaja m) {
        String nombre = m.getMotivo().getNombre();
        return TRASLADO_BODEGA.equals(nombre) || RETIRO_CIERRE.equals(nombre);
    }

    private static String textoDelTraslado(MovimientoCaja m) {
        String nota = m.getObservaciones() != null && !m.getObservaciones().isBlank() ? " · " + m.getObservaciones().trim() : "";
        String texto = (RETIRO_CIERRE.equals(m.getMotivo().getNombre()) ? "Retiro por cierre desde " : "Traslado desde ") + m.getCaja().getTienda().getNombre() + " (" + m.getCaja().getNombreCaja() + ", movimiento #" + m.getIdmovimiento() + ")" + nota;
        return texto.length() <= 250 ? texto : texto.substring(0, 247) + "...";
    }

    /**
     * La caja que recibe el efectivo de las sucursales: la de Administración (la sucursal cuyo nombre lleva «admin») y, si no hay, la
     * de la bodega. En cada grupo vale la única caja o, si hay varias, la única marcada como principal.
     */
    Optional<Caja> cajaReceptoraDeTraslados() {
        List<Caja> todas = cajaRepository.findAll();
        Optional<Caja> admin = unicaOPrincipal(todas.stream().filter(c -> c.getTienda() != null && sinAcentos(c.getTienda().getNombre()).contains("admin")).toList());
        if (admin.isPresent()) return admin;
        return unicaOPrincipal(todas.stream().filter(c -> c.getTienda() != null && Boolean.TRUE.equals(c.getTienda().getEsAlmacen())).toList());
    }

    private static Optional<Caja> unicaOPrincipal(List<Caja> cajas) {
        if (cajas.size() == 1) return Optional.of(cajas.get(0));
        List<Caja> principales = cajas.stream().filter(c -> Boolean.TRUE.equals(c.getEsCajaPrincipal())).toList();
        return principales.size() == 1 ? Optional.of(principales.get(0)) : Optional.empty();
    }

    private static String sinAcentos(String s) {
        return s == null ? "" : java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT);
    }

    // ── Movimientos automáticos (los llama VentaService en la misma transacción) ──

    /** Entrada por una venta en efectivo. Si fue a crédito, solo entra lo abonado. */
    @Transactional
    public void registrarVentaEfectivo(Venta venta, Usuario vendedor) {
        BigDecimal monto = venta.getMontoAbonado() != null
                ? venta.getMontoAbonado().min(venta.getTotal())
                : venta.getTotal();
        registrarEntradaVenta(venta, vendedor, monto);
    }

    /** Entrada por la parte en efectivo de una venta (p. ej. el efectivo de un pago Mixto). */
    @Transactional
    public void registrarEntradaVenta(Venta venta, Usuario vendedor, BigDecimal monto) {
        if (monto == null || monto.signum() <= 0) return;
        guardar(venta.getCaja(), vendedor, null, motivoSistema(VENTA), monto, referenciaVenta(venta.getIdventa()), null, venta.getFechaVenta());
    }

    /**
     * Salida que revierte la entrada de una venta cancelada. Si la venta no generó movimiento
     * (no fue en efectivo, o es anterior a este módulo) no hay nada que revertir. Si lo hubo, devolver ese
     * efectivo exige la caja abierta.
     */
    @Transactional
    public void registrarCancelacionVenta(Venta venta, Usuario usuario) {
        CatMotivo motivoVenta = motivoSistema(VENTA);
        movimientoCajaRepository
                .findFirstByMotivo_IdmotivoAndObservaciones(motivoVenta.getIdmotivo(), referenciaVenta(venta.getIdventa()))
                .ifPresent(original -> {
                    // El efectivo se le devuelve al cliente del cajón: la caja de esa venta debe estar abierta
                    exigirCajaAbierta(original.getCaja());
                    guardar(original.getCaja(), usuario, null, motivoSistema(CANCELACION_VENTA),
                            original.getMonto(), "Cancelación de venta #" + venta.getIdventa(), original.getIdmovimiento());
                });
    }

    /**
     * Entrada por un abono en efectivo a una cuenta por cobrar. Si no se indica caja se usa la
     * caja principal de la tienda del usuario; si tampoco hay, se pide indicarla.
     */
    @Transactional
    public void registrarAbonoCuenta(Integer idCaja, CuentaPorCobrar cuenta, PagoCuenta pago, Usuario usuario) {
        registrarAbonoCuenta(idCaja, cuenta, pago, usuario, null);
    }

    /** {@code fecha}: solo si el abono se hizo sin conexión, para que el movimiento conserve el momento real. */
    @Transactional
    public void registrarAbonoCuenta(Integer idCaja, CuentaPorCobrar cuenta, PagoCuenta pago, Usuario usuario, java.time.LocalDateTime fecha) {
        Caja caja = idCaja != null ? buscarCaja(idCaja) : cajaPrincipalDe(usuario);
        validarAcceso(usuario, caja);
        if (fecha == null) exigirCajaAbierta(caja);   // un abono hecho sin conexión ya ocurrió: no se puede exigir
        guardar(caja, usuario, null, motivoSistema(ABONO_CUENTA), pago.getMonto(),
                "Abono a cuenta " + cuenta.getNoFactura() + " (pago #" + pago.getIdpago() + ")", null, fecha);
    }

    /**
     * Salida por un pago en efectivo a un proveedor, contra una compra. Se registra en la caja de la sucursal
     * que recibió la mercancía (la de la compra), no en la del usuario que paga: ahí es donde sale el efectivo
     * de verdad. Revienta si esa caja no alcanza, igual que cualquier salida manual.
     */
    @Transactional
    public void registrarPagoCompra(Integer idCaja, Compra compra, PagoCompra pago, Usuario usuario) {
        Caja caja = cajaParaTienda(idCaja, compra.getTienda());
        validarAcceso(usuario, caja);
        BigDecimal saldo = saldoDe(caja.getIdCaja());
        if (pago.getMonto().compareTo(saldo) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Saldo insuficiente en la caja. Disponible: $" + saldo + ", solicitado: $" + pago.getMonto());
        }
        String proveedor = compra.getProveedor().getNombreCorto() != null
                ? compra.getProveedor().getNombreCorto() : compra.getProveedor().getNombreFiscal();
        guardar(caja, usuario, null, motivoSistema(PAGO_PROVEEDOR), pago.getMonto(),
                "Pago a " + proveedor + " · compra #" + compra.getIdcompra() + " (pago #" + pago.getIdpago() + ")",
                null);
    }

    /** Salida por el pago neto de una línea de nómina ya calculada. La caja la elige quien paga (normalmente Bodega). */
    @Transactional
    public void registrarPagoNomina(Integer idCaja, NominaDetalle detalle, Usuario usuario) {
        Caja caja = buscarCaja(idCaja);
        validarAcceso(usuario, caja);
        BigDecimal saldo = saldoDe(caja.getIdCaja());
        if (detalle.getTotalNeto().compareTo(saldo) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Saldo insuficiente en la caja. Disponible: $" + saldo + ", solicitado: $" + detalle.getTotalNeto());
        }
        guardar(caja, usuario, null, motivoSistema(PAGO_NOMINA), detalle.getTotalNeto(),
                "Nómina de " + detalle.getEmpleado().getUsuario().getNombreCompleto() + " · periodo #" + detalle.getPeriodo().getIdperiodo(),
                null);
    }

    /** Salida por un préstamo/adelanto entregado a un empleado. La caja la elige quien lo otorga. */
    @Transactional
    public void registrarPrestamoEmpleado(Integer idCaja, EmpleadoPrestamo prestamo, Usuario usuario) {
        Caja caja = buscarCaja(idCaja);
        validarAcceso(usuario, caja);
        BigDecimal saldo = saldoDe(caja.getIdCaja());
        if (prestamo.getMontoOriginal().compareTo(saldo) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Saldo insuficiente en la caja. Disponible: $" + saldo + ", solicitado: $" + prestamo.getMontoOriginal());
        }
        guardar(caja, usuario, null, motivoSistema(PRESTAMO_EMPLEADO), prestamo.getMontoOriginal(),
                "Préstamo a " + prestamo.getEmpleado().getUsuario().getNombreCompleto() + " (préstamo #" + prestamo.getIdprestamo() + ")",
                null);
    }

    /**
     * Entrada por el anticipo en efectivo de una orden de servicio. La caja es la indicada o la principal de
     * la tienda de la orden. Devuelve el id del movimiento, para poder devolver el anticipo si se cancela.
     */
    @Transactional
    public Integer registrarAnticipoServicio(Integer idCaja, OrdenServicio orden, OrdenServicioAnticipo anticipo, Usuario usuario) {
        Caja caja = cajaParaTienda(idCaja, orden.getTienda());
        validarAcceso(usuario, caja);
        if (orden.getFolioLocal() == null) exigirCajaAbierta(caja);   // recibida sin conexión: ya ocurrió
        return guardar(caja, usuario, null, motivoSistema(ANTICIPO_SERVICIO), anticipo.getMonto(),
                "Anticipo orden " + orden.getFolio() + " (anticipo #" + anticipo.getIdanticipo() + ")"
                        + (orden.getFolioLocal() != null ? " - recibida sin conexion (" + orden.getFolioLocal() + ")" : ""),
                null, anticipo.getFecha()).getIdmovimiento();
    }

    /** La caja indicada (que debe ser de la tienda) o, si no se indica, la principal de la tienda. */
    public Caja cajaParaTienda(Integer idCaja, Tienda tienda) {
        Caja caja = idCaja != null ? buscarCaja(idCaja) : cajaPrincipalDeTienda(tienda);
        if (!caja.getTienda().getCodti().equals(tienda.getCodti())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La caja " + caja.getIdCaja() + " no pertenece a la tienda " + tienda.getCodti() + ".");
        }
        return caja;
    }

    /** Salida que devuelve al cliente un anticipo en efectivo, en la misma caja donde entró. */
    @Transactional
    public void registrarDevolucionAnticipo(OrdenServicio orden, OrdenServicioAnticipo anticipo, Usuario usuario) {
        MovimientoCaja original = movimientoCajaRepository.findById(anticipo.getIdmovimientoCaja())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "No se encontró el movimiento de caja del anticipo #" + anticipo.getIdanticipo() + "."));
        exigirCajaAbierta(original.getCaja());   // el dinero sale del cajón: tiene que quedar dentro de un corte
        guardar(original.getCaja(), usuario, null, motivoSistema(DEVOLUCION_ANTICIPO), anticipo.getMonto(),
                "Devolución de anticipo orden " + orden.getFolio() + " (anticipo #" + anticipo.getIdanticipo() + ")",
                original.getIdmovimiento());
    }

    /** Salida de efectivo por el reembolso de una devolución de venta. La caja debe tener el efectivo. */
    @Transactional
    public void registrarDevolucionVenta(Caja caja, com.skycel.backend.domain.entity.Devolucion devolucion, Usuario usuario, BigDecimal monto) {
        exigirCajaAbierta(caja);
        BigDecimal saldo = saldoDe(caja.getIdCaja());
        if (monto.compareTo(saldo) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Saldo insuficiente en la caja para el reembolso. Disponible: $" + saldo + ", reembolso: $" + monto);
        }
        guardar(caja, usuario, null, motivoSistema(DEVOLUCION_VENTA), monto,
                "Devolución " + devolucion.getFolio() + " (venta #" + devolucion.getVenta().getIdventa() + ")", null);
    }

    private Caja cajaPrincipalDe(Usuario usuario) {
        return cajaPrincipalDeTienda(usuario.getTienda());
    }

    private Caja cajaPrincipalDeTienda(Tienda tienda) {
        if (tienda != null) {
            List<Caja> cajas = cajaRepository.findByTienda_Codti(tienda.getCodti());
            Optional<Caja> principal = cajas.stream().filter(c -> Boolean.TRUE.equals(c.getEsCajaPrincipal())).findFirst();
            if (principal.isPresent()) return principal.get();
            if (cajas.size() == 1) return cajas.get(0);
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Un pago en efectivo entra a una caja: indique el parámetro idCaja.");
    }

    // ── Consultas ────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<MovimientoCajaResponseDto> listar(Integer idCaja, LocalDateTime desde, LocalDateTime hasta, String username) {
        Caja caja = buscarCaja(idCaja);
        validarAcceso(usuarioPorUsername(username), caja);
        LocalDateTime desdeEfectivo = desde != null ? desde : LocalDateTime.now().toLocalDate().atStartOfDay();
        LocalDateTime hastaEfectivo = hasta != null ? hasta : LocalDateTime.now();
        return movimientoCajaRepository
                .findByCaja_IdCajaAndFechaMovBetweenOrderByFechaMovDesc(idCaja, desdeEfectivo, hastaEfectivo)
                .stream().map(this::toDto).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public SaldoCajaResponseDto saldo(Integer idCaja, String username) {
        Caja caja = buscarCaja(idCaja);
        validarAcceso(usuarioPorUsername(username), caja);
        BigDecimal entradas = movimientoCajaRepository.totalPorTipo(idCaja, ENTRADA);
        BigDecimal salidas  = movimientoCajaRepository.totalPorTipo(idCaja, SALIDA);
        return SaldoCajaResponseDto.builder()
                .idCaja(caja.getIdCaja())
                .nombreCaja(caja.getNombreCaja())
                .totalEntradas(entradas)
                .totalSalidas(salidas)
                .saldo(entradas.subtract(salidas))
                .build();
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private MovimientoCaja guardar(Caja caja, Usuario encargado, Usuario admin, CatMotivo motivo,
                                   BigDecimal monto, String observaciones, Integer idmovRef) {
        return guardar(caja, encargado, admin, motivo, monto, observaciones, idmovRef, null);
    }

    /** {@code fecha} null = ahora; una venta hecha sin conexión deja su movimiento con la fecha en que ocurrió. */
    private MovimientoCaja guardar(Caja caja, Usuario encargado, Usuario admin, CatMotivo motivo,
                                   BigDecimal monto, String observaciones, Integer idmovRef, java.time.LocalDateTime fecha) {
        return movimientoCajaRepository.save(MovimientoCaja.builder()
                .fechaMov(fecha)
                .caja(caja)
                .usuarioEncargado(encargado)
                .usuarioAdmin(admin)
                .motivo(motivo)
                .tipo(motivo.getTipoMov())   // copia del tipo del motivo (redundancia intencional del modelo)
                .monto(monto)
                .idmovRef(idmovRef)
                .observaciones(observaciones)
                .sesion(sesionActual.actual())   // la sesión desde la que se hizo
                .build());
    }

    /** La fecha que manda un equipo sin conexión; nunca una del futuro. */
    static java.time.LocalDateTime fechaNoFutura(java.time.LocalDateTime fecha) {
        java.time.LocalDateTime ahora = java.time.LocalDateTime.now();
        return fecha == null || fecha.isAfter(ahora) ? ahora : fecha;
    }

    private BigDecimal saldoDe(Integer idCaja) {
        return movimientoCajaRepository.totalPorTipo(idCaja, ENTRADA)
                .subtract(movimientoCajaRepository.totalPorTipo(idCaja, SALIDA));
    }

    private String referenciaVenta(Integer idventa) {
        return "Venta #" + idventa;
    }

    private CatMotivo motivoSistema(String nombre) {
        return catMotivoRepository.findByNombre(nombre)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Falta el motivo de caja '" + nombre + "'. Reinicie la aplicación para que se cree."));
    }

    private Caja buscarCaja(Integer idCaja) {
        return cajaRepository.findById(idCaja)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Caja no encontrada: " + idCaja));
    }

    private Usuario usuarioPorUsername(String username) {
        return usuarioRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario autenticado no encontrado"));
    }

    private boolean esAdmin(Usuario u) {
        return u.getRol() == Rol.ROOT || u.getRol() == Rol.ADMIN;
    }

    /** ROOT/ADMIN operan cualquier caja; un vendedor, la de la sucursal donde trabaja ese día; el resto, la de su tienda. */
    private void validarAcceso(Usuario usuario, Caja caja) {
        if (esAdmin(usuario) || usuario.getRol() == Rol.VENDEDOR) return;
        if (usuario.getTienda() == null || !usuario.getTienda().getCodti().equals(caja.getTienda().getCodti())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No tiene acceso a las cajas de otra tienda.");
        }
    }

    private MovimientoCajaResponseDto toDto(MovimientoCaja m) {
        return MovimientoCajaResponseDto.builder()
                .idmovimiento(m.getIdmovimiento())
                .idCaja(m.getCaja().getIdCaja())
                .nombreCaja(m.getCaja().getNombreCaja())
                .idmotivo(m.getMotivo().getIdmotivo())
                .nombreMotivo(m.getMotivo().getNombre())
                .tipo(m.getTipo())
                .tipoDisplay(m.getTipo() != null && m.getTipo() == ENTRADA ? "Entrada" : "Salida")
                .monto(m.getMonto())
                .idusuarioEncargado(m.getUsuarioEncargado().getIdusuario())
                .nombreEncargado(m.getUsuarioEncargado().getNombreCompleto())
                .idusuarioAdmin(m.getUsuarioAdmin() != null ? m.getUsuarioAdmin().getIdusuario() : null)
                .idmovRef(m.getIdmovRef())
                .fechaMov(m.getFechaMov())
                .observaciones(m.getObservaciones())
                .build();
    }
}
