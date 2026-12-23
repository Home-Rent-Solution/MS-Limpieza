# MS-Limpieza

[![CI](https://github.com/Home-Rent-Solution/MS-Limpieza/actions/workflows/ci.yml/badge.svg)](https://github.com/Home-Rent-Solution/MS-Limpieza/actions/workflows/ci.yml)

Microservicio de **limpiezas** de [Home Rent Solution](https://github.com/Home-Rent-Solution). Cada vez que se crea una reserva, agenda sola su limpieza para el **día de salida**. El administrador la avanza desde la página **Limpiezas** del panel en el [frontend](https://github.com/HomeRentSolutionII/homerentsolution-web).

## Cómo llega una limpieza nueva

```mermaid
flowchart LR
    R["MS-Reservas"] -->|"reserva.creada"| X{{"reservas.exchange<br/>(RabbitMQ)"}}
    X --> QP["pagos.reserva-creada.queue"] --> P["MS-Pagos"]
    X --> QL["limpiezas.reserva-creada.queue"] --> L["MS-Limpieza"]
    R -.->|"respaldo por Feign<br/>si RabbitMQ no está"| L
```

- MS-Reservas publica **un solo evento** en `reservas.exchange`. MS-Pagos y MS-Limpieza tienen **cada uno su propia cola** conectada a ese exchange, así que los dos reciben el mismo evento.
- Si RabbitMQ no está disponible, MS-Reservas llama directo a `POST /api/v1/limpiezas` (respaldo por Feign).
- Agendar es **idempotente**: si el mismo aviso llega dos veces (evento repetido, o evento y respaldo), se devuelve la limpieza que ya existe en vez de crear otra.
- Con `reserva.cancelada`, la limpieza pendiente de esa reserva se cancela sola.

## Estados

```mermaid
stateDiagram-v2
    [*] --> PENDIENTE: reserva.creada
    PENDIENTE --> EN_PROCESO: Iniciar
    EN_PROCESO --> COMPLETADA: Completar
    PENDIENTE --> CANCELADA_POR_SISTEMA: reserva.cancelada
    PENDIENTE --> CANCELADA_POR_PERSONAL: Cancelar
    EN_PROCESO --> CANCELADA_POR_PERSONAL: Cancelar
```

Cualquier otro cambio responde **400** (por ejemplo, de Completada a Pendiente). Al completar se guarda `fechaRealizada`. Cada cambio de estado se publica como `limpieza.estado.cambiado` en `limpiezas.exchange`; si RabbitMQ no está, el cambio se guarda igual.

## Endpoints

Base: `/api/v1/limpiezas`, a través del API Gateway (`http://localhost:8090`). Todos son **solo para el administrador**.

| Método | Ruta | Qué hace |
|---|---|---|
| GET | `/` | Todas las limpiezas |
| GET | `/{id}` | Una limpieza por su id |
| GET | `/estado/{estado}` | Limpiezas en un estado |
| GET | `/reserva/{idReserva}` | La limpieza de una reserva (lista vacía si no tiene) |
| POST | `/` | Agenda la limpieza de una reserva (lo usa MS-Reservas como respaldo) |
| PUT | `/{id}/estado?nuevoEstado=EN_PROCESO` | Cambia el estado, si la transición está permitida |

También hay una versión con enlaces HATEOAS en `/api/v2/limpiezas` (listar y buscar por id).

## Modelo de datos

Base `db_limpieza`, tabla `limpiezas`:

| Columna | Tipo | Notas |
|---|---|---|
| `id_limpieza` | BIGINT | Clave primaria, autoincremental |
| `id_reserva` | BIGINT | Id de la reserva en MS-Reservas |
| `id_propiedad` | BIGINT | Id de la propiedad en MS-Propiedades |
| `fecha_programada` | DATETIME | Día de salida de la reserva |
| `fecha_realizada` | DATETIME | Cuándo se completó (vacía hasta entonces) |
| `estado_limpieza` | VARCHAR | Uno de los estados de arriba |
| `motivo` | VARCHAR | Motivo de la cancelación |

## Comunicación con otros servicios

| Servicio | Cómo | Para qué |
|---|---|---|
| MS-Reservas | RabbitMQ (`reserva.creada`, `reserva.cancelada`) | Agendar y cancelar limpiezas |
| MS-Reservas | OpenFeign (`GET /api/v1/reservas/{id}`) | Comprobar que la reserva existe antes de agendar |

## Cómo levantarlo

Requisitos: **Java 25** y **MySQL** (usuario `root` sin contraseña, o la URL en `SPRING_DATASOURCE_URL`). RabbitMQ es opcional: sin él, las limpiezas llegan por el respaldo de Feign.

```powershell
.\mvnw.cmd spring-boot:run
```

- Puerto: **8086**.
- Crea la base `db_limpieza` si no existe y la primera vez carga una limpieza de ejemplo por cada reserva de ejemplo de MS-Reservas.
- Para el sistema completo, ver el repo [Infraestructura](https://github.com/Home-Rent-Solution/Infraestructura).

## Pruebas

```powershell
.\mvnw.cmd test
```

40 pruebas con JUnit 5 y Mockito: servicio (fecha de salida, idempotencia, transiciones, tolerancia a RabbitMQ caído), controladores, listeners de RabbitMQ y configuración. Se ejecutan solas en cada push con GitHub Actions.

## Tecnologías

Java 25 · Spring Boot 3.5 · Spring Data JPA · MySQL 8 · Spring AMQP (RabbitMQ) · OpenFeign · Eureka Client · Spring HATEOAS · springdoc-openapi (Swagger) · Lombok · JUnit 5 · Mockito · JaCoCo