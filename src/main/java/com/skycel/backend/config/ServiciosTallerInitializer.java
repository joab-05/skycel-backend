package com.skycel.backend.config;

import com.skycel.backend.domain.dto.request.ProductoRequestDTO;
import com.skycel.backend.domain.entity.ProductoMaster;
import com.skycel.backend.domain.entity.Tienda;
import com.skycel.backend.repository.ProductoMasterRepository;
import com.skycel.backend.repository.TiendaRepository;
import com.skycel.backend.service.ProductoService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Una sola vez: da de alta la mano de obra que faltaba en el catálogo (revisión, liberación, desbloqueo...), porque sin ella los técnicos
 * la capturaban como si fuera una pieza comprada. Se crean junto a «Cambio de pantalla», en su misma categoría, con los precios que
 * aprobó el dueño (el técnico puede cambiar el precio en cada orden). Si alguno ya existe, activo o no, no se vuelve a crear ninguno.
 */
@Slf4j
@Component
@Order(13)
@RequiredArgsConstructor
public class ServiciosTallerInitializer implements CommandLineRunner {

    static final String REFERENCIA = "Cambio de pantalla";

    /** El servicio con el que se cobra un anticipo que no se devuelve al cancelar una orden. */
    public static final String SERVICIO_REVISION = "Revisión y diagnóstico";

    static final Map<String, Integer> SERVICIOS = new LinkedHashMap<>();
    static {
        SERVICIOS.put(SERVICIO_REVISION, 350);
        SERVICIOS.put("Liberación", 650);
        SERVICIOS.put("Desbloqueo", 650);
        SERVICIOS.put("Limpieza de centro de carga", 350);
        SERVICIOS.put("Cambio de centro de carga", 450);
        SERVICIOS.put("Cambio de botón o flex", 350);
        SERVICIOS.put("Pegado de pantalla", 200);
    }

    private final ProductoMasterRepository productoMasterRepository;
    private final TiendaRepository tiendaRepository;
    private final ProductoService productoService;

    @Override
    public void run(String... args) {
        try {
            if (SERVICIOS.keySet().stream().anyMatch(productoMasterRepository::existsByNombreBaseIgnoreCase)) return;
            Short categoria = productoMasterRepository.findByNombreBaseIgnoreCaseAndActivoTrue(REFERENCIA)
                    .map(ProductoMaster::getCategoria).map(c -> c.getIdcat()).orElse(null);
            Tienda taller = tiendaRepository.findByEsTallerTrue().stream().findFirst().orElse(null);
            if (categoria == null || taller == null) return;   // otra base (pruebas) o sin taller marcado
            for (Map.Entry<String, Integer> s : SERVICIOS.entrySet()) {
                ProductoRequestDTO alta = new ProductoRequestDTO();
                alta.setIdCategoria(categoria);
                alta.setNombreProducto(s.getKey());
                alta.setCodti(taller.getCodti());
                alta.setStock(BigDecimal.ZERO);
                alta.setPrecioCompra(BigDecimal.ZERO);
                alta.setPrecioVenta(BigDecimal.valueOf(s.getValue()));
                alta.setParaReparacion(true);
                var creado = productoService.crearProducto(alta);
                log.info("Taller: se dio de alta el servicio {} ({}) a ${}", s.getKey(), creado.getCodpro(), s.getValue());
            }
        } catch (Exception e) {
            // Un fallo no impide arrancar: queda en el log
            log.warn("No se pudieron dar de alta los servicios del taller: {}", e.getMessage());
        }
    }
}
