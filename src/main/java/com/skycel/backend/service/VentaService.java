package com.skycel.backend.service;

import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.domain.enums.TipoProducto;
import com.skycel.backend.dto.venta.VentaDetalleRequestDto;
import com.skycel.backend.dto.venta.VentaDetalleResponseDto;
import com.skycel.backend.dto.venta.VentaPagoDetalleRequestDto;
import com.skycel.backend.dto.venta.VentaPagoDetalleResponseDto;
import com.skycel.backend.dto.venta.VentaRequestDto;
import com.skycel.backend.dto.venta.VentaResponseDto;
import com.skycel.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Módulo de Ventas.
 *
 * Alcance de esta primera versión (decisiones acordadas):
 *  - Un CELULAR se vende con exactamente 1 IMEI por línea (cantidad = 1).
 *  - Si el monto abonado es menor al total (venta a crédito), se exige un
 *    cliente registrado y se genera una Cuenta por Cobrar por el saldo (folio V-######,
 *    vence a los 30 días salvo que se indique otra fecha). Al cancelar la venta se elimina
 *    esa cuenta; si ya tiene abonos, la cancelación se bloquea.
 *  - Movimientos de caja: una venta en EFECTIVO registra una entrada (lo abonado,
 *    sin exceder el total); cancelarla registra la salida que la revierte. Los demás
 *    métodos de pago no mueven la caja. Un pago MIXTO exige el desglose (pagos): el monto
 *    abonado es la suma de sus líneas y solo la parte en efectivo entra a la caja.
 *    Aún no se asocia la sesión de caja (idsesion).
 */
@Service
@RequiredArgsConstructor
public class VentaService {

    private static final byte ESTADO_COMPLETADA = 1;
    private static final byte ESTADO_CANCELADA  = 2;
    private static final byte METODO_EFECTIVO   = 1;
    private static final byte METODO_TARJETA    = 2;
    private static final byte METODO_TRANSFERENCIA = 3;
    /** Los plazos de un crédito PayJoy, en meses. */
    static final java.util.List<Integer> PLAZOS_PAYJOY_MESES = java.util.List.of(3, 6, 9, 12);
    private static final byte METODO_MIXTO      = 4;
    /** Solo en el desglose de una venta de una orden de servicio: lo que el cliente ya pagó como anticipo. */
    private static final byte METODO_ANTICIPO   = 6;
    private static final byte METODO_CREDITO_DEVOLUCION = 7;
    /** Métodos admitidos en las líneas de un pago Mixto: efectivo, tarjeta, transferencia y PayJoy (histórico). */
    private static final Set<Byte> METODOS_DESGLOSE = Set.of((byte) 1, (byte) 2, (byte) 3, (byte) 5);

    public static final byte TIPO_VENTA_NORMAL = 0;
    /** El enganche es lo único que cobra la tienda; el resto lo financia PayJoy y se liquida aparte. */
    public static final byte TIPO_VENTA_CREDITO_PAYJOY = 1;

    private final VentaRepository          ventaRepository;
    private final VentaDetalleRepository   ventaDetalleRepository;
    private final ProductoRepository       productoRepository;
    private final ProductoMasterRepository productoMasterRepository;
    private final ProductoImeiRepository   productoImeiRepository;
    private final TiendaRepository         tiendaRepository;
    private final CajaRepository           cajaRepository;
    private final ClienteRepository        clienteRepository;
    private final UsuarioRepository        usuarioRepository;
    private final MovimientoCajaService    movimientoCajaService;
    private final CuentaPorCobrarService   cuentaPorCobrarService;
    private final VentaPagoDetalleRepository ventaPagoDetalleRepository;
    private final OrdenServicioRepository  ordenServicioRepository;
    private final MovimientoInventarioService movimientoInventarioService;
    private final DevolucionRepository devolucionRepository;
    private final com.skycel.backend.service.ClienteService clienteService;
    private final DescuentoService descuentoService;
    private final PromocionEquipoService promocionEquipoService;
    private final SolicitudDescuentoService solicitudDescuentoService;
    private final ConfiguracionNegocioService configuracionNegocioService;
    private final PermisoService permisoService;
    private final NotificacionService notificacionService;

    // ── Crear venta ──────────────────────────────────────────────────────────

    private final AntiDobleEnvio antiDoble = new AntiDobleEnvio();

    @Transactional
    public VentaResponseDto crear(VentaRequestDto dto, Integer idUsuarioVendedor) {
        // Una venta hecha sin conexión ya ocurrió y se distingue por su clave: el candado es solo para el cobro en línea
        String firma = Boolean.TRUE.equals(dto.getSinConexion()) ? null : firmaDeVenta(dto, idUsuarioVendedor);
        if (firma != null) {
            antiDoble.reservar(firma, dto.getClaveOffline(), "Esta venta ya se registró hace un momento: revisa el historial antes de cobrarla otra vez.");
        }
        try {
            return crearVenta(dto, idUsuarioVendedor, false);
        } catch (RuntimeException e) {
            if (firma != null) antiDoble.liberar(firma);
            throw e;
        }
    }

    /** Quién vende, en qué caja y qué lleva el carrito (artículo, IMEI, cantidad y precio): dos cobros con la misma firma son el mismo clic. */
    private static String firmaDeVenta(VentaRequestDto dto, Integer idUsuarioVendedor) {
        if (dto.getDetalles() == null || dto.getDetalles().isEmpty()) return null;
        String renglones = dto.getDetalles().stream()
                .map(d -> d.getCodpro() + "|" + d.getIdprodmaster() + "|" + d.getImei() + "|" + d.getCantidad() + "|" + d.getPrecioUnitarioFinal())
                .sorted().collect(Collectors.joining(";"));
        return "venta:" + idUsuarioVendedor + ":" + dto.getIdCaja() + ":" + dto.getMetodoPago() + ":" + dto.getMontoAbonado() + ":" + renglones;
    }

    /**
     * Uso interno: la venta que genera una orden de servicio al entregar el equipo. A diferencia de una venta
     * normal, su desglose puede incluir una línea de pago ANTICIPO (método 6): lo que el cliente ya pagó al
     * dejar el equipo. Esa línea queda en el desglose pero no mueve la caja (el efectivo ya entró al recibir
     * el anticipo).
     */
    @Transactional
    public VentaResponseDto crearDesdeOrdenServicio(VentaRequestDto dto, Integer idUsuarioVendedor) {
        return crearVenta(dto, idUsuarioVendedor, true);
    }

    /**
     * Uso interno: la venta que genera un cambio por devolución. Su desglose lleva una línea de crédito por devolución
     * (método 7): el valor de lo que el cliente devolvió, que no mueve la caja (nunca entró efectivo nuevo).
     */
    @Transactional
    public VentaResponseDto crearDesdeDevolucion(VentaRequestDto dto, Integer idUsuarioVendedor) {
        return crearVenta(dto, idUsuarioVendedor, true);
    }

    private VentaResponseDto crearVenta(VentaRequestDto dto, Integer idUsuarioVendedor, boolean desdeOrden) {

        // Venta hecha sin conexión: idempotente por su clave; conserva su fecha y no se rechaza por stock (ya ocurrió).
        boolean conClave = dto.getClaveOffline() != null && !dto.getClaveOffline().isBlank();
        boolean offline = conClave && Boolean.TRUE.equals(dto.getSinConexion());
        LocalDateTime fechaOffline = null;
        if (conClave) {
            Optional<Venta> yaRegistrada = ventaRepository.findByClaveOffline(dto.getClaveOffline().trim());
            if (yaRegistrada.isPresent()) {
                Venta v = yaRegistrada.get();
                return toResponseDto(v, ventaDetalleRepository.findByVenta_Idventa(v.getIdventa()));
            }
        }
        if (offline) {
            fechaOffline = dto.getFechaVenta() != null ? dto.getFechaVenta() : LocalDateTime.now();
            if (fechaOffline.isAfter(LocalDateTime.now().plusMinutes(10))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha de la venta no puede ser futura.");
            }
            if (fechaOffline.isBefore(LocalDateTime.now().minusDays(45))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Una venta hecha sin conexión no puede tener más de 45 días sin enviarse.");
            }
        }

        Tienda tienda = tiendaRepository.findById(dto.getCodti())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Tienda no encontrada: " + dto.getCodti()));

        Caja caja = cajaRepository.findById(dto.getIdCaja())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Caja no encontrada: " + dto.getIdCaja()));

        if (!caja.getTienda().getCodti().equals(tienda.getCodti())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La caja " + caja.getIdCaja() + " no pertenece a la tienda " + tienda.getCodti());
        }
        // Cobrar exige el turno de caja abierto. Una venta hecha sin conexión ya ocurrió: se acepta siempre.
        if (!offline) movimientoCajaService.exigirCajaAbierta(caja);

        Usuario vendedor = usuarioRepository.findById(idUsuarioVendedor)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Usuario vendedor no encontrado"));

        // Un encargado solo vende en SU tienda (administradores, en cualquiera). Un vendedor tampoco tiene tienda fija:
        // rotan día a día según dónde se les necesite, así que venden en la que estén trabajando ese momento — el propio
        // selector de sucursal del POS ya decide eso, no hace falta anclarlo a su tienda de nómina. Las ventas que genera
        // una orden de servicio o una devolución son de la tienda dueña de la orden, no de quien las cierra.
        if (!desdeOrden && vendedor.getRol() != Rol.ROOT && vendedor.getRol() != Rol.ADMIN && vendedor.getRol() != Rol.VENDEDOR
                && (vendedor.getTienda() == null || !vendedor.getTienda().getCodti().equals(tienda.getCodti()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo puedes vender en tu propia tienda.");
        }

        Cliente cliente = null;
        if (dto.getIdcliente() != null) {
            cliente = clienteRepository.findById(dto.getIdcliente())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cliente no encontrado"));
        } else if (offline && dto.getClienteTelefono() != null && !dto.getClienteTelefono().isBlank()
                && dto.getClienteNombre() != null && !dto.getClienteNombre().isBlank()) {
            // Cliente que no estaba registrado al vender sin conexión: se busca por teléfono y, si no existe, se crea
            cliente = clienteRepository.findByTelefono(dto.getClienteTelefono().trim()).orElseGet(() -> {
                com.skycel.backend.dto.cliente.ClienteRequestDto nuevo = new com.skycel.backend.dto.cliente.ClienteRequestDto();
                nuevo.setNombreCompleto(dto.getClienteNombre().trim());
                nuevo.setTelefono(dto.getClienteTelefono().trim());
                return clienteRepository.findById(clienteService.crear(nuevo).getIdcliente()).orElseThrow();
            });
        }

        if (dto.getDetalles() == null || dto.getDetalles().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La venta debe tener al menos un artículo.");
        }

        // Por ahora no se acepta tarjeta (se habilita desde la configuración del negocio). Lo que arma una orden de servicio y lo que
        // ya ocurrió sin conexión no se rechaza aquí.
        if (!desdeOrden && !offline && usaTarjeta(dto) && !configuracionNegocioService.aceptaTarjeta()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Por ahora no se aceptan pagos con tarjeta: cobra en efectivo o por transferencia.");
        }

        // PayJoy se decide por renglón: el equipo que trae enganche (y plazo) va a crédito; lo demás del mismo carrito se paga hoy completo.
        // La venta es «a crédito PayJoy» si alguno de sus renglones lo es. Un cliente viejo que manda tipoVenta=1 sin ningún enganche sigue
        // recibiendo el aviso de que falta el enganche.
        boolean hayPayjoy = dto.getDetalles().stream().anyMatch(VentaService::esRenglonPayjoy);
        if (!hayPayjoy && dto.getTipoVenta() != null && dto.getTipoVenta() == TIPO_VENTA_CREDITO_PAYJOY) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique el enganche y el plazo del equipo financiado con PayJoy.");
        }
        byte tipoVenta = hayPayjoy ? TIPO_VENTA_CREDITO_PAYJOY : TIPO_VENTA_NORMAL;
        if (hayPayjoy) {
            if (dto.getMetodoPago() == null || (dto.getMetodoPago() != METODO_EFECTIVO && dto.getMetodoPago() != METODO_TRANSFERENCIA
                    && dto.getMetodoPago() != METODO_MIXTO)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "En una venta a crédito PayJoy el enganche se cobra en Efectivo o Transferencia.");
            }
        }

        // 1) Resolver y validar cada línea SIN mutar nada todavía, para poder
        //    fallar rápido antes de tocar stock/IMEIs.
        List<LineaResuelta> lineas = new ArrayList<>();
        for (VentaDetalleRequestDto d : dto.getDetalles()) {
            lineas.add(resolverLinea(d, tienda, offline, esRenglonPayjoy(d), desdeOrden));
        }
        // La promoción de equipo (chip, mica y protector) depende de toda la venta: se aplica con todas las líneas ya resueltas.
        // Las ventas que arman una orden de servicio o una devolución traen sus precios ya acordados y no la llevan.
        if (!desdeOrden) aplicarPromocionEquipo(lineas, previosDeLaOperacion(dto, tienda, vendedor));
        BigDecimal total = BigDecimal.ZERO;
        for (LineaResuelta linea : lineas) {
            validarPrecioYRegalo(linea, vendedor, tienda.getCodti(), desdeOrden, offline);
            total = total.add(linea.subtotal);
        }
        validarCantidadesDeDescuentos(lineas);
        if (total.signum() == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La venta no puede ser de $0: agregue al menos un artículo con precio.");
        }

        BigDecimal montoAbonado;
        if (hayPayjoy) {
            // Lo que se cobra hoy: el enganche de cada equipo a crédito y el importe completo de todo lo demás del carrito
            montoAbonado = lineas.stream().map(l -> l.enganchePayjoy != null ? l.enganchePayjoy : l.subtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (dto.getMontoAbonado() != null && dto.getMontoAbonado().compareTo(montoAbonado) != 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El monto abonado ($" + dto.getMontoAbonado() + ") no coincide con la suma de los enganches y del resto que se cobra hoy ($" + montoAbonado + ").");
            }
            validarDesglosePayjoy(dto, montoAbonado);
        } else {
            montoAbonado = resolverMontoAbonado(dto, total, desdeOrden);
        }

        if (!hayPayjoy && montoAbonado.compareTo(total) < 0 && cliente == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El monto abonado ($" + montoAbonado + ") es menor al total ($" + total +
                            "). Una venta a crédito requiere un cliente registrado.");
        }

        // Entregar mercancía sin cobrarla toda es un crédito personal: solo quien tiene ese permiso (por omisión, administración) lo autoriza.
        // Las ventas que arman una orden de servicio o una devolución llevan su propio saldo y no pasan por aquí.
        if (!hayPayjoy && !desdeOrden && montoAbonado.compareTo(total) < 0
                && (permisoService == null || !permisoService.tiene(com.skycel.backend.domain.enums.Permiso.CREDITO_PERSONAL.name()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Solo un administrador puede autorizar una venta a crédito. Cobra el total o pídele que la autorice.");
        }

        LocalDate hoyDeLaVenta = fechaOffline != null ? fechaOffline.toLocalDate() : LocalDate.now();
        if (dto.getFechaVencimientoCredito() != null && dto.getFechaVencimientoCredito().isBefore(hoyDeLaVenta)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La fecha de vencimiento del crédito no puede ser anterior a hoy.");
        }

        // 2) Ya validado todo: persistir la venta.
        Venta venta = Venta.builder()
                .usuarioVendedor(vendedor)
                .cliente(cliente)
                .tienda(tienda)
                .caja(caja)
                .tipoComprobante(dto.getTipoComprobante() != null ? dto.getTipoComprobante() : (byte) 1)
                .metodoPago(dto.getMetodoPago())
                .tipoVenta(tipoVenta)
                .estado(ESTADO_COMPLETADA)
                .total(total)
                .montoAbonado(montoAbonado)
                .observaciones(observacionesConAvisos(dto.getObservaciones(), lineas))
                .fechaVenta(fechaOffline)
                .claveOffline(conClave ? dto.getClaveOffline().trim() : null)
                .idOperacion(dto.getIdOperacion() != null && !dto.getIdOperacion().isBlank() ? dto.getIdOperacion().trim() : null)
                .folioLocal(!offline ? null : (dto.getFolioLocal() != null && !dto.getFolioLocal().isBlank()
                        ? dto.getFolioLocal().trim().toUpperCase()
                        : "OFF-" + dto.getClaveOffline().trim().replace("-", "").substring(0, Math.min(8, dto.getClaveOffline().trim().replace("-", "").length())).toUpperCase()))
                .build();
        venta = ventaRepository.save(venta);
        guardarDesglose(venta, dto);

        // 3) Aplicar el descuento de stock/IMEI y guardar cada línea.
        List<VentaDetalle> detallesGuardados = new ArrayList<>();
        for (LineaResuelta linea : lineas) {
            aplicarDescuentoStock(linea, venta, offline);

            VentaDetalle detalle = VentaDetalle.builder()
                    .venta(venta)
                    .productoMaster(linea.productoMaster)
                    .codpro(linea.producto != null ? linea.producto.getCodpro() : null)
                    .cantidad(linea.cantidadSolicitada)
                    .precioUnitarioBase(linea.precioUnitarioBase)
                    .precioUnitarioFinal(linea.precioUnitarioFinal)
                    .costoUnitarioCompra(linea.costoUnitarioCompra)
                    .esRegalo(linea.esRegalo)
                    .imei(linea.imei)
                    .enganchePayjoy(linea.enganchePayjoy)
                    .plazoSemanasPayjoy(linea.plazoSemanasPayjoy)
                    .plazoMesesPayjoy(linea.plazoMesesPayjoy)
                    .promoTipo(linea.promoTipo)
                    .precioAutorizado(linea.precioAutorizado())
                    .build();
            detallesGuardados.add(ventaDetalleRepository.save(detalle));
        }
        // Los descuentos aprobados sirven una sola vez: quedan ligados a esta venta
        final Integer idVentaGuardada = venta.getIdventa();
        lineas.stream().filter(l -> l.descuentoAprobado != null).map(l -> l.descuentoAprobado.getIdsolicitud()).distinct()
                .forEach(id -> solicitudDescuentoService.marcarUsada(id, idVentaGuardada));

        // 4) Solo el efectivo mueve la caja (tarjeta/transferencia/PayJoy no entran al cajón).
        if (venta.getMetodoPago() != null && venta.getMetodoPago() == METODO_EFECTIVO) {
            movimientoCajaService.registrarVentaEfectivo(venta, vendedor);
        } else if (venta.getMetodoPago() != null && venta.getMetodoPago() == METODO_MIXTO) {
            // En un pago Mixto solo la parte pagada en efectivo entra al cajón.
            movimientoCajaService.registrarEntradaVenta(venta, vendedor, efectivoDelDesglose(dto));
        }

        // 5) Venta a crédito con cliente: el saldo queda como cuenta por cobrar. Una venta PayJoy NO genera CxC:
        //    el resto lo cubre PayJoy (la financiadora), se liquida fuera del sistema, no es deuda del cliente.
        if (!hayPayjoy && montoAbonado.compareTo(total) < 0) {
            cuentaPorCobrarService.crearDesdeVenta(venta, total.subtract(montoAbonado), dto.getFechaVencimientoCredito());
        }

        // 6) Lo que no pasa por el cajón (PayJoy y transferencias) se le avisa a la administración para que lo pueda verificar.
        avisarALaAdministracion(venta, dto, lineas, tienda, vendedor, hayPayjoy, montoAbonado, offline);

        return toResponseDto(venta, detallesGuardados);
    }

    /**
     * Avisa a los administradores de una venta con crédito PayJoy y de lo que se cobró por transferencia (solo la parte pagada
     * así, si el pago fue Mixto). Ninguno de los dos entra al cajón, así que el aviso es la forma de cotejarlos con la plataforma
     * de PayJoy y con el banco. Son dos avisos distintos si la misma venta tiene ambas cosas.
     */
    private void avisarALaAdministracion(Venta venta, VentaRequestDto dto, List<LineaResuelta> lineas, Tienda tienda, Usuario vendedor,
                                         boolean hayPayjoy, BigDecimal montoAbonado, boolean offline) {
        String cierre = " · " + tienda.getNombre() + " · vendió " + vendedor.getNombreCompleto()
                + (offline ? " (se envió desde un equipo sin conexión)" : "") + " · venta #" + venta.getIdventa();
        if (hayPayjoy) {
            String equipos = lineas.stream().filter(l -> l.enganchePayjoy != null).map(l -> {
                String nombre = l.productoMaster != null ? l.productoMaster.getNombreBase() : "Equipo";
                String plazo = l.plazoMesesPayjoy != null ? ", " + l.plazoMesesPayjoy + " meses" : "";
                return nombre + " (enganche " + dineroAviso(l.enganchePayjoy) + plazo + ")";
            }).collect(Collectors.joining("; "));
            notificacionService.notificarAdministradores("VENTA_PAYJOY", recortarAviso("Venta a crédito con PayJoy: " + equipos + cierre), "#/caja");
        }
        BigDecimal porTransferencia = BigDecimal.ZERO;
        List<String> folios = new ArrayList<>();
        if (dto.getMetodoPago() != null && dto.getMetodoPago() == METODO_TRANSFERENCIA) {
            porTransferencia = montoAbonado;
        } else if (dto.getMetodoPago() != null && dto.getMetodoPago() == METODO_MIXTO && dto.getPagos() != null) {
            for (VentaPagoDetalleRequestDto p : dto.getPagos()) {
                if (p.getMetodoPago() == null || p.getMetodoPago() != METODO_TRANSFERENCIA) continue;
                porTransferencia = porTransferencia.add(p.getMonto());
                if (p.getFolioOperacion() != null && !p.getFolioOperacion().isBlank()) folios.add(p.getFolioOperacion().trim());
            }
        }
        if (porTransferencia.signum() > 0) {
            String referencia = folios.isEmpty() ? "" : " (referencia " + String.join(", ", folios) + ")";
            notificacionService.notificarAdministradores("VENTA_TRANSFERENCIA",
                    recortarAviso("Cobro por transferencia de " + dineroAviso(porTransferencia) + referencia + cierre), "#/caja");
        }
    }

    /** «$1,500» o «$1,500.50»: sin centavos cuando son cero. */
    static String dineroAviso(BigDecimal monto) {
        BigDecimal m = monto.setScale(2, RoundingMode.HALF_UP);
        return String.format(java.util.Locale.US, m.stripTrailingZeros().scale() <= 0 ? "$%,.0f" : "$%,.2f", m);
    }

    /** El título de un aviso cabe en 255 caracteres. */
    static String recortarAviso(String texto) {
        return texto.length() <= 250 ? texto : texto.substring(0, 247) + "...";
    }

    /** ¿Este renglón es un equipo financiado con PayJoy? Lo dice su enganche o su plazo. */
    private static boolean esRenglonPayjoy(VentaDetalleRequestDto d) {
        return d.getEnganchePayjoy() != null || d.getPlazoMesesPayjoy() != null || d.getPlazoSemanasPayjoy() != null;
    }

    /**
     * En una venta con PayJoy el desglose solo aplica al pago Mixto y debe sumar exactamente lo que se cobra hoy (enganches y demás
     * artículos): así cada peso queda con su forma de pago y la caja registra solo el efectivo.
     */
    private void validarDesglosePayjoy(VentaRequestDto dto, BigDecimal cobradoHoy) {
        boolean mixto = dto.getMetodoPago() != null && dto.getMetodoPago() == METODO_MIXTO;
        List<VentaPagoDetalleRequestDto> pagos = dto.getPagos();
        boolean hayPagos = pagos != null && !pagos.isEmpty();
        if (!mixto) {
            if (hayPagos) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El desglose de pagos solo aplica al método Mixto (4).");
            }
            return;
        }
        if (!hayPagos || pagos.size() < 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Un pago Mixto requiere el desglose (pagos) con al menos 2 líneas.");
        }
        BigDecimal suma = BigDecimal.ZERO;
        for (VentaPagoDetalleRequestDto p : pagos) {
            if (p.getMetodoPago() == null || !METODOS_DESGLOSE.contains(p.getMetodoPago())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Método de pago no válido en el desglose: " + p.getMetodoPago()
                        + " (use 1 Efectivo, 2 Tarjeta, 3 Transferencia o 5 PayJoy).");
            }
            suma = suma.add(p.getMonto());
        }
        if (suma.compareTo(cobradoHoy) != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El desglose ($" + suma + ") debe sumar lo que se cobra hoy ($" + cobradoHoy + ").");
        }
    }

    // ── Pago Mixto ───────────────────────────────────────────────────────────

    /**
     * Monto abonado de la venta. En un pago Mixto es la suma del desglose (que no puede superar el total
     * ni contradecir un montoAbonado explícito); en los demás casos, lo indicado o el total.
     */
    private BigDecimal resolverMontoAbonado(VentaRequestDto dto, BigDecimal total, boolean desdeOrden) {
        boolean mixto = dto.getMetodoPago() != null && dto.getMetodoPago() == METODO_MIXTO;
        List<VentaPagoDetalleRequestDto> pagos = dto.getPagos();
        boolean hayPagos = pagos != null && !pagos.isEmpty();

        if (!mixto) {
            if (hayPagos) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El desglose de pagos solo aplica al método Mixto (4).");
            }
            return dto.getMontoAbonado() != null ? dto.getMontoAbonado() : total;
        }

        // Con anticipo basta una línea: puede ser que todo ya esté pagado.
        boolean conAnticipo = desdeOrden && hayPagos
                && pagos.stream().anyMatch(p -> p.getMetodoPago() != null
                        && (p.getMetodoPago() == METODO_ANTICIPO || p.getMetodoPago() == METODO_CREDITO_DEVOLUCION));
        if (!hayPagos || (pagos.size() < 2 && !conAnticipo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Un pago Mixto requiere el desglose (pagos) con al menos 2 líneas.");
        }
        BigDecimal suma = BigDecimal.ZERO;
        for (VentaPagoDetalleRequestDto p : pagos) {
            boolean esAnticipo = desdeOrden && p.getMetodoPago() != null
                    && (p.getMetodoPago() == METODO_ANTICIPO || p.getMetodoPago() == METODO_CREDITO_DEVOLUCION);
            if (p.getMetodoPago() == null || (!esAnticipo && !METODOS_DESGLOSE.contains(p.getMetodoPago()))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Método de pago no válido en el desglose: " + p.getMetodoPago()
                                + " (use 1 Efectivo, 2 Tarjeta, 3 Transferencia o 5 PayJoy).");
            }
            suma = suma.add(p.getMonto());
        }
        if (suma.compareTo(total) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El desglose ($" + suma + ") supera el total de la venta ($" + total + ").");
        }
        if (dto.getMontoAbonado() != null && dto.getMontoAbonado().compareTo(suma) != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El monto abonado ($" + dto.getMontoAbonado() + ") no coincide con la suma del desglose ($" + suma + ").");
        }
        return suma;
    }

    private void guardarDesglose(Venta venta, VentaRequestDto dto) {
        if (venta.getMetodoPago() == null || venta.getMetodoPago() != METODO_MIXTO) return;
        for (VentaPagoDetalleRequestDto p : dto.getPagos()) {
            ventaPagoDetalleRepository.save(VentaPagoDetalle.builder()
                    .venta(venta)
                    .metodoPago(p.getMetodoPago())
                    .monto(p.getMonto())
                    .folioOperacion(p.getFolioOperacion())
                    .build());
        }
    }

    private BigDecimal efectivoDelDesglose(VentaRequestDto dto) {
        return dto.getPagos().stream()
                .filter(p -> p.getMetodoPago() == METODO_EFECTIVO)
                .map(VentaPagoDetalleRequestDto::getMonto)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private List<VentaPagoDetalleResponseDto> desgloseDe(Venta venta) {
        if (venta.getMetodoPago() == null || venta.getMetodoPago() != METODO_MIXTO) return List.of();
        return ventaPagoDetalleRepository.findByVenta_IdventaOrderByIdpagoDetalle(venta.getIdventa()).stream()
                .map(p -> VentaPagoDetalleResponseDto.builder()
                        .metodoPago(p.getMetodoPago())
                        .descripcionMetodoPago(descripcionMetodoPago(p.getMetodoPago()))
                        .monto(p.getMonto())
                        .folioOperacion(p.getFolioOperacion())
                        .build())
                .collect(Collectors.toList());
    }

    // ── Consultas ────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public VentaResponseDto obtenerPorId(Integer idventa) {
        Venta venta = buscarOFallar(idventa);
        return toResponseDto(venta, ventaDetalleRepository.findByVenta_Idventa(idventa));
    }

    /** Un administrador consulta cualquier venta; los demás, solo las de su tienda. */
    @Transactional(readOnly = true)
    public void validarAccesoAVenta(Integer codtiDeLaVenta, String username) {
        Usuario u = usuarioRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario autenticado no encontrado"));
        if (u.getRol() == Rol.ROOT || u.getRol() == Rol.ADMIN || u.getRol() == Rol.VENDEDOR) return;
        if (u.getTienda() == null || !u.getTienda().getCodti().equals(codtiDeLaVenta)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo puedes consultar las ventas de tu tienda.");
        }
    }

    /** La venta hecha sin conexión con ese folio provisional del ticket. */
    @Transactional(readOnly = true)
    public VentaResponseDto obtenerPorFolioLocal(String folioLocal) {
        Venta v = ventaRepository.findByFolioLocal(folioLocal == null ? "" : folioLocal.trim().toUpperCase())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una venta con el folio " + folioLocal + " (quizá aún no se envía desde la sucursal)."));
        return toResponseDto(v, ventaDetalleRepository.findByVenta_Idventa(v.getIdventa()));
    }

    @Transactional(readOnly = true)
    public List<VentaResponseDto> listarPorTienda(Integer codti, LocalDateTime desde, LocalDateTime hasta) {
        LocalDateTime desdeEfectivo = desde != null ? desde : LocalDateTime.now().toLocalDate().atStartOfDay();
        LocalDateTime hastaEfectivo = hasta != null ? hasta : LocalDateTime.now();
        return ventaRepository.findByTienda_CodtiAndFechaVentaBetweenOrderByFechaVentaDesc(codti, desdeEfectivo, hastaEfectivo)
                .stream()
                .map(v -> toResponseDto(v, ventaDetalleRepository.findByVenta_Idventa(v.getIdventa())))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<VentaResponseDto> listarPorCliente(Integer idcliente) {
        return ventaRepository.findByCliente_IdclienteOrderByFechaVentaDesc(idcliente)
                .stream()
                .map(v -> toResponseDto(v, ventaDetalleRepository.findByVenta_Idventa(v.getIdventa())))
                .collect(Collectors.toList());
    }

    // ── Cancelar ─────────────────────────────────────────────────────────────

    @Transactional
    public VentaResponseDto cancelar(Integer idventa, Integer idUsuario) {
        Venta venta = buscarOFallar(idventa);

        if (venta.getEstado() != null && venta.getEstado() == ESTADO_CANCELADA) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La venta " + idventa + " ya está cancelada.");
        }

        // Una venta que salió de una orden de servicio (con su anticipo) no se cancela por separado.
        if (ordenServicioRepository.existsByVenta_Idventa(idventa)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La venta " + idventa + " salió de una orden de servicio y no se puede cancelar por separado.");
        }

        if (devolucionRepository.existeVigenteDeVenta(idventa)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La venta " + idventa + " tiene una devolución pendiente o procesada y no se puede cancelar.");
        }

        // Antes de revertir nada: si la venta tiene una cuenta por cobrar con abonos, se bloquea.
        cuentaPorCobrarService.cancelarPorVenta(idventa);

        List<VentaDetalle> detalles = ventaDetalleRepository.findByVenta_Idventa(idventa);

        for (VentaDetalle detalle : detalles) {
            if (detalle.getImei() != null) {
                revertirImei(detalle.getImei(), idventa);
            } else if (detalle.getCodpro() != null) {
                revertirStockAccesorio(detalle.getCodpro(), venta.getTienda().getCodti(), detalle.getCantidad(), idventa);
            }
        }

        venta.setEstado(ESTADO_CANCELADA);
        venta = ventaRepository.save(venta);

        // Revierte la entrada de caja de la venta (si la hubo)
        Usuario usuario = usuarioRepository.findById(idUsuario)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Usuario no encontrado"));
        movimientoCajaService.registrarCancelacionVenta(venta, usuario);

        return toResponseDto(venta, detalles);
    }

    private void revertirImei(String imei, Integer idventa) {
        ProductoImei pi = productoImeiRepository.findByImei(imei)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "El IMEI '" + imei + "' de esta venta ya no existe en el sistema."));

        if (!"VENDIDO".equals(pi.getEstado())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "El IMEI '" + imei + "' ya no está en estado VENDIDO (estado actual: " + pi.getEstado() +
                            "); no se puede revertir automáticamente.");
        }
        pi.setEstado(ProductoImei.DISPONIBLE);
        productoImeiRepository.save(pi);
        movimientoInventarioService.registrarEquipo(pi, +1, "CANCELACION_VENTA", null, "Venta #" + idventa);
    }

    private void revertirStockAccesorio(String codpro, Integer codti, Short cantidad, Integer idventa) {
        // El mismo código existe en varias sucursales: se revierte el de la tienda donde se vendió.
        Producto producto = productoRepository.findByCodproAndTienda_Codti(codpro, codti).orElse(null);
        if (producto == null || producto.getProductoMaster().getTipo() == TipoProducto.SERVICIO) {
            return; // no hay stock que revertir (producto ya no existe, o es un servicio)
        }
        BigDecimal stockActual = producto.getStock() != null ? producto.getStock() : BigDecimal.ZERO;
        producto.setStock(stockActual.add(BigDecimal.valueOf(cantidad)));
        productoRepository.save(producto);
        movimientoInventarioService.registrar(producto, stockActual, "CANCELACION_VENTA", null, "Venta #" + idventa);
    }

    // ── Resolución de líneas ─────────────────────────────────────────────────

    /** Datos ya validados de una línea de venta, antes de tocar la base de datos. */
    private static class LineaResuelta {
        ProductoMaster productoMaster;
        Producto producto;      // accesorios y servicios; null en un equipo
        ProductoImei unidad;    // solo equipos (celular o tablet): la unidad que se vende
        String imei; // solo equipos
        Short cantidadSolicitada;
        BigDecimal costoUnitarioCompra;
        BigDecimal precioUnitarioBase;
        BigDecimal precioUnitarioFinal;
        String avisoPrecio;   // solo en ventas sin conexión: el precio cobrado no coincide con el del sistema
        BigDecimal subtotal;
        Boolean esRegalo;
        BigDecimal enganchePayjoy;     // solo venta a crédito PayJoy
        Integer plazoSemanasPayjoy;    // solo venta a crédito PayJoy
        Integer plazoMesesPayjoy;      // solo venta a crédito PayJoy
        VentaDetalleRequestDto solicitud;   // lo que pidió el cliente del servicio para esta línea
        SolicitudDescuento descuentoAprobado;   // el descuento que un administrador aprobó para esta línea, si lo trae
        String promoTipo;              // CHIP, MICA o PROTECTOR si la línea recibió la promoción de equipo
        boolean regaloPorPromocion;    // la promoción de equipo la deja en $0: es un regalo que no necesita autorización

        boolean precioAutorizado() { return avisoPrecio != null; }
    }

    /** Los datos de la línea y el precio del sistema (sin promoción); el precio cobrado se valida en {@link #validarPrecioYRegalo}. */
    private LineaResuelta resolverLinea(VentaDetalleRequestDto d, Tienda tienda, boolean sinConexion, boolean esPayjoy, boolean desdeOrden) {
        // Un equipo se vende por su IMEI: la unidad ya sabe de qué artículo es
        ProductoImei unidadPedida = d.getImei() != null && !d.getImei().isBlank()
                ? productoImeiRepository.findByImei(d.getImei().trim().toUpperCase()).orElse(null) : null;
        if (d.getIdprodmaster() == null && unidadPedida == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, d.getImei() != null && !d.getImei().isBlank()
                    ? "El IMEI '" + d.getImei() + "' no está registrado." : "Indique el artículo (idprodmaster) o el IMEI del equipo.");
        }
        ProductoMaster master = d.getIdprodmaster() != null
                ? productoMasterRepository.findById(d.getIdprodmaster())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "Producto maestro no encontrado: " + d.getIdprodmaster()))
                : unidadPedida.getProductoMaster();

        LineaResuelta linea = new LineaResuelta();
        linea.solicitud = d;
        linea.productoMaster = master;
        linea.cantidadSolicitada = d.getCantidad();
        linea.esRegalo = Boolean.TRUE.equals(d.getEsRegalo());

        if (master.getTipo() == TipoProducto.CELULAR || master.getTipo() == TipoProducto.TABLET) {
            if (d.getImei() == null || d.getImei().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Debe indicar el IMEI o serie para vender el equipo '" + master.getNombreBase() + "'.");
            }
            if (d.getCantidad() == null || d.getCantidad() != 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Cada línea de un equipo debe tener cantidad = 1 (un IMEI por línea). IMEI: " + d.getImei());
            }

            ProductoImei pi = unidadPedida;
            if (pi == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "El IMEI '" + d.getImei() + "' no está registrado.");
            }
            if (pi.getTienda() == null || !pi.getTienda().getCodti().equals(tienda.getCodti())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El IMEI '" + d.getImei() + "' pertenece a otra tienda.");
            }
            if (!pi.getProductoMaster().getIdprodmaster().equals(master.getIdprodmaster())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El IMEI '" + d.getImei() + "' no corresponde al artículo indicado.");
            }
            if (!ProductoImei.DISPONIBLE.equals(pi.getEstado())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El IMEI '" + d.getImei() + "' no está disponible (Estado: " + pi.getEstado() + ").");
            }

            linea.unidad = pi;
            linea.imei = pi.getImei();
            // El costo y el precio de ESTA unidad. El descuento automático (si alguna regla aplica ahora) se resta del precio de lista.
            linea.costoUnitarioCompra = pi.getCosto() != null ? pi.getCosto() : BigDecimal.ZERO;
            BigDecimal lista = pi.getPrecioVenta() != null ? pi.getPrecioVenta() : BigDecimal.ZERO;
            linea.precioUnitarioBase = lista.subtract(
                    descuentoService.calcularDescuento(master, tienda.getCodti(), lista, LocalDateTime.now()));

        } else {
            // La refacción de una orden de servicio puede salir del inventario del taller aunque la venta (y la caja) sea de la sucursal
            Tienda deDonde = tienda;
            if (desdeOrden && d.getCodtiStock() != null && !d.getCodtiStock().equals(tienda.getCodti())) {
                deDonde = tiendaRepository.findById(d.getCodtiStock())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tienda no encontrada: " + d.getCodtiStock()));
            }
            Producto producto = resolverProductoNoSerial(d, master, deDonde);

            if (master.getTipo() != TipoProducto.SERVICIO) {
                BigDecimal cantidad = BigDecimal.valueOf(d.getCantidad());
                BigDecimal stockActual = producto.getStock() != null ? producto.getStock() : BigDecimal.ZERO;
                if (!sinConexion && stockActual.subtract(cantidad).compareTo(BigDecimal.ZERO) < 0) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Stock insuficiente para '" + master.getNombreBase() + "'. Disponible: " +
                                    stockActual + ", solicitado: " + cantidad);
                }
            }

            linea.producto = producto;
            linea.costoUnitarioCompra = producto.getPreciopro();
            // Igual que arriba: el descuento automático (si alguna regla aplica ahora) se resta del
            // precio de lista; ni un vendedor ni un administrador lo capturan a mano al vender.
            linea.precioUnitarioBase = producto.getPreciopub().subtract(
                    descuentoService.calcularDescuento(producto, producto.getPreciopub(), LocalDateTime.now()));
        }

        if (d.getPrecioUnitarioFinal() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta el precio de '" + master.getNombreBase() + "'.");
        }
        linea.precioUnitarioFinal = d.getPrecioUnitarioFinal();
        if (esPayjoy) {
            if (master.getTipo() != TipoProducto.CELULAR && master.getTipo() != TipoProducto.TABLET) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "PayJoy solo financia equipos (celular/tablet): '" + master.getNombreBase() + "'.");
            }
            if (d.getEnganchePayjoy() == null || d.getEnganchePayjoy().signum() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique el enganche de '" + master.getNombreBase() + "'.");
            }
            if (d.getEnganchePayjoy().compareTo(linea.precioUnitarioFinal) >= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El enganche de '" + master.getNombreBase() + "' debe ser menor al precio del equipo.");
            }
            if (d.getPlazoMesesPayjoy() != null) {
                if (!PLAZOS_PAYJOY_MESES.contains(d.getPlazoMesesPayjoy()))
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El plazo de PayJoy es de 3, 6, 9 o 12 meses.");
                linea.plazoMesesPayjoy = d.getPlazoMesesPayjoy();
                linea.plazoSemanasPayjoy = Math.round(d.getPlazoMesesPayjoy() * 52f / 12f);   // 13, 26, 39 o 52 semanas
            } else if (d.getPlazoSemanasPayjoy() == null || d.getPlazoSemanasPayjoy() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indique el plazo de PayJoy de '" + master.getNombreBase() + "' (3, 6, 9 o 12 meses).");
            } else {
                linea.plazoSemanasPayjoy = d.getPlazoSemanasPayjoy();   // equipos viejos que mandan semanas
            }
            linea.enganchePayjoy = d.getEnganchePayjoy();
        }
        return linea;
    }

    /**
     * Aplica la promoción de equipo (un chip de regalo y descuento en una mica y un protector por cada equipo vendido) al precio del
     * sistema de cada línea. Una línea solo puede quedar con promoción completa o sin ella: si la promoción alcanza solo para
     * algunas de sus piezas, el punto de venta debe mandarlas en renglones separados.
     */
    /**
     * Lo que ya cuentan para la promoción las otras ventas del mismo carrito (el punto de venta lo parte por forma de pago): los
     * equipos vendidos y las piezas que ya recibieron la promoción. Solo valen las ventas completadas de este mismo vendedor y sucursal.
     */
    private PromocionEquipoService.Previos previosDeLaOperacion(VentaRequestDto dto, Tienda tienda, Usuario vendedor) {
        if (dto.getIdOperacion() == null || dto.getIdOperacion().isBlank()) return PromocionEquipoService.Previos.NINGUNOS;
        int equipos = 0;
        java.util.Map<String, Integer> usadas = new java.util.HashMap<>();
        for (Venta v : ventaRepository.findByIdOperacion(dto.getIdOperacion().trim())) {
            if (v.getEstado() == null || v.getEstado() != ESTADO_COMPLETADA) continue;
            if (!v.getTienda().getCodti().equals(tienda.getCodti())
                    || !v.getUsuarioVendedor().getIdusuario().equals(vendedor.getIdusuario())) continue;
            for (VentaDetalle d : ventaDetalleRepository.findByVenta_Idventa(v.getIdventa())) {
                TipoProducto t = d.getProductoMaster().getTipo();
                if (t == TipoProducto.CELULAR || t == TipoProducto.TABLET) equipos += d.getCantidad();
                if (d.getPromoTipo() != null) usadas.merge(d.getPromoTipo(), (int) d.getCantidad(), Integer::sum);
            }
        }
        return new PromocionEquipoService.Previos(equipos, usadas);
    }

    private void aplicarPromocionEquipo(List<LineaResuelta> lineas, PromocionEquipoService.Previos previos) {
        List<PromocionEquipoService.EntradaLinea> entradas = lineas.stream()
                .map(l -> new PromocionEquipoService.EntradaLinea(l.productoMaster.getTipo(),
                        PromocionEquipoService.ruta(l.productoMaster.getCategoria()), l.precioUnitarioBase, l.cantidadSolicitada))
                .toList();
        List<PromocionEquipoService.Beneficio> beneficios = promocionEquipoService.calcularConPrevios(entradas, previos);
        for (int i = 0; i < lineas.size(); i++) {
            LineaResuelta linea = lineas.get(i);
            PromocionEquipoService.Beneficio b = beneficios.get(i);
            if (b.piezas() == 0) continue;
            if (b.piezas() < linea.cantidadSolicitada) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La promoción de equipo alcanza para " + b.piezas()
                        + " pieza(s) de '" + linea.productoMaster.getNombreBase() + "': mándelas en un renglón aparte del resto.");
            }
            linea.precioUnitarioBase = linea.precioUnitarioBase.subtract(b.descuentoPorPieza());
            linea.regaloPorPromocion = linea.precioUnitarioBase.signum() == 0;
            linea.promoTipo = b.tipo();
        }
    }

    /**
     * Si la línea trae un descuento que un administrador aprobó, lo resta del precio del sistema. Sin conexión, un descuento que no
     * se puede validar simplemente no se aplica (el precio cobrado distinto queda anotado como en cualquier venta sin conexión).
     */
    private void aplicarDescuentoAprobado(LineaResuelta linea, Usuario vendedor, Integer codti, boolean sinConexion) {
        Integer id = linea.solicitud.getIdSolicitudDescuento();
        if (id == null) return;
        SolicitudDescuento s;
        try {
            s = solicitudDescuentoService.validarParaVenta(id, vendedor, codti, linea.productoMaster, linea.imei);
        } catch (ResponseStatusException e) {
            if (sinConexion) return;
            throw e;
        }
        BigDecimal conDescuento = linea.precioUnitarioBase.subtract(s.getDescuentoPorPieza());
        if (conDescuento.signum() <= 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El descuento aprobado de '" + linea.productoMaster.getNombreBase()
                    + "' no puede dejar el precio en $0 o menos.");
        linea.precioUnitarioBase = conDescuento;
        linea.descuentoAprobado = s;
    }

    /** Un descuento aprobado alcanza para las piezas que se pidieron, sumando todas las líneas que lo usan. */
    private void validarCantidadesDeDescuentos(List<LineaResuelta> lineas) {
        java.util.Map<Integer, Integer> usadas = new java.util.HashMap<>();
        for (LineaResuelta l : lineas) {
            if (l.descuentoAprobado == null) continue;
            int total = usadas.merge(l.descuentoAprobado.getIdsolicitud(), (int) l.cantidadSolicitada, Integer::sum);
            if (total > l.descuentoAprobado.getCantidad())
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El descuento aprobado de '" + l.productoMaster.getNombreBase()
                        + "' es para " + l.descuentoAprobado.getCantidad() + " pieza(s); el carrito lleva " + total + ".");
        }
    }

    private static boolean usaTarjeta(VentaRequestDto dto) {
        if (dto.getMetodoPago() != null && dto.getMetodoPago() == METODO_TARJETA) return true;
        return dto.getPagos() != null && dto.getPagos().stream().anyMatch(p -> p.getMetodoPago() != null && p.getMetodoPago() == METODO_TARJETA);
    }

    /** Valida el precio y el regalo de la línea contra lo que cobra el sistema, y calcula su subtotal. */
    private void validarPrecioYRegalo(LineaResuelta linea, Usuario vendedor, Integer codti, boolean desdeOrden, boolean sinConexion) {
        VentaDetalleRequestDto d = linea.solicitud;
        ProductoMaster master = linea.productoMaster;
        aplicarDescuentoAprobado(linea, vendedor, codti, sinConexion);
        // Un artículo que la promoción deja en $0 es un regalo aunque el punto de venta no lo haya marcado, y no necesita autorización.
        if (linea.regaloPorPromocion && linea.precioUnitarioFinal.signum() == 0) linea.esRegalo = true;
        validarRegalo(linea, vendedor, desdeOrden || linea.regaloPorPromocion);
        // El precio lo pone el sistema (el del producto en Inventario o el propio de la unidad): ni un vendedor ni un
        // administrador lo cambian al vender; solo se cambia en Inventario. Excepciones: un regalo ($0, autorizado), las líneas
        // que arma una orden de servicio o una devolución, y una venta hecha SIN CONEXIÓN, que puede traer el precio de antes
        // de que cambiara: esa se acepta (ya ocurrió) y queda anotado el aviso en sus observaciones.
        BigDecimal precioSistema = linea.precioUnitarioBase.setScale(2, RoundingMode.HALF_UP);
        BigDecimal precioCobrado = d.getPrecioUnitarioFinal().setScale(2, RoundingMode.HALF_UP);
        if (!desdeOrden && !linea.esRegalo && precioSistema.compareTo(precioCobrado) != 0) {
            if (!sinConexion) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El precio de '" + master.getNombreBase() + "' es $" + precioSistema
                        + " y no se puede vender a $" + precioCobrado + ". Solo un administrador cambia los precios, en Inventario.");
            }
            linea.avisoPrecio = master.getNombreBase() + " (sistema $" + precioSistema + ", cobrado $" + precioCobrado + ")";
        }
        linea.subtotal = linea.precioUnitarioFinal.multiply(BigDecimal.valueOf(linea.cantidadSolicitada));
    }

    /** Observaciones de la venta más, si las hay, los avisos de precio distinto al del sistema (ventas sin conexión). */
    private String observacionesConAvisos(String observaciones, List<LineaResuelta> lineas) {
        String avisos = lineas.stream().map(l -> l.avisoPrecio).filter(java.util.Objects::nonNull).collect(Collectors.joining("; "));
        if (avisos.isEmpty()) return observaciones;
        String texto = (observaciones == null || observaciones.isBlank() ? "" : observaciones.trim() + " · ") + "PRECIO DISTINTO AL DEL SISTEMA: " + avisos;
        return texto.length() > 255 ? texto.substring(0, 252) + "..." : texto;
    }

    /**
     * Un precio de $0 solo es válido en un artículo marcado como regalo, y un regalo debe costar $0.
     * Los vendedores no pueden regalar: lo autoriza un encargado o un administrador.
     */
    private void validarRegalo(LineaResuelta linea, Usuario vendedor, boolean regaloYaAutorizado) {
        boolean precioCero = linea.precioUnitarioFinal.signum() == 0;
        if (linea.esRegalo) {
            if (!precioCero) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Un artículo de regalo debe tener precio $0: '" + linea.productoMaster.getNombreBase() + "'.");
            }
            // En la venta de una orden de servicio el regalo ya lo autorizó un encargado al agregarlo a la orden.
            if (!regaloYaAutorizado && vendedor.getRol() == Rol.VENDEDOR) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Solo un encargado o un administrador puede autorizar un regalo.");
            }
        } else if (precioCero) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Un precio de $0 solo se permite en artículos marcados como regalo (esRegalo): '"
                            + linea.productoMaster.getNombreBase() + "'.");
        }
    }

    private Producto resolverProductoNoSerial(VentaDetalleRequestDto d, ProductoMaster master, Tienda tienda) {
        if (d.getCodpro() != null && !d.getCodpro().isBlank()) {
            return productoRepository.findByCodproAndTienda_Codti(d.getCodpro(), tienda.getCodti())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                            "El producto '" + d.getCodpro() + "' no existe en la tienda " + tienda.getCodti()));
        }

        List<Producto> candidatos = productoRepository
                .findByProductoMaster_IdprodmasterAndTienda_CodtiAndActivoTrue(master.getIdprodmaster(), tienda.getCodti());
        if (candidatos.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "No hay stock registrado de '" + master.getNombreBase() + "' en la tienda " + tienda.getCodti());
        }
        // Una tienda puede tener el mismo artículo con varios códigos (cada lote trae su etiqueta): sin un código
        // explícito se vende del primero (el más antiguo) que alcance para la cantidad pedida, no del primero a secas.
        BigDecimal pedida = d.getCantidad() == null ? BigDecimal.ONE : BigDecimal.valueOf(d.getCantidad());
        return candidatos.stream()
                .sorted(java.util.Comparator.comparing(Producto::getIdproducto, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .filter(p -> p.getStock() != null && p.getStock().compareTo(pedida) >= 0)
                .findFirst()
                .orElse(candidatos.get(0));
    }

    private void aplicarDescuentoStock(LineaResuelta linea, Venta venta, boolean sinConexion) {
        if (linea.unidad != null) {
            ProductoImei pi = productoImeiRepository.findByImei(linea.imei)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                            "El IMEI '" + linea.imei + "' dejó de existir durante el procesamiento de la venta."));
            if (!ProductoImei.DISPONIBLE.equals(pi.getEstado())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "El IMEI '" + linea.imei + "' ya no está disponible (Estado: " + pi.getEstado() + ").");
            }
            pi.setEstado(ProductoImei.VENDIDO);
            productoImeiRepository.save(pi);
            movimientoInventarioService.registrarEquipo(pi, -1, "VENTA", venta.getFolioLocal() != null ? "Venta hecha sin conexión (" + venta.getFolioLocal() + ")" : null,
                    "Venta #" + venta.getIdventa(), venta.getFechaVenta());

        } else if (linea.productoMaster.getTipo() != TipoProducto.SERVICIO) {
            BigDecimal cantidad = BigDecimal.valueOf(linea.cantidadSolicitada);
            BigDecimal stockActual = linea.producto.getStock() != null ? linea.producto.getStock() : BigDecimal.ZERO;
            BigDecimal nuevo = stockActual.subtract(cantidad);
            if (!sinConexion && nuevo.compareTo(BigDecimal.ZERO) < 0) {
                // Reconfirmar al momento de aplicar (defensa extra ante concurrencia).
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Stock insuficiente para '" + linea.productoMaster.getNombreBase() +
                                "' al momento de confirmar la venta.");
            }
            linea.producto.setStock(nuevo);
            productoRepository.save(linea.producto);
            movimientoInventarioService.registrar(linea.producto, stockActual, "VENTA", venta.getFolioLocal() != null ? "Venta hecha sin conexión (" + venta.getFolioLocal() + ")" : null,
                    "Venta #" + venta.getIdventa(), venta.getFechaVenta());
        }
    }

    // ── Mapeo a DTO ──────────────────────────────────────────────────────────

    private VentaResponseDto toResponseDto(Venta venta, List<VentaDetalle> detalles) {
        BigDecimal total = venta.getTotal() != null ? venta.getTotal() : BigDecimal.ZERO;
        BigDecimal abonado = venta.getMontoAbonado() != null ? venta.getMontoAbonado() : BigDecimal.ZERO;
        BigDecimal cambio = abonado.subtract(total);
        if (cambio.compareTo(BigDecimal.ZERO) < 0) cambio = BigDecimal.ZERO;

        return VentaResponseDto.builder()
                .idventa(venta.getIdventa())
                .codti(venta.getTienda().getCodti())
                .nombreTienda(venta.getTienda().getNombre())
                .idCaja(venta.getCaja().getIdCaja())
                .nombreCaja(venta.getCaja().getNombreCaja())
                .idcliente(venta.getCliente() != null ? venta.getCliente().getIdcliente() : null)
                .nombreCliente(venta.getCliente() != null ? venta.getCliente().getNombreCompleto() : null)
                .telefonoCliente(venta.getCliente() != null ? venta.getCliente().getTelefono() : null)
                .usernameVendedor(venta.getUsuarioVendedor().getUsername())
                .folioLocal(venta.getFolioLocal())
                .nombreVendedor(venta.getUsuarioVendedor().getNombreCompleto())
                .tipoComprobante(venta.getTipoComprobante())
                .descripcionComprobante(descripcionComprobante(venta.getTipoComprobante()))
                .metodoPago(venta.getMetodoPago())
                .descripcionMetodoPago(descripcionMetodoPago(venta.getMetodoPago()))
                .tipoVenta(venta.getTipoVenta())
                .descripcionTipoVenta(descripcionTipoVenta(venta.getTipoVenta()))
                .estado(venta.getEstado())
                .descripcionEstado(descripcionEstado(venta.getEstado()))
                .total(total)
                .montoAbonado(abonado)
                .cambio(cambio)
                .observaciones(venta.getObservaciones())
                .fechaVenta(venta.getFechaVenta())
                .detalles(detalles.stream().map(this::toDetalleDto).collect(Collectors.toList()))
                .pagos(desgloseDe(venta))
                .build();
    }

    private boolean veCostos() {
        return permisoService != null && permisoService.tiene(com.skycel.backend.domain.enums.Permiso.COSTOS_VER.name());
    }

    private VentaDetalleResponseDto toDetalleDto(VentaDetalle d) {
        BigDecimal cantidad = BigDecimal.valueOf(d.getCantidad());
        return VentaDetalleResponseDto.builder()
                .iddetalleVenta(d.getIddetalleVenta())
                .idprodmaster(d.getProductoMaster().getIdprodmaster())
                .nombreProducto(d.getProductoMaster().getNombreBase())
                .codpro(d.getCodpro())
                .cantidad(d.getCantidad())
                .precioUnitarioBase(d.getPrecioUnitarioBase())
                .precioUnitarioFinal(d.getPrecioUnitarioFinal())
                .costoUnitarioCompra(veCostos() ? d.getCostoUnitarioCompra() : null)   // el costo solo lo ve quien tiene COSTOS_VER
                .subtotal(d.getPrecioUnitarioFinal().multiply(cantidad))
                .imei(d.getImei())
                .esRegalo(d.getEsRegalo())
                .enganchePayjoy(d.getEnganchePayjoy())
                .plazoSemanasPayjoy(d.getPlazoSemanasPayjoy())
                .plazoMesesPayjoy(d.getPlazoMesesPayjoy())
                .precioAutorizado(d.getPrecioAutorizado())
                .build();
    }

    private String descripcionComprobante(Byte tipo) {
        if (tipo == null) return "Ticket";
        return switch (tipo) {
            case 2 -> "Factura";
            default -> "Ticket";
        };
    }

    private String descripcionMetodoPago(Byte metodo) {
        if (metodo == null) return "Efectivo";
        return switch (metodo) {
            case 2 -> "Tarjeta";
            case 3 -> "Transferencia";
            case 4 -> "Mixto";
            case 5 -> "PayJoy";
            case 6 -> "Anticipo";
            case 7 -> "Crédito por devolución";
            default -> "Efectivo";
        };
    }

    private String descripcionTipoVenta(Byte tipoVenta) {
        return tipoVenta != null && tipoVenta == TIPO_VENTA_CREDITO_PAYJOY ? "Crédito PayJoy" : "Normal";
    }

    private String descripcionEstado(Byte estado) {
        if (estado == null) return "Desconocido";
        return switch (estado) {
            case 2 -> "Cancelada";
            default -> "Completada";
        };
    }

    private Venta buscarOFallar(Integer idventa) {
        return ventaRepository.findById(idventa)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Venta no encontrada: " + idventa));
    }
}
