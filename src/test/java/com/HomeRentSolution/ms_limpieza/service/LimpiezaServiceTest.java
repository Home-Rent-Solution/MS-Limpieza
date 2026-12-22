package com.HomeRentSolution.ms_limpieza.service;

import com.HomeRentSolution.ms_limpieza.client.ReservaClient;
import com.HomeRentSolution.ms_limpieza.dto.LimpiezaResponseDTO;
import com.HomeRentSolution.ms_limpieza.dto.ReservaDTO;
import com.HomeRentSolution.ms_limpieza.exception.LimpiezaNoEncontradaException;
import com.HomeRentSolution.ms_limpieza.model.EstadoLimpieza;
import com.HomeRentSolution.ms_limpieza.model.Limpieza;
import com.HomeRentSolution.ms_limpieza.repository.LimpiezaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import feign.FeignException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class LimpiezaServiceTest {

    // @Mock crea objetos falsos — no usan base de datos real
    @Mock
    private LimpiezaRepository limpiezaRepository;

    @Mock
    private RabbitTemplate rabbitTemplate;

    @Mock
    private ReservaClient reservaClient;

    // @InjectMocks inyecta los mocks en el servicio
    @InjectMocks
    private LimpiezaService limpiezaService;

    private ReservaDTO reservaDTO;
    private Limpieza limpieza;

    // @BeforeEach se ejecuta antes de cada prueba
    @BeforeEach
    void setUp() {
        reservaDTO = new ReservaDTO();
        reservaDTO.setIdReserva(1L);
        reservaDTO.setIdPropiedad(2L);
        reservaDTO.setIdInquilino(3L);
        reservaDTO.setFechaVencimiento(LocalDateTime.now().plusDays(3));
        reservaDTO.setFechaFin(LocalDateTime.of(2027, 1, 20, 11, 0)); // día de salida

        limpieza = new Limpieza();
        limpieza.setIdLimpieza(1L);
        limpieza.setIdReserva(1L);
        limpieza.setIdPropiedad(2L);
        limpieza.setEstadoLimpieza(EstadoLimpieza.PENDIENTE);
        limpieza.setFechaProgramada(LocalDateTime.now().plusDays(3));
        limpieza.setFechaRealizada(null);
        limpieza.setMotivo(null);
    }

    // PRUEBA 1: agendar limpieza correctamente
    @Test
    void agendarLimpieza_debeRetornarLimpiezaConEstadoPendiente() {
        when(reservaClient.obtenerPorIdReserva(1L)).thenReturn(reservaDTO);
        when(limpiezaRepository.save(any(Limpieza.class))).thenReturn(limpieza);

        LimpiezaResponseDTO resultado = limpiezaService.agendarLimpieza(reservaDTO);

        assertEquals(EstadoLimpieza.PENDIENTE, resultado.getEstadoLimpieza());
        verify(limpiezaRepository, times(1)).save(any(Limpieza.class));
    }

    @Test
    void agendarLimpieza_seProgramaParaElDiaDeSalida() {
        when(reservaClient.obtenerPorIdReserva(1L)).thenReturn(reservaDTO);
        when(limpiezaRepository.save(any(Limpieza.class))).thenAnswer(invocacion -> invocacion.getArgument(0));

        LimpiezaResponseDTO resultado = limpiezaService.agendarLimpieza(reservaDTO);

        // la fecha de salida, no la fecha límite de pago
        assertEquals(LocalDateTime.of(2027, 1, 20, 11, 0), resultado.getFechaProgramada());
        assertEquals(1L, resultado.getIdReserva());
        assertEquals(2L, resultado.getIdPropiedad());
    }

    @Test
    void agendarLimpieza_siLaReservaYaTieneLimpieza_noCreaOtra() {
        when(limpiezaRepository.findByIdReserva(1L)).thenReturn(Optional.of(limpieza));

        LimpiezaResponseDTO resultado = limpiezaService.agendarLimpieza(reservaDTO);

        assertEquals(1L, resultado.getIdLimpieza());
        verify(limpiezaRepository, never()).save(any(Limpieza.class));
        verifyNoInteractions(reservaClient);
    }

    @Test
    void agendarLimpieza_sinFechaDeSalida_lanzaError() {
        reservaDTO.setFechaFin(null);

        assertThrows(IllegalArgumentException.class, () -> limpiezaService.agendarLimpieza(reservaDTO));
        verify(limpiezaRepository, never()).save(any(Limpieza.class));
    }

    @Test
    void agendarLimpieza_debeRechazarRespuestaRemotaInvalida() {
        when(reservaClient.obtenerPorIdReserva(1L)).thenReturn(null);

        assertThrows(IllegalStateException.class, () -> limpiezaService.agendarLimpieza(reservaDTO));
        verify(limpiezaRepository, never()).save(any(Limpieza.class));
        verifyNoInteractions(rabbitTemplate);
    }

    @Test
    void agendarLimpieza_debeManejarErrorRemoto() {
        FeignException errorRemoto = mock(FeignException.class);
        when(errorRemoto.status()).thenReturn(504);
        when(reservaClient.obtenerPorIdReserva(1L)).thenThrow(errorRemoto);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> limpiezaService.agendarLimpieza(reservaDTO));

        assertTrue(error.getMessage().contains("MS-Reservas"));
        verify(limpiezaRepository, never()).save(any(Limpieza.class));
        verifyNoInteractions(rabbitTemplate);
    }

    // PRUEBA 2: obtener limpieza por ID que existe
    @Test
    void obtenerEntidadPorId_debeRetornarLimpieza_cuandoExiste() {
        when(limpiezaRepository.findById(1L)).thenReturn(Optional.of(limpieza));

        Limpieza resultado = limpiezaService.obtenerEntidadPorId(1L);

        assertNotNull(resultado);
        assertEquals(1L, resultado.getIdLimpieza());
    }

    // PRUEBA 3: obtener limpieza por ID que NO existe — lanza excepción
    @Test
    void obtenerEntidadPorId_debeLanzarExcepcion_cuandoNoExiste() {
        when(limpiezaRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(LimpiezaNoEncontradaException.class, () ->
                limpiezaService.obtenerEntidadPorId(99L));
    }

    // PRUEBA 4: obtener todas las limpiezas
    @Test
    void obtenerTodas_debeRetornarLista() {
        when(limpiezaRepository.findAll()).thenReturn(List.of(limpieza));

        List<Limpieza> resultado = limpiezaService.obtenerTodas();

        assertFalse(resultado.isEmpty());
        assertEquals(1, resultado.size());
    }

    // PRUEBA 5: obtener por estado
    @Test
    void obtenerPorEstado_debeRetornarLimpiezasPendientes() {
        when(limpiezaRepository.findByEstadoLimpieza(EstadoLimpieza.PENDIENTE))
                .thenReturn(List.of(limpieza));

        List<Limpieza> resultado = limpiezaService
                .obtenerPorEstado(EstadoLimpieza.PENDIENTE);

        assertEquals(1, resultado.size());
        assertEquals(EstadoLimpieza.PENDIENTE, resultado.get(0).getEstadoLimpieza());
    }

    // PRUEBA 6: cambiar estado — transición válida PENDIENTE → EN_PROCESO
    @Test
    void cambiarEstado_debeActualizar_cuandoTransicionValida() {
        // limpieza viene PENDIENTE del setUp() — NO cambiar estado antes
        when(limpiezaRepository.findById(1L)).thenReturn(Optional.of(limpieza));
        when(limpiezaRepository.save(any(Limpieza.class))).thenReturn(limpieza);

        Limpieza resultado = limpiezaService.cambiarEstado(1L, EstadoLimpieza.EN_PROCESO);

        assertEquals(EstadoLimpieza.EN_PROCESO, resultado.getEstadoLimpieza());
        verify(rabbitTemplate, times(1))
                .convertAndSend(anyString(), anyString(), any(Object.class));
    }

    @Test
    void cambiarEstado_aCompletada_guardaLaFechaEnQueSeHizo() {
        limpieza.setEstadoLimpieza(EstadoLimpieza.EN_PROCESO);
        when(limpiezaRepository.findById(1L)).thenReturn(Optional.of(limpieza));
        when(limpiezaRepository.save(any(Limpieza.class))).thenReturn(limpieza);

        Limpieza resultado = limpiezaService.cambiarEstado(1L, EstadoLimpieza.COMPLETADA);

        assertEquals(EstadoLimpieza.COMPLETADA, resultado.getEstadoLimpieza());
        assertNotNull(resultado.getFechaRealizada());
    }

    @Test
    void cambiarEstado_sinRabbitMQ_igualGuardaElEstado() {
        when(limpiezaRepository.findById(1L)).thenReturn(Optional.of(limpieza));
        when(limpiezaRepository.save(any(Limpieza.class))).thenReturn(limpieza);
        doThrow(new RuntimeException("RabbitMQ no disponible"))
                .when(rabbitTemplate).convertAndSend(anyString(), anyString(), any(Object.class));

        Limpieza resultado = limpiezaService.cambiarEstado(1L, EstadoLimpieza.CANCELADA_POR_PERSONAL);

        assertEquals(EstadoLimpieza.CANCELADA_POR_PERSONAL, resultado.getEstadoLimpieza());
        assertEquals("Cancelada por el personal", resultado.getMotivo());
        verify(limpiezaRepository).save(limpieza);
    }

    // PRUEBA 7: cambiar estado — transición inválida lanza excepción
    @Test
    void cambiarEstado_debeLanzarExcepcion_cuandoTransicionInvalida() {
        limpieza.setEstadoLimpieza(EstadoLimpieza.COMPLETADA); // COMPLETADA no puede volver a PENDIENTE
        when(limpiezaRepository.findById(1L)).thenReturn(Optional.of(limpieza));

        assertThrows(IllegalArgumentException.class, () ->
                limpiezaService.cambiarEstado(1L, EstadoLimpieza.PENDIENTE));
    }

    // PRUEBA 8: cancelar por sistema correctamente
    @Test
    void cancelarPorSistema_debeActualizarEstado() {
        // limpieza viene en PENDIENTE desde setUp() — NO cambiar el estado antes
        when(limpiezaRepository.findById(1L)).thenReturn(Optional.of(limpieza));
        when(limpiezaRepository.save(any(Limpieza.class))).thenReturn(limpieza);

        Limpieza resultado = limpiezaService.cancelarPorSistema(1L, "Reserva cancelada");

        verify(limpiezaRepository, times(1)).save(any(Limpieza.class));
    }
}