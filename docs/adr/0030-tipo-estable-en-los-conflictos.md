# 0030 — Tipo estable en los conflictos (409) del ProblemDetail

Fecha: 2026-12-07 · Estado: aceptada

## Contexto

M04-T06 tiene que reaccionar de forma distinta a cada conflicto:

- Un conflicto de versión conserva lo escrito y ofrece recargar.
- Un alta con el documento de un paciente de baja explica cómo reactivarlo.
- El resto se muestra tal cual.

Todos responden 409. Hasta ahora el ProblemDetail llevaba `type: about:blank`, que Spring 7 ni siquiera escribe. Lo único que los distinguía era el título, que está traducido y puede cambiar. Comparar textos traducidos rompe la pantalla en cuanto alguien corrige una frase.

## Decisión

- **Cada 409 lleva un `type` estable**: `urn:dentasoft:problem:<código>`, donde el código es el de su mensaje (`problemDetail.<código>.title` en `messages.properties`). Por ejemplo, `urn:dentasoft:problem:version-conflict` y `urn:dentasoft:problem:deactivated-patient-exists`.
- **Se calcula en un solo sitio**, `GlobalExceptionHandler`, para toda `ErrorResponseException` con estado 409 y código de mensaje. Los conflictos que se añadan lo llevarán sin hacer nada.
- **Es una URN, no una URL**: el proyecto no fija dominios (ADR 0006), y un `type` no tiene por qué resolverse.
- **El resto de estados no cambia**: siguen sin `type`. El cliente los distingue por el estado HTTP y, en los 400, por `errors`.
- **El frontend lee el `type`**, nunca el título, con `problemType()` (`shared/forms/save-failure.ts`).

## Consecuencias

- Un conflicto nuevo solo necesita su código de mensaje. Renombrar un código cambia el contrato, así que se trata como un cambio de API.
- Ya se puede añadir el mismo mecanismo a otros estados si una pantalla lo necesita, sin tocar los clientes actuales.
- El OpenAPI no cambia: `type` ya era parte de ProblemDetail.

## Alternativas descartadas

- **Comparar el título traducido**: es frágil; se rompe con cualquier cambio de redacción.
- **Una propiedad propia (`code`)**: duplica lo que `type` ya hace en la RFC 9457.
- **Una URL con el dominio del producto**: el dominio es provisional y no puede aparecer en el código (ADR 0006).
