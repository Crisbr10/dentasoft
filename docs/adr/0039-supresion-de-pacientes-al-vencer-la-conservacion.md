# 0039 — Supresión de pacientes al vencer la conservación

Fecha: 2026-12-18 · Estado: aceptada · Modifica a [0029](0029-baja-conservacion-y-exportacion-de-pacientes.md)

## Contexto

El [ADR 0029](0029-baja-conservacion-y-exportacion-de-pacientes.md) calcula desde qué fecha se podrían borrar los datos de un paciente (`eligibleFrom`), pero no borra nada. Al vencer el plazo, el RGPD obliga a suprimir lo que ya no hace falta (art. 5.1.e y 17). La LOPDGDD (art. 32) obliga a **bloquear** antes de suprimir: los datos se apartan del uso normal y solo se conservan para atender responsabilidades (jueces, autoridades, reclamaciones) durante su plazo de prescripción.

Hay tres cosas que complican el borrado:

- **Las copias de seguridad.** Una copia anterior devuelve al paciente.
- **Las reclamaciones abiertas.** No se puede destruir lo que pide un juez.
- **La regla del proyecto** «nunca `DELETE` físico de datos clínicos» (AGENTS.md).

## Decisión

### Supresión, no anonimización

Se borran los datos personales y clínicos del paciente. Solo queda una **constancia sin datos personales**: identificadores, clínica, fechas, quién confirmó cada fase y la base legal (`patient_erasure`, V030).

Es la única excepción a «nunca `DELETE` físico de datos clínicos». Solo la hace `destroy_patient`, una función de la base de datos con `search_path` fijo que comprueba la clínica activa. La aplicación no tiene `DELETE` sobre esas tablas: las de solo inserción siguen siéndolo fuera de la función.

### Conservación de 15 años

El mínimo de la plataforma pasa de 5 a **15 años** para toda la historia. La migración sube a 15 a cualquier clínica que tuviera menos guardado, y deja auditado cada cambio.

**Pendiente del abogado:** Cataluña distingue según el documento. Conserva 15 años los datos de identificación del paciente, los informes de alta, de exploraciones y de intervenciones, y los consentimientos. Para el resto de la historia exige 5 años desde el alta (Ley 21/2000, art. 12). Hasta que se decida, toda la historia se conserva 15 años.

### Dos fases

1. **Bloqueo.** Un paciente es elegible si se cumplen tres condiciones, esté activo o de baja:
   - ha llegado a `eligibleFrom`;
   - no tiene citas futuras;
   - no tiene ninguna retención legal activa.

   `ADMIN_CLINICA` elige pacientes de la lista de elegibles y lo confirma. Al bloquearlo:
   - el paciente se da de baja con el motivo `RETENTION_EXPIRED`;
   - deja de verse: todas las rutas responden 404 y sale de las búsquedas, los listados, las exportaciones y los eventos;
   - nada de él vuelve a cambiar (`guard_blocked_patient`).

   La base de datos rechaza un bloqueo antes de tiempo (`require_expired_retention`). Para comprobarlo, calcula la última atención con `patient_last_care`.
2. **Destrucción.** Pasado el **plazo de bloqueo de la clínica** (`erasure_blocking_months`), `ADMIN_CLINICA` confirma la destrucción. La destrucción:
   - borra las filas del paciente;
   - borra sus ficheros en S3, todas las versiones incluidas;
   - guarda la constancia en la base y en el bucket.

   El plazo de bloqueo no tiene valor por defecto, porque está pendiente del abogado. Sin él, no se destruye a nadie.

Nada se hace solo: cada fase la confirma una persona y queda auditada sin datos personales. `PatientDestructionCoverageTests` falla si una tabla con `patient_id` queda sin borrar.

### Retención legal

Cada retención es de un paciente y tiene un motivo de una lista cerrada (reclamación, procedimiento judicial o requerimiento de una autoridad) y una nota obligatoria. Mientras esté activa, el paciente no se bloquea ni se destruye. También se puede poner sobre un paciente ya bloqueado.

### Sin copia archivada; exportación legal

No se guarda una copia antes de borrar. El paciente que quiere sus datos los pide con el derecho de acceso: se exportan y se le entregan a él.

Durante el bloqueo, solo `ADMIN_CLINICA` puede exportar a un paciente bloqueado, y debe dar el motivo (`POST …/patient-erasures/{id}/legal-export`). El documento es el mismo de la exportación normal. La exportación se audita con su propio tipo y con el motivo.

### Copias de seguridad: reaplicar las destrucciones

Cada destrucción deja una constancia en `{clínica}/erasures/{constancia}.json`, firmada con HMAC-SHA256 y una clave propia, `DENTASOFT_ERASURE_RECORD_KEY`, que no es ninguna de las de cifrado. Esas constancias se copian aparte y ninguna restauración las sobrescribe.

Tras restaurar, `infra/staging/reaplicar-destrucciones.sh` vuelve a destruir lo que la copia trajo de vuelta, con `reapply_patient_destruction`. Antes de cambiar nada, comprueba la firma de todas las constancias: si una no es válida, no aplica ninguna. Después lista los pacientes que va a destruir, solo con identificadores, y pide confirmarlo escribiendo cuántos son. Esa función solo la puede ejecutar el propietario de la base de datos, y rechaza la constancia si:

- no coincide con el nombre de su fichero;
- sus fechas no son las de una destrucción real;
- contradice lo que sabe la copia, es decir, su bloqueo o una atención posterior.

A un paciente con una retención activa en la copia no lo destruye y lo avisa. El procedimiento está en `docs/operaciones/copias-y-monitorizacion.md`.

## Consecuencias

- **El orden, en una sola transacción para todo el lote: base de datos, constancias en S3 y, al final, borrado de los ficheros.**
  - Si falla algo antes del borrado, no se pierde ningún fichero y la transacción devuelve todas las filas: se puede repetir. Por eso no hay tarea de reintentos.
  - Si falla el propio borrado, la transacción también devuelve todas las filas: los pacientes siguen bloqueados, y quizá alguno ha perdido ya un fichero. Repetir la destrucción lo completa.
  - Si la transacción se deshace, falle lo que falle e incluso al confirmarla, la aplicación retira las constancias que ese intento había guardado, para que ningún paciente que sigue bloqueado tenga una que la reaplicación pudiera aplicar.
  - Riesgo aceptado: si también falla esa retirada, o si la base no llega a decir si la transacción se confirmó, el log da la clave de cada constancia, con la clínica, para revisarla y borrarla a mano. Si nadie lo hace, se pone después una retención a ese paciente y se restaura una copia que no la tiene, la reaplicación lo destruiría.
- **Lo que solo comprueba la aplicación.** Que no haya citas futuras se comprueba al bloquear, no en la base de datos. Un bloqueo simultáneo con una retención nueva puede llegar a hacerse, pero la destrucción la sigue rechazando.
- **El plazo de bloqueo es el de la clínica en el momento de destruir**, no el que tenía al bloquear. Acortarlo queda auditado, pero no se congela.
- **La firma de las constancias solo protege de quien no tiene la clave.** Quien pueda escribir en el bucket sin la clave no consigue que se aplique una constancia suya. El backend sí la tiene: si está comprometido, puede firmar una falsa. Esa solo se aplica si además es coherente con todo lo que guarda la copia y si quien restaura confirma la lista de pacientes. Perder la clave impide reaplicar las constancias firmadas con ella: está en el gestor de contraseñas, como las de cifrado.
  - Guardarlas además en un bucket aparte de solo escritura queda **pendiente de decidir**.
- **Hasta que SeaweedFS entre en las copias de seguridad**, perder el servidor es perder también las constancias.
- El borrado del logo tampoco borra las versiones anteriores del bucket (#268).

## Alternativas descartadas

- **Anonimizar:** una historia dental con fechas y piezas dentales se puede reidentificar, y no hay base legal para conservarla.
- **Borrar automáticamente al vencer:** un error o una reclamación sin registrar sería irreversible.
- **Guardar una copia archivada antes de borrar:** sería otro tratamiento de datos de salud sin base legal.
- **Una tarea que reintente el borrado en S3:** la transacción única ya deja el borrado a medias sin efecto.
