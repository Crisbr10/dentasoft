---
name: terminar-tarea
description: Cierra la tarea de Dentasoft en curso en la rama actual: verifica criterios, actualiza el plan y deja el pull request listo para revisión. Úsala cuando el usuario diga "/terminar-tarea" o "da por terminada la tarea".
---

# Terminar la tarea en curso

1. **Identificar la tarea**: de la rama actual (`feature/<N>-<ID>-…`) saca el número de issue y el ID. Comprueba con `gh pr view` que hay un PR abierto con `Closes #<N>`.
2. **Verificar** (todo debe estar en verde):
   - Backend: `cd backend; .\mvnw.cmd verify`
   - Frontend (si se tocó): `cd frontend; pnpm lint; pnpm test --watch=false; pnpm build`
3. **Criterios de aceptación**: recorre cada criterio del issue y di cómo se cumple (test, endpoint, pantalla). Si alguno no se cumple, vuelve a desarrollarlo; no cierres la tarea a medias.
4. **Revisión de seguridad rápida** sobre el diff (`git diff main...HEAD`):
   - Tablas nuevas con `tenant_id`, RLS y test de aislamiento.
   - Sin SQL concatenado; DTO validados; `@PreAuthorize` en servicios.
   - Sin secretos, datos reales ni datos personales en logs.
   - Textos de interfaz con Transloco.
   - Migraciones nuevas, ninguna editada.
5. **Actualizar documentación en la misma rama**:
   - Guía de uso (`docs/guia/`): recorre el diff y busca pantallas, textos, permisos o pasos que cambien para el usuario. Cada uno está en su página, con los nombres exactos de `es.json` y los roles que comprueba el código, y la página enlazada en el índice. Si nada cambia para el usuario, escríbelo en el PR con el motivo.
   - Capturas de la guía: si la tarea cambia una pantalla que sale en alguna (`docs/guia/capturas/`), rehazlas en esta rama con la aplicación de la rama: `bash infra/e2e/stack.sh down`, `up` y `guia`. Mira cada imagen que cambie antes de guardarla.
   - En `docs/plan/Mxx-*.md`: `**Estado**: hecho` y criterios marcados `[x]`.
   - Si era la última tarea del módulo: estado del módulo en `docs/plan/README.md`, y sus páginas de la guía seguidas paso a paso en el entorno de pruebas, con todas sus capturas rehechas (`stack.sh guia`). Si no tienes acceso, da al usuario la lista de páginas que tiene que seguir él.
   - ADR nuevo si se tomó una decisión de arquitectura; `AGENTS.md` si cambian comandos o reglas.
6. **Commit y push**: `docs(plan): <ID> terminada [<ID>]` y `git push`.
7. **PR listo para revisión**:
   - Completa la descripción con la plantilla de `.github/pull_request_template.md` (resumen y casillas marcadas).
   - `gh pr ready`
   - `gh pr checks --watch` hasta que la CI termine.
   - Busca el aviso de capturas desactualizadas, que no pone la CI en rojo: `gh run view <id de la ejecución de CI>` lo muestra en las anotaciones como «<página>: <pasos>», y el resumen de la ejecución enlaza las imágenes.
     - Si la tarea ha cambiado esa pantalla, rehaz la captura en este mismo PR (paso 5) y espera otra vez a la CI.
     - Si no la ha cambiado, dilo al informar al usuario, con la página y el paso.
8. **Informar al usuario**: enlace al PR, resumen de 3 líneas y cualquier cosa que deba revisar con atención. **No fusiones el PR ni cierres el issue**: lo hace el usuario; el issue se cierra solo al fusionar.
