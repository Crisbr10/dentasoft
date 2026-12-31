# Diseño de la Ayuda

Aprobado por Cristhian el 2026-12-29. Lo construye M00-T25. Las imágenes mandan en la estructura, y [`DESIGN.md`](../../DESIGN.md) en los colores, la letra, el espaciado y los componentes. Los textos de las imágenes son de ejemplo.

## Portada

![Portada de la Ayuda](diseno/portada.png)

- El buscador es lo principal: responde mientras se escribe, sin tildes ni mayúsculas, y encuentra también las palabras de `buscar`. Ctrl+K lo abre desde cualquier página de la Ayuda.
- Debajo, lo más buscado, el recorrido «Pon en marcha tu clínica» y los apartados con sus guías principales.
- Lo que se propone primero depende del rol: a recepción, citas y pacientes; a la administración, la configuración. Sin sesión se ve la portada general. «Plataforma» solo se destaca en la portada a `PLATFORM_ADMIN`, pero no es secreta: sale en el menú y en el buscador de todos, porque la guía no tiene datos de la clínica.

## Página

![Una página de la Ayuda](diseno/pagina.png)

- Tres columnas: todas las guías a la izquierda, la guía en el centro y «En esta página» a la derecha. En una pantalla estrecha, la izquierda pasa a un menú y la derecha se quita.
- Orden fijo: para qué sirve, quién puede hacerlo, pasos con captura, avisos, «Si algo no sale», y anterior y siguiente.
- En la captura se marca lo que hay que pulsar. El texto del paso lo dice también: la marca nunca es la única pista.
- «Conviene saber» es información, no un aviso de peligro. Su texto va en el color normal (`--ds-color-text`), y el azul queda solo para el icono y el fondo. Es así solo en la guía: los demás avisos de la aplicación llevan el texto en el color de su estado.
- **«¿Te ha servido esta guía?» no se hace**: habría que guardar las respuestas, y sin clínicas todavía no aporta nada.

## Ayuda al lado de la pantalla

![La ayuda abierta junto a la agenda](diseno/panel.png)

- El botón «Ayuda» de la barra superior abre un panel con la guía de la pantalla en la que se está. No navega: lo escrito sigue en su sitio.
- Muestra los pasos sin capturas, las guías relacionadas y un enlace a la guía completa, que se abre en otra pestaña.
- Con sitio (desde 1024 px) va al lado y la pantalla se sigue usando. En una tablet en vertical va encima, con el fondo atenuado, y en un móvil la ocupa entera. Al girar la tablet pasa de una forma a otra sin perder nada.
- Si la pantalla no tiene guía principal, lo dice y ofrece buscar en toda la Ayuda.
- «Reintentar» nunca recarga la página. Si no sirve porque hay una versión nueva, lo explica, pide guardar antes de recargar y ofrece la guía completa en otra pestaña.
- Con el teclado: el foco entra en el panel al abrirlo, Escape lo cierra y el foco vuelve al botón.
