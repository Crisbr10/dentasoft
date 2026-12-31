// What the rules share: the messages, and how the options of a command are read.
import { makeWord } from './shell.mjs';

export const E2E_PROJECT = 'dentasoft-e2e';

const BY_HAND = 'Si hace falta, pídele a Cristhian que lo ejecute en su terminal.';
const INSTEAD = {
  delete:
    'Borra solo carpetas generadas (backend/target, frontend/dist, .angular, coverage, generated, resultados de e2e) o dentro de %TEMP%\\claude, con la ruta escrita entera. ' +
    BY_HAND,
  secret:
    'No leas ni copies .ssh ni los .env. Mira infra/.env.example, o usa un script que los lea sin mostrarlos (scripts/run-backend.ps1).',
  mount:
    'Móntalo en solo lectura (:ro) con un volumen propio para node_modules, copia los ficheros con «docker build», o usa «bash infra/e2e/stack.sh».',
  install:
    'Instala desde Windows, con «pnpm install» en frontend/. Los contenedores usan su propio node_modules.',
  volumes: `Solo se borran los de la pila ${E2E_PROJECT}: «bash infra/e2e/stack.sh down». ${BY_HAND}`,
  discard: `Guarda los cambios con «git stash» o deshaz ficheros concretos con «git restore <fichero>». ${BY_HAND}`,
  clean: 'Mira qué borraría con «git clean -nd» y borra los ficheros por su nombre.',
  main: 'Sube la rama de la tarea por su nombre («git push -u origin feature/…»), o une la creación de la rama y el push con «&&», y abre un pull request. A main solo llega lo que fusiona Cristhian.',
  force:
    'Añade commits nuevos y haz un push normal. Si hay que reescribir la rama, lo decide y lo ejecuta Cristhian.',
  merge: 'Deja el pull request listo con «gh pr ready» y avisa. Lo fusiona Cristhian.',
  close: 'Pon «Closes #N» en la descripción del pull request: el issue se cierra al fusionarlo.',
  config:
    'Usa «docker compose config --quiet» (o --services, --images): no muestra los valores del .env.',
  protection:
    'Se cambia a propósito y en un pull request dedicado, con las herramientas Edit y Write, que piden confirmación a Cristhian.',
  literal: 'Escribe el comando sin variables ni sustituciones, para que se vea qué hace.',
  script:
    'Escribe los comandos directamente, o añade el script a Git («git add») después de revisarlo.',
};

export class Blocked extends Error {
  constructor(reason, instead) {
    super(`${reason}. ${INSTEAD[instead]}`);
  }
}

export const block = (reason, instead) => {
  throw new Blocked(reason, instead);
};

export const set = (text) => new Set(text.split(' '));

/** The options and the positional arguments of a list of words. */
export function split(words, withValue = []) {
  const options = [];
  const values = [];
  for (let index = 0; index < words.length; index += 1) {
    const word = words[index];
    const text = word.text;
    if (text === '--') {
      values.push(...words.slice(index + 1));
      break;
    }
    if (!text.startsWith('-') || text === '-') values.push(word);
    else if (text.startsWith('--') && text.includes('=')) {
      const [name] = text.split('=', 1);
      options.push({ name, value: makeWord(text.slice(name.length + 1)) });
    } else if (withValue.includes(text)) {
      options.push({ name: text, value: words[index + 1] ?? null });
      index += 1;
    } else options.push({ name: text, value: null });
  }
  return { options, values, has: (...names) => options.some(({ name }) => names.includes(name)) };
}

/** Whether a group of short options (-rf) has `letter`. */
export const short = (name, letter) => /^-[a-z]+$/i.test(name) && name.includes(letter);
