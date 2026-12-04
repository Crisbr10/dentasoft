# Servidor de casa: endurecimiento

El servidor de casa aloja el entorno de pruebas (M03). [`infra/servidor/endurecer.sh`](../../infra/servidor/endurecer.sh) lo deja con SSH solo con clave, sin `root`, con `ufw` abierto únicamente al puerto 22 desde la red local, `fail2ban` y actualizaciones automáticas de seguridad. Es idempotente: se puede ejecutar las veces que haga falta.

El script no contiene ningún host, dirección ni usuario: son parámetros (ADR 0006). En esta página, `<servidor>`, `<usuario>`, `<clave>` y `<red>` son los tuyos.

## Camino rápido

Desde tu equipo, dentro de la red local:

```powershell
# 1. La clave entra, sin contraseña como alternativa
ssh -i <clave> -o IdentitiesOnly=yes -o PreferredAuthentications=publickey <usuario>@<servidor> true

# 2. Copiar el script
scp -i <clave> -o IdentitiesOnly=yes infra/servidor/endurecer.sh <usuario>@<servidor>:endurecer.sh

# 3. Sesión A: ver qué cambiaría, sin tocar nada
ssh -t -i <clave> -o IdentitiesOnly=yes <usuario>@<servidor>
sudo bash endurecer.sh --usuario <usuario> --red-local <red>/24 --dry-run

# 4. Sesión A: aplicar. NO cierres esta sesión
sudo bash endurecer.sh --usuario <usuario> --red-local <red>/24

# 5. Sesión B: una terminal NUEVA, antes de 5 minutos
ssh -t -i <clave> -o IdentitiesOnly=yes <usuario>@<servidor>
sudo bash endurecer.sh --confirmar
```

Si la sesión B no entra, en la sesión A: `sudo bash endurecer.sh --revertir`. Si no haces nada, a los 5 minutos se deshace solo.

`--red-local` es la dirección en la que empieza tu red, con su prefijo. Tiene que ser una red privada (RFC 1918).

## Qué cambia

| Paso | Qué hace | Dónde |
| --- | --- | --- |
| Paquetes | Instala `ufw`, `fail2ban`, `python3-systemd`, `nftables` y `unattended-upgrades` si faltan | `apt` |
| Usuario | Añade `<usuario>` al grupo `docker` | `/etc/group` |
| Actualizaciones | Activa las actualizaciones automáticas, sin reinicio automático | `/etc/apt/apt.conf.d/99dentasoft-unattended-upgrades` |
| `fail2ban` | Activa el jail `sshd` leyendo el journal | `/etc/fail2ban/jail.d/dentasoft.local` |
| `ufw` | Regla de SSH para la red local, después denegar lo entrante, después activar | `/etc/ufw`, `/etc/default/ufw` |
| SSH | `PasswordAuthentication no`, `KbdInteractiveAuthentication no`, `PermitRootLogin no`, `PubkeyAuthentication yes` | `/etc/ssh/sshd_config.d/00-dentasoft.conf` |

Detalles que conviene saber:

- **`sshd_config` no se edita.** sshd se queda con el primer valor que lee de cada opción, y el prefijo `00-` hace que este fichero vaya antes que otros como `50-cloud-init.conf`. El script comprueba el valor efectivo con `sshd -T` antes de recargar.
- **sshd se recarga, no se reinicia**: las sesiones abiertas siguen.
- **Qué se actualiza solo** lo decide el fichero de Ubuntu `50unattended-upgrades`: por defecto, solo seguridad. Si un parche pide reiniciar, aparece `/var/run/reboot-required` y se reinicia a mano.
- **El grupo `docker` equivale a `root`** en ese servidor. Solo lo tiene el usuario de administración.
- **Reglas de `ufw` que ya existieran** no se borran: el script avisa y las quitas tú (`sudo ufw status numbered`, `sudo ufw delete <n>`).

## Comprobaciones previas

Si alguna falla, el script termina sin cambiar nada:

- Es Ubuntu 24.04.
- Lo lanza con `sudo` el propio `<usuario>`, que no es `root`.
- `<usuario>` tiene al menos una clave pública válida en `~/.ssh/authorized_keys`.
- sshd escucha solo en el puerto 22, que es el de la regla del cortafuegos.
- `--red-local` es una red privada y está escrita con su dirección de red. Un solo equipo se escribe con `/32`.
- La sesión SSH viene de dentro de `--red-local`.
- La sesión SSH entró con clave, no con contraseña. Si el journal no lo dice, el script avisa y sigue.
- Existe el grupo `docker`.

## Reversión automática

Los cambios de `ufw` y de SSH pueden dejarte fuera. Antes de hacerlos, el script guarda el estado anterior en `/var/lib/dentasoft-endurecer` y programa un temporizador de systemd que lo restaura a los 5 minutos (`--espera-reversion <segundos>` para otro plazo).

- **`--confirmar`** cancela el temporizador y deja los cambios. Solo vale desde una sesión abierta después de aplicarlos: una que ya estaba abierta, como la que los aplicó, no demuestra que un inicio de sesión nuevo funcione, y el script la rechaza. La sesión tiene que venir de `--red-local`. Desde la consola del servidor siempre vale.
- **Si la ejecución se corta antes de terminar los cambios de `ufw` y SSH** (por ejemplo, otro fichero de `sshd_config.d` fija esas opciones antes, o falla un comando), la reversión se ejecuta en el momento, sin esperar al temporizador.
- Confirma desde una sesión SSH normal. Dentro de `tmux` o `screen`, el script no puede saber cuándo se abrió la conexión y la rechaza.
- **`--revertir`** deshace los cambios de `ufw` y SSH en el momento.
- La reversión no toca los paquetes, el grupo `docker`, `fail2ban` ni las actualizaciones: ninguno puede dejarte fuera.
- Si el servidor se reinicia antes de confirmar, el temporizador se pierde. El script lo detecta en la siguiente ejecución y pide `--confirmar` o `--revertir`.

## Comprobar los criterios de M03-T01

Después de confirmar, el script en `--dry-run` debe terminar con `0 change(s) would be made, 0 warning(s)`. Si queda un aviso, es el de «Exposure»: un contenedor publicado en todas las interfaces (ver «Docker se salta `ufw`»). Además:

- [ ] No se trabaja como `root`: `sudo sshd -T | grep permitrootlogin` responde `permitrootlogin no`.
- [ ] Sin contraseñas: `sudo sshd -T | grep passwordauthentication` responde `passwordauthentication no`.
- [ ] Desde tu equipo, `ssh -o PubkeyAuthentication=no -o PreferredAuthentications=password <usuario>@<servidor>` responde `Permission denied (publickey)`. Pruébalo una sola vez: `fail2ban` cuenta los intentos.
- [ ] Solo el puerto 22 y solo para la red local: `sudo ufw status verbose` muestra `Default: deny (incoming)` y una única regla, `22/tcp ALLOW IN <red>/24`.
- [ ] `sudo fail2ban-client status sshd` muestra el jail.
- [ ] `id <usuario>` incluye `docker`.

## Docker se salta `ufw`

Docker publica los puertos de los contenedores con sus propias reglas, que van antes que las de `ufw`. Un contenedor con `ports: "8080:8080"` queda abierto a toda la red aunque `ufw` lo deniegue.

En este servidor los contenedores publican solo en `127.0.0.1` (`"127.0.0.1:8080:8080"`), y el acceso desde fuera llega por Tailscale (M03-T08); Cloudflare Tunnel (M03-T03) está aplazado. La única excepción es el proxy del [entorno de pruebas](entorno-de-pruebas.md), que publica el 443 en la dirección de la red de casa (M03-T02). El script avisa en el apartado «Exposure» si encuentra un contenedor publicado en todas las interfaces.

## Tailscale también se salta `ufw`

Si el servidor tiene Tailscale, su cadena `ts-input` va antes que las reglas de `ufw` y acepta todo lo que entra por la interfaz `tailscale0`. El puerto 22, y cualquier otro que escuche en todas las interfaces, queda accesible desde los equipos de la tailnet que permitan sus ACL, aunque `ufw` solo lo abra a la red local.

En este servidor es una excepción aceptada (M03-T01): Tailscale se usa para llegar a otros servicios y se queda. SSH sigue pidiendo clave, sin contraseñas ni `root`.

- Comprobarlo: `sudo iptables -S ts-input` muestra `-A ts-input -i tailscale0 -j ACCEPT`.
- Limitar qué equipos llegan al puerto 22: en las ACL de la tailnet.
- Cerrar todo lo entrante por Tailscale: `sudo tailscale set --shields-up=true`. Corta también el acceso a los demás servicios.

### El servidor reenvía tráfico de la tailnet

Desde M03-T08 el servidor es *subnet router* ([ADR 0022](../adr/0022-acceso-al-entorno-de-pruebas-por-tailscale.md)), además de *exit node*. Anuncia dos rutas `/32`: su dirección en la red de casa, para el [entorno de pruebas](entorno-de-pruebas.md#acceso-desde-fuera-de-casa-tailscale), y la del router, para su DNS.

- **Qué se alcanza por esas rutas lo deciden las reglas de acceso de la tailnet**, no `ufw`: solo el 443 del servidor y el 53 del router. El puerto 22 por la dirección de casa no está permitido desde la tailnet; por la dirección de Tailscale, sí. Un equipo de casa que acepte las rutas de subred pierde el SSH por la dirección de casa: [no debe aceptarlas](entorno-de-pruebas.md#en-casa-con-tailscale-conectado).
- **El reenvío IPv4 está fijado** en `/etc/sysctl.d/99-tailscale.conf`. No lo gestiona `endurecer.sh`.
- **`ufw` mantiene su política de reenvío en `DROP`.** El tráfico reenviado desde `tailscale0` pasa igualmente. Si hiciera falta abrir algo, se añade una regla concreta (`sudo ufw route allow in on tailscale0 out on <interfaz> to <dirección> port <puerto>`), nunca se cambia la política.
- Comprobar qué anuncia: `tailscale debug prefs | grep -A6 '"AdvertiseRoutes"'`. Comprobar qué acepta: `tailscale debug netmap`, en `PacketFilter`.

## Si te quedas fuera

1. Espera 5 minutos: la reversión automática restaura `ufw` y SSH. Si el servidor se reinició después de aplicar los cambios, no esperes: el temporizador se pierde con el reinicio, pasa al punto 2.
2. Si sigue sin entrar, usa el teclado y la pantalla del servidor: `sudo bash /var/lib/dentasoft-endurecer/endurecer.sh --revertir`.
3. Si ya habías confirmado, desde la consola: `sudo ufw disable` y `sudo rm /etc/ssh/sshd_config.d/00-dentasoft.conf && sudo systemctl reload ssh`.

## Pruebas

```powershell
bash infra/servidor/probar-endurecer.sh
```

Ejecuta el script de verdad en dos contenedores Ubuntu 24.04 desechables (un servidor con systemd y un cliente SSH) y comprueba los rechazos, que `--dry-run` no cambia nada, la reversión automática, el estado final y la idempotencia. Necesita Docker; el contenedor del servidor es privilegiado porque systemd y `ufw` lo requieren. La CI lo ejecuta, junto con `shellcheck`, en el job `server`.
