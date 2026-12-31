// Docker: mounting the project with write access, and deleting volumes.
import { existsSync, readFileSync } from 'node:fs';
import { dirname } from 'node:path';
import { E2E_PROJECT, block, short, split } from './common.mjs';
import { UNKNOWN } from './shell.mjs';

export const DockerRules = (Base) =>
  class extends Base {
    docker(context) {
      const { args, dialect } = context;
      let index = 0;
      while (args[index]?.text.startsWith('-')) {
        index += /^(?:-c|--context|-H|--host|-l|--log-level|--config)$/.test(args[index].text)
          ? 2
          : 1;
      }
      const sub = args[index];
      const rest = args.slice(index + 1);
      if (sub?.unknown) block('No se puede saber qué hace Docker', 'literal');
      if (sub?.text === 'compose') return this.compose({ ...context, args: rest });
      const action = rest.find((word) => !word.text.startsWith('-'));
      if (action?.text === 'prune') {
        const e2e = rest.some((word) =>
          word.text.endsWith(`label=com.docker.compose.project=${E2E_PROJECT}`),
        );
        if (!e2e) block('«prune» borra datos de Docker que no son de esta tarea', 'volumes');
      }
      if (sub?.text === 'volume' && /^(?:rm|remove)$/.test(action?.text ?? '')) {
        const names = split(rest).values.slice(1);
        if (
          names.length === 0 ||
          !names.every((word) => !word.unknown && word.text.startsWith(`${E2E_PROJECT}_`))
        ) {
          block('Borra un volumen de Docker, con sus datos', 'volumes');
        }
      }
      const create = /^(?:run|create)$/;
      if (create.test(sub?.text ?? '')) this.mounts(rest, dialect);
      if (sub?.text === 'container' && create.test(action?.text ?? '')) this.mounts(rest, dialect);
      if (sub?.text === 'cp') {
        const target = split(rest).values.at(-1);
        const path =
          target && !/^[^\\/.][^\\/]+:/.test(target.text) && this.absolute(target.text, dialect);
        if (
          path &&
          /[\\/]node_modules(?:[\\/]|$)/.test(`${rest.map((w) => w.text).join('/')}/`) &&
          this.paths.exposesProject(path)
        ) {
          block('Copia el node_modules de un contenedor sobre el de Windows', 'install');
        }
      }
      return undefined;
    }

    compose({ args, dialect }) {
      const withValue = [
        '-f',
        '--file',
        '-p',
        '--project-name',
        '--profile',
        '--env-file',
        '--project-directory',
        '--parallel',
        '--ansi',
        '--progress',
      ];
      let index = 0;
      const globals = [];
      while (args[index]?.text.startsWith('-')) {
        const { text } = args[index];
        const long = /^(--[\w-]+)=(.*)$/s.exec(text);
        if (long) globals.push({ name: long[1], value: long[2] });
        else if (withValue.includes(text))
          globals.push({ name: text, value: args[index + 1]?.text ?? '' });
        index += !long && withValue.includes(text) ? 2 : 1;
      }
      const sub = args[index];
      const rest = args.slice(index + 1);
      if (sub?.unknown) block('No se puede saber qué hace Docker', 'literal');
      const e2e = globals.some(
        ({ name, value }) => /^(?:-p|--project-name)$/.test(name) && value === E2E_PROJECT,
      );
      if (sub?.text === 'down' && !e2e) {
        const removes = rest.some(
          ({ text }) => (/^--v/.test(text) && !text.endsWith('=false')) || short(text, 'v'),
        );
        if (removes) block('Borra los volúmenes de la pila, con la base de datos', 'volumes');
        if (rest.some((word) => word.unknown))
          block('No se puede saber si borra los volúmenes', 'volumes');
      }
      if (/^(?:config|convert)$/.test(sub?.text ?? '')) {
        const safe =
          /^(?:-q|--quiet|--services|--images|--volumes|--networks|--profiles|--hash.*|--no-interpolate|--help)$/;
        if (!rest.some((word) => safe.test(word.text)))
          block('Muestra los valores del .env', 'config');
      }
      if (sub?.text === 'run') this.mounts(rest, dialect);
      if (/^(?:up|run|create|start|restart|watch)$/.test(sub?.text ?? '')) {
        this.composeFiles(
          globals.filter(({ name }) => /^(?:-f|--file)$/.test(name)),
          dialect,
        );
      }
    }

    composeFiles(files, dialect) {
      const names = files.map(({ value }) => value);
      const defaults = ['compose.yaml', 'compose.yml', 'docker-compose.yml', 'docker-compose.yaml'];
      for (const name of names.length > 0 ? names : defaults) {
        if (name === '-') block('No se ve qué monta ese fichero de Compose', 'mount');
        const path = this.absolute(name, dialect);
        const written = path && this.state.files.get(path);
        if (!path || written === UNKNOWN)
          block('No se ve qué monta ese fichero de Compose', 'mount');
        if (written === undefined && !existsSync(path)) continue;
        const text = written ?? readFileSync(path, 'utf8');
        const folder = dirname(path);
        const shorts = [
          ...text.matchAll(/^\s*-\s*["']?([^\s"'#]+:[^\s"']*)["']?\s*(?:#.*)?$/gm),
        ].map(([, spec]) => spec);
        const longs =
          /\btype:\s*["']?bind/.test(text) && !/\bread_only:\s*true/.test(text)
            ? [...text.matchAll(/\bsource:\s*["']?([^\s"'#]+)/g)].map(
                ([, source]) => `${source}:/x`,
              )
            : [];
        const exposes = [...shorts, ...longs].some((spec) =>
          this.mountsProject(spec, 'cmd', folder),
        );
        if (exposes && (written !== undefined || !this.isTracked(path))) {
          block(`${name} monta el repositorio con escritura`, 'mount');
        }
      }
    }

    mounts(args, dialect) {
      args.forEach((word, index) => {
        const { text } = word;
        const next = args[index + 1]?.text ?? '';
        const volume = /^(?:--volume|-\w*v)$/.test(text)
          ? next
          : /^(?:--volume=|-v=?)(.+)$/s.exec(text)?.[1];
        const mount = text === '--mount' ? next : /^--mount=(.+)$/s.exec(text)?.[1];
        if (volume && this.mountsProject(volume, dialect, this.state.cwd)) {
          block('Monta el repositorio con escritura en un contenedor', 'mount');
        }
        if (mount) {
          const parts = mount.split(',').map((part) => part.split(/=(.*)/s));
          const value = (...names) => parts.find(([name]) => names.includes(name));
          const readOnly = value('readonly', 'ro');
          const source = value('source', 'src')?.[1];
          const isBind = value('type')?.[1] === 'bind';
          if (
            isBind &&
            source &&
            !(readOnly && readOnly[1] !== 'false') &&
            this.mountsProject(`${source}:/x`, dialect, this.state.cwd)
          ) {
            block('Monta el repositorio con escritura en un contenedor', 'mount');
          }
        }
      });
    }

    /** `source:target[:options]`, where the source may start with a Windows drive. */
    mountsProject(spec, dialect, cwd) {
      const match = /^([a-z]:[\\/][^:]*|[^:]+):([^:]+)(?::([^:]*))?$/i.exec(spec);
      if (!match) return false;
      const [, source, , options = ''] = match;
      if (options.split(',').some((option) => option === 'ro' || option === 'readonly'))
        return false;
      if (!/[\\/~\0$]|^\.{1,2}$/.test(source)) return false;
      const path = source.includes('$')
        ? null
        : this.paths.absolute(source.replace(/^\/\//, '/'), { ...this.state, cwd, dialect });
      if (!path) return !this.state.remote;
      return this.paths.exposesProject(path);
    }
  };
