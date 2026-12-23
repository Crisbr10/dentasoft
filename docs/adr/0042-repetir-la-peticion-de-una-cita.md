# 0042 — Repetir la petición de una cita no la duplica

Fecha: 2026-12-23 · Estado: aceptada

## Contexto

Si `POST /api/v1/clinic/appointments` guarda la cita pero la respuesta se pierde, el navegador o el usuario repite la petición (#266). El backend no distinguía esa repetición de una petición nueva:

- un caso especial sin gabinete se daba dos veces, porque nada impide que se solape (ADR 0038);
- una cita normal respondía «Franja ocupada» por culpa de la que ella misma había creado. Quien la da podía creer que el hueco era de otro paciente.

## Decisión

**Dar una cita exige la cabecera `Idempotency-Key`**, con un UUID que la pantalla genera al abrir el formulario.

| Petición | Respuesta |
| --- | --- |
| Clave nueva | 201 con la cita nueva |
| Misma clave y mismo contenido | 201 con la cita ya creada y la cabecera `Idempotent-Replayed: true` |
| Misma clave y otro contenido | 422 `urn:dentasoft:problem:appointment-idempotency-key-reused` |
| Sin clave, con varias o con una que no es un UUID completo | 400, sin repetir el valor recibido |

- **La clave se guarda con la cita** y es única por clínica (V032, índice único parcial). La misma clave en dos clínicas son dos citas. No caduca: dura lo que la cita.
- **Una petición rechazada no gasta su clave**: no creó nada, así que se puede repetir con el mismo contenido o con otro.
- **El contenido se compara con una huella**, un HMAC con la clave del índice ciego (ADR 0026). Se calcula con los datos ya normalizados. Un hash sin clave permitiría adivinar el motivo o las notas a quien lea la tabla.
- **La repetición devuelve la cita como está ahora.** Es el mismo cuerpo salvo que alguien la haya cambiado entre medias.
- **La repetición se audita como lectura de la cita**, a nombre de quien repite: puede mostrar notas que otra persona añadió después.
- **No se vuelve a comprobar nada**: ni el hueco, ni si el profesional o el gabinete siguen activos. Tampoco hay otro historial de estados ni otro evento.
- **Peticiones simultáneas**: la clave se bloquea con `pg_advisory_xact_lock` en la misma llamada que el profesional y el gabinete, ordenada entre ellos. La segunda espera y encuentra la cita de la primera, sin interbloqueos.
- **CORS** admite `Idempotency-Key` y expone `Idempotent-Replayed`, para que el navegador pueda enviarla y leerla.

## Consecuencias

- Es un cambio incompatible de la API: sin la cabecera, 400. Ninguna pantalla daba citas todavía.
- La pantalla usa **una clave por formulario abierto**, la conserva al reintentar y **genera otra si el usuario cambia algo** después de un error.
- Si se añade un campo a la petición o cambia la clave del índice ciego, las huellas guardadas dejan de coincidir. Una repetición de una petición anterior al cambio recibe 422, nunca una segunda cita.
- La cita de un paciente bloqueado (ADR 0039) no se ve, pero su clave sigue ocupada: repetir su petición responde 404, como cualquier cita nueva de ese paciente, y usarla para otro es un 422.
- Mover una cita o cambiar su estado no lo necesita: la versión ya impide aplicarlo dos veces.

## Alternativas descartadas

- **Recargar la agenda tras un error de red, sin cambiar la API**: depende de cada cliente y no cubre dos peticiones simultáneas.
- **Clave opcional**: un cliente que la olvida vuelve a tener el problema sin que nada lo avise.
- **Guardar la respuesta original**: sería otra copia de datos clínicos, con una versión que ya no sirve para cambiar la cita.
- **Comparar con la cita guardada**: daría 422 a una repetición legítima si alguien la movió entre medias.
- **Tabla o caché de claves con caducidad**: otra pieza que mantener, y la clave podría perderse antes que la cita.
