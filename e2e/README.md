# Tests de extremo a extremo

Tests con [Playwright](https://playwright.dev) contra el stack completo: las imágenes del backend y del frontend, Keycloak real, el proxy con TLS y Mailpit. Las decisiones están en el [ADR 0024](../docs/adr/0024-tests-de-extremo-a-extremo-con-playwright.md).

Solo datos inventados: cada ejecución crea su clínica y sus personas, con dominios `.test`.

## Qué prueban

| Fichero | Qué comprueba |
| --- | --- |
| `tests/smoke.spec.ts` | El bundle de producción arranca en Chromium, lleva al login de Keycloak y no deja errores en la consola (tampoco de la CSP) |
| `tests/invitation-flow.spec.ts` | El administrador de plataforma entra con contraseña y OTP, crea una clínica e invita a su administradora. Ella acepta desde el email, con su contraseña y su OTP, e invita a una odontóloga, que acepta igual |
| `tests/patients-flow.spec.ts` | La odontóloga dueña de una clínica nueva busca un paciente, lo da de alta y abre su ficha, que avisa de «Alergias: no consta». Añade una alergia grave, la alerta de la cabecera la muestra al momento y sigue ahí al volver a encontrarlo |
| `tests/privacy-legal-texts.spec.ts` | La administradora de una clínica nueva publica en «Privacidad y RGPD» la primera versión del texto legal de una finalidad, con vista previa y confirmación, y la corrige publicando la versión 2, que contiene HTML y se muestra como texto plano. La versión 1 sigue igual entre las anteriores |
| `support/totp.spec.ts` | El cálculo del OTP (vectores de la RFC 6238) y la espera al siguiente periodo. No usa navegador |

## Ejecutarlos

Hace falta Docker con Compose y `bash` (en Windows, Git Bash). No hace falta Node ni instalar nada en el PC: el navegador corre en un contenedor.

```bash
bash infra/e2e/stack.sh up      # construye las imágenes y levanta el stack (varios minutos la primera vez)
bash infra/e2e/stack.sh test    # ejecuta todos los tests
bash infra/e2e/stack.sh down    # borra los contenedores, los volúmenes y los secretos generados
```

- **No interfiere con el desarrollo local**: usa otro proyecto de Compose (`dentasoft-e2e`) y no publica ningún puerto.
- **Un solo test**: `bash infra/e2e/stack.sh test tests/smoke.spec.ts`. Los argumentos van a `playwright test`.
- **Tras cambiar el backend o el frontend**: `down` y `up`, para reconstruir sus imágenes. Tras cambiar solo los tests basta con `test`.
- **El informe** queda en `e2e/playwright-report/index.html`. Las trazas de los tests fallidos, en `e2e/test-results/`: se abren en <https://trace.playwright.dev> o con `npx playwright show-trace <fichero>`.
- **Logs del stack**: `bash infra/e2e/stack.sh logs`.

## Reglas al escribir tests

- **Sin esperas fijas** (`waitForTimeout`): se espera a una condición, con `expect(...)` o `expect.poll(...)`.
- **Los certificados se comprueban**: nada de `ignoreHTTPSErrors`. Chromium confía solo en la CA del proxy del stack.
- **Un código de OTP por periodo**: se pide siempre a `Authenticator.code()` (`support/totp.ts`), que espera al siguiente periodo si el secreto ya dio un código en este.
- **Cada intento crea sus datos**, con `attemptId()`: un reintento no se encuentra con lo que dejó el anterior.
- **Como mucho un reintento, solo en la CI.** Un test que pasa al reintentar queda marcado como *flaky* en el log y en las anotaciones del job: hay que arreglarlo, no subir los reintentos.
- **Selectores**: en la aplicación, roles y textos de `es.json`, y el nombre del control (`formcontrolname`) en los formularios. En Keycloak, los `id` de sus páginas (`support/keycloak.ts`).

## Tipos y dependencias

`pnpm install` y `pnpm typecheck` en esta carpeta sirven para el editor. La imagen de los tests también comprueba los tipos al construirse.
