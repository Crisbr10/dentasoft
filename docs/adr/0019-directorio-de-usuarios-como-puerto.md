# 0019 — Los nombres de usuario fuera de `identity` salen de un puerto en `shared`

Fecha: 2026-11-28 · Estado: aceptada

## Contexto

El registro de auditoría de una clínica (M01-T09) muestra quién hizo cada cosa. El registro solo guarda el id de cada usuario, que es el `sub` de Keycloak. El nombre y el email viven solo en Keycloak, nunca en la base de datos ni en los logs (ADR 0016), y solo `identity` llama a la Admin API de Keycloak.

`audit` no puede depender de `identity`: `identity` ya depende de `audit`, porque sus entidades son `@AuditedEntity`, y Spring Modulith rechaza los ciclos (`ModularityTests`).

## Decisión

- **Un puerto en `shared`**: `UserDirectory.profiles(Set<UUID>)` devuelve el nombre y el email de los usuarios pedidos. Lo implementa `identity` (`ClinicUserDirectory`), y `audit` solo conoce la interfaz.
- **Solo personas que la clínica conoce**: el puerto solo nombra a quien pertenece o perteneció a la clínica activa y aceptó su invitación. Nunca nombra a alguien de otra clínica, a un administrador de plataforma ni a una invitación pendiente, así que no cuenta más de lo que la clínica ya sabe (ADR 0016).
  - Las membresías se leen en una transacción de solo lectura, que termina antes de llamar a Keycloak.
- **Nombrar es opcional**: si Keycloak falla de cualquier forma o la consulta pasa de 5 segundos, el puerto lanza `UserDirectoryUnavailableException`. Quien lo llama sigue sin nombres:
  - la consulta y la exportación del registro muestran los ids y «nombre no disponible»;
  - lo que no puede fallar es el registro de la consulta en `audit_log`.
- **Lo que sale de la aplicación no lleva emails**: la pantalla del registro muestra nombre y email, porque no sale de la aplicación. El CSV exportado lleva el nombre y el id de cada usuario, pero no su email, porque se puede reenviar.

## Consecuencias

- Cualquier módulo que necesite nombres de usuario de la clínica usa el mismo puerto, sin depender de `identity` ni de Keycloak.
- Cada página consulta Keycloak una vez por persona distinta que aparece en ella. Para el registro de una clínica son pocas personas. Una búsqueda que muestre cientos de personas distintas necesitará otra estrategia, como una caché o una consulta por lotes.
- Un consumidor nuevo debe tratar la respuesta como incompleta: cualquier id puede quedar sin nombre.

## Alternativas descartadas

- **Que el frontend cruce los ids con la lista de usuarios de la clínica**: no habría nombres en el CSV, y la pantalla dependería de leer todos los usuarios.
- **Guardar el nombre en el registro de auditoría**: contradice V004, que solo guarda ids y códigos para que el registro nunca tenga datos personales.
- **Mover la lectura del registro a `identity`**: mezclaría dos responsabilidades en un módulo y no evitaría que otros módulos necesiten nombres después.
