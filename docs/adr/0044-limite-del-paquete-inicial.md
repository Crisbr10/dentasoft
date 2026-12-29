# 0044 — Límite del paquete inicial del frontend

Fecha: 2026-12-29 · Estado: aceptada

## Contexto

El paquete inicial es lo que el navegador descarga antes de mostrar nada. `angular.json` avisaba desde 500 kB, el valor con el que se creó el proyecto, y fallaba en 1 MB. El aviso salía en todos los builds, así que ya no avisaba de nada, y el paquete había llegado a 994 kB sin que nadie decidiera qué entraba (#231).

Al medirlo, unos 93 kB eran el calendario de Angular Material, que entraba porque `app.config.ts` llamaba a `provideDates()`.

## Decisión

**1. `provideDates()` va en cada componente con calendario**, no en la aplicación. El calendario se descarga con la primera pantalla que lo usa.

| Tamaño (en bruto / comprimido) | Antes | Después |
| --- | --- | --- |
| Paquete inicial, con los estilos | 994,31 / 209,11 kB | 900,92 / 194,94 kB |
| JavaScript hasta ver el inicio | 987,5 / 209,9 kB | 894,1 / 195,8 kB |
| JavaScript hasta ver la ficha de paciente | 1298,0 / 284,1 kB | 1298,7 / 287,5 kB |
| JavaScript hasta ver la agenda | 1224,0 / 273,0 kB | 1224,6 / 276,4 kB |

**2. El límite sigue de cerca a la medida**: aviso en 920 kB y error en 940 kB, unos 20 y 40 kB por encima.

**3. El límite solo se sube midiendo antes qué ha entrado** (`pnpm exec ng build --stats-json`) y explicándolo en el PR. Lo primero es ver si lo nuevo puede cargarse con su pantalla. Si el paquete baja, el límite baja con él.

### Por qué no 500 kB

Sin el marco (barra superior y menú lateral), sin el buscador y sin los campos de formulario, el paquete inicial sigue en **582 kB** (142 kB comprimido). Es casi todo Angular, el router y el inicio de sesión (`angular-auth-oidc-client`), que hacen falta antes de mostrar nada. Bajar de ahí exige cambiar de librerías.

## Consecuencias

- El build termina sin el aviso del paquete inicial, así que, si vuelve a salir, significa algo.
- Una tarea que añada más de unos 40 kB al arranque rompe la CI y obliga a mirarlo.
- La ficha de paciente y la agenda descargan 3,4 kB comprimidos más si son lo primero que se abre: el mismo código, repartido en un fichero más, se comprime peor.
- Un componente con calendario sin `provideDates()` fallaría al abrirse. `design-rules.test.mjs` lo detecta antes.

## Alternativas descartadas

Medidas con prototipos. Las cifras del paquete inicial son acumuladas: cada fila incluye las anteriores, salvo la última, que parte de la segunda.

| Alternativa | Paquete inicial (en bruto / comprimido) | Motivo |
| --- | --- | --- |
| Cargar aparte el buscador de pacientes | 879 / 191 kB | Obliga a tener dos buscadores y a cambiar uno por otro mientras se escribe |
| Además, sacar de `theme.ts` las opciones de `form-field` | 771 / 174 kB | Toca 34 ficheros. Con el buscador, que se descarga justo después, el inicio solo baja a 203 kB comprimidos, y la ficha de paciente sube a 295 kB |
| Además, cargar aparte los menús de la barra | 749 / 171 kB | Sus botones aparecerían tarde |
| Además, quitar los tooltips del marco | 679 / 157 kB | Se pierde una ayuda, sobre todo con el menú lateral plegado |
| Cargar aparte el marco entero | 582 / 142 kB | Se descarga lo mismo en más pasos, y el límite dejaría de vigilar el marco |

- **`provideDates()` en las rutas**: los textos del calendario salen en inglés, porque `MatDatepickerModule` trae los suyos y tapan los de la ruta. Además, un diálogo no ve lo que da la ruta y falla al abrirse.
- **Subir el límite sin más**: el paquete seguiría creciendo sin que nadie lo decida.
