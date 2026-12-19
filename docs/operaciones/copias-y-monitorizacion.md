# Copias y monitorización del entorno de pruebas

El entorno de pruebas del servidor de casa se copia cada noche, cifrado, a otro disco; cada semana se comprueba que las copias se pueden restaurar; y dos vigilantes avisan si algo cae: Uptime Kuma (la API y Keycloak) y healthchecks.io (el servidor entero, las copias y el propio Uptime Kuma). Tarea M03-T06; las decisiones están en el [ADR 0025](../adr/0025-copias-cifradas-y-monitorizacion-del-entorno-de-pruebas.md).

| Pieza | Qué hace | Cuándo |
| --- | --- | --- |
| [`copias.sh copiar`](../../infra/staging/copias.sh) | Copia cifrada de las dos bases de datos y del volumen de Caddy; poda las antiguas | Cada noche, 03:15 (hora de Madrid) |
| `copias.sh verificar` | Sumas de todas las copias y restauración de un volcado en un PostgreSQL desechable | Domingos, 04:30, después de una copia propia |
| [`restaurar.sh`](../../infra/staging/restaurar.sh) | Simulacro completo con la clave privada y las claves de los campos cifrados, **desde tu PC** | A mano: la primera vez y una vez al mes |
| [`latido.sh`](../../infra/staging/latido.sh) | Señal a healthchecks.io: el servidor y Uptime Kuma siguen en pie | Cada minuto |
| [Uptime Kuma](../../infra/compose.monitor.yml) | Vigila el frontend, la API y Keycloak y avisa por Telegram | Siempre |

## Camino rápido

Los pasos 2 a 4 necesitan que el commit con estos scripts ya esté desplegado: se ejecutan desde el clon de `dentasoft-deploy`.

```bash
# 1. EN TU PC. El par de claves: la privada no sale de aquí. Ver «La clave».
bash infra/staging/restaurar.sh --generar-clave ~/dentasoft-copias.key   # muestra la pública (age1...)

# 2. EN EL SERVIDOR. Ver qué haría, e instalar (ajustes, directorio y temporizadores).
sudo bash infra/staging/instalar-copias.sh --destino /mnt/raid1/dentasoft-copias --montaje /mnt/raid1 \
  --destinatario age1... --dry-run
sudo bash infra/staging/instalar-copias.sh --destino /mnt/raid1/dentasoft-copias --montaje /mnt/raid1 \
  --destinatario age1...

# 3. EN EL SERVIDOR. Las URL de healthchecks.io (son secretos) y una primera copia.
sudoedit /etc/dentasoft-copias/avisos.env
sudo systemctl start dentasoft-backup.service
bash infra/staging/copias.sh estado

# 4. EN EL SERVIDOR, sin sudo. Uptime Kuma, solo en 127.0.0.1.
cd infra && bash staging/monitor.sh arrancar

# 5. EN TU PC. El simulacro: trae una copia y restáurala con la clave y las claves de los campos.
scp -r homeserver:/mnt/raid1/dentasoft-copias/<copia> ./copia
bash infra/staging/restaurar.sh --copia ./copia --clave ~/dentasoft-copias.key   --claves-cifrado ~/dentasoft-claves-campos.env
```

Después quedan dos cosas a mano: los monitores de [Uptime Kuma](#uptime-kuma) y las comprobaciones de [healthchecks.io](#healthchecksio).

## La clave

Las copias se cifran con [age](https://age-encryption.org) para una clave pública. En el servidor solo está la pública: **nada de lo que hay en el servidor puede leer una copia**.

- **Genérala en tu PC**, nunca en el servidor: `restaurar.sh --generar-clave <fichero>` usa la misma imagen de herramientas (necesita Docker) y solo muestra la pública.
- **Guarda la privada en dos sitios**: el gestor de contraseñas (el contenido del fichero, como nota segura) y una copia fuera de línea y fuera de casa (papel o USB). El fichero del PC se puede borrar después de cada simulacro.
- **Si se pierde, las copias no se pueden leer.** No hay puerta trasera. Si se filtra, quien tenga además una copia la puede leer: genera otro par, repite el paso 2 con la pública nueva y borra las copias antiguas cuando ya no hagan falta.
- El instalador rechaza una clave privada como `--destinatario` y no la muestra.

## Las claves de los campos cifrados

Desde M04-T01, algunos campos van cifrados dentro de la base: el documento de identidad del paciente, sus antecedentes médicos y sus alergias ([ADR 0026](../adr/0026-cifrado-de-campos-sensibles.md)). Sus claves son `DENTASOFT_CRYPTO_FIELD_KEYS` y `DENTASOFT_CRYPTO_BLIND_INDEX_KEY`, del `.env.staging`, y **no van en ninguna copia**, a propósito: quien tenga una copia y su clave privada sigue sin poder leer esos campos.

- **Restaurar exige esas claves**, sacadas del gestor de contraseñas. Una copia restaurada sin ellas tiene los pacientes, pero no sus documentos, antecedentes ni alergias: **perderlas es perder esos datos**, de todas las copias.
- **El simulacro lo comprueba**: después de restaurar `dentasoft`, toma de cada columna cifrada un valor de cada versión de clave que use (tras una rotación, también las antiguas) y comprueba que se descifra con esas claves y que el índice ciego del documento coincide. Si una consulta falla, el simulacro falla: nunca deja una columna sin comprobar en silencio. Distingue «estas no son las claves de la copia» de «la comprobación no ha podido ejecutarse», que no dice nada de las claves. No muestra ninguna clave ni ningún valor, cifrado o descifrado: solo qué columnas pasan.
- Para el simulacro, copia del gestor de contraseñas **solo esas dos líneas** a un fichero tuyo, por ejemplo `~/dentasoft-claves-campos.env`, con permisos solo para ti, y bórralo al terminar, como el fichero de la clave privada:

  ```bash
  (umask 077 && cat >~/dentasoft-claves-campos.env)   # pega las dos líneas y pulsa Ctrl+D
  ```

  `restaurar.sh` solo lee esas dos líneas del fichero, así que también vale el `.env.staging` entero si lo tienes a mano.
- Mientras el entorno no tenga pacientes, el simulacro lo dice («the copy has no encrypted value yet») y solo puede comprobar que las claves están bien formadas.

## La clave maestra de los documentos

Desde M05-T01, SeaweedFS cifra cada documento que guarda con SSE-S3, y la clave de cada documento va protegida por una clave maestra: `DENTASOFT_S3_SSE_KEK`, del `.env.staging` ([ADR 0032](../adr/0032-almacenamiento-de-documentos-en-s3.md)). Como las claves de los campos, **no va en ninguna copia**.

- **Sin ella no se leen los ficheros.** Una copia de SeaweedFS restaurada sin la misma clave maestra tiene los objetos, pero ninguno se puede descifrar: **perderla es perder todos los documentos**, de todas las copias.
- `generar-env.sh` la crea una vez y nunca la cambia. No la borres para que se genere otra: los documentos guardados con la anterior dejarían de leerse.
- SeaweedFS todavía no entra en las copias (ver [Qué se copia](#qué-se-copia)). Cuando entre, el simulacro tendrá que recibirla también, como `--claves-cifrado`.

## Qué se copia

| Se copia | Por qué |
| --- | --- |
| Base `dentasoft` | Los datos de la aplicación |
| Base `keycloak` | Usuarios, credenciales y OTP |
| Volumen `caddy-data` | La autoridad de certificados que los dispositivos tienen instalada |
| Manifiesto | Qué debe tener la copia al restaurarla (estructura, migraciones, huella del certificado raíz) |

| No se copia | Por qué |
| --- | --- |
| `.env.staging` | Está en el gestor de contraseñas ([entorno-de-pruebas.md](entorno-de-pruebas.md#secretos)). Hace falta para recuperar el entorno, sus claves `DENTASOFT_CRYPTO_*` para leer los [campos cifrados](#las-claves-de-los-campos-cifrados) de cualquier copia y `DENTASOFT_S3_SSE_KEK` para leer los [documentos](#la-clave-maestra-de-los-documentos) |
| SeaweedFS | No guarda ficheros hasta M05-T02; su copia entra con esa tarea, y restaurarla exigirá `DENTASOFT_S3_SSE_KEK` |
| Constancias de destrucción (`<clínica>/erasures/*.json` del bucket) | No viven en las bases: se copian aparte, y una restauración nunca las sobrescribe ni las borra. Ver [Constancias de destrucción de pacientes](#constancias-de-destrucción-de-pacientes) |
| Redis | Caché y límites de peticiones: se reconstruye solo |
| Uptime Kuma | Media docena de monitores que se vuelven a crear con esta guía |

Cómo se hace, para que nada salga en claro:

- `pg_dump` corre **dentro del contenedor de PostgreSQL**, por su socket local: sin contraseña y sin un rol nuevo. Hace falta el superusuario porque las tablas tienen `FORCE ROW LEVEL SECURITY`: con otro rol el volcado fallaría.
- Su salida pasa por una tubería a `age`, en otro contenedor sin red. Al disco solo llegan ficheros `.age` y sus sumas.
- El volumen de Caddy se empaqueta y se cifra en el mismo contenedor: la clave privada de la autoridad no sale de él.

## Dónde y cuánto

- **Destino**: `/mnt/raid1/dentasoft-copias`, un RAID1 de dos discos distinto del disco del sistema. `copias.sh` se niega a copiar si ese disco no está montado.
- **Retención**: la más reciente de cada uno de los últimos **7 días** y de cada una de las últimas **4 semanas**. Dos copias el mismo día: queda la última.
- **Solo se poda tras una copia nueva correcta**, y una copia solo aparece cuando está completa.
- La retención y otros márgenes se cambian añadiendo líneas a `/etc/dentasoft-copias/copias.env` (`DENTASOFT_BACKUP_KEEP_DAILY`, `DENTASOFT_BACKUP_KEEP_WEEKLY`…; la lista está en el propio fichero). El instalador conserva las que son exactamente `NOMBRE=número`, sin espacios ni comentarios, y avisa de las que no.
- **Falta la copia fuera de casa.** El RAID1 no cubre robo, incendio ni un borrado con acceso al servidor. La segunda copia, en un almacenamiento de la UE, es la tarea M03-T09 y **tiene que estar hecha antes de que haya datos reales**.

Cada copia es un directorio con el segundo UTC en que empezó:

```text
2026-12-05T021500Z/
  dentasoft.dump.age  keycloak.dump.age  caddy-data.tar.age  manifiesto.txt.age  SHA256SUMS
```

## Restauración

Nunca se restaura sobre el entorno de pruebas para probar. Hay tres niveles:

| Nivel | Qué prueba | Qué no prueba |
| --- | --- | --- |
| `copias.sh verificar` (semanal, automática) | Que las copias guardadas no han cambiado y que un volcado de hoy se restaura igual que el original | El descifrado: el servidor no tiene la clave |
| `restaurar.sh` (simulacro, desde tu PC) | Todo: la clave abre la copia, las dos bases se restauran y coinciden con el manifiesto, los campos cifrados se descifran con las claves del gestor de contraseñas, y el volumen de Caddy trae su autoridad | Nada del entorno real |
| [Recuperar el entorno](#recuperar-el-entorno-de-verdad) | — | Es el procedimiento real: solo se usa si hace falta |

Las dos primeras usan el proyecto `dentasoft-restauracion` ([`compose.restauracion.yml`](../../infra/compose.restauracion.yml)): un PostgreSQL sin puertos, sin salida de red y con los datos en memoria, que se elimina al terminar. Los scripts solo arrancan, escriben y borran proyectos con ese nombre.

### Simulacro

```bash
scp -r homeserver:/mnt/raid1/dentasoft-copias/<copia> ./copia
bash infra/staging/restaurar.sh --copia ./copia --clave ~/dentasoft-copias.key   --claves-cifrado ~/dentasoft-claves-campos.env
```

Sin `--claves-cifrado` no empieza: las claves de los campos no están en la copia ([Las claves de los campos cifrados](#las-claves-de-los-campos-cifrados)). La comprobación de los campos corre en la imagen del JDK con que se construye el backend (la de `backend/Dockerfile`), sin red, y la primera vez la descarga. Termina con `Restore verified: copy <copia>, on <fecha>`. Con `--conservar` deja el PostgreSQL en marcha para mirar los datos, y `--retirar` lo elimina. Anota cada simulacro en la tabla de abajo, y abre después en el navegador la URL de la comprobación «simulacro» de healthchecks.io.

| Fecha | Copia | Dónde | Resultado |
| --- | --- | --- | --- |
| 2026-12-05, 14:28 UTC | `2026-12-05T135621Z` | PC del administrador | `Restore verified`: `dentasoft` y `keycloak` iguales al manifiesto (15 migraciones de Flyway, realm `dentasoft`) y la autoridad de Caddy, correcta. Primer simulacro (M03-T06) |

### Recuperar el entorno de verdad

Solo si se han perdido los datos. **No está ensayado sobre el entorno**, por diseño: el simulacro ensaya la misma restauración sobre el desechable. La clave sigue sin ir al servidor: se descifra en tu PC y el contenido viaja por SSH.

**Antes, haz el simulacro con esa misma copia, esa clave y las claves de los campos** (`restaurar.sh --copia ./copia --clave … --claves-cifrado …`). Si no termina en `Restore verified`, no sigas: lo que quede en el servidor vale más que una copia que no se abre.

**El entorno recuperado necesita las mismas claves `DENTASOFT_CRYPTO_*` y la misma `DENTASOFT_S3_SSE_KEK`** que tenía cuando se hizo la copia. En un servidor nuevo, pon primero el `.env.staging` del gestor de contraseñas y no ejecutes `generar-env.sh` sin él: sin esas líneas generaría claves nuevas, y con ellas los campos cifrados de la copia no se pueden leer (la aplicación responde con un error al abrir esos pacientes).

1. En el servidor, pausa el despliegue automático (`bash infra/staging/despliegue-automatico.sh pausar`) y para lo que usa las bases y el proxy: `docker compose -p dentasoft-staging stop app keycloak proxy frontend`. PostgreSQL sigue en marcha. En un servidor nuevo, antes se instala el entorno con el `.env.staging` del gestor de contraseñas ([entorno-de-pruebas.md](entorno-de-pruebas.md#camino-rápido)).
2. Desde tu PC, por cada base (`dentasoft` y `keycloak`):

   ```bash
   bash infra/staging/restaurar.sh --copia ./copia --clave ~/dentasoft-copias.key --extraer dentasoft.dump.age |
     ssh homeserver 'docker exec -i dentasoft-staging-postgres-1 bash -c "IFS= read -r -N 5 inicio; [ \"\$inicio\" = PGDMP ] || { echo \"No llega un volcado: no se ha tocado nada.\" >&2; exit 1; }; dropdb -U postgres --if-exists --force dentasoft && { printf %s \"\$inicio\"; cat; } | pg_restore -U postgres --create --exit-on-error -d postgres"'
   ```

   El lado del servidor **no borra la base hasta ver que empieza a llegar un volcado**: si `restaurar.sh` falla en tu PC antes de enviar nada (clave equivocada, sumas que no coinciden, Docker parado), termina con «No llega un volcado» y la base sigue como estaba. **Esa protección solo cubre el principio**: si la conexión se corta a medias, la base ya está borrada y la restauración queda incompleta; repite el comando, que la copia sigue intacta en tu PC. Por eso el simulacro va antes. Para `keycloak`, cambia el nombre en los dos sitios (`keycloak.dump.age` y `--force keycloak`).

3. El volumen de Caddy, con el proxy parado, para no tener que reinstalar la autoridad en cada dispositivo:

   ```bash
   bash infra/staging/restaurar.sh --copia ./copia --clave ~/dentasoft-copias.key --extraer caddy-data.tar.age |
     ssh homeserver 'docker run --rm -i --user 0 --network none -v dentasoft-staging_caddy-data:/data "$(docker inspect --format "{{.Image}}" dentasoft-staging-postgres-1)" tar -xf - -C /data'
   ```

   Usa la imagen de PostgreSQL que ya está en el servidor, solo por su `tar`.

4. **Reaplica las destrucciones de pacientes**, con la aplicación todavía parada: la copia de la base puede traer de vuelta a pacientes que se destruyeron después de hacerse. Ver [Reaplicar las destrucciones tras una restauración](#reaplicar-las-destrucciones-tras-una-restauración).

5. Arranca el resto (`docker compose -p dentasoft-staging start`), comprueba el inicio de sesión y reanuda el despliegue automático (`despliegue-automatico.sh reanudar`).

## Constancias de destrucción de pacientes

Cuando un `ADMIN_CLINICA` destruye a un paciente cuyo plazo de conservación y de bloqueo ha vencido (M04-T08, ADR 0039), la aplicación borra sus filas y sus documentos, y deja dos rastros **sin datos personales**:

- su fila en `patient_erasure`, en la base, y una entrada en el registro de auditoría;
- una **constancia** en el bucket de documentos: `<clínica>/erasures/<constancia>.json`, cifrada en reposo como los documentos. Solo lleva identificadores y fechas: `erasureId`, `clinicId`, `patientId`, `legalBasis`, `lastCareDate`, `retentionYears`, `eligibleFrom`, `blockedAt`, `blockedBy`, `blockingMonths`, `destroyedAt` y `destroyedBy`, y como último campo `signature`, su firma (ver más abajo).

La constancia sirve para una cosa: que restaurar una copia anterior no deje vivo a un paciente destruido. Una copia de la base hecha antes de la destrucción lo trae de vuelta con todos sus datos, y la propia base restaurada no sabe que se destruyó.

- **Se copian aparte.** Viven en el bucket, no en las bases: `copias.sh` (las bases `dentasoft` y `keycloak` y el volumen de Caddy) no las lleva, y restaurar las bases no las toca. Cuando SeaweedFS entre en las copias (ver [Qué se copia](#qué-se-copia)), la carpeta `erasures/` de cada clínica irá en una copia propia, separada de los documentos de los pacientes.
- **Una restauración nunca las sobrescribe ni las borra.** Ni la de las bases ni la del bucket: restaurar el bucket añade las constancias que falten, pero no sustituye ni elimina una que ya esté en él, ni devuelve `erasures/` a un estado anterior. La aplicación tampoco las borra: solo escribe la de cada destrucción nueva.
- **Hoy están solo en el bucket**, y SeaweedFS todavía no se copia: perder el servidor es perder también las constancias. Quedan la fila de `patient_erasure` y la auditoría, que van en las copias de las bases, pero solo en las hechas después de la destrucción. Hasta que el bucket se copie, una restauración de una copia anterior a una destrucción reciente no se puede reaplicar.

### Reaplicar las destrucciones tras una restauración

**Después de cualquier restauración de la base `dentasoft` sobre el entorno** (la de [Recuperar el entorno de verdad](#recuperar-el-entorno-de-verdad) y cualquier otra), y antes de arrancar la aplicación, en el servidor:

```bash
bash infra/staging/reaplicar-destrucciones.sh            # comprueba las firmas y lista lo que haría; no cambia nada
bash infra/staging/reaplicar-destrucciones.sh --aplicar  # lo hace, después de pedir confirmación
```

El simulacro (`restaurar.sh`) no lo necesita: trabaja sobre una base desechable que se elimina.

**Primero comprueba la firma de todas las constancias**, antes de cambiar nada. El backend firma cada una con `DENTASOFT_ERASURE_RECORD_KEY`: su último campo, `signature`, es la HMAC-SHA256 del resto de la constancia. Si una sola no tiene firma, la tiene mal o no es lo que escribe el backend, el script la nombra (`REJECTED`, con el identificador de la constancia y el motivo) y **termina sin cambiar nada**, tampoco las constancias válidas. Una constancia rechazada se investiga antes de seguir: alguien escribió en el bucket sin la clave. La clave está en el gestor de contraseñas, no en las copias; si se cambió, las constancias firmadas con la anterior ya no pasan.

Después lista los pacientes que va a destruir de nuevo, **solo con identificadores** (paciente, clínica y constancia). Con `--aplicar` pide confirmarlo escribiendo cuántos son; cualquier otra respuesta termina sin cambiar nada. Entonces, por cada constancia, el script:

1. Ejecuta `reapply_patient_destruction` en la base como `dentasoft_owner` (la aplicación no puede ejecutarla). Borra las filas del paciente con la misma función que usa `destroy_patient`, guarda la destrucción en `patient_erasure` como hecha (la crea si la copia es anterior al bloqueo del paciente) y escribe una entrada de auditoría del sistema, `PATIENT_DESTRUCTION_REAPPLIED`. Si la base ya tiene esa destrucción, no toca nada.
2. Borra del bucket todo lo que hay bajo `<clínica>/patients/<paciente>/`, **con todas sus versiones**: el bucket guarda versiones, y borrar solo la clave dejaría el contenido legible.

Antes de destruir nada, la base comprueba la constancia, porque cualquiera que pueda escribir en el bucket (también la aplicación) puede escribir una:

- **Que coincide con su clave**: la clínica y la constancia del nombre del fichero, y el paciente que lee el script, son los mismos que lee la base. Una constancia con claves repetidas, que el script y la base leerían distinto, se rechaza.
- **Que sus fechas son las de una destrucción real**: base legal `RETENTION_EXPIRED`, al menos 15 años de conservación, elegible justo al acabar, bloqueado después, destruido tras el plazo de bloqueo y no en el futuro.
- **Que coincide con lo que sabe la copia**: si la copia restaurada ya tenía al paciente bloqueado, su fila de `patient_erasure` debe decir lo mismo, cuándo y quién lo bloqueó incluidos. Si la copia es anterior al bloqueo, el paciente no puede tener en ella una atención más de dos días posterior a la última de la constancia (los dos días de margen cubren un cambio de zona horaria de la clínica después de la copia: de UTC-12 a UTC+14, la misma hora cae dos días después), y la constancia no puede conservar menos de 15 años. No se compara con los años que la clínica tenía en la copia, porque pudo bajarlos después (nunca por debajo de 15).
- **Que el paciente no tiene una retención legal activa en la copia.** Si la tiene, no se destruye: la línea dice `LEGAL HOLD`, el script sigue con las demás y termina con el código 3. Puede ser una retención que se levantó después de la copia y antes de la destrucción, o una constancia falsa: se revisa con la clínica antes de hacer nada más.

Una constancia que no pasa una de estas comprobaciones para el script con un error, y a ese paciente no se le destruye.

Se puede repetir sin riesgo: nada se destruye dos veces, y el script no escribe ni borra constancias. Para en el primer error, con un mensaje que dice qué falló, y se vuelve a lanzar. Al aplicar, cada línea empieza por `reapplied` (la copia traía al paciente), `already done` (la copia ya tenía la destrucción) o `LEGAL HOLD`, seguida de la constancia, la clínica, el paciente y, salvo en `LEGAL HOLD`, cuántas versiones de objetos borró; el resumen final las cuenta.

La firma garantiza que la constancia la escribió quien tiene la clave, es decir, el backend. No protege de un backend comprometido, que la tiene: por eso, además, la base comprueba lo anterior, y el script lista lo que va a hacer y pide confirmación.

Lee del `.env.staging` solo el bucket, su región, sus dos claves y la clave de las constancias (`--fichero-env` apunta a otro fichero), y usa la imagen de AWS CLI de `staging/imagenes.env` en la red interna `storage` del proyecto y el PostgreSQL del proyecto por su socket local. Las claves del bucket llegan al contenedor por el entorno del proceso, nunca como argumento. La de las constancias no sale del script: calcula la HMAC con el `printf` de bash y `openssl dgst` sobre la entrada estándar, así que nunca es el argumento de un proceso. Ninguna se muestra.

## Uptime Kuma

Corre en su propio proyecto (`dentasoft-monitor`), fuera de las redes del entorno: lo ve como un navegador, por el proxy. `monitor.sh arrancar` le copia el certificado raíz de Caddy (solo el público) y comprueba que llega a las tres URL.

**Abrirlo** (solo escucha en `127.0.0.1` del servidor):

```bash
ssh -N -L 3001:127.0.0.1:3001 homeserver     # y en el navegador: http://127.0.0.1:3001
```

La primera vez pide crear el usuario administrador: contraseña del gestor de contraseñas y 2FA activado.

**Monitores** (tipo HTTP; `monitor.sh arrancar` imprime las URL exactas):

| Monitor | URL | Espera |
| --- | --- | --- |
| API | `<API>/actuator/health/readiness` | 200 |
| Keycloak | `<AUTH>/realms/dentasoft/.well-known/openid-configuration` | 200 |
| Frontend | `<APP>/` | 200 |

En cada uno: intervalo **60 s**, **4 reintentos** con 60 s entre ellos, y sin aviso de caducidad del certificado (los de Caddy duran horas y se renuevan solos). Así una caída continua se avisa **entre 4 y 5 minutos** después de empezar, y un reinicio de un despliegue no avisa.

**Telegram**: crea un bot con `@BotFather`, escríbele un mensaje y añade en *Settings → Notifications* el canal Telegram con su token y tu *chat ID*. Márcalo como predeterminado y pulsa *Test*. El token queda en el volumen de Uptime Kuma: es un secreto.

**Comprobar el aviso**: `docker pause dentasoft-staging-keycloak-1`, espera el aviso (menos de 6 minutos) y `docker unpause dentasoft-staging-keycloak-1`. Debe llegar también el de recuperación. Probado el 2026-12-05: avisó por Telegram.

**Si Keycloak se reinicia solo al pausarlo**, otro proyecto del servidor tiene un `willfarrell/autoheal` con `AUTOHEAL_CONTAINER_LABEL=all`: con ese valor reinicia cualquier contenedor del servidor que no esté sano, también los de este entorno, y un contenedor pausado deja de estarlo. Pasó en la primera prueba. Para encontrarlo sin mostrar las demás variables de ningún contenedor:

```bash
docker ps -q | xargs docker inspect --format '{{.Name}}{{range .Config.Env}}{{if eq . "AUTOHEAL_CONTAINER_LABEL=all"}} vigila todos los contenedores{{end}}{{end}}' | grep 'vigila todos'
```

Limítalo en su proyecto a una etiqueta propia (`AUTOHEAL_CONTAINER_LABEL=autoheal`, y `autoheal=true` solo en sus contenedores). Que `desplegar.sh --dry-run` avise de esto está pendiente en el issue #197.

## healthchecks.io

Uptime Kuma vive en el mismo servidor: si el servidor se apaga, se queda sin red o Uptime Kuma se cae, no avisa nadie. healthchecks.io está fuera y avisa cuando **deja de recibir** una señal. Como nada del entorno es público, un vigilante externo no puede entrar a mirar: tiene que ser el servidor quien llame.

| Comprobación | Periodo | Gracia | Quién la envía | Variable en `avisos.env` |
| --- | --- | --- | --- | --- |
| Servidor y Uptime Kuma | 1 minuto | 5 minutos | `latido.sh`; dice «fail» si Uptime Kuma no está sano | `DENTASOFT_HC_HEARTBEAT_URL` |
| Copia nocturna | 1 día | 2 horas | `copias.sh copiar` (inicio, éxito o fallo) | `DENTASOFT_HC_BACKUP_URL` |
| Verificación semanal | 1 semana | 6 horas | `copias.sh verificar` | `DENTASOFT_HC_RESTORE_TEST_URL` |
| Simulacro | 35 días | 1 día | Tú, al terminar cada simulacro | — |

- Añade Telegram (o email) como integración en healthchecks.io y asígnala a las cuatro.
- **Las URL son secretos**: quien tenga una puede silenciar su aviso. Van solo en `/etc/dentasoft-copias/avisos.env` (modo `600`), nunca en Git. Los scripts no las muestran ni las pasan como argumento de un proceso, e ignoran el fichero si otros lo pueden leer.
- El plan gratuito da 20 comprobaciones y está pensado para uso no comercial. Con clínicas reales toca el plan de pago o una instancia propia (M13).

## Día a día

```bash
bash infra/staging/copias.sh estado                          # copias y últimas líneas del registro
sudo systemctl start dentasoft-backup.service                # una copia ahora
journalctl -u dentasoft-backup.service -n 20 --no-pager      # cómo fue
systemctl list-timers 'dentasoft-*'                          # próximas ejecuciones
cd infra && bash staging/monitor.sh estado                   # Uptime Kuma
```

El registro está en `/var/lib/dentasoft-deploy/estado/copias.log`: una línea por ejecución, con `resultado=ok` o `resultado=fallo` y el paso que falló.

| Síntoma | Qué mirar |
| --- | --- |
| Aviso de «copia nocturna» | `copias.sh estado`. El registro nombra el paso; el error de `pg_dump` no se guarda (puede citar una fila): repite el paso a mano |
| `is not running or does not answer` | PostgreSQL no respondió en 5 minutos (tras un arranque, la copia lo espera ese tiempo): mira el entorno y lanza la copia a mano |
| `is not mounted` | El RAID1 no está montado: no se ha copiado nada en el disco del sistema |
| `a deployment held the lock` | Un despliegue duró más de 15 minutos; la copia siguiente lo reintenta |
| `run this as the user of the copies` | `copias.sh copiar` y `verificar` solo corren como `dentasoft-deploy`: usa `sudo systemctl start dentasoft-backup.service` |
| Un contenedor del entorno se reinicia sin despliegue, o el aviso de prueba no llega | Un autoheal de otro proyecto que vigila todos los contenedores: ver [Uptime Kuma](#uptime-kuma) |
| Aviso de «servidor» pero el servidor responde | Uptime Kuma: `monitor.sh estado` y `docker logs` de su contenedor |
| Cambió la autoridad de Caddy | `monitor.sh parar` y `monitor.sh arrancar`: vuelve a copiar el certificado y Uptime Kuma lo lee al arrancar |

## Lo que no se hace

- **No se restaura sobre el entorno de pruebas para probar.** Para eso está el desechable.
- **La clave privada no se copia al servidor**, ni un momento.
- **Las claves `DENTASOFT_CRYPTO_*` y `DENTASOFT_S3_SSE_KEK` no se guardan junto a las copias**, ni en el disco de copias ni con la clave privada: solo en el gestor de contraseñas y en el `.env.staging` del servidor.
- **No se borran ni se sobrescriben las constancias de `erasures/`**, ni se restaura el bucket de forma que lo hagan. Sin ellas, una restauración devuelve pacientes destruidos sin que nada lo avise.
- **No se arranca la aplicación tras restaurar la base sin reaplicar las destrucciones** ([cómo](#reaplicar-las-destrucciones-tras-una-restauración)).
- No se añaden las URL de healthchecks.io a `.env.staging`, a Git ni a un comando: solo a `avisos.env`.
- No se publica Uptime Kuma en el proxy ni en otra interfaz.

## Pruebas

```bash
bash infra/staging/probar-copias.sh               # copias, restauración, Uptime Kuma y latido, con contenedores reales
bash infra/staging/probar-instalacion-copias.sh   # instalador y unidades, en un contenedor con systemd
bash infra/staging/probar-reaplicar.sh            # reaplicar-destrucciones.sh: firmas, lista y confirmación
```

Las dos primeras necesitan solo Docker; la tercera, solo bash y `openssl`, con un bucket y un psql falsos. Corren en el job `staging` de la CI. `probar-reaplicar.sh` comprueba la misma constancia firmada que `ErasureRecordSignatureTests` en el backend, para que la firma de los dos no se separe.

La comprobación de los campos cifrados (`infra/staging/copias/CheckEncryptedFields.java`) repite el formato de `FieldCipher` y `BlindIndex` para no necesitar más que un JDK. `RestoreDrillCheckTests`, en el backend, la ejecuta contra ellos para que no se separen, y `EncryptedColumnsTests` comprueba que la lista de columnas de `restaurar.sh` es la de la aplicación.
