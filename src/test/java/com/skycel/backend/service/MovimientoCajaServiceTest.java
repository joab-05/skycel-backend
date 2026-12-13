package com.skycel.backend.service;

import com.skycel.backend.domain.entity.*;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.dto.caja.MovimientoCajaRequestDto;
import com.skycel.backend.dto.caja.MovimientoCajaResponseDto;
import com.skycel.backend.repository.CajaRepository;
import com.skycel.backend.repository.CatMotivoRepository;
import com.skycel.backend.repository.MovimientoCajaRepository;
import com.skycel.backend.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Pruebas unitarias de MovimientoCajaService (sin Spring ni base de datos). */
@ExtendWith(MockitoExtension.class)
class MovimientoCajaServiceTest {

    @Mock private MovimientoCajaRepository movimientoCajaRepository;
    @Mock private CajaRepository           cajaRepository;
    @Mock private CatMotivoRepository      catMotivoRepository;
    @Mock private UsuarioRepository        usuarioRepository;
    @Mock private com.skycel.backend.security.SesionActual sesionActual;
    @Mock private com.skycel.backend.repository.SesionCajaRepository sesionCajaRepository;
    @Mock private NotificacionService notificacionService;

    @InjectMocks
    private MovimientoCajaService service;

    private static final Integer ID_CAJA = 1;

    private Tienda tienda;
    private Tienda otraTienda;
    private Caja caja;
    private Usuario encargado;
    private Usuario admin;
    private CatMotivo gasto;

    @BeforeEach
    void setUp() {
        tienda = Tienda.builder().codti(2).nombre("Zocalo").build();
        otraTienda = Tienda.builder().codti(3).nombre("Corpo").build();
        caja = Caja.builder().idCaja(ID_CAJA).nombreCaja("Caja Zocalo").tienda(tienda).build();
        encargado = Usuario.builder().idusuario(4).username("abigail").nombreCompleto("Abigail")
                .rol(Rol.ENCARGADO_TIENDA).tienda(tienda).build();
        admin = Usuario.builder().idusuario(1).username("root").nombreCompleto("Root")
                .rol(Rol.ROOT).tienda(tienda).build();
        gasto = CatMotivo.builder().idmotivo(5).nombre("Gasto operativo").tipoMov((byte) 2).catSat((byte) 1).activo(true).build();

        lenient().when(cajaRepository.findById(ID_CAJA)).thenReturn(Optional.of(caja));
        lenient().when(usuarioRepository.findByUsername("abigail")).thenReturn(Optional.of(encargado));
        lenient().when(usuarioRepository.findByUsername("root")).thenReturn(Optional.of(admin));
        lenient().when(movimientoCajaRepository.save(any(MovimientoCaja.class))).thenAnswer(i -> i.getArgument(0));
        lenient().when(sesionCajaRepository.existsByCaja_IdCajaAndEstado(ID_CAJA, SesionCaja.ABIERTA)).thenReturn(true);   // caja abierta
        saldo(new BigDecimal("500.00"), BigDecimal.ZERO);
    }

    private void saldo(BigDecimal entradas, BigDecimal salidas) {
        lenient().when(movimientoCajaRepository.totalPorTipo(ID_CAJA, (byte) 1)).thenReturn(entradas);
        lenient().when(movimientoCajaRepository.totalPorTipo(ID_CAJA, (byte) 2)).thenReturn(salidas);
    }

    private MovimientoCajaRequestDto req(Integer idmotivo, String monto) {
        MovimientoCajaRequestDto dto = new MovimientoCajaRequestDto();
        dto.setIdmotivo(idmotivo);
        dto.setMonto(new BigDecimal(monto));
        dto.setObservaciones("detalle");
        return dto;
    }

    private void motivo(CatMotivo m) {
        lenient().when(catMotivoRepository.findById(m.getIdmotivo())).thenReturn(Optional.of(m));
    }

    // ── Traslado a bodega: sale de la sucursal y entra solo a la caja de Administración ──

    private CatMotivo traslado, efectivoSucursal;
    private Caja cajaAdmin;

    private void conTraslados() {
        traslado = CatMotivo.builder().idmotivo(20).nombre("Traslado a bodega").tipoMov((byte) 2).catSat((byte) 4).activo(true).build();
        efectivoSucursal = CatMotivo.builder().idmotivo(21).nombre("Efectivo de sucursal").tipoMov((byte) 1).catSat((byte) 4).activo(true).build();
        Tienda admTienda = Tienda.builder().codti(9).nombre("Administración").esAlmacen(false).build();
        cajaAdmin = Caja.builder().idCaja(90).nombreCaja("Caja Admin").tienda(admTienda).esCajaPrincipal(true).build();
        motivo(traslado);
        lenient().when(catMotivoRepository.findByNombre("Efectivo de sucursal")).thenReturn(Optional.of(efectivoSucursal));
        lenient().when(cajaRepository.findAll()).thenReturn(List.of(caja, cajaAdmin));
        // el id del movimiento lo pone la base: aquí, al guardar
        lenient().when(movimientoCajaRepository.save(any(MovimientoCaja.class))).thenAnswer(i -> {
            MovimientoCaja m = i.getArgument(0);
            if (m.getIdmovimiento() == null) m.setIdmovimiento(m.getMotivo().getIdmotivo() == 20 ? 700 : 701);
            return m;
        });
    }

    @Test
    @DisplayName("un traslado a bodega registra solo la entrada «Efectivo de sucursal» en la caja de Administración, ligada a la salida")
    void trasladoEntraALaCajaDeAdministracion() {
        conTraslados();

        service.registrarManual(ID_CAJA, req(20, "300.00"), "abigail");

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository, times(2)).save(cap.capture());
        MovimientoCaja salida = cap.getAllValues().get(0), entrada = cap.getAllValues().get(1);
        assertThat(salida.getCaja()).isSameAs(caja);
        assertThat(salida.getTipo()).isEqualTo((byte) 2);
        assertThat(entrada.getCaja()).isSameAs(cajaAdmin);
        assertThat(entrada.getTipo()).isEqualTo((byte) 1);
        assertThat(entrada.getMotivo().getNombre()).isEqualTo("Efectivo de sucursal");
        assertThat(entrada.getMonto()).isEqualByComparingTo("300.00");
        assertThat(entrada.getIdmovRef()).isEqualTo(700);
        assertThat(entrada.getObservaciones()).contains("Zocalo").contains("movimiento #700").contains("detalle");
    }

    @Test
    @DisplayName("el retiro por cierre de caja también entra como «Efectivo de sucursal» en la caja de Administración; el de la caja de Administración no se duplica")
    void retiroPorCierreEntraALaCajaDeAdministracion() {
        conTraslados();
        CatMotivo retiroCierre = CatMotivo.builder().idmotivo(22).nombre("Retiro por cierre de caja").tipoMov((byte) 2).catSat((byte) 4).activo(true).build();
        lenient().when(catMotivoRepository.findByNombre("Retiro por cierre de caja")).thenReturn(Optional.of(retiroCierre));
        java.time.LocalDateTime hora = java.time.LocalDateTime.of(2026, 12, 12, 20, 0);

        service.registrarDeTurno(caja, encargado, "Retiro por cierre de caja", new BigDecimal("1200.00"), "Cierre de caja · turno #5", hora);

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository, times(2)).save(cap.capture());
        MovimientoCaja salida = cap.getAllValues().get(0), entrada = cap.getAllValues().get(1);
        assertThat(salida.getCaja()).isSameAs(caja);
        assertThat(entrada.getCaja()).isSameAs(cajaAdmin);
        assertThat(entrada.getMotivo().getNombre()).isEqualTo("Efectivo de sucursal");
        assertThat(entrada.getMonto()).isEqualByComparingTo("1200.00");
        assertThat(entrada.getFechaMov()).isEqualTo(hora);
        assertThat(entrada.getObservaciones()).contains("Retiro por cierre desde Zocalo");

        // El retiro de la propia caja de Administración no se copia a sí misma
        org.mockito.Mockito.clearInvocations(movimientoCajaRepository);
        service.registrarDeTurno(cajaAdmin, admin, "Retiro por cierre de caja", new BigDecimal("500.00"), "Cierre", hora);
        verify(movimientoCajaRepository, times(1)).save(any(MovimientoCaja.class));
    }

    @Test
    @DisplayName("sin caja de Administración ni de bodega: el traslado se registra igual y se avisa a los administradores")
    void trasladoSinCajaDestino() {
        conTraslados();
        when(cajaRepository.findAll()).thenReturn(List.of(caja));

        service.registrarManual(ID_CAJA, req(20, "300.00"), "abigail");

        verify(movimientoCajaRepository, times(1)).save(any(MovimientoCaja.class));
        verify(notificacionService).notificarAdministradores(eq("TRASLADO_SIN_CAJA"), anyString(), anyString());
    }

    @Test
    @DisplayName("un gasto cualquiera no genera ninguna entrada en la bodega")
    void gastoNoEspeja() {
        conTraslados();
        motivo(gasto);

        service.registrarManual(ID_CAJA, req(5, "50.00"), "abigail");

        verify(movimientoCajaRepository, times(1)).save(any(MovimientoCaja.class));
        verifyNoInteractions(notificacionService);
    }

    @Test
    @DisplayName("«Efectivo de sucursal» ya no se captura a mano: lo registra el sistema")
    void efectivoDeSucursalNoEsManual() {
        conTraslados();
        motivo(efectivoSucursal);

        assertThatThrownBy(() -> service.registrarManual(ID_CAJA, req(21, "100.00"), "abigail"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    @DisplayName("corregir el monto de un traslado cerrado ajusta la entrada de la bodega; quitarlo la quita")
    void correccionesSiguenAlTraslado() {
        conTraslados();
        MovimientoCaja salida = MovimientoCaja.builder().idmovimiento(700).caja(caja).motivo(traslado).tipo((byte) 2)
                .monto(new BigDecimal("300.00")).usuarioEncargado(encargado).build();
        MovimientoCaja entrada = MovimientoCaja.builder().idmovimiento(701).caja(cajaAdmin).motivo(efectivoSucursal).tipo((byte) 1)
                .monto(new BigDecimal("300.00")).idmovRef(700).build();
        when(movimientoCajaRepository.findFirstByIdmovRefAndMotivo_Nombre(700, "Efectivo de sucursal")).thenReturn(Optional.of(entrada));

        service.cambiarMovimiento(salida, traslado, new BigDecimal("250.00"), "ajuste");
        assertThat(entrada.getMonto()).isEqualByComparingTo("250.00");

        service.quitarMovimiento(salida);
        verify(movimientoCajaRepository).delete(entrada);
        verify(movimientoCajaRepository).delete(salida);
    }

    @Test
    @DisplayName("la caja receptora: la de la sucursal «Administración»; si no hay, la única de la bodega; varias sin principal, ninguna")
    void cajaReceptora() {
        conTraslados();
        assertThat(service.cajaReceptoraDeTraslados()).containsSame(cajaAdmin);

        Tienda bodega = Tienda.builder().codti(1).nombre("Almacén Central").esAlmacen(true).build();
        Caja cajaBodega = Caja.builder().idCaja(50).nombreCaja("Caja Bodega").tienda(bodega).build();
        when(cajaRepository.findAll()).thenReturn(List.of(caja, cajaBodega));
        assertThat(service.cajaReceptoraDeTraslados()).containsSame(cajaBodega);

        Caja otraBodega = Caja.builder().idCaja(51).nombreCaja("Otra").tienda(bodega).build();
        when(cajaRepository.findAll()).thenReturn(List.of(caja, cajaBodega, otraBodega));
        assertThat(service.cajaReceptoraDeTraslados()).isEmpty();
    }

    @Test
    @DisplayName("salida dentro del saldo: registra con el tipo del motivo y las observaciones")
    void salidaConSaldoSuficiente() {
        motivo(gasto);

        MovimientoCajaResponseDto r = service.registrarManual(ID_CAJA, req(5, "120.00"), "abigail");

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository).save(cap.capture());
        assertThat(cap.getValue().getTipo()).isEqualTo((byte) 2);
        assertThat(cap.getValue().getMonto()).isEqualByComparingTo("120.00");
        assertThat(cap.getValue().getObservaciones()).isEqualTo("detalle");
        assertThat(cap.getValue().getUsuarioAdmin()).isNull();
        assertThat(r.getTipoDisplay()).isEqualTo("Salida");
    }

    @Test
    @DisplayName("un movimiento capturado sin conexión conserva su fecha y su clave, y no se rechaza por saldo (ya ocurrió)")
    void sinConexionNoSeRechazaPorSaldo() {
        motivo(gasto);
        java.time.LocalDateTime hace2h = java.time.LocalDateTime.now().minusHours(2).withNano(0);
        MovimientoCajaRequestDto dto = req(5, "900.00");   // más de lo que hay en la caja
        dto.setFecha(hace2h);
        dto.setClaveOffline("mov-offline-1");

        service.registrarManual(ID_CAJA, dto, "abigail");

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository, atLeastOnce()).save(cap.capture());
        MovimientoCaja guardado = cap.getAllValues().get(cap.getAllValues().size() - 1);
        assertThat(guardado.getFechaMov()).isEqualTo(hace2h);
        assertThat(guardado.getClaveOffline()).isEqualTo("mov-offline-1");
    }

    @Test
    @DisplayName("reenviar un movimiento sin conexión con la misma clave devuelve el mismo y no lo guarda otra vez")
    void sinConexionReenviado() {
        motivo(gasto);
        MovimientoCaja existente = MovimientoCaja.builder().idmovimiento(77).caja(caja).usuarioEncargado(encargado).motivo(gasto)
                .tipo((byte) 2).monto(new BigDecimal("50")).claveOffline("mov-offline-2").build();
        when(movimientoCajaRepository.findFirstByClaveOffline("mov-offline-2")).thenReturn(Optional.of(existente));
        MovimientoCajaRequestDto dto = req(5, "50.00");
        dto.setClaveOffline("mov-offline-2");

        MovimientoCajaResponseDto r = service.registrarManual(ID_CAJA, dto, "abigail");

        assertThat(r.getIdmovimiento()).isEqualTo(77);
        verify(movimientoCajaRepository, never()).save(any(MovimientoCaja.class));
    }

    @Test
    @DisplayName("el movimiento guarda la sesión desde la que se hizo (y queda vacía si no hay sesión)")
    void guardaLaSesion() {
        motivo(gasto);
        com.skycel.backend.domain.entity.UsuarioSesion sesion = new com.skycel.backend.domain.entity.UsuarioSesion();
        sesion.setIdsesion(77);
        org.mockito.Mockito.when(sesionActual.actual()).thenReturn(sesion, (com.skycel.backend.domain.entity.UsuarioSesion) null);

        service.registrarManual(ID_CAJA, req(5, "10.00"), "abigail");
        service.registrarManual(ID_CAJA, req(5, "11.00"), "abigail");

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository, org.mockito.Mockito.times(2)).save(cap.capture());
        assertThat(cap.getAllValues().get(0).getSesion().getIdsesion()).isEqualTo(77);
        assertThat(cap.getAllValues().get(1).getSesion()).isNull();
    }

    @Test
    @DisplayName("el mismo movimiento capturado dos veces en el mismo instante (doble clic) se registra una sola vez: 409")
    void dobleClic() {
        motivo(gasto);

        service.registrarManual(ID_CAJA, req(5, "200.00"), "abigail");

        assertThatThrownBy(() -> service.registrarManual(ID_CAJA, req(5, "200.00"), "abigail"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(movimientoCajaRepository, org.mockito.Mockito.times(1)).save(any(MovimientoCaja.class));
    }

    @Test
    @DisplayName("salida mayor al saldo: 400 y no guarda nada")
    void salidaSinSaldo() {
        motivo(gasto);

        assertThatThrownBy(() -> service.registrarManual(ID_CAJA, req(5, "900.00"), "abigail"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Saldo insuficiente");
        verify(movimientoCajaRepository, never()).save(any());
    }

    @Test
    @DisplayName("motivo del sistema (Venta): no se puede capturar a mano")
    void motivoDelSistemaRechazado() {
        CatMotivo venta = CatMotivo.builder().idmotivo(1).nombre("Venta").tipoMov((byte) 1).catSat((byte) 1).activo(true).build();
        motivo(venta);

        assertThatThrownBy(() -> service.registrarManual(ID_CAJA, req(1, "10.00"), "abigail"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("automáticamente");
    }

    @Test
    @DisplayName("motivo desactivado: 400")
    void motivoInactivoRechazado() {
        gasto.setActivo(false);
        motivo(gasto);

        assertThatThrownBy(() -> service.registrarManual(ID_CAJA, req(5, "10.00"), "abigail"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("desactivado");
    }

    @Test
    @DisplayName("movimiento Personal: un encargado recibe 403; un ROOT lo autoriza y queda como admin")
    void movimientoPersonalSoloAdmin() {
        CatMotivo retiro = CatMotivo.builder().idmotivo(8).nombre("Retiro de dueño").tipoMov((byte) 2).catSat((byte) 5).activo(true).build();
        motivo(retiro);

        assertThatThrownBy(() -> service.registrarManual(ID_CAJA, req(8, "50.00"), "abigail"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        service.registrarManual(ID_CAJA, req(8, "50.00"), "root");
        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository).save(cap.capture());
        assertThat(cap.getValue().getUsuarioAdmin()).isSameAs(admin);
    }

    @Test
    @DisplayName("un encargado no puede operar la caja de otra tienda: 403")
    void cajaDeOtraTienda() {
        caja.setTienda(otraTienda);
        motivo(gasto);

        assertThatThrownBy(() -> service.registrarManual(ID_CAJA, req(5, "10.00"), "abigail"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    @DisplayName("venta en efectivo con crédito: entra solo lo abonado")
    void ventaEfectivoACredito() {
        CatMotivo motivoVenta = CatMotivo.builder().idmotivo(1).nombre("Venta").tipoMov((byte) 1).catSat((byte) 1).activo(true).build();
        when(catMotivoRepository.findByNombre("Venta")).thenReturn(Optional.of(motivoVenta));
        Venta venta = Venta.builder().idventa(7).caja(caja).total(new BigDecimal("199.00"))
                .montoAbonado(new BigDecimal("100.00")).build();

        service.registrarVentaEfectivo(venta, encargado);

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository).save(cap.capture());
        assertThat(cap.getValue().getMonto()).isEqualByComparingTo("100.00");
        assertThat(cap.getValue().getTipo()).isEqualTo((byte) 1);
        assertThat(cap.getValue().getObservaciones()).isEqualTo("Venta #7");
    }

    @Test
    @DisplayName("venta con cambio: entra el total, no lo entregado por el cliente")
    void ventaEfectivoConCambio() {
        CatMotivo motivoVenta = CatMotivo.builder().idmotivo(1).nombre("Venta").tipoMov((byte) 1).catSat((byte) 1).activo(true).build();
        when(catMotivoRepository.findByNombre("Venta")).thenReturn(Optional.of(motivoVenta));
        Venta venta = Venta.builder().idventa(8).caja(caja).total(new BigDecimal("17397.00"))
                .montoAbonado(new BigDecimal("18000.00")).build();

        service.registrarVentaEfectivo(venta, encargado);

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository).save(cap.capture());
        assertThat(cap.getValue().getMonto()).isEqualByComparingTo("17397.00");
    }

    @Test
    @DisplayName("cancelar una venta con movimiento: registra la salida que lo revierte, referenciando la entrada")
    void cancelacionRevierteEntrada() {
        CatMotivo motivoVenta = CatMotivo.builder().idmotivo(1).nombre("Venta").tipoMov((byte) 1).catSat((byte) 1).activo(true).build();
        CatMotivo motivoCancel = CatMotivo.builder().idmotivo(2).nombre("Cancelación de venta").tipoMov((byte) 2).catSat((byte) 1).activo(true).build();
        when(catMotivoRepository.findByNombre("Venta")).thenReturn(Optional.of(motivoVenta));
        when(catMotivoRepository.findByNombre("Cancelación de venta")).thenReturn(Optional.of(motivoCancel));
        MovimientoCaja original = MovimientoCaja.builder().idmovimiento(30).caja(caja)
                .monto(new BigDecimal("199.00")).tipo((byte) 1).build();
        when(movimientoCajaRepository.findFirstByMotivo_IdmotivoAndObservaciones(1, "Venta #7"))
                .thenReturn(Optional.of(original));

        service.registrarCancelacionVenta(Venta.builder().idventa(7).caja(caja).build(), encargado);

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository).save(cap.capture());
        assertThat(cap.getValue().getTipo()).isEqualTo((byte) 2);
        assertThat(cap.getValue().getMonto()).isEqualByComparingTo("199.00");
        assertThat(cap.getValue().getIdmovRef()).isEqualTo(30);
    }

    // ── Abonos a cuentas por cobrar ──────────────────────────────────────────

    private CatMotivo motivoAbono() {
        CatMotivo abono = CatMotivo.builder().idmotivo(3).nombre("Abono de cuenta por cobrar")
                .tipoMov((byte) 1).catSat((byte) 1).activo(true).build();
        lenient().when(catMotivoRepository.findByNombre("Abono de cuenta por cobrar")).thenReturn(Optional.of(abono));
        return abono;
    }

    private CuentaPorCobrar cuenta() {
        return CuentaPorCobrar.builder().idcuenta(5).noFactura("V-000009").build();
    }

    private PagoCuenta pago() {
        return PagoCuenta.builder().idpago(77).monto(new BigDecimal("30.00")).build();
    }

    @Test
    @DisplayName("abono con caja indicada: entrada en esa caja, referenciando la cuenta y el pago")
    void abonoConCajaIndicada() {
        motivoAbono();

        service.registrarAbonoCuenta(ID_CAJA, cuenta(), pago(), encargado);

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository).save(cap.capture());
        assertThat(cap.getValue().getCaja()).isSameAs(caja);
        assertThat(cap.getValue().getTipo()).isEqualTo((byte) 1);
        assertThat(cap.getValue().getMonto()).isEqualByComparingTo("30.00");
        assertThat(cap.getValue().getObservaciones()).isEqualTo("Abono a cuenta V-000009 (pago #77)");
    }

    @Test
    @DisplayName("abono sin caja: usa la caja principal de la tienda del usuario")
    void abonoSinCaja_usaLaPrincipalDeLaTienda() {
        motivoAbono();
        caja.setEsCajaPrincipal(true);
        Caja secundaria = Caja.builder().idCaja(2).nombreCaja("Caja 2").tienda(tienda).esCajaPrincipal(false).build();
        when(cajaRepository.findByTienda_Codti(2)).thenReturn(List.of(secundaria, caja));

        service.registrarAbonoCuenta(null, cuenta(), pago(), encargado);

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository).save(cap.capture());
        assertThat(cap.getValue().getCaja()).isSameAs(caja);
    }

    @Test
    @DisplayName("abono sin caja y sin caja posible (usuario sin tienda con cajas): 400 pidiendo idCaja")
    void abonoSinCaja_sinCajaPosible() {
        motivoAbono();
        when(cajaRepository.findByTienda_Codti(2)).thenReturn(List.of());

        assertThatThrownBy(() -> service.registrarAbonoCuenta(null, cuenta(), pago(), encargado))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("idCaja");
        verify(movimientoCajaRepository, never()).save(any());
    }

    @Test
    @DisplayName("abono en la caja de otra tienda por un encargado: 403")
    void abonoEnCajaDeOtraTienda() {
        motivoAbono();
        caja.setTienda(otraTienda);

        assertThatThrownBy(() -> service.registrarAbonoCuenta(ID_CAJA, cuenta(), pago(), encargado))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    @DisplayName("entrada por el efectivo de un pago mixto: registra ese monto; con 0 no registra nada")
    void entradaVentaMixta() {
        CatMotivo motivoVenta = CatMotivo.builder().idmotivo(1).nombre("Venta").tipoMov((byte) 1).catSat((byte) 1).activo(true).build();
        when(catMotivoRepository.findByNombre("Venta")).thenReturn(Optional.of(motivoVenta));
        Venta venta = Venta.builder().idventa(9).caja(caja).total(new BigDecimal("998.00")).build();

        service.registrarEntradaVenta(venta, encargado, BigDecimal.ZERO);
        service.registrarEntradaVenta(venta, encargado, null);
        verify(movimientoCajaRepository, never()).save(any());

        service.registrarEntradaVenta(venta, encargado, new BigDecimal("500.00"));

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository).save(cap.capture());
        assertThat(cap.getValue().getMonto()).isEqualByComparingTo("500.00");
        assertThat(cap.getValue().getObservaciones()).isEqualTo("Venta #9");
    }

    // ── Anticipos de órdenes de servicio ─────────────────────────────────────

    private OrdenServicio orden() {
        return OrdenServicio.builder().idorden(1).folio("OS-000001").tienda(tienda).build();
    }

    private OrdenServicioAnticipo anticipoDeOrden() {
        return OrdenServicioAnticipo.builder().idanticipo(8).monto(new BigDecimal("500.00")).build();
    }

    private void motivos() {
        lenient().when(catMotivoRepository.findByNombre("Anticipo de servicio")).thenReturn(Optional.of(
                CatMotivo.builder().idmotivo(11).nombre("Anticipo de servicio").tipoMov((byte) 1).catSat((byte) 1).activo(true).build()));
        lenient().when(catMotivoRepository.findByNombre("Devolución de anticipo")).thenReturn(Optional.of(
                CatMotivo.builder().idmotivo(12).nombre("Devolución de anticipo").tipoMov((byte) 2).catSat((byte) 1).activo(true).build()));
        lenient().when(movimientoCajaRepository.save(any(MovimientoCaja.class))).thenAnswer(inv -> {
            MovimientoCaja m = inv.getArgument(0);
            m.setIdmovimiento(77);
            return m;
        });
    }

    @Test
    @DisplayName("anticipo en efectivo con caja indicada: entrada ligada a la orden y al anticipo; devuelve el id del movimiento")
    void anticipoConCajaIndicada() {
        motivos();

        Integer id = service.registrarAnticipoServicio(ID_CAJA, orden(), anticipoDeOrden(), encargado);

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository).save(cap.capture());
        assertThat(id).isEqualTo(77);
        assertThat(cap.getValue().getTipo()).isEqualTo((byte) 1);
        assertThat(cap.getValue().getMonto()).isEqualByComparingTo("500.00");
        assertThat(cap.getValue().getObservaciones()).isEqualTo("Anticipo orden OS-000001 (anticipo #8)");
    }

    @Test
    @DisplayName("anticipo sin caja: usa la caja principal de la tienda de la orden (no la del usuario)")
    void anticipoSinCaja() {
        motivos();
        caja.setEsCajaPrincipal(true);
        when(cajaRepository.findByTienda_Codti(2)).thenReturn(List.of(caja));

        service.registrarAnticipoServicio(null, orden(), anticipoDeOrden(), admin);

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository).save(cap.capture());
        assertThat(cap.getValue().getCaja()).isSameAs(caja);
    }

    @Test
    @DisplayName("una caja de otra tienda no sirve para el anticipo de la orden: 400")
    void anticipoCajaDeOtraTienda() {
        motivos();
        caja.setTienda(otraTienda);

        assertThatThrownBy(() -> service.registrarAnticipoServicio(ID_CAJA, orden(), anticipoDeOrden(), admin))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("no pertenece");
        verify(movimientoCajaRepository, never()).save(any());
    }

    @Test
    @DisplayName("devolver un anticipo: salida en la misma caja, referenciando la entrada original")
    void devolucionDeAnticipo() {
        motivos();
        MovimientoCaja original = MovimientoCaja.builder().idmovimiento(30).caja(caja).monto(new BigDecimal("500.00")).tipo((byte) 1).build();
        when(movimientoCajaRepository.findById(30)).thenReturn(Optional.of(original));
        OrdenServicioAnticipo anticipo = anticipoDeOrden();
        anticipo.setIdmovimientoCaja(30);

        service.registrarDevolucionAnticipo(orden(), anticipo, encargado);

        ArgumentCaptor<MovimientoCaja> cap = ArgumentCaptor.forClass(MovimientoCaja.class);
        verify(movimientoCajaRepository).save(cap.capture());
        assertThat(cap.getValue().getTipo()).isEqualTo((byte) 2);
        assertThat(cap.getValue().getCaja()).isSameAs(caja);
        assertThat(cap.getValue().getIdmovRef()).isEqualTo(30);
        assertThat(cap.getValue().getMonto()).isEqualByComparingTo("500.00");
    }

    @Test
    @DisplayName("devolver un anticipo con la caja cerrada: 409 y no se registra nada")
    void devolucionConCajaCerrada() {
        MovimientoCaja original = MovimientoCaja.builder().idmovimiento(30).caja(caja).monto(new BigDecimal("500.00")).tipo((byte) 1).build();
        when(movimientoCajaRepository.findById(30)).thenReturn(Optional.of(original));
        when(sesionCajaRepository.existsByCaja_IdCajaAndEstado(ID_CAJA, SesionCaja.ABIERTA)).thenReturn(false);
        OrdenServicioAnticipo anticipo = anticipoDeOrden();
        anticipo.setIdmovimientoCaja(30);

        assertThatThrownBy(() -> service.registrarDevolucionAnticipo(orden(), anticipo, encargado))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(movimientoCajaRepository, never()).save(any());
    }

    @Test
    @DisplayName("devolver un anticipo cuyo movimiento ya no existe: 409")
    void devolucionSinMovimiento() {
        motivos();
        when(movimientoCajaRepository.findById(30)).thenReturn(Optional.empty());
        OrdenServicioAnticipo anticipo = anticipoDeOrden();
        anticipo.setIdmovimientoCaja(30);

        assertThatThrownBy(() -> service.registrarDevolucionAnticipo(orden(), anticipo, encargado))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    @DisplayName("cancelar una venta sin movimiento (no fue efectivo / es anterior): no registra nada")
    void cancelacionSinMovimientoOriginal() {
        CatMotivo motivoVenta = CatMotivo.builder().idmotivo(1).nombre("Venta").tipoMov((byte) 1).catSat((byte) 1).activo(true).build();
        when(catMotivoRepository.findByNombre("Venta")).thenReturn(Optional.of(motivoVenta));
        when(movimientoCajaRepository.findFirstByMotivo_IdmotivoAndObservaciones(anyInt(), anyString()))
                .thenReturn(Optional.empty());

        service.registrarCancelacionVenta(Venta.builder().idventa(1).caja(caja).build(), encargado);

        verify(movimientoCajaRepository, never()).save(any());
    }

    @org.junit.jupiter.api.Test
    @DisplayName("cancelar una venta en efectivo con la caja cerrada: 409 y no se registra nada (el efectivo sale del cajón)")
    void cancelacionConCajaCerrada() {
        CatMotivo motivoVenta = CatMotivo.builder().idmotivo(1).nombre("Venta").tipoMov((byte) 1).catSat((byte) 1).activo(true).build();
        when(catMotivoRepository.findByNombre("Venta")).thenReturn(Optional.of(motivoVenta));
        MovimientoCaja original = MovimientoCaja.builder().idmovimiento(30).caja(caja)
                .monto(new BigDecimal("199.00")).tipo((byte) 1).build();
        when(movimientoCajaRepository.findFirstByMotivo_IdmotivoAndObservaciones(1, "Venta #7"))
                .thenReturn(Optional.of(original));
        when(sesionCajaRepository.existsByCaja_IdCajaAndEstado(ID_CAJA, SesionCaja.ABIERTA)).thenReturn(false);

        assertThatThrownBy(() -> service.registrarCancelacionVenta(Venta.builder().idventa(7).caja(caja).build(), encargado))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(movimientoCajaRepository, never()).save(any());
    }

    @org.junit.jupiter.api.Test
    @DisplayName("con la caja cerrada no se puede registrar un movimiento manual")
    void manualConCajaCerrada() {
        when(sesionCajaRepository.existsByCaja_IdCajaAndEstado(ID_CAJA, SesionCaja.ABIERTA)).thenReturn(false);
        MovimientoCajaRequestDto dto = new MovimientoCajaRequestDto();
        dto.setIdmotivo(5);
        dto.setMonto(new BigDecimal("50.00"));

        assertThatThrownBy(() -> service.registrarManual(ID_CAJA, dto, "abigail"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getReason()).contains("cerrada");
                });
        verify(movimientoCajaRepository, never()).save(any(MovimientoCaja.class));
    }
}
