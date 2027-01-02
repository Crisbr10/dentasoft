# M06 · Agenda y citas

**Objetivo**: gestionar las citas por profesional y gabinete sin solapes, con estados claros y eventos que alimenten recordatorios y planes de tratamiento.
**Depende de**: M04 (y M02 para profesionales y M01 para gabinetes)
**Paquete backend**: `scheduling` · **Frontend**: `features/scheduling`
**FHIR**: Appointment, Schedule, Slot

## Modelo de datos

| Tabla | Campos principales |
| --- | --- |
| `appointment` | `tenant_id`, `patient_id`, `practitioner_role_id`, `location_id` (gabinete, opcional), `starts_at`, `ends_at`, `status`, `visit_type`, `reason`, `notes`, `special_case` con su motivo, autor y fecha, `idempotency_key` con la huella de su petición, `plan_item_id` (opcional, con M10) |
| `appointment_status_history` | `tenant_id`, `appointment_id`, `from_status` (vacío al crear), `to_status`, `cancellation_origin` (solo en las anulaciones; vacío en las anteriores a V034), `created_at`, `created_by` |
| `availability` | `tenant_id`, `practitioner_role_id`, día de la semana, franjas, vigencia |
| `schedule_block` | `tenant_id`, `practitioner_role_id` o `location_id`, intervalo, motivo (vacaciones, formación…) |

`practitioner_role_id` apunta a la ficha del profesional en la clínica (`practitioner_role`, M02-T06, ADR 0017). Las citas nuevas solo se dan con profesionales activos (`ActivePractitioners` de `identity`); las ya dadas conservan el suyo aunque se desactive.

Tipos de visita (`visit_type`): `FIRST_VISIT` (primera visita), `CHECK_UP` (revisión), `TREATMENT` (tratamiento), `EMERGENCY` (urgencia) y `OTHER` (otra). Es un dato estructurado para filtrar y contar; `reason` sigue siendo texto libre.

Estados: `SCHEDULED` (programada) → `CONFIRMED` (confirmada) → `ARRIVED` (en sala) → `IN_PROGRESS` (en curso) → `FULFILLED` (finalizada); además `NO_SHOW` (no presentada) y `CANCELLED` (cancelada), que liberan el hueco.

## Tareas

### M06-T01 · Modelo de citas sin solapes

- **Estado**: hecho
- **Depende de**: M04-T01, M02-T06, M01-T06
- **Descripción**: migraciones con RLS y restricciones de exclusión de PostgreSQL (`btree_gist` + `tstzrange`) para impedir solapes del mismo profesional o gabinete entre citas activas.
- **Criterios de aceptación**:
  - [x] Dos citas solapadas del mismo profesional fallan en la base de datos aunque la app no lo compruebe
  - [x] Citas canceladas no bloquean el hueco
  - [x] Cada cita guarda su tipo de visita (`visit_type`), obligatorio
- **Nota (hecha)**: migración V027. Las canceladas y las no presentadas liberan el hueco; 12 horas como máximo por cita; paciente, profesional y gabinete se referencian con `tenant_id`; el solape responde 409 sin datos de la otra cita. Ver [ADR 0037](../adr/0037-citas-sin-solapes.md).

### M06-T02 · API de citas y estados

- **Estado**: hecho
- **Depende de**: M06-T01
- **Descripción**: crear, mover, cambiar de estado y cancelar citas con transiciones válidas e historial; eventos `AppointmentCreated`, `AppointmentMoved`, `AppointmentCancelled` y `AppointmentFulfilled`.
- **Criterios de aceptación**:
  - [x] Una transición no permitida devuelve 409 con `ProblemDetail`
  - [x] Una cita solo puede pasar a no presentada (`NO_SHOW`) cuando ya ha llegado su hora de inicio, con su test
  - [x] Eventos publicados en el registro de eventos de Spring Modulith
  - [x] Listado de citas paginado y filtrable por intervalo de fechas, profesional, gabinete, paciente, estado y tipo de visita
  - [x] Recuentos de citas en un intervalo agrupados por tipo de visita y estado, sin datos personales (por ejemplo, primeras visitas de la semana)
- **Nota (de M06-T01)**: una cita no presentada libera su hueco. Sin la regla de la hora de inicio, cualquiera podría liberar un hueco futuro marcando la cita como no presentada.
- **Nota (de M06-T01)**: toda escritura de una cita pasa por `AppointmentWriter`, que convierte el solape en el 409 `appointment-slot-taken`. Esta tarea crea `appointment_status_history`. `plan_item_id` se añade con M10, cuando exista su tabla ([ADR 0037](../adr/0037-citas-sin-solapes.md)).
- **Nota (de la revisión de M06-T01)**: al añadir el servicio que escribe citas,
  - un test impide escribir citas sin pasar por `AppointmentWriter`;
  - un interbloqueo (`40P01`) ya no puede darse por «franja ocupada» sin más: la transacción escribirá también el historial. Se reintenta la transacción entera o se distinguen los dos casos, y se registra solo el código SQLSTATE;
  - el test de la exportación cubre también citas canceladas y no presentadas, y el orden por hora de inicio.
- **Nota (de M04-T05)**: una cita atendida pasa a ser la «última asistencia» del paciente para su plazo de conservación: `GET /api/v1/clinic/patients/{id}/retention` debe añadir la fuente `APPOINTMENT_ATTENDED` (ADR 0029).
- **Nota**: es la primera tarea que publica eventos importantes. Hay que activar el registro de publicaciones de eventos de Spring Modulith (`spring-modulith-starter-jpa`): sin él, si un listener falla, el evento se pierde y no se reintenta (ADR 0013).
- **Nota (decidida por Cristhian al planificar)**: el gabinete es opcional, y un solape del mismo profesional se permite si la cita se marca como caso especial, con motivo. Migraciones V028 y V029. Ver [ADR 0038](../adr/0038-casos-especiales-y-eventos-de-citas.md).
- **Nota**: cambiar el motivo, las notas o el tipo de visita de una cita ya dada no entra en esta tarea.

### M06-T03 · Disponibilidad y búsqueda de huecos

- **Estado**: hecho
- **Depende de**: M06-T01
- **Descripción**: horarios de profesionales, bloqueos y búsqueda de huecos libres por profesional, gabinete y duración.
- **Criterios de aceptación**:
  - [x] Respeta el horario de la clínica, la zona horaria y los cambios de hora
  - [x] Tests con casos de borde (citas que cruzan el cambio de hora)
  - [x] La búsqueda acepta un intervalo de días y una franja (mañana, tarde u horas concretas) y devuelve también el número total de huecos
- **Resultado**: V031 (horarios con restricción de exclusión, bloqueos de profesional, gabinete o clínica, paso de la rejilla e inicio de la tarde en `clinic_settings`), APIs `/api/v1/clinic/practitioner-schedules`, `/api/v1/clinic/agenda-blocks` y `/api/v1/clinic/available-slots`. Reglas del cambio de hora, no reserva y permisos en el [ADR 0040](../adr/0040-disponibilidad-y-busqueda-de-huecos.md).
- **Nota**: los filtros, los recuentos y la búsqueda de huecos son también las operaciones que usará el asistente de IA posterior al MVP (ADR 0005); no hace falta nada más para él en este módulo.

### M06-T04 · Elección del componente de calendario

- **Estado**: hecho
- **Depende de**: M00-T05
- **Descripción**: prueba técnica breve para elegir el calendario: FullCalendar (la vista por profesionales en columnas es de pago), angular-calendar (gratuito, sin vista de recursos) o una rejilla propia sobre Angular CDK. Resultado en un ADR.
- **Criterios de aceptación**:
  - [x] ADR con licencia, coste, rendimiento con 200 citas y soporte de arrastrar y soltar
  - [x] Decisión validada con un caso real: día con 4 profesionales y 3 gabinetes
- **Resultado**: rejilla propia sobre Angular CDK, como componente genérico en `shared`, sin dependencias nuevas. Comparativa, datos de la prueba y cuándo reconsiderar FullCalendar Premium en el [ADR 0041](../adr/0041-rejilla-de-agenda-propia.md).

### M06-T05 · Pantallas de agenda

- **Estado**: en curso
- **Depende de**: M06-T02, M06-T03, M06-T04
- **Descripción**: vistas de día por profesional, día por gabinete y semana de un profesional sobre la rejilla propia (ADR 0041), crear y mover citas arrastrando, cambio de estado rápido y acceso a la ficha del paciente.
- **Criterios de aceptación**:
  - [x] Los colores siguen el profesional o el estado (configurable)
  - [x] Mover una cita a un hueco ocupado muestra el error sin perder el cambio visual
  - [x] La agenda abre con la vista, el profesional y el gabinete de las preferencias del usuario (`GET /api/v1/clinic/preferences`, M02-T10)
  - [x] La clínica fija su vista de agenda por defecto, que se aplica cuando el usuario no ha elegido (`clinic_settings.default_agenda_view`, V033)
  - [x] La rejilla es un componente genérico en `src/app/shared`, sin lógica de citas ni llamadas a la API, con sus propios tests, y la agenda lo usa
  - [x] La vista por gabinete tiene una columna «Sin gabinete» para las citas que no lo tienen
  - [x] La acción «Mover cita…» abre un formulario que hace lo mismo que arrastrar (WCAG 2.2, criterio 2.5.7)
  - [x] Una cita se mueve de hora y de columna solo con el teclado, se puede cancelar, y cada paso se anuncia al lector de pantalla
  - [x] Al arrastrar una cita hasta el borde de la rejilla, esta se desplaza sola y la cita cae en la hora que se ve
  - [ ] En un iPad se puede desplazar la agenda y mover una cita con el dedo, sin mover citas por accidente al desplazarse
  - [x] Los días del cambio de hora (marzo y octubre) muestran y mueven las citas a la hora correcta, con sus tests
- **Nota (de M06-T02)**: el 409 `appointment-practitioner-busy` permite ofrecer «marcar como caso especial» con motivo; `appointment-room-busy`, no. El listado devuelve identificadores, no nombres: la pantalla tiene que resolver paciente, profesional y gabinete.
- **Nota (de #266)**: dar una cita exige la cabecera `Idempotency-Key`, un UUID por formulario abierto. La pantalla la conserva al reintentar y genera otra si el usuario cambia algo tras un error. `Idempotent-Replayed: true` indica que la cita ya estaba dada; un 422 `appointment-idempotency-key-reused`, que la clave se usó con otros datos ([ADR 0042](../adr/0042-repetir-la-peticion-de-una-cita.md)).
- **Nota (de M06-T03)**: dar o mover una cita no comprueba horarios ni bloqueos (ADR 0040). Al dar o mover una cita fuera del horario del profesional o sobre un bloqueo, la pantalla avisa y pide confirmación, sin bloquearlo en el backend. Los huecos vienen con el desfase de la clínica: en la hora que se repite en octubre hay dos con la misma hora de reloj.
- **Nota (reparto, decidido por Cristhian)**: se entrega en 6 PR: backend previo, rejilla genérica, vistas de lectura, dar cita, mover cita, y casos especiales y estados. El de dar cita va después de M06-T07: sin horarios, la búsqueda no da huecos. El issue se cierra después del último, con la prueba en un iPad.
- **Nota (rejilla genérica, PR 2)**: `app-time-grid` (`src/app/shared/time-grid`) ya cubre el teclado con anuncios, el desplazamiento automático, el táctil y los cambios de hora, con sus tests. Está probada en Chromium, Firefox y WebKit, y el táctil en Chromium. Sus criterios se marcan cuando la agenda la use, con sus tests de extremo a extremo. Quedan por probar un iPad real y un lector de pantalla real.
- **Nota (vistas de lectura, PR 3)**: la agenda está en `/agenda`, para los roles que la usan. El profesional y el gabinete por defecto son un filtro visible, con la opción «Todos». Abrir una cita no lee nada más: sus datos ya están en el listado. Cada lectura del listado se audita, así que solo se piden las citas que se muestran.
- **Nota (dar cita, PR 4)**: «Dar cita» abre `/agenda/nueva` con el día, el profesional y el gabinete de la agenda, que no van en la dirección. La hora se escribe o se elige de la búsqueda de huecos, que abarca 31 días. Antes de enviar, la pantalla lee el horario de apertura, el del profesional y los bloqueos: si la cita cae fuera o encima, pide confirmación, y si no puede leerlos, no la da. La clave de la petición se conserva por contenido: repetir lo mismo repite la clave, también al volver a un contenido ya enviado y con el motivo de un caso especial. Un profesional ocupado ofrece el caso especial con motivo; un gabinete ocupado, no.
- **Nota (mover cita, PR 5)**: una cita se mueve arrastrándola, con el dedo, con el teclado o con «Mover cita…», que está en la cita abierta y también la lleva a otro día u otro profesional. Los cuatro caminos hacen las mismas comprobaciones que al dar una cita. Solo se mueven las programadas, las confirmadas y las que están en sala. Si el hueco está ocupado, la cita se queda dibujada donde se ha dejado, marcada «Sin guardar», con el error y dos salidas: elegir otro sitio o dejarla donde estaba. Si otra persona la ha cambiado o no llega la respuesta, la agenda se vuelve a leer. En la hora que se repite en octubre, el formulario usa la primera, salvo que la hora no se cambie. El táctil está probado con emulación en Chromium: su criterio se marca al probarlo en un iPad real.
- **Nota (aviso de pasado, decidida por Cristhian)**: al dar o mover una cita que queda en el pasado, la pantalla avisa y pide confirmación, junto a los avisos de horario y bloqueo. No se prohíbe. Cuenta como pasada si empieza antes del minuto actual.
- **Nota (decidida por Cristhian)**: el listado de citas incluye el nombre y los apellidos del paciente, y ningún otro dato suyo, para los roles de la agenda y con la lectura auditada. El color por profesional o por estado es una preferencia de cada usuario, por profesional de inicio. Las no presentadas se ven atenuadas y las canceladas, tras un filtro.

- **Nota (estados y casos especiales, PR 6)**: la cita abierta ofrece solo los estados a los que puede pasar en ese momento; cancelar pide confirmación. «No presentada» aparece desde la hora de inicio, y su vuelta a «En sala», solo ese día en la zona de la clínica. Si al volver el gabinete está ocupado, se elige otro o ninguno; si lo está el profesional, se ofrece el caso especial con motivo. El gabinete se guarda antes que el estado: si se abandona a medias, la cita sigue como no presentada con el gabinete nuevo, y la pantalla lo dice.
- **Nota (quién marcó un caso especial, PR 6)**: `GET /api/v1/clinic/appointments/{id}/special-case` devuelve el motivo, el nombre de quien lo marcó y cuándo, para los roles de la agenda y con la lectura auditada. Del usuario sale solo el nombre, nunca el email, y se pide a Keycloak: si no responde, la pantalla dice «Nombre no disponible». Solo se lee al abrir un caso especial.
- **Pendiente para cerrar la tarea**: que Cristhian pruebe la agenda en un iPad real. Hasta entonces, su criterio sigue sin marcar y el issue #46, abierto.

### M06-T06 · Sala de espera en tiempo real

- **Estado**: pendiente
- **Depende de**: M06-T02
- **Descripción**: actualización en vivo de los estados de las citas del día entre puestos (Server-Sent Events repartidos con Redis Pub/Sub para funcionar con varias réplicas).
- **Criterios de aceptación**:
  - [ ] Cambiar una cita a `ARRIVED` (en sala) se ve en otro navegador en menos de 2 segundos
  - [ ] Funciona con dos instancias del backend

### M06-T07 · Pantallas de horarios y bloqueos

- **Estado**: hecho
- **Depende de**: M06-T03
- **Descripción**: sección «Agenda» del apartado de Configuración (ver `configuracion.md`) sobre la API de M06-T03: horario semanal de cada profesional, y bloqueos de profesional, gabinete y clínica, incluidos los festivos. Va antes del PR de dar citas de M06-T05.
- **Criterios de aceptación**:
  - [x] `ADMIN_CLINICA` y el propio profesional gestionan el horario semanal; `RECEPCION` lo ve, pero no lo cambia
  - [x] `ADMIN_CLINICA` y `RECEPCION` gestionan los bloqueos de profesional, gabinete y clínica; el propio profesional, solo los suyos
  - [x] El backend aplica esos permisos, con tests de cada rol
  - [x] Un ADR actualiza los permisos de los bloqueos del ADR 0040, y `configuracion.md` coincide con él
  - [x] Crear o cambiar un bloqueo muestra las citas que pisa, que no se cancelan
  - [x] Un bloqueo de un día entero va de medianoche a medianoche en la zona de la clínica, también los días del cambio de hora, con sus tests
  - [x] Las pantallas pasan axe en los tests de extremo a extremo
- **Nota (permisos decididos por Cristhian)**: el ADR 0040 dejaba los bloqueos de otros, de gabinete y de clínica solo a `ADMIN_CLINICA`, y `configuracion.md` ya los daba a recepción. Se amplían a `RECEPCION`; el horario semanal, no.
- **Nota (reparto, decidido por Cristhian)**: se entrega en 3 PR: permisos y documentación, sección con el horario semanal, y bloqueos. Solo el último cierra el issue. Las citas que pisa un bloqueo se muestran sin el nombre del paciente, con un enlace a ese día en la agenda. Los festivos se crean uno a uno; repetirlos o copiarlos cada año es M06-T08.
- **Nota (bloqueos, PR 3)**: el backend solo dice las citas que pisa un bloqueo al guardarlo. La pantalla las conserva en memoria hasta que se ocultan, para ir a la agenda y volver. Su enlace abre la agenda en ese día (`/agenda?dia=aaaa-mm-dd`) con las citas de todos, y el día sale de la dirección al abrirla. Si el reloj repite una hora, el bloqueo empieza en la primera y termina en la segunda; una hora que el reloj se salta no se admite. La lista muestra un año desde el día elegido.

### M06-T08 · Festivos anuales

- **Estado**: pendiente
- **Prioridad**: baja
- **Depende de**: M06-T07
- **Descripción**: hoy cada festivo es un bloqueo de clínica que se crea a mano, uno a uno y cada año. Esta tarea evita repetir ese trabajo: repetir un festivo cada año o copiar los del año anterior. Sin calendario oficial de festivos por ahora.
- **Criterios de aceptación**:
  - [ ] Los festivos de un año se pasan al siguiente sin escribirlos uno a uno, y se revisan antes de crearlos
  - [ ] Repetir la operación no duplica los festivos que ya existen
  - [ ] Cada festivo va de medianoche a medianoche en la zona de la clínica, también si el cambio de hora cae en otro día que el año anterior
  - [ ] Un festivo del 29 de febrero no se pasa a un año que no lo tiene, y la pantalla lo dice
  - [ ] Se muestran las citas que pisan los festivos nuevos, que no se cancelan
  - [ ] Lo hacen los roles que gestionan los bloqueos de clínica (`ADMIN_CLINICA` y `RECEPCION`, ADR 0040), con tests de cada rol
  - [ ] Crear a mano un bloqueo idéntico a otro que ya existe (mismo ámbito y misma franja) avisa antes de guardarlo, sin impedirlo
- **Por decidir al planificarla**: repetir un festivo cada año o copiar los del año anterior. Copiar encaja con el modelo actual, donde un bloqueo son dos instantes; repetir necesita una regla y seguramente una migración. Los festivos que cambian de fecha (Semana Santa) se corrigen a mano en los dos casos.

### M06-T09 · Citas de un paciente desde su ficha

- **Estado**: pendiente
- **Depende de**: M06-T05
- **Descripción**: pestaña «Citas» en la ficha del paciente, con las que vienen y las que ya pasaron. Recepción lo necesita a diario, y hoy tiene que buscarlas día a día en la agenda. Va antes de la primera clínica (#347).
- **Criterios de aceptación**:
  - [ ] Citas futuras y pasadas separadas: fecha y hora en la zona de la clínica, profesional, tipo de visita, gabinete y estado
  - [ ] Desde una cita se va a ese día en la agenda
  - [ ] La ven los roles que ya pueden ver la agenda. Decide el backend, con tests de cada rol
  - [ ] Una clínica no ve las citas de otra, con su test de aislamiento
  - [ ] Un paciente sin citas lo dice. Un historial largo no se carga entero de golpe
  - [ ] Textos con Transloco, y axe sin errores graves
  - [ ] Su página de la guía, con las capturas
- **Nota (de M00-T30)**: la ficha tuvo una pestaña «Citas» desactivada desde M04-T06, sin ninguna tarea que la hiciera. Se quitó hasta que exista.

### M06-T10 · Avisar de la ficha y de las citas futuras al quitar el acceso o cambiar el rol

- **Estado**: pendiente
- **Depende de**: M02-T08, M06-T05
- **Descripción**: desactivar el acceso de alguien, o darle un rol que no encaja con el área de su ficha, desactiva también su ficha de profesional (ADR 0017), y sus citas futuras siguen dadas. La pantalla no lo dice. Va antes de la primera clínica (#351).
- **Criterios de aceptación**:
  - [ ] Antes de desactivar el acceso, avisa de que también se desactiva su ficha y de cuántas citas futuras tiene, con un enlace para verlas
  - [ ] Lo mismo antes de cambiar a un rol que no encaja con su área. Si encaja, o si no tiene ficha, no avisa de nada
  - [ ] Al volver a invitar a esa persona, avisa de que su ficha sigue desactivada y lleva a donde se activa
  - [ ] El número de citas lo da el backend, sin datos de pacientes, solo a quien puede desactivar y solo de la clínica activa, con sus tests de permisos y de aislamiento
  - [ ] El aviso no impide desactivar, tampoco si no se han podido contar las citas
  - [ ] Textos con Transloco, y axe sin errores graves
  - [ ] «Usuarios y roles» de la guía, actualizada con sus capturas
- **Por decidir al planificarla**: a dónde lleva el enlace, porque hoy no hay una lista de las citas futuras de un profesional.
