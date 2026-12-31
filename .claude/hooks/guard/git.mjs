// git and GitHub: losing work, main, forced pushes, merging and closing.
import { block, short, split } from './common.mjs';

export const GitRules = (Base) =>
  class extends Base {
    git({ args, dialect }) {
      let folder = this.state.cwd ?? this.start;
      let index = 0;
      while (args[index]?.text.startsWith('-')) {
        const { text } = args[index];
        const value = args[index + 1];
        if (text === '-c' && /^alias\./i.test(value?.text ?? ''))
          block('Define un alias de git', 'literal');
        if (text === '-C' && value) folder = this.absolute(value.text, dialect) ?? folder;
        index += /^(?:-C|-c|--git-dir|--work-tree|--namespace|--config-env)$/.test(text) ? 2 : 1;
      }
      const sub = args[index];
      if (!sub) return;
      if (sub.unknown) block('No se puede saber qué hace git', 'literal');
      const rest = args.slice(index + 1);
      const { options, values } = split(rest, ['-m', '--message']);
      const names = options.map(({ name }) => name);

      if (sub.text === 'reset' && names.some((name) => /^--h(?:ard?|a)?$/.test(name))) {
        block('Descarta todo el trabajo sin guardar', 'discard');
      }
      if (
        sub.text === 'clean' &&
        !names.some((name) => /^--dry/.test(name) || /^-[a-df-z]*n/i.test(name))
      ) {
        block('Borra ficheros que no están en Git', 'clean');
      }
      if (sub.text === 'rm' && !names.includes('--cached')) {
        const all = names.join(' ');
        if (/(?:^| )-\w*r/.test(all) && /(?:^| )(?:-\w*f|--force)/.test(all))
          this.deletable(values, dialect);
      }
      if (
        sub.text === 'worktree' &&
        values[0]?.text === 'remove' &&
        names.some((name) => /^(?:-f+|--f\w*)$/.test(name))
      ) {
        this.deletable(values.slice(1), dialect);
      }
      if (sub.text === 'switch' || sub.text === 'checkout') {
        const created = rest.findIndex((word) => /^-[cCbB]$/.test(word.text));
        const target = created >= 0 ? rest[created + 1]?.text : values[0]?.text;
        // A plain switch may fail, and the push then goes to the branch it was on.
        const before = this.branches(folder);
        // Only with "&&" is it sure that the new branch exists.
        const checkout = this.paths.checkout(folder);
        if (created >= 0) this.state.unsure ??= { checkout, before };
        const after = created >= 0 ? [target] : [...before, target];
        if (target) this.state.branches.set(checkout, after);
      }
      if (sub.text === 'push') this.push(rest, folder);
      if (sub.text === 'rebase') {
        const exec = rest.findIndex((word) => word.text === '-x' || word.text === '--exec');
        if (exec >= 0) this.text('bash', rest.slice(exec + 1, exec + 2));
      }
      if (sub.text === 'submodule' && values[0]?.text === 'foreach')
        this.text('bash', values.slice(1));
    }

    /** The branches the command may be on. */
    branches(folder) {
      return this.state.branches.get(this.paths.checkout(folder)) ?? [this.paths.branch(folder)];
    }

    /** A command that is not joined with "&&" also runs when the new branch was not created. */
    settleBranch({ and }) {
      const { unsure, branches } = this.state;
      if (!unsure || and) return;
      const { checkout, before } = unsure;
      branches.set(checkout, [...before, ...(branches.get(checkout) ?? [])]);
      this.state.unsure = null;
    }

    push(rest, folder) {
      const { options, values } = split(rest, [
        '-o',
        '--push-option',
        '--repo',
        '--receive-pack',
        '--exec',
      ]);
      for (const { name } of options) {
        if (/^--(?:fo|force.*)$/.test(name) || /^--forc?/.test(name) || short(name, 'f')) {
          block('Es un push forzado: borra commits ya publicados', 'force');
        }
        if (/^--(?:mi|al|br)/.test(name)) block('Sube todas las ramas, también main', 'main');
      }
      if (rest.some((word) => word.unknown)) {
        block('No se puede saber a qué rama sube. Escribe el nombre de la rama, o HEAD', 'main');
      }
      const refs = values.slice(1).map((word) => word.text);
      const deletes = options.some(({ name }) => /^--de/.test(name) || short(name, 'd'));
      if (refs.length === 0 && !deletes) refs.push('HEAD');
      for (const ref of refs) {
        if (ref.startsWith('+')) block('Es un push forzado: borra commits ya publicados', 'force');
        const target = ref.includes(':') ? ref.slice(ref.lastIndexOf(':') + 1) : ref;
        const here = target === 'HEAD' || target === '@' || target === '';
        const branches = here ? this.branches(folder) : [target];
        const toMain = branches.some((name) => name?.replace(/^(?:refs\/)?heads\//, '') === 'main');
        if (toMain || target.includes('*')) {
          block('Es un push a main', 'main');
        }
      }
    }

    gh({ args }) {
      const { values } = split(args, ['-R', '--repo']);
      const [group, action] = values.map((word) => word.text);
      if (values[0]?.unknown || (/^(?:pr|issue|repo)$/.test(group) && values[1]?.unknown)) {
        block('No se puede saber qué hace gh', 'literal');
      }
      if (group === 'pr' && action === 'merge') block('Fusiona un pull request', 'merge');
      if (group === 'issue' && /^(?:close|delete)$/.test(action))
        block('Cierra o borra un issue', 'close');
      if (group === 'repo' && /^(?:delete|archive)$/.test(action))
        block('Borra o archiva el repositorio', 'merge');
      if (group === 'api')
        this.ghApi(args.slice(args.findIndex((word) => word.text === 'api') + 1));
    }

    ghApi(args) {
      const fields = [];
      let method = null;
      let path = null;
      let body = false;
      for (let index = 0; index < args.length; index += 1) {
        const { text } = args[index];
        const next = args[index + 1]?.text ?? '';
        const joined =
          /^(--method|--field|--raw-field|--input)=(.*)$/s.exec(text) ??
          /^(-X|-f|-F)(.+)$/s.exec(text);
        const name = joined?.[1] ?? text;
        const value = joined?.[2] ?? next;
        if (/^(?:-X|--method)$/.test(name)) method = value.toUpperCase();
        else if (/^(?:-f|-F|--field|--raw-field)$/.test(name)) fields.push(value);
        else if (name === '--input') body = true;
        else if (
          /^(?:-H|--header|-q|--jq|-t|--template|--hostname|-p|--preview|--cache)$/.test(name)
        )
          void 0;
        else {
          if (!text.startsWith('-')) path ??= text;
          continue;
        }
        if (!joined) index += 1;
      }
      method ??= fields.length > 0 || body ? 'POST' : 'GET';
      if (method === 'GET' || !path) return;
      const hidden = body || fields.some((field) => /=@|\0/.test(field));
      if (path === 'graphql') {
        const query = fields.filter((field) => field.startsWith('query=')).join(' ');
        if (body || /^query=@|^query=\0/.test(query))
          block('No se ve qué cambia esa consulta', 'literal');
        if (
          /mergePullRequest|enablePullRequestAutoMerge|enqueuePullRequest|mergeBranch|updateRef|createCommitOnBranch/i.test(
            query,
          )
        ) {
          block('Fusiona o cambia una rama', 'merge');
        }
        if (/closeIssue|deleteIssue/i.test(query)) block('Cierra o borra un issue', 'close');
        return;
      }
      const target = path.replace(/[?#].*$/, '');
      if (/\/(?:pulls\/[^/]+\/merge|merges|merge-upstream)$/.test(target))
        block('Fusiona un pull request', 'merge');
      if (/\/issues\/[^/]+$/.test(target)) {
        if (fields.includes('state=closed')) block('Cierra un issue', 'close');
        if (hidden)
          block(
            'Puede cerrar un issue. Para cambiar su texto, usa «gh issue edit --body-file»',
            'close',
          );
      }
      if (/\/git\/refs\/heads\/main$/.test(target)) block('Cambia la rama main', 'main');
      if (/\/git\/refs\/heads\//.test(target) && (hidden || fields.includes('force=true')))
        block('Es un push forzado', 'force');
      if (/\/contents\//.test(target)) {
        const branch = fields.find((field) => field.startsWith('branch='))?.slice(7);
        if (hidden || !branch || branch === 'main') block('Escribe en la rama main', 'main');
      }
    }
  };
