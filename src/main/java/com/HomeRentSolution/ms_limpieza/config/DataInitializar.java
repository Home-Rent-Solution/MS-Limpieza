package com.HomeRentSolution.ms_limpieza.config;

import com.HomeRentSolution.ms_limpieza.model.EstadoLimpieza;
import com.HomeRentSolution.ms_limpieza.model.Limpieza;
import com.HomeRentSolution.ms_limpieza.repository.LimpiezaRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import org.springframework.beans.factory.annotation.Autowired;

// Limpiezas de ejemplo, una por cada reserva de ejemplo de MS-Reservas:
// se programan para el día de salida de cada reserva.
@Component
public class DataInitializar implements CommandLineRunner {

    private final LimpiezaRepository limpiezaRepository;

    @Autowired
    public DataInitializar(LimpiezaRepository limpiezaRepository) {
        this.limpiezaRepository = limpiezaRepository;
    }

    @Override
    public void run(String... args) {
        if (limpiezaRepository.count() == 0) {
            // Reserva 1 (propiedad 1, pendiente): sale el 20-01-2027
            limpiezaRepository.save(crear(1L, 1L, LocalDateTime.of(2027, 1, 20, 11, 0),
                    EstadoLimpieza.PENDIENTE, null));
            // Reserva 2 (propiedad 2, confirmada): sale el 31-01-2027
            limpiezaRepository.save(crear(2L, 2L, LocalDateTime.of(2027, 1, 31, 11, 0),
                    EstadoLimpieza.PENDIENTE, null));
            // Reserva 3 (propiedad 3, cancelada): su limpieza se canceló sola
            limpiezaRepository.save(crear(3L, 3L, LocalDateTime.of(2027, 1, 31, 11, 0),
                    EstadoLimpieza.CANCELADA_POR_SISTEMA, "Cancelación automática provocada por el sistema de reservas."));
        }
    }

    private Limpieza crear(Long idReserva, Long idPropiedad, LocalDateTime fecha, EstadoLimpieza estado, String motivo) {
        Limpieza limpieza = new Limpieza();
        limpieza.setIdReserva(idReserva);
        limpieza.setIdPropiedad(idPropiedad);
        limpieza.setFechaProgramada(fecha);
        limpieza.setEstadoLimpieza(estado);
        limpieza.setMotivo(motivo);
        return limpieza;
    }
}