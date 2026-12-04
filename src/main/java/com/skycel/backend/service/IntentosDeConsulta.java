package com.skycel.backend.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Freno a quien intente adivinar los 4 dígitos de un folio: con {@value #MAXIMO} fallas en una hora ese folio deja de contestar,
 * venga la consulta de donde venga (el límite por IP no basta, porque se puede cambiar de IP). Cuenta igual exista o no el
 * folio, para no delatar cuáles existen. Se guarda en memoria: al reiniciar el servidor empieza de cero.
 */
class IntentosDeConsulta {

    static final int MAXIMO = 10;
    private static final Duration VENTANA = Duration.ofHours(1);
    /** Tope de folios que se recuerdan. */
    private static final int MAXIMO_FOLIOS = 10_000;

    private final Map<String, Deque<Instant>> fallas = new ConcurrentHashMap<>();

    /** Rechaza la consulta de un folio que ya acumuló demasiadas fallas. */
    void exigirDisponible(String folio) {
        Deque<Instant> d = fallas.get(folio);
        if (d == null) return;
        synchronized (d) {
            quitarViejas(d, Instant.now());
            if (d.size() >= MAXIMO) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "Hubo demasiados intentos con este folio. Vuelve a intentar en una hora o comunícate con tu sucursal.");
            }
        }
    }

    void fallo(String folio) {
        Instant ahora = Instant.now();
        if (fallas.size() >= MAXIMO_FOLIOS && !fallas.containsKey(folio)) {
            fallas.values().removeIf(d -> {
                synchronized (d) {
                    quitarViejas(d, ahora);
                    return d.isEmpty();
                }
            });
            if (fallas.size() >= MAXIMO_FOLIOS) fallas.clear();
        }
        Deque<Instant> d = fallas.computeIfAbsent(folio, k -> new ArrayDeque<>());
        synchronized (d) {
            quitarViejas(d, ahora);
            if (d.size() < MAXIMO) d.addLast(ahora);
        }
    }

    private static void quitarViejas(Deque<Instant> d, Instant ahora) {
        while (!d.isEmpty() && d.peekFirst().isBefore(ahora.minus(VENTANA))) d.removeFirst();
    }
}
