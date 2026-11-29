package com.skycel.backend.service;

import com.skycel.backend.domain.entity.GastoFijo;
import com.skycel.backend.domain.entity.Tienda;
import com.skycel.backend.domain.entity.Usuario;
import com.skycel.backend.domain.enums.Rol;
import com.skycel.backend.dto.reporte.GastoFijoDtos.GastoFijoDto;
import com.skycel.backend.dto.reporte.GastoFijoDtos.GastoFijoRequest;
import com.skycel.backend.repository.GastoFijoRepository;
import com.skycel.backend.repository.TiendaRepository;
import com.skycel.backend.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Los gastos fijos mensuales (renta, luz, internet...) de cada sucursal y los generales de la empresa, y su parte proporcional para un
 * periodo, que es lo que el estado de resultados resta de la utilidad. Los administradores manejan todos; un encargado con el permiso de
 * reportes, solo los de su sucursal.
 */
@Service
@RequiredArgsConstructor
public class GastoFijoService {

    static final String EMPRESA = "Empresa";
    private static final BigDecimal MONTO_MAXIMO = new BigDecimal("99999999.99");

    private final GastoFijoRepository repository;
    private final TiendaRepository tiendaRepository;
    private final UsuarioRepository usuarioRepository;

    /** Un gasto fijo y lo que le toca a un periodo. */
    public record Prorrateado(GastoFijo gasto, BigDecimal monto) {
    }

    // ── Catálogo (alta, cambio, baja) ─────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<GastoFijoDto> listar(Integer codti, String username) {
        Usuario u = usuario(username);
        List<GastoFijo> lista;
        if (esAdministrador(u)) {
            lista = codti == null ? repository.findAllByOrderByConceptoAsc() : repository.findByCodtiOrderByConceptoAsc(codti);
        } else {
            Integer propia = tiendaPropia(u);
            if (codti != null && !codti.equals(propia)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo puedes ver los gastos fijos de tu sucursal.");
            lista = repository.findByCodtiOrderByConceptoAsc(propia);
        }
        Map<Integer, String> nombres = nombresDeTiendas();
        LocalDate hoy = LocalDate.now();
        return lista.stream().map(g -> aDto(g, nombres, hoy)).toList();
    }

    @Transactional
    public GastoFijoDto crear(GastoFijoRequest r, String username) {
        Usuario u = usuario(username);
        validar(r);
        validarAmbito(u, r.codti());
        GastoFijo g = GastoFijo.builder().build();
        aplicar(g, r, username);
        return aDto(repository.save(g), nombresDeTiendas(), LocalDate.now());
    }

    @Transactional
    public GastoFijoDto actualizar(Integer idgasto, GastoFijoRequest r, String username) {
        Usuario u = usuario(username);
        GastoFijo g = buscar(idgasto);
        validarAmbito(u, g.getCodti());   // no se le puede quitar a otra sucursal
        validar(r);
        validarAmbito(u, r.codti());
        aplicar(g, r, username);
        return aDto(repository.save(g), nombresDeTiendas(), LocalDate.now());
    }

    @Transactional
    public void eliminar(Integer idgasto, String username) {
        Usuario u = usuario(username);
        GastoFijo g = buscar(idgasto);
        validarAmbito(u, g.getCodti());
        repository.delete(g);
    }

    // ── Para el estado de resultados ──────────────────────────────────────────

    /**
     * Lo que le toca al periodo de cada gasto fijo vigente en él, de las sucursales indicadas y, si se pide, de los generales. Los que
     * no tocan ningún día del periodo no aparecen.
     */
    @Transactional(readOnly = true)
    public List<Prorrateado> prorrateados(LocalDate desde, LocalDate hasta, Collection<Integer> codtis, boolean generales) {
        List<Prorrateado> r = new ArrayList<>();
        // «in ()» vacío no es válido en SQL: con una lista vacía se busca un código que no existe
        Collection<Integer> sucursales = codtis == null || codtis.isEmpty() ? List.of(-1) : codtis;
        for (GastoFijo g : repository.vigentesEn(desde, hasta, sucursales, generales)) {
            BigDecimal monto = prorratear(g, desde, hasta);
            if (monto.signum() > 0) r.add(new Prorrateado(g, monto));
        }
        return r;
    }

    /**
     * La parte del gasto que cae en el periodo: de cada mes, el monto mensual por los días del mes que están dentro del periodo y de la
     * vigencia del gasto, entre los días de ese mes. Un mes completo cuenta exacto.
     */
    static BigDecimal prorratear(GastoFijo g, LocalDate desde, LocalDate hasta) {
        LocalDate ini = g.getDesde().isAfter(desde) ? g.getDesde() : desde;
        LocalDate fin = g.getHasta() != null && g.getHasta().isBefore(hasta) ? g.getHasta() : hasta;
        if (ini.isAfter(fin)) return BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        for (YearMonth ym = YearMonth.from(ini); !ym.atDay(1).isAfter(fin); ym = ym.plusMonths(1)) {
            LocalDate mi = ym.atDay(1).isAfter(ini) ? ym.atDay(1) : ini;
            LocalDate mf = ym.atEndOfMonth().isBefore(fin) ? ym.atEndOfMonth() : fin;
            long dias = ChronoUnit.DAYS.between(mi, mf) + 1;
            total = total.add(g.getMontoMensual().multiply(BigDecimal.valueOf(dias)).divide(BigDecimal.valueOf(ym.lengthOfMonth()), 6, RoundingMode.HALF_UP));
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }

    // ── Apoyo ─────────────────────────────────────────────────────────────────

    private void validar(GastoFijoRequest r) {
        if (r == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Faltan los datos del gasto.");
        if (r.concepto() == null || r.concepto().isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe el concepto del gasto (por ejemplo «Renta»).");
        if (r.concepto().trim().length() > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El concepto es muy largo (máximo 100 letras).");
        if (r.montoMensual() == null || r.montoMensual().signum() <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El monto mensual debe ser mayor a $0.");
        if (r.montoMensual().compareTo(MONTO_MAXIMO) > 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El monto mensual es demasiado grande.");
        if (r.desde() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica desde cuándo se cuenta este gasto.");
        if (r.hasta() != null && r.hasta().isBefore(r.desde())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha «hasta» no puede ser anterior a «desde».");
        if (r.notas() != null && r.notas().trim().length() > 255) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Las notas son muy largas (máximo 255 letras).");
        if (r.codti() != null) {
            Tienda t = tiendaRepository.findById(r.codti()).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sucursal no encontrada."));
            if (Boolean.TRUE.equals(t.getEsAlmacen()))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El almacén no es una sucursal de venta: un gasto suyo se captura como gasto general de la empresa.");
        }
    }

    /** Un administrador maneja cualquiera (de sucursal o general); un encargado, solo los de su sucursal. */
    private void validarAmbito(Usuario u, Integer codti) {
        if (esAdministrador(u)) return;
        if (codti == null || !codti.equals(tiendaPropia(u)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo puedes manejar los gastos fijos de tu sucursal.");
    }

    private void aplicar(GastoFijo g, GastoFijoRequest r, String username) {
        g.setCodti(r.codti());
        g.setConcepto(r.concepto().trim());
        g.setMontoMensual(r.montoMensual().setScale(2, RoundingMode.HALF_UP));
        g.setDesde(r.desde());
        g.setHasta(r.hasta());
        g.setNotas(r.notas() == null || r.notas().isBlank() ? null : r.notas().trim());
        g.setModificadoPor(username);
    }

    private GastoFijoDto aDto(GastoFijo g, Map<Integer, String> nombres, LocalDate hoy) {
        String ambito = g.getCodti() == null ? EMPRESA : nombres.getOrDefault(g.getCodti(), "Sucursal " + g.getCodti());
        boolean vigente = !g.getDesde().isAfter(hoy) && (g.getHasta() == null || !g.getHasta().isBefore(hoy));
        return new GastoFijoDto(g.getIdgasto(), g.getCodti(), ambito, g.getConcepto(), g.getMontoMensual(), g.getDesde(), g.getHasta(), g.getNotas(), vigente);
    }

    private Map<Integer, String> nombresDeTiendas() {
        return tiendaRepository.findAll().stream().collect(Collectors.toMap(Tienda::getCodti, Tienda::getNombre, (a, b) -> a, java.util.HashMap::new));
    }

    private GastoFijo buscar(Integer id) {
        return repository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Gasto fijo no encontrado."));
    }

    private Usuario usuario(String username) {
        return usuarioRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario autenticado no encontrado"));
    }

    private static boolean esAdministrador(Usuario u) {
        return u.getRol() == Rol.ROOT || u.getRol() == Rol.ADMIN;
    }

    private static Integer tiendaPropia(Usuario u) {
        if (u.getTienda() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tu usuario no tiene una sucursal fija.");
        return u.getTienda().getCodti();
    }
}
