# M13 · Preparación para producción

**Objetivo**: cerrar el MVP listo para la primera clínica real: infraestructura en la UE, copias, observabilidad, seguridad verificada y cumplimiento legal.
**Depende de**: todos los módulos anteriores
**Guía**: Fase 12 del documento de arranque

**Issues pendientes que se cierran en este módulo** (no son tareas del plan, así que `/tarea siguiente` no los elige; hay que trabajarlos con el flujo de `AGENTS.md` antes de M13-T07):

- [#231](https://github.com/Crisbr10/dentasoft/issues/231) · Paquete inicial del frontend por encima del límite de 500 kB (hecho; ver el [ADR 0044](../adr/0044-limite-del-paquete-inicial.md))
- [#241](https://github.com/Crisbr10/dentasoft/issues/241) · Las horas del horario de apertura usan el formato del navegador (AM/PM en inglés)
- [#295](https://github.com/Crisbr10/dentasoft/issues/295) · Configuración: guardar un registro puede cerrar o ensuciar la edición de otro

## Tareas

### M13-T01 · Revisión de seguridad por módulo

- **Estado**: pendiente
- **Depende de**: M12-T05
- **Descripción**: recorrer OWASP ASVS (nivel 2) en cada módulo, CSP estricta en el frontend, Keycloak en modo producción y revisión de permisos de la base de datos.
- **Criterios de aceptación**:
  - [ ] Checklist ASVS por módulo guardada en `docs/seguridad/`
  - [ ] Ningún hallazgo crítico o alto abierto

### M13-T02 · Escaneo dinámico y prueba de penetración

- **Estado**: pendiente
- **Depende de**: M13-T01
- **Descripción**: OWASP ZAP semanal contra pruebas en la CI y prueba de penetración externa antes de la primera clínica.
- **Criterios de aceptación**:
  - [ ] Informe del pentest con todos los hallazgos críticos y altos corregidos

### M13-T03 · Infraestructura de producción

- **Estado**: pendiente
- **Depende de**: M03-T04
- **Descripción**: VPS en la UE (Hetzner u OVHcloud) endurecido, Traefik con HTTPS, `compose.prod.yml`, almacenamiento S3 de producción con versionado y bloqueo de objeto, y dominio definitivo siguiendo `docs/operaciones/cambio-de-dominio.md`.
- **Criterios de aceptación**:
  - [ ] Solo los puertos 80 y 443 abiertos
  - [ ] Despliegue desde la CI con aprobación manual

### M13-T04 · Copias de seguridad y recuperación

- **Estado**: pendiente
- **Depende de**: M13-T03
- **Descripción**: pgBackRest (completa semanal, incremental diaria y WAL continuo) a otro proveedor, copia de documentos con `rclone`, copia de Keycloak y procedimiento de recuperación ante desastres.
- **Nota**: en pruebas ya hay copias con `pg_dump` cifradas con `age`, con la clave privada fuera del servidor y la prueba de restauración en dos piezas (M03-T06 y M03-T09, [ADR 0025](../adr/0025-copias-cifradas-y-monitorizacion-del-entorno-de-pruebas.md)). Aquí se conservan esas tres reglas. M03-T09 está aplazada (2026-12-05) y se hace junto a esta tarea, antes de cargar datos reales y nunca después.
- **Criterios de aceptación**:
  - [ ] Restauración a un minuto concreto probada y anotada
  - [ ] Objetivos de recuperación (RPO y RTO) documentados

### M13-T05 · Observabilidad y alertas

- **Estado**: pendiente
- **Depende de**: M13-T03
- **Descripción**: métricas con Prometheus y Grafana, logs con Loki, errores con Sentry (región UE) o GlitchTip, y alertas (API caída, disco, copia fallida, certificado, picos de 401/403).
- **Nota**: el plan gratuito de healthchecks.io que se usa en pruebas (M03-T06) está planteado para uso no comercial: con clínicas reales, plan de pago o instancia propia.
- **Criterios de aceptación**:
  - [ ] Una alerta de prueba llega por el canal elegido
  - [ ] Ningún dato personal en métricas, logs ni errores enviados a terceros

### M13-T06 · Cumplimiento legal y fiscal

- **Estado**: pendiente
- **Depende de**: —
- **Descripción**: alta como autónomo cuando la app esté completa (hasta entonces, las clínicas piloto usan WhatsApp con sus propias credenciales de Meta, M07-T07); contrato de encargo del tratamiento con cada clínica y lista de subencargados; registro de actividades de tratamiento; política de privacidad y condiciones del servicio; valoración de la EIPD con un experto; procedimiento de brechas (72 horas); verificación del negocio en Meta, Tech Provider y Embedded Signup.
- **Criterios de aceptación**:
  - [ ] Documentos legales revisados por un profesional
  - [ ] Una clínica conecta su número de WhatsApp con Embedded Signup (nuevo modo en M07-T07)

### M13-T07 · Puesta en marcha de la primera clínica

- **Estado**: pendiente
- **Depende de**: M13-T02, M13-T04, M13-T05, M13-T06, M03-T09, M03-T10, M04-T09, M06-T09, M06-T10, M00-T25, M00-T26
- **Descripción**: revisión final de la guía de uso (se escribe con cada tarea, `docs/guia/`), alta de la clínica, configuración (gabinetes, profesionales, catálogo, plantillas), formación y periodo de acompañamiento.
- **Criterios de aceptación**:
  - [ ] La clínica trabaja una semana completa con Dentasoft
  - [ ] Incidencias recogidas como issues en GitHub
  - [ ] Cerrados los issues #231, #241 y #295
  - [ ] La guía no tiene páginas pendientes, y una persona ajena al proyecto da de alta un paciente, le da una cita y la mueve solo con ella
  - [ ] Antes de empezar se ha comprobado si la clínica trabaja con DICOM; si es así, se ha revisado M05-T07 (aplazada)
