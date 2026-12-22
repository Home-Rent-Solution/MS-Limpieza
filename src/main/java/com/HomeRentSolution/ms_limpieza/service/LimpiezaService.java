package com.HomeRentSolution.ms_limpieza.service;

import com.HomeRentSolution.ms_limpieza.config.AppConfig;
import com.HomeRentSolution.ms_limpieza.client.ReservaClient;
import com.HomeRentSolution.ms_limpieza.dto.LimpiezaResponseDTO;
import com.HomeRentSolution.ms_limpieza.dto.ReservaDTO;
import com.HomeRentSolution.ms_limpieza.exception.LimpiezaNoEncontradaException;
import com.HomeRentSolution.ms_limpieza.model.EstadoLimpieza;
import com.HomeRentSolution.ms_limpieza.model.Limpieza;
import com.HomeRentSolution.ms_limpieza.repository.LimpiezaRepository;
import lombok.extern.slf4j.Slf4j;
import feign.FeignException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;

@Service
@Slf4j
public class LimpiezaService {

    private final LimpiezaRepository limpiezaRepository;
    private final RabbitTemplate rabbitTemplate;
    private final ReservaClient reservaClient;

    @Autowired
    public LimpiezaService(LimpiezaRepository limpiezaRepository, RabbitTemplate rabbitTemplate, ReservaClient reservaClient) {
        this.limpiezaRepository = limpiezaRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.reservaClient = reservaClient;
    }

    @Transactional(readOnly = true)
    public Limpieza obtenerEntidadPorId(Long id) {
        return limpiezaRepository.findById(id)
                .orElseThrow(() -> new LimpiezaNoEncontradaException(id));
    }

    @Transactional(readOnly = true)
    public List<Limpieza> obtenerPorEstado(EstadoLimpieza estadoLimpieza) {
        return limpiezaRepository.findByEstadoLimpieza(estadoLimpieza);
    }

    @Transactional(readOnly = true)
    public List<Limpieza> obtenerTodas() {
        return limpiezaRepository.findAll();
    }

    @Transactional(readOnly = true)
    public Optional<Limpieza> obtenerPorReserva(Long idReserva) {
        return limpiezaRepository.findByIdReserva(idReserva);
    }

    // Agenda la limpieza para el día de salida de la reserva.
    // Es idempotente: si el mismo aviso llega dos veces (evento repetido, o evento y respaldo por Feign),
    // devuelve la limpieza que ya existe en vez de crear otra.
    @Transactional
    public LimpiezaResponseDTO agendarLimpieza(ReservaDTO request) {
        Optional<Limpieza> existente = limpiezaRepository.findByIdReserva(request.getIdReserva());
        if (existente.isPresent()) {
            log.info("La reserva ID {} ya tenía su limpieza agendada (ID {})",
                    request.getIdReserva(), existente.get().getIdLimpieza());
            return toResponse(existente.get());
        }
        if (request.getFechaFin() == null) {
            throw new IllegalArgumentException("La reserva " + request.getIdReserva() + " no trae su fecha de salida (fechaFin)");
        }

        validarReservaRemota(request);

        Limpieza nuevaLimpieza = new Limpieza();
        nuevaLimpieza.setIdReserva(request.getIdReserva());
        nuevaLimpieza.setIdPropiedad(request.getIdPropiedad());
        nuevaLimpieza.setFechaProgramada(request.getFechaFin());
        nuevaLimpieza.setEstadoLimpieza(EstadoLimpieza.PENDIENTE);

        Limpieza entidadGuardada = limpiezaRepository.save(nuevaLimpieza);
        log.info("Limpieza agendada para propiedad ID: {} el {}", request.getIdPropiedad(), request.getFechaFin());
        return toResponse(entidadGuardada);
    }

    private LimpiezaResponseDTO toResponse(Limpieza limpieza) {
        LimpiezaResponseDTO response = new LimpiezaResponseDTO();
        response.setIdLimpieza(limpieza.getIdLimpieza());
        response.setIdReserva(limpieza.getIdReserva());
        response.setIdPropiedad(limpieza.getIdPropiedad());
        response.setFechaProgramada(limpieza.getFechaProgramada());
        response.setFechaRealizada(limpieza.getFechaRealizada());
        response.setEstadoLimpieza(limpieza.getEstadoLimpieza());
        response.setObservaciones(limpieza.getMotivo());
        return response;
    }

    private void validarReservaRemota(ReservaDTO request) {
        try {
            ReservaDTO reserva = reservaClient.obtenerPorIdReserva(request.getIdReserva());
            if (reserva == null || !request.getIdReserva().equals(reserva.getIdReserva())) {
                throw new IllegalStateException("La respuesta de MS-Reservas no corresponde a la reserva solicitada");
            }
        } catch (FeignException.NotFound ex) {
            throw new IllegalArgumentException("No existe la reserva ID: " + request.getIdReserva(), ex);
        } catch (FeignException ex) {
            log.error("Error remoto al validar la reserva {}: HTTP {}", request.getIdReserva(), ex.status());
            throw new IllegalStateException("MS-Reservas no esta disponible para agendar la limpieza", ex);
        }
    }

    @Transactional
    public Limpieza cambiarEstado(Long idLimpieza, EstadoLimpieza nuevoEstado) {
        Limpieza limpieza = limpiezaRepository.findById(idLimpieza)
                .orElseThrow(() -> new LimpiezaNoEncontradaException(idLimpieza));

        if (!transicionPermitida(limpieza.getEstadoLimpieza(), nuevoEstado)) {
            throw new IllegalArgumentException("Transición inválida: No se puede pasar de "
                    + limpieza.getEstadoLimpieza() + " a " + nuevoEstado);
        }

        limpieza.setEstadoLimpieza(nuevoEstado);
        if (nuevoEstado == EstadoLimpieza.COMPLETADA) {
            limpieza.setFechaRealizada(LocalDateTime.now());
        }
        if (nuevoEstado == EstadoLimpieza.CANCELADA_POR_PERSONAL) {
            limpieza.setMotivo("Cancelada por el personal");
        }
        Limpieza guardada = limpiezaRepository.save(limpieza);

        try {
            rabbitTemplate.convertAndSend(AppConfig.LIMPIEZAS_EXCHANGE,
                    AppConfig.ROUTING_ESTADO_CAMBIADO, guardada);
            log.info("[RabbitMQ] Evento enviado. Limpieza ID {} cambió a {}",
                    idLimpieza, nuevoEstado);
        } catch (Exception ex) {
            // El cambio de estado ya quedó guardado: si RabbitMQ no está, solo se registra
            log.warn("[RabbitMQ] No se pudo publicar el cambio de estado de la limpieza ID {}. Motivo: {}",
                    idLimpieza, ex.getMessage());
        }
        return guardada;
    }

    private boolean transicionPermitida(EstadoLimpieza actual, EstadoLimpieza nuevo) {
        return switch (actual) {
            case PENDIENTE -> nuevo == EstadoLimpieza.EN_PROCESO
                    || nuevo == EstadoLimpieza.CANCELADA_POR_SISTEMA
                    || nuevo == EstadoLimpieza.CANCELADA_POR_PERSONAL;
            case EN_PROCESO -> nuevo == EstadoLimpieza.COMPLETADA
                    || nuevo == EstadoLimpieza.CANCELADA_POR_PERSONAL;
            default -> false;
        };
    }

    private Limpieza ejecutarCancelacion(Long idLimpieza,
                                         EstadoLimpieza estadoDestino,
                                         String observaciones) {
        Limpieza limpieza = limpiezaRepository.findById(idLimpieza)
                .orElseThrow(() -> new LimpiezaNoEncontradaException(idLimpieza));

        if (limpieza.getEstadoLimpieza() != EstadoLimpieza.PENDIENTE) {
            throw new IllegalArgumentException(
                    "Solo se puede cancelar una limpieza en estado PENDIENTE. Estado actual: "
                            + limpieza.getEstadoLimpieza());
        }
        limpieza.setEstadoLimpieza(estadoDestino);
        limpieza.setMotivo(observaciones);
        return limpiezaRepository.save(limpieza);
    }

    @Transactional
    public Limpieza cancelarPorSistema(Long idLimpieza, String observaciones) {
        return ejecutarCancelacion(idLimpieza,
                EstadoLimpieza.CANCELADA_POR_SISTEMA, observaciones);
    }

    @Transactional
    public Limpieza cancelarPorPersonal(Long idLimpieza, String observaciones) {
        return ejecutarCancelacion(idLimpieza,
                EstadoLimpieza.CANCELADA_POR_PERSONAL, observaciones);
    }
}