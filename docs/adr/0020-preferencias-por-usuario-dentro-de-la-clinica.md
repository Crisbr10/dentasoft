# 0020 — Datos de un usuario dentro de una clínica: política restrictiva además de `tenant_isolation`

Fecha: 2026-11-29 · Estado: aceptada

## Contexto

Las preferencias personales (M02-T10) tienen dos partes. El idioma de la interfaz es de la persona, sea cual sea la clínica, y hace falta antes de elegir una. La vista de agenda y el profesional y el gabinete por defecto solo tienen sentido dentro de una clínica.

Una tabla de clínica con `tenant_isolation` deja ver todas las filas de la clínica activa a cualquiera de sus miembros. Las preferencias de cada usuario no son de la clínica: ni `ADMIN_CLINICA` debe leer ni cambiar las de otro. `@PreAuthorize` y un `WHERE user_id = …` en el servicio no bastan: un error en una consulta las expondría (ADR 0015 exige que la base de datos aísle por sí misma).

## Decisión

- **El idioma va en `user_account.language`**, que ya está aislada por usuario (`user_isolation`, ADR 0015). La aplicación solo puede actualizar esa columna y las de auditoría (`GRANT UPDATE (language, …)`): el estado de la cuenta sigue fuera de su alcance.
- **Lo que depende de la clínica va en `user_clinic_preference`**: una fila por usuario y clínica (`UNIQUE (tenant_id, user_id)`), con `tenant_isolation` como cualquier tabla de clínica.
- **Además, una política restrictiva `own_preferences`** `FOR ALL TO dentasoft_app` con `user_id = app.user_id`. PostgreSQL la combina con AND con `tenant_isolation`, así que de las filas de la clínica la aplicación solo ve, crea y cambia las del usuario de la petición. Sin usuario (jobs, listeners) no ve ninguna.
- **El guardián de RLS lo admite**: `RowLevelSecurityGuardTests` acepta una política restrictiva del rol de la aplicación solo si está declarada con su expresión exacta. Una permisiva para ese rol sigue prohibida, porque PostgreSQL las combina con OR y ampliaría lo que ve.
- **Las referencias a otras filas de la clínica usan claves ajenas compuestas** `(tenant_id, x_id)` contra un `UNIQUE (tenant_id, id)` de la tabla referida, para que una fila nunca apunte a otra clínica.

## Consecuencias

- Cualquier tabla futura con datos de un usuario dentro de una clínica (filtros guardados, borradores…) sigue el mismo patrón: `tenant_isolation` + una restrictiva por `app.user_id` declarada en el guardián.
- La entidad sigue extendiendo `TenantScopedEntity` y tiene su `TenantIsolationTest`. Ese test entra como el mismo usuario, miembro de las dos clínicas, para que la política restrictiva no tape el aislamiento entre clínicas.
- El propietario (migraciones, tests) no está limitado por la política restrictiva, y la plataforma no tiene permisos sobre la tabla.
