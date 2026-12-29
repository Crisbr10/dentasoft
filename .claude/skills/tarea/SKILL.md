---
name: tarea
description: Empieza y desarrolla una tarea del plan de Dentasoft (ID Mxx-Tyy) siguiendo el flujo con GitHub Issues. Úsala cuando el usuario diga "/tarea M04-T02", "vamos con la tarea…" o "siguiente tarea".
argument-hint: "[Mxx-Tyy | siguiente]"
---

# Desarrollar la tarea $ARGUMENTS

Sigue estos pasos en orden. No te saltes ninguno y no escribas código hasta el paso 5.

## 1. Comprobaciones previas

- `gh auth status`: si no está autenticado, para y pide al usuario que ejecute `gh auth login`.
- `git status`: si hay cambios sin guardar que no son de esta tarea, para y pregunta.
- `git switch main` y `git pull` para partir de lo último.

## 2. Localizar el issue

- Si el argumento es un ID (`M04-T02`): `gh issue list --search "<ID> in:title" --state all`.
- Si el argumento es `siguiente` o está vacío: abre `docs/plan/README.md` y recorre los módulos no terminados en orden. En cada uno, busca la primera tarea con estado `pendiente` cuyas dependencias estén en `hecho`; si el módulo no tiene ninguna, pasa al siguiente. Confírmala con el usuario antes de seguir.
  - Las tareas con estado `aplazado` no se proponen nunca, aunque su issue siga abierto. Una tarea que depende de una aplazada tampoco: su dependencia no está en `hecho`.
  - Un módulo cuyas únicas tareas abiertas están aplazadas no se da por terminado: se salta y se sigue con el siguiente.
- Si el argumento es el ID de una tarea `aplazado`, avisa y cita su «Nota (aplazada, …)». Sigue solo si el usuario confirma que la retoma, y entonces cambia su estado a `en curso` en la misma rama.
- Si no existe issue para la tarea, avisa: se crea con `.\scripts\sync-issues.ps1 -Modulo Mxx` o, si la tarea no está en el plan, primero se añade al fichero del módulo.
- Si el issue está cerrado, avisa y no sigas.

## 3. Entender la tarea

- `gh issue view <N>` y lee la tarea completa en su fichero `docs/plan/Mxx-*.md` (objetivo del módulo, modelo de datos, dependencias).
- Comprueba que sus dependencias (`Depende de`) están cerradas. Si alguna no lo está, para y dilo.
- Relee las reglas obligatorias de `AGENTS.md` que apliquen (multi-clínica, seguridad, datos, i18n).

## 4. Tomar la tarea

```powershell
gh issue edit <N> --add-assignee "@me"
git switch -c feature/<N>-<ID>-<descripcion-corta>
git commit --allow-empty -m "chore: inicio de <ID>"
git push -u origin HEAD
gh pr create --draft --title "<tipo>(<modulo>): <título> [<ID>]" --body "Closes #<N>`n`nTarea <ID>. Ver docs/plan/<fichero>."
```

Usa `fix/` o `chore/` en lugar de `feature/` si corresponde.

## 5. Plan y confirmación

Antes de programar, escribe al usuario un plan de 3 a 6 líneas: qué ficheros vas a crear o cambiar, qué migraciones, qué tests, cómo cubrirás cada criterio de aceptación y qué páginas de `docs/guia/` crearás o cambiarás (o por qué la tarea no afecta al usuario). **Espera su confirmación** si la tarea toca seguridad, multi-clínica, migraciones o datos de pacientes; en el resto, continúa salvo que el usuario haya pedido revisar siempre.

## 6. Desarrollo

- Commits pequeños con Conventional Commits y el ID: `feat(patients): búsqueda por teléfono [M04-T02]`. Cada uno por debajo de unas 1000 líneas cambiadas (sin el código generado): planifica desde el principio la migración, las entidades, el servicio, la API y los tests en commits separados, para que la revisión automática los cubra todos sin reescribir el historial (ver `AGENTS.md`).
- Tests junto al código: unitarios, integración con Testcontainers y test de aislamiento entre clínicas si hay datos.
- Decisiones, bloqueos o cambios de alcance: coméntalos en el issue (`gh issue comment <N> --body "..."`).
- Trabajo nuevo que no es de esta tarea: crea otro issue con `gh issue create` (etiqueta `modulo:Mxx` y `tipo:tarea` o `tipo:bug`) y no lo mezcles aquí.
- Guía de uso: si cambia lo que el usuario ve o hace, escribe o actualiza su página de `docs/guia/` en esta rama, con las normas de `docs/guia/README.md`.
- `git push` de la rama con frecuencia.

## 7. Verificación

Ejecuta lo que aplique y no des la tarea por terminada si algo falla:

```powershell
cd backend; .\mvnw.cmd verify
cd frontend; pnpm lint; pnpm test --watch=false; pnpm build
```

Repasa cada criterio de aceptación del issue y la definición de terminado de `AGENTS.md`.

## 8. Cierre

Cuando todo esté verde, usa la skill `/terminar-tarea`.
