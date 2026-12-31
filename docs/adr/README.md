# Decisiones de arquitectura (ADR)

Cada decisión importante se documenta en un fichero numerado. Un ADR aceptado no se edita: si la decisión cambia, se crea otro que lo sustituye y se marca el antiguo como «sustituido por NNNN».

| Nº | Decisión | Estado |
| --- | --- | --- |
| [0001](0001-arquitectura-inicial.md) | Arquitectura inicial: monolito modular en contenedores | Aceptada |
| [0002](0002-multi-clinica-rls.md) | Multi-clínica con una base de datos, `tenant_id` y Row Level Security | Aceptada |
| [0003](0003-frontend-primeng-i18n.md) | Frontend Angular con PrimeNG e internacionalización con Transloco | Sustituida por 0008 |
| [0004](0004-firma-en-tablet-expo.md) | Firma de documentos con app Expo en tablet | Aceptada |
| [0005](0005-ia-fuera-del-mvp.md) | IA fuera del MVP y limitada a tareas administrativas | Aceptada |
| [0006](0006-dominio-intercambiable.md) | Dominio intercambiable: ninguna URL pública en el código | Aceptada |
| [0007](0007-s3-local-seaweedfs.md) | Almacenamiento S3 local con SeaweedFS en lugar de MinIO | Aceptada |
| [0008](0008-frontend-angular-material.md) | Frontend con Angular Material en lugar de PrimeNG (se mantiene Transloco) | Aceptada |
| [0009](0009-clinica-activa-scopedvalue-centinela.md) | Clínica activa en un `ScopedValue` y centinela `NO_CLINIC` en Hibernate | Aceptada |
| [0010](0010-clinica-en-postgresql-por-transaccion.md) | La clínica llega a PostgreSQL al empezar cada transacción | Aceptada |
| [0011](0011-rol-de-plataforma-en-base-de-datos.md) | El administrador de la plataforma usa su propio rol de base de datos | Aceptada |
| [0012](0012-registro-de-auditoria.md) | Registro de auditoría inmutable, sin datos personales y en la transacción del cambio | Aceptada |
| [0013](0013-procesos-sin-usuario-y-tareas-programadas.md) | Procesos sin usuario clínica a clínica y tareas programadas con ShedLock | Aceptada |
| [0014](0014-validacion-de-tokens-y-limite-antes-de-autenticar.md) | Validación de tokens de Keycloak y límite por IP antes de autenticar | Aceptada |
| [0015](0015-roles-de-clinica-en-base-de-datos.md) | Roles de clínica en la base de datos y usuarios aislados por usuario | Aceptada |
| [0016](0016-admin-api-de-keycloak-desde-el-backend.md) | Admin API de Keycloak desde el backend e invitaciones | Aceptada |
| [0017](0017-fichas-de-profesional-por-clinica.md) | Fichas de profesional por clínica (FHIR PractitionerRole) | Aceptada |
| [0018](0018-invitacion-del-primer-administrador.md) | Invitación del primer administrador de una clínica por la plataforma | Aceptada |
| [0019](0019-directorio-de-usuarios-como-puerto.md) | Los nombres de usuario fuera de `identity` salen de un puerto en `shared` | Aceptada |
| [0020](0020-preferencias-por-usuario-dentro-de-la-clinica.md) | Datos de un usuario dentro de una clínica: política restrictiva además de `tenant_isolation` | Aceptada |
| [0021](0021-entorno-de-pruebas-en-el-servidor-de-casa.md) | Entorno de pruebas en el servidor de casa: proxy propio, redes internas y sin `keycloak-config-cli` | Aceptada |
| [0022](0022-acceso-al-entorno-de-pruebas-por-tailscale.md) | Acceso al entorno de pruebas desde fuera de casa por Tailscale, no por Cloudflare Tunnel | Aceptada |
| [0023](0023-despliegue-automatico-por-consulta.md) | Despliegue automático en pruebas por consulta desde el servidor, no con un runner propio | Aceptada |
| [0024](0024-tests-de-extremo-a-extremo-con-playwright.md) | Tests de extremo a extremo con Playwright, en contenedor y sobre el compose de pruebas | Aceptada |
| [0025](0025-copias-cifradas-y-monitorizacion-del-entorno-de-pruebas.md) | Copias cifradas con `age` y monitorización en dos capas (Uptime Kuma y healthchecks.io) del entorno de pruebas | Aceptada |
| [0026](0026-cifrado-de-campos-sensibles.md) | Cifrado de campos sensibles con AES-GCM, ligado a la clínica y a la columna, e índice ciego para buscar | Aceptada |
| [0027](0027-historial-clinico-con-copias-de-solo-insercion.md) | Historial clínico con copias de solo inserción, exigidas por la base de datos | Aceptada |
| [0028](0028-consentimientos-de-comunicacion.md) | Consentimientos de comunicación: por finalidad y canal, de solo inserción y «no» por defecto | Aceptada |
| [0029](0029-baja-conservacion-y-exportacion-de-pacientes.md) | Baja de pacientes reversible, plazo de conservación por clínica y exportación del derecho de acceso | Aceptada, modificada por la 0039 y la 0043 |
| [0030](0030-tipo-estable-en-los-conflictos.md) | Tipo estable en los conflictos (409) del ProblemDetail | Aceptada |
| [0031](0031-finalidades-de-consentimiento-que-ofrece-la-clinica.md) | Finalidades de consentimiento que ofrece la clínica | Aceptada |
| [0032](0032-almacenamiento-de-documentos-en-s3.md) | Almacenamiento de documentos en S3 | Aceptada |
| [0033](0033-subida-segura-de-documentos.md) | Subida segura de documentos | Aceptada |
| [0034](0034-descarga-de-documentos-desde-el-navegador.md) | Descarga de documentos desde el navegador | Aceptada |
| [0035](0035-generacion-de-pdf.md) | Generación de PDF | Aceptada |
| [0036](0036-logo-de-la-clinica.md) | Logo de la clínica | Aceptada |
| [0037](0037-citas-sin-solapes.md) | Citas sin solapes en la base de datos | Aceptada, modificada por la 0038 |
| [0038](0038-casos-especiales-y-eventos-de-citas.md) | Casos especiales, estados y eventos de las citas | Aceptada, modificada por la 0043 |
| [0039](0039-supresion-de-pacientes-al-vencer-la-conservacion.md) | Supresión de pacientes al vencer la conservación | Aceptada |
| [0040](0040-disponibilidad-y-busqueda-de-huecos.md) | Disponibilidad y búsqueda de huecos | Aceptada |
| [0041](0041-rejilla-de-agenda-propia.md) | Rejilla de agenda propia con Angular CDK, sin librería de calendario | Aceptada |
| [0042](0042-repetir-la-peticion-de-una-cita.md) | Repetir la petición de una cita no la duplica (`Idempotency-Key`) | Aceptada |
| [0043](0043-baja-de-un-paciente-con-citas.md) | La baja de un paciente anula sus citas futuras | Aceptada |
| [0044](0044-limite-del-paquete-inicial.md) | Límite del paquete inicial del frontend: cerca de lo medido, y solo sube explicando qué ha entrado | Aceptada |
| [0045](0045-capturas-y-comprobaciones-de-la-guia.md) | Capturas de la guía desde los tests e2e y comprobaciones contra el código | Aceptada |
| [0046](0046-ayuda-dentro-de-la-aplicacion.md) | Ayuda dentro de la aplicación: la guía se convierte en datos al compilar y se abre sin sesión | Aceptada |

## Plantilla

```markdown
# NNNN — Título

Fecha: AAAA-MM-DD · Estado: propuesta | aceptada | sustituida por NNNN

## Contexto
Qué problema hay y qué restricciones importan.

## Decisión
Qué se decide, en frases concretas.

## Consecuencias
Qué gana y qué cuesta; qué queda más fácil y qué más difícil.

## Alternativas descartadas
Opción y motivo, una línea cada una.
```
