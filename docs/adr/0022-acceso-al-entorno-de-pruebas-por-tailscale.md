# 0022 — Acceso al entorno de pruebas desde fuera de casa por Tailscale, no por Cloudflare Tunnel

Fecha: 2026-12-04 · Estado: aceptada

## Contexto

El entorno de pruebas solo se alcanzaba desde la red de casa (ADR 0021): el proxy publica el 443 en la dirección del servidor en esa red y los tres nombres los resuelve el DNS del router. El plan preveía abrirlo con Cloudflare Tunnel y Access (M03-T03).

- **Quien prueba hoy es una sola persona, con sus propios dispositivos.** Ninguna clínica externa entra todavía.
- **El servidor ya está en una tailnet** y se usa por ella (M03-T01). También es *exit node*.
- **Tailscale se salta `ufw`**: lo que entra por `tailscale0` se acepta antes que las reglas del cortafuegos. Lo que se puede alcanzar lo deciden las reglas de acceso de la tailnet.

Había que decidir cómo llegar al entorno desde fuera de casa sin abrir puertos en el router y sin tocar el Compose ni el proxy.

## Decisión

- **Se aplaza Cloudflare Tunnel (M03-T03)** hasta que una clínica externa tenga que entrar con un navegador, sin Tailscale en su equipo.
- **El servidor hace de *subnet router*** y anuncia solo dos rutas `/32`: su dirección en la red de casa y la del router. No se anuncia la red de casa.
- **Los nombres se resuelven con *split DNS***: en el panel de Tailscale, el dominio de los tres nombres se envía al DNS del router. Por eso hace falta la segunda ruta: un servidor DNS privado solo se alcanza por una ruta de subred.
- **Las reglas de acceso de la tailnet lo limitan**: de la dirección del servidor en la red de casa, solo el 443 por TCP; del router, solo el 53 por TCP y UDP. La política lleva pruebas (`tests`) que fallan si otro puerto queda permitido.
- **El anuncio de rutas conserva el *exit node***: `--advertise-exit-node` y `--advertise-routes` se pasan juntos.
- **El reenvío IPv4 queda fijado** en `/etc/sysctl.d/99-tailscale.conf`. Antes solo lo activaba Docker al arrancar. El de IPv6 sigue apagado: no se anuncia ninguna ruta IPv6.
- **El Compose y el proxy no cambian.** El proxy sigue publicando solo en la dirección de la red de casa: mismos nombres, mismo certificado y mismas URL dentro y fuera.

## Consecuencias

- Desde fuera de casa se usa el entorno igual que dentro, con Tailscale conectado y la autoridad de Caddy importada en el dispositivo.
- La política de la tailnet no está en el repositorio: vive en el panel de Tailscale. La documentación solo lleva un ejemplo sin datos personales.
- **En casa, con Tailscale conectado, las dos direcciones van por la tailnet**, porque una ruta `/32` gana a la de la red local. Tiene tres efectos, descritos en [`docs/operaciones/entorno-de-pruebas.md`](../operaciones/entorno-de-pruebas.md#en-casa-con-tailscale-conectado):
  - El SSH al servidor por su dirección de casa deja de responder: se entra por su dirección de la tailnet.
  - La página de administración del router no se abre.
  - Si el DNS del equipo es el router, todas sus consultas pasan por el servidor. Con el servidor apagado, ese equipo se queda sin DNS hasta que desconecte Tailscale o deje de aceptar subredes.
- Por eso **los dispositivos que están siempre en casa no aceptan las rutas de subred**, y el móvil, en casa, desconecta Tailscale o sus subredes. Es un paso manual en cada dispositivo.
- No hizo falta ninguna regla de `ufw`: con su política de reenvío en `DROP`, el tráfico reenviado desde `tailscale0` pasa igualmente. Si un día el 53 del router dejara de responder, se añade una regla concreta y no se cambia la política general.
- Sigue sin haber una URL pública. Los webhooks de WhatsApp y Resend (M07) la necesitan: M03-T03, u otra forma de exponer solo los webhooks, tendrá que estar hecha antes.
- Añadir un probador es añadir su dispositivo a la tailnet y a las reglas de acceso. Para alguien de fuera no sirve: es el caso que cubre M03-T03.

## Alternativas descartadas

- **Cloudflare Tunnel y Access ahora**: exige un dominio público, certificados nuevos y cambiar quién termina el TLS y qué direcciones son de confianza, para un entorno que usa una sola persona.
- **Anunciar toda la red de casa**: todos los equipos de casa quedarían alcanzables por la tailnet, protegidos solo por las reglas de acceso.
- **Anunciar solo la dirección del servidor**: los nombres no resolverían desde fuera, porque el DNS del router no sería alcanzable.
- **Publicar el proxy también en la dirección de Tailscale**: cambia el Compose y obliga a resolver los nombres a otra dirección fuera de casa, con otro DNS.
- **Tailscale Funnel**: publica el servicio en Internet bajo un nombre de la tailnet. Los nombres y el certificado del entorno dejarían de valer.
- **Abrir el 443 en el router**: expone el servidor de casa a Internet.
