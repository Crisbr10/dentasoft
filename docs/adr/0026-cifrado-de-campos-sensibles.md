# 0026 — Cifrado de campos sensibles con AES-GCM, ligado a la clínica y a la columna, e índice ciego para buscar

Fecha: 2026-12-05 · Estado: aceptada

## Contexto

M04-T01 crea las tablas de pacientes. Algunos de sus datos son de salud o identifican a la persona: el documento de identidad, los antecedentes médicos (enfermedades, medicación, notas) y las alergias (sustancia y notas).

- **La base ya aísla por clínica** con `FORCE ROW LEVEL SECURITY` (ADR 0002), pero eso no protege de quien lea el disco, una copia o un volcado, ni de un superusuario.
- **Las copias van cifradas con `age`** (ADR 0025), pero quien tenga la clave privada de las copias las lee enteras.
- **Hay que buscar por DNI/NIE** sin descifrar la tabla entera (criterio de la tarea).
- **El nombre, el teléfono, el correo y la dirección se buscan por partes** en M04-T02 (prefijos, sin acentos), y eso no se puede hacer sobre un valor cifrado.
- **Una clave tiene que poder cambiarse** sin dejar ilegible lo que ya se guardó con la anterior.

## Decisión

### Qué se cifra

- **Cifrados**: `patient.national_id`, `medical_history.conditions`, `medical_history.medications`, `medical_history.notes`, `allergy.substance` y `allergy.notes`.
- **En claro**: el nombre, la fecha de nacimiento, el contacto y la dirección. Se protegen con RLS, la auditoría y el cifrado del disco y de las copias, no con este mecanismo.

### Cómo

- **AES-256-GCM** con un nonce aleatorio de 96 bits en cada escritura. Se guarda `v<versión>:<base64(nonce ‖ cifrado ‖ etiqueta de 128 bits)>`. Un `CHECK` de la migración rechaza cualquier valor que no tenga esa forma, así que un valor en claro no llega a la tabla.
- **Datos autenticados: versión de la clave, clínica y `tabla.columna`** (`"v" + versión + "|" + clínica + "|" + tabla.columna`). No se guardan de nuevo, pero un valor copiado a otra fila de otra clínica, a otra columna o etiquetado con otra versión **no se descifra**: falla con `FieldDecryptionException`.
- **Un conversor JPA por columna** (`EncryptedStringConverter`, en `tenancy`), que toma la clínica del `TenantContext` y nombra su columna. `EncryptedColumnsTests` comprueba que cada conversor nombra la columna a la que está asignado y que ninguno se comparte.
- **Índice ciego para el documento**: `national_id_hash` = HMAC-SHA256, con una clave propia, de `columna ‖ 0 ‖ clínica ‖ 0 ‖ documento normalizado` (sin espacios, puntos ni guiones, en mayúsculas). Buscar es una igualdad sobre el índice `(tenant_id, national_id_hash)`. Al incluir la clínica, el mismo documento da un índice distinto en cada una: no se puede saber, comparando índices, que un paciente está en dos clínicas.
- **Las claves salen de variables de entorno**, obligatorias en todos los perfiles: `DENTASOFT_CRYPTO_FIELD_KEYS` (`1:<64 hex>[,2:<64 hex>…]`), `DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY` y `DENTASOFT_CRYPTO_BLIND_INDEX_KEY`. La aplicación no arranca sin ellas. `generar-env.sh` las añade a un `.env.staging` que no las tiene y nunca cambia una que ya existe.
- **Nada descifrado sale de la aplicación por accidente**: las entidades no tienen `toString()` con esos campos, las excepciones no llevan el valor ni el texto cifrado, y `PatientEncryptionTests` lo comprueba en logs, cadenas de excepciones y `toString()`.

### Rotación

- **Clave de los campos**: se añade una versión nueva a `DENTASOFT_CRYPTO_FIELD_KEYS` y se hace activa. Lo que se escribe a partir de entonces usa la nueva; lo anterior se sigue leyendo con la suya, que **no se puede quitar mientras quede un valor que la use**. Volver a cifrar lo antiguo es un trabajo por lotes que todavía no existe.
- **Clave del índice ciego**: no tiene versiones. Cambiarla obliga a recalcular todos los índices a partir de los documentos descifrados, en una ventana sin escrituras.
- **Límite de GCM**: con nonces aleatorios, una clave no debe cifrar más de unos 2³² valores. Está muy lejos del volumen de una clínica, pero es otro motivo para rotar.

### Copias

- **Las claves no van en ninguna copia.** Están en el `.env.staging` (y en producción, en su gestor de secretos) y en el gestor de contraseñas. Quien tenga una copia y la clave privada de las copias sigue sin poder leer estos campos.
- **El simulacro de restauración lo comprueba** (`restaurar.sh --claves-cifrado`, ADR 0025): después de restaurar, descifra un valor de cada versión de clave de cada columna cifrada con las claves del gestor de contraseñas y comprueba el índice ciego, sin mostrar ninguna clave ni ningún valor. La comprobación (`infra/staging/copias/CheckEncryptedFields.java`) repite el formato para necesitar solo un JDK, y `RestoreDrillCheckTests` la ejecuta contra `FieldCipher` y `BlindIndex` para que no se separen.

### Modelo de amenazas

**Protege:**

- **La confidencialidad** de esos campos frente a quien tenga la base, un volcado, una copia o el disco sin las claves: una base o una copia robada no revela documentos, antecedentes ni alergias.
- **Que un valor no se mueva entre clínicas ni entre columnas**: copiado a otra clínica o a otra columna, no se descifra.

**No protege:**

- **La integridad frente a quien escribe directamente en la base como superusuario.** Puede mover una alergia a otro paciente cambiando su `patient_id`, que va en claro, sin tocar el valor cifrado. También puede copiar un valor cifrado a otra fila de la misma clínica y la misma columna, y se descifra. Ligar el id de la fila a los datos autenticados no cambiaría lo primero, así que no se hace.
- Contra ese atacante protegen los permisos de la base, la RLS forzada, la auditoría y las copias, no el cifrado.

## Consecuencias

- Un volcado, una copia o un disco leído sin las claves no revela documentos, antecedentes ni alergias.
- **Perder las claves es perder esos datos**, en la base y en todas las copias. Por eso están en el gestor de contraseñas y el simulacro comprueba que las guardadas abren la copia.
- No se puede buscar ni ordenar por un campo cifrado, salvo el documento por igualdad. Si M04-T02 o una tarea posterior necesita buscar por otro campo cifrado, hará falta otro índice ciego, con sus límites.
- Un valor cifrado movido a otra columna o a otra clínica se rechaza al leerlo, en lugar de mostrarse en otro sitio. Lo que un superusuario cambie dentro de la misma clínica y columna queda fuera del cifrado ([Modelo de amenazas](#modelo-de-amenazas)).
- La rotación de la clave de los campos es barata. La del índice ciego exige un trabajo de recálculo.

## Alternativas descartadas

- **`pgcrypto` en la base**: la clave viajaría en cada consulta y podría acabar en los logs de PostgreSQL, y la base podría descifrar sin la aplicación.
- **Cifrado de disco o de la base entera, sin más**: no protege de un volcado ni de un superusuario.
- **Cifrado determinista (AES-SIV) para buscar**: revela qué filas tienen el mismo valor en cualquier columna. El índice ciego solo lo revela para el documento, y dentro de una clínica.
- **Un servicio de gestión de claves (KMS, Vault)**: es lo correcto en producción y encaja con las mismas variables, pero en el entorno de pruebas añadiría otra pieza sin cambiar el formato. Se decide con M13.
- **Cifrar también el nombre y el contacto**: impediría la búsqueda por partes de M04-T02.
