// What Claude cannot do on this computer, and what to do instead. The messages are read by
// Claude and by Cristhian, so they are in Spanish. The list is in AGENTS.md, «Protección del
// equipo»; every rule has its cases in ../guard.test.mjs.
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync, statSync } from 'node:fs';
import { basename, dirname } from 'node:path';
import { Blocked, block, set, short, split } from './common.mjs';
import { DockerRules } from './docker.mjs';
import { GitRules } from './git.mjs';
import { UNKNOWN, UnreadableCommand, listItems, makeWord, parseShell } from './shell.mjs';
import { Paths, expandBraces, globPattern, isSecret, real } from './paths.mjs';

export { Blocked };

const MAX_DEPTH = 8;

const PRINTERS = set(
  'echo printf write-output write-host write-warning write-error write-verbose :',
);
const LISTERS = set(
  'ls dir ll get-childitem gci test [ [[ test-path stat get-item gi du basename dirname split-path',
);
const SEARCHERS = set('grep egrep fgrep rg findstr select-string sls ack ag');
const SCRIPTED = set('sed awk gawk jq');
const READERS = set(
  'cat head tail less more wc diff cmp file sort uniq cut nl tac od xxd sha256sum md5sum get-content gc type get-filehash node cd set-location sl pushd push-location code prettier eslint shellcheck',
);
// The short options with which a reader writes a file.
const WRITE_OPTIONS = { sort: /^-[a-zA-Z]*o/, eslint: /^-o/, prettier: /^-w$/ };
const DELETERS = set('rm rmdir rd ri del erase remove-item rimraf del-cli');
const INTERPRETERS = set('node nodejs python python3 py perl ruby deno bun tsx');
const SHELLS = set('bash sh zsh dash ksh');
const PACKAGE_MANAGERS = set('pnpm npm yarn bun npx pnpx bunx corepack');
const WRAPPERS = set(
  'sudo command builtin exec nohup time env timeout nice winpty stdbuf setsid busybox',
);
const WRAPPER_VALUES = {
  env: ['-u', '--unset', '-C', '--chdir'],
  timeout: ['-s', '--signal', '-k', '--kill-after'],
  sudo: [
    '-u',
    '--user',
    '-g',
    '--group',
    '-h',
    '--host',
    '-p',
    '--prompt',
    '-C',
    '-D',
    '--chdir',
    '-r',
    '-t',
  ],
  nice: ['-n', '--adjustment'],
  stdbuf: ['-i', '-o', '-e', '--input', '--output', '--error'],
  exec: ['-a'],
  time: ['-f', '--format', '-o', '--output'],
};
// The same, after other letters in the same group: `-iu NAME`.
const GROUPED_VALUES = { env: /^-[i0v]+[uC]$/, sudo: /^-[AbEHiknPSs]+[ugChDprtTU]$/ };
const CHANGES_FOLDER = {
  env: /^(?:-[i0v]*C|--chdir(?:=|$))(.*)$/s,
  sudo: /^(?:-[AbEHiknPSs]*D|--chdir(?:=|$))(.*)$/s,
};
// The parameters of Copy-Item that take a value, without the ones that name a place.
const COPY_VALUES =
  /^-(?:fil|inc|exc|cred|erroraction|ea$|warninga|wa$|informationa|infa$|progressa|proga$|errorv|ev$|warningv|wv$|informationv|iv$|outv|ov$|outb|ob$|pipelinev|pv$|fromse|tose)/i;
const RESERVED = set('if then elif else fi do done while until { } ! esac coproc');
const PS_RESERVED = set('else do try finally return throw begin process end exit');
const PS_BLOCKS = set(
  'if elseif while foreach for switch catch until function filter param trap class enum using',
);

// The programs that read or copy the files whose names PowerShell sends them.
const PIPED_READERS = set(
  'get-content gc cat type select-string sls copy-item cpi cp copy move-item mi mv move import-csv foreach-object foreach %',
);

/** With the options of `find`, a pattern in quotes is still a pattern. */
function namesSecret(word) {
  const wildcards = word.brace || /[*?[]/.test(word.text) ? 'dot' : null;
  const texts = word.brace ? expandBraces(word.text) : [word.text];
  return texts.some((text) => isSecret(text, { wildcards }));
}

/** What `xargs` runs, after its own options. */
function xargsProgram(args) {
  const withValue = ['-n', '-P', '-I', '-L', '-d', '-s', '-a', '-E'];
  let index = 0;
  while (args[index]?.text.startsWith('-')) index += withValue.includes(args[index].text) ? 2 : 1;
  return args.slice(index);
}

/** Where a copy writes, and what it copies. */
function copyPlaces(name, args, dialect) {
  const values = [];
  let target = null;
  for (let index = 0; index < args.length; index += 1) {
    const { text } = args[index];
    const next = args[index + 1];
    if (dialect === 'powershell' && /^-[a-z]/i.test(text)) {
      const [, option, value] = /^(-\w+):?(.*)$/s.exec(text);
      const word = value ? makeWord(value) : next;
      const place = /^-d(?:es\w*)?$/i.test(option);
      const source = /^-(?:pa(?!ss)|l|psp)/i.test(option);
      if (place && word) target = word;
      if (source && word) values.push(word);
      if (!value && (place || source || COPY_VALUES.test(option))) index += 1;
    } else if (/^-/.test(text) && text !== '-') {
      const [, value] = /^(?:-[a-zA-Z]*?t|--target-directory(?:=|$))(.*)$/s.exec(text) ?? [];
      if (value !== undefined) target = value ? makeWord(value) : next;
      if (value === '' || /^(?:-[a-zA-Z]*S|-[mog]|--suffix|--mode|--owner|--group)$/.test(text))
        index += 1;
    } else if (!/^x?copy$/.test(name) || !/^\/[a-z-]+(?::.*)?$/i.test(text))
      values.push(args[index]);
  }
  return { target: target ?? values.pop(), values };
}

export class Guard extends GitRules(DockerRules(Object)) {
  constructor({ root, cwd, env = process.env, paths = new Paths(root) }) {
    super();
    this.paths = paths;
    this.start = cwd;
    const vars = new Map([
      ['HOME', [paths.home]],
      ['USERPROFILE', [paths.home]],
      ['TEMP', [paths.temp]],
      ['TMP', [paths.temp]],
      ['CLAUDE_PROJECT_DIR', [paths.root]],
    ]);
    if (env.LOCALAPPDATA) vars.set('LOCALAPPDATA', [env.LOCALAPPDATA]);
    for (const [name, value] of [...vars]) vars.set(`env:${name.toLowerCase()}`, value);
    vars.set('home', [paths.home]);
    this.state = {
      vars,
      root: paths.root,
      files: new Map(),
      depth: 0,
      branches: new Map(),
      unsure: null,
      and: false,
      group: false,
      listed: null,
      block: null,
      wsl: false,
      remote: false,
      read: (path) => this.smallFile(path),
      get cwd() {
        return this.current;
      },
      set cwd(value) {
        this.current = value;
        this.vars.set('PWD', value ? [value] : null);
        this.vars.set('pwd', value ? [value] : null);
      },
    };
    this.state.cwd = cwd;
  }

  /** Throws Blocked when the call cannot run. */
  check(tool, input) {
    if (tool === 'Bash' || tool === 'Monitor') {
      if (input.command !== undefined) this.source('bash', input.command);
    } else if (tool === 'PowerShell') this.source('powershell', input.command);
    else this.fileTool(tool, input);
  }

  source(dialect, text) {
    if (typeof text !== 'string') throw new TypeError('the command is not a text');
    if (this.state.depth >= MAX_DEPTH)
      block('Hay demasiados comandos unos dentro de otros', 'literal');
    const { and } = this.state;
    this.state.depth += 1;
    try {
      parseShell(dialect, text, this.state, (command) => this.command(command));
    } catch (error) {
      if (!(error instanceof UnreadableCommand)) throw error;
      block(`No se entiende el comando (${error.message})`, 'literal');
    } finally {
      this.state.depth -= 1;
      this.state.and = and;
    }
  }

  absolute(text, dialect) {
    return this.paths.absolute(text, { ...this.state, cwd: this.state.cwd, dialect });
  }

  /** What `$(cat file)` gives, so that `eval "$(cat file)"` can be checked. */
  smallFile(text) {
    const path = this.absolute(text, 'bash');
    if (!path || isSecret(path)) return null;
    const written = this.state.files.get(path);
    if (written !== undefined) return written === UNKNOWN ? null : written;
    try {
      return statSync(path).size < 65_536 ? readFileSync(path, 'utf8').trimEnd() : null;
    } catch {
      return null;
    }
  }

  fileTool(tool, input) {
    const path = input.file_path ?? input.notebook_path ?? input.path;
    if (path !== undefined) {
      const absolute = this.absolute(path, 'powershell');
      if (isSecret(path) || (absolute && isSecret(real(absolute)))) {
        block('Ese fichero puede tener claves', 'secret');
      }
      // Edit and Write on the hook itself are not here: the "ask" rules of settings.json have
      // Cristhian confirm them. A hook cannot: with bypassPermissions its "ask" is ignored.
    }
    if (tool === 'Grep' && input.output_mode === 'content' && input.glob) {
      const globs = expandBraces(input.glob).flatMap((glob) => glob.split(/[\s,]+/));
      const names = globs
        .filter((glob) => !glob.startsWith('!'))
        .map((glob) => glob.split('/').pop());
      // "*" alone also matches .env, and the search then ignores .gitignore.
      if (names.some((name) => isSecret(name, { wildcards: 'all' }))) {
        block('Esa búsqueda leería los .env', 'secret');
      }
    }
    if (tool === 'Glob' && isSecret((input.pattern ?? '').replace(/\.env[^\\/]*$/i, ''))) {
      block('Esa carpeta tiene claves', 'secret');
    }
  }

  // ---------------------------------------------------------------- one simple command

  command(command) {
    const { dialect } = command;
    let words = [...command.words];
    this.redirects(command, words);
    this.settleBranch(command);

    for (;;) {
      const [first] = words;
      if (!first) return;
      const text = first.text;
      if (dialect === 'powershell') {
        if (command.expression) return this.expression(command);
        const name = text.toLowerCase();
        if (command.call || first.quoted) break;
        if (PS_BLOCKS.has(name)) return;
        if (!PS_RESERVED.has(name)) break;
        words = words.slice(1);
        if (words[0]?.variable || words[0]?.quoted) return this.expression({ ...command, words });
        continue;
      }
      if (dialect === 'cmd') {
        if (!/^(?:if|for|else|call|do|in|exist|not|errorlevel)$/i.test(text)) break;
        words = words.slice(1);
        continue;
      }
      const assignment = /^([A-Za-z_]\w*)(\+?)=/.exec(text);
      if (assignment) {
        if (words.every((word) => /^[A-Za-z_]\w*\+?=/.test(word.text)))
          words.forEach((w) => this.assign(w));
        else if (words.length === 1) this.assign(first);
        words = words.slice(1);
        continue;
      }
      if (first.quoted || !RESERVED.has(text)) {
        if (first.quoted) break;
        if (text === 'for' || text === 'select') {
          this.noSecrets(words.slice(3));
          if (words[1]) this.state.vars.set(words[1].text, null);
          return;
        }
        if (text === 'case') return;
        if (text === 'function') {
          words = words.slice(2);
          continue;
        }
        break;
      }
      words = words.slice(1);
    }
    this.program({ ...command, words });
  }

  assign(word) {
    const [, name, plus] = /^([A-Za-z_]\w*)(\+?)=/.exec(word.text);
    const value = word.text.slice(name.length + plus.length + 1);
    const before = this.state.vars.get(name);
    // Two different values: which one is in force may depend on a condition.
    const unclear =
      plus || word.unknown || before === null || (before && before.join(' ') !== value);
    this.state.vars.set(name, unclear ? null : [value]);
  }

  redirects({ redirects, dialect }, words) {
    for (const { operator, word } of redirects) {
      if (!word || operator === '<<<' || operator === '<<') continue;
      if (/&$/.test(operator) && /^(?:\d+|-)$/.test(word.text)) continue;
      if (isSecret(word.text, { wildcards: word.glob ? 'dot' : null }))
        block('Ese fichero puede tener claves', 'secret');
      const place = this.absolute(word.text, dialect);
      if (place && isSecret(real(place))) block('Ese fichero puede tener claves', 'secret');
      if (operator.includes('<')) continue;
      const path = this.absolute(word.text, dialect);
      if (!path) continue;
      if (this.paths.isProtection(path))
        block(`Cambia la protección del equipo (${basename(path)})`, 'protection');
      // A script written and run in the same call is read from here.
      const heredoc = redirects.find((other) => other.operator === '<<');
      const printed = /^(?:echo|printf)$/.test(words[0]?.text ?? '');
      const content =
        heredoc?.body ??
        (printed
          ? words
              .slice(1)
              .map((w) => w.text)
              .join(' ')
          : null);
      let before = '';
      if (operator.includes('>>')) {
        before = this.state.files.get(path) ?? (existsSync(path) ? this.smallFile(path) : '');
        if (before === null || before.includes(UNKNOWN)) before = UNKNOWN;
        else if (before && !before.endsWith('\n')) before += '\n';
      }
      const hidden = content === null || before === UNKNOWN;
      this.state.files.set(path, hidden ? UNKNOWN : `${before}${content}\n`);
    }
  }

  noSecrets(words) {
    if (words.some(namesSecret)) block('Ese fichero puede tener claves', 'secret');
  }

  /** PowerShell values and calls to .NET, such as [IO.Directory]::Delete(…). */
  expression({ words }) {
    for (const word of words) {
      if (isSecret(word.text) && !/\s/.test(word.text))
        block('Ese fichero puede tener claves', 'secret');
      for (const calls of word.calls ?? []) {
        if (/(?:Write|Append|Delete|Move|Copy|Replace|Create|Open|Set)\w*\0/i.test(word.text)) {
          for (const { text } of calls.flatMap((call) => call.words)) {
            const path = text !== ',' && this.absolute(text.replace(/,$/, ''), 'powershell');
            if (path && this.paths.isProtection(path)) this.protected(path);
          }
        }
        const last = calls.at(-1)?.words.at(-1)?.text;
        if (/(?:::|\.)Delete\0/i.test(word.text) && /^\$true$/i.test(last ?? '')) {
          block('Es un borrado recursivo que no se puede comprobar', 'delete');
        }
      }
    }
  }

  program(command) {
    const { words, dialect } = command;
    const first = words[0];
    let args = words.slice(1);
    let name = first.text.split(/[\\/]/).pop();
    if (first.text === '[' || first.text === '[[') name = first.text;
    if (name.includes(UNKNOWN) || name === '') {
      // Without "&", PowerShell only shows the value.
      if (dialect === 'powershell' && !command.call) return this.expression(command);
      block('No se puede saber qué programa se ejecuta', 'literal');
    }
    name = name.toLowerCase().replace(/\.(?:exe|com)$/, '');
    if (/^\[/.test(name) && dialect === 'powershell') return this.expression(command);
    if (/system32[\\/]bash/i.test(first.text)) name = 'wsl';
    const tool = name.replace(/\.(?:cmd|bat|ps1)$/, '');
    // `a,b` is a list for PowerShell, but one argument for these programs.
    if (dialect === 'powershell' && !/^(?:docker|podman|git|gh)/.test(tool)) {
      args = args.flatMap(listItems);
    }
    const context = { command, name: tool, args, dialect };

    // `ls .env` is fine, but not to hand the name to another program.
    const names = LISTERS.has(tool) || PRINTERS.has(tool) || tool === 'find' || tool === 'git';
    if (names) this.state.listed = this.alsoListed(this.listing(context));
    else if (!command.piped && !this.state.group) this.state.listed = null;
    const reads = tool === 'xargs' || (dialect === 'powershell' && PIPED_READERS.has(tool));
    const deletes = tool === 'xargs' && DELETERS.has(xargsProgram(args)[0]?.text);
    if (reads && !deletes && command.piped && this.state.listed?.secret()) {
      block('Ese fichero puede tener claves', 'secret');
    }
    if (PRINTERS.has(tool)) return undefined;
    if (WRAPPERS.has(tool)) return this.wrapped(context);
    this.secrets(context);
    this.protection(context);

    if (SHELLS.has(tool)) return this.child(() => this.shell(context));
    if (DELETERS.has(tool)) return this.remove(context);
    if (INTERPRETERS.has(tool)) return this.interpreter(context);
    const handler = HANDLERS[tool];
    if (/^(?:powershell|pwsh|cmd)$/.test(tool)) return this.child(() => this[handler](context));
    if (handler) return this[handler](context);
    if (PACKAGE_MANAGERS.has(tool)) return this.packages(context);
    if (/[\\/]/.test(first.text) || /\.(?:sh|ps1|bat|cmd)$/.test(name))
      return this.script(first, dialect);
    return undefined;
  }

  /** A shell of its own: its folder and its variables do not come back. */
  child(run) {
    const { cwd, previous, vars } = this.state;
    this.state.vars = new Map(vars);
    try {
      return run();
    } finally {
      this.state.vars = vars;
      Object.assign(this.state, { cwd, previous });
    }
  }

  /** Runs the rest of the words as a command of its own. */
  rest(context, words, extra = {}) {
    if (words.length === 0) return;
    this.command({ dialect: 'bash', redirects: [], piped: false, ...extra, words });
  }

  /** What a command that lists names sends to the next one: its folders, and any .env. */
  listing({ name, args, dialect }) {
    const named = args.some(namesSecret);
    const finds = name === 'find';
    if (!finds && !/^(?:ls|dir|ll|get-childitem|gci)$/.test(name)) {
      return { folders: null, secret: () => named };
    }
    const has = (option) => args.some(({ text }) => option.test(text));
    const depth = args[args.findIndex(({ text }) => text === '-maxdepth') + 1]?.text;
    const recursive = finds
      ? !has(/^-maxdepth$/) || !/^[01]$/.test(depth)
      : has(/^-(?:\w*R\w*|r\w*)$/) ||
        has(/^\/s$/i) ||
        (dialect === 'powershell' && has(/^-(?:s|dep\w*)$/i));
    // A filter leaves the .env out when it does not match them, and nothing turns it around.
    const filtered =
      has(/^-(?:i?name|filter|include)$/i) &&
      !has(/^(?:!|-not|-or?)$/) &&
      !args.some((word) => word.unknown || isSecret(word.text, { wildcards: 'all' }));
    const end = finds ? args.findIndex(({ text }) => /^[-(!]/.test(text)) : -1;
    const places = end < 0 ? args : args.slice(0, end);
    const folders = places.filter(({ text }) => !text.startsWith('-'));
    if (folders.length === 0) folders.push(makeWord('.'));
    const secret = () =>
      named ||
      (!filtered &&
        folders.some((word) => {
          const path = this.absolute(word.text, dialect);
          const found = path ? this.paths.secretsUnder(path) : [];
          return found.some((file) => recursive || dirname(file) === real(path));
        }));
    return { folders, recursive, secret };
  }

  /** Inside a group, what the commands before this one listed goes on too. */
  alsoListed(next) {
    const { listed, group } = this.state;
    if (!group || !listed) return next;
    return {
      folders: listed.folders && next.folders && [...listed.folders, ...next.folders],
      recursive: listed.recursive || next.recursive,
      secret: () => listed.secret() || next.secret(),
    };
  }

  /** Files deleted by the names that another command sends. */
  deleteListed(dialect, { listed } = this.state) {
    if (!listed?.folders) block('No se puede saber qué borra', 'delete');
    if (listed.recursive) this.deletable(listed.folders, dialect);
  }

  wrapped({ name, args, command }) {
    let index = 0;
    let folder = null;
    const withValue = WRAPPER_VALUES[name] ?? [];
    if (name === 'command' && /^-[vV]$/.test(args[0]?.text ?? '')) return;
    while (
      args[index]?.text.startsWith('-') ||
      (name === 'env' && /^\w+=/.test(args[index]?.text ?? ''))
    ) {
      const { text } = args[index];
      const line = name === 'env' && /^(?:-[i0v]*S|--split-string(?:=|$))(.*)$/s.exec(text);
      if (line) {
        // Its words take the place of the option, and may be more options.
        const next = line[1] ? 1 : 2;
        const inside = line[1] || (args[index + 1]?.text ?? '');
        if (/['"\\$\0]/.test(inside)) block('No se puede saber qué ejecuta env -S', 'literal');
        const words = inside
          .split(/\s+/)
          .filter(Boolean)
          .map((part) => makeWord(part));
        args = [...words, ...args.slice(index + next)];
        index = 0;
        continue;
      }
      const moves = CHANGES_FOLDER[name]?.exec(text);
      if (moves) folder = moves[1] ? makeWord(moves[1]) : args[index + 1];
      index += withValue.includes(text) || GROUPED_VALUES[name]?.test(text) ? 2 : 1;
    }
    if (name === 'timeout') index += 1;
    const { cwd, previous } = this.state;
    if (folder) {
      this.secrets({ name: 'cd', args: [folder], dialect: command.dialect, command });
      this.changeFolder({ args: [folder] });
    }
    this.rest(null, args.slice(index), { ...command, call: true });
    if (folder) Object.assign(this.state, { cwd, previous });
    return undefined;
  }

  // ---------------------------------------------------------------- secrets and the hook itself

  /** The arguments that are text for a person or a pattern, not a file. */
  textArguments(name, args) {
    const text = new Set();
    const after = (...options) => {
      args.forEach((word, index) => {
        if (options.includes(word.text.toLowerCase())) text.add(args[index + 1]);
      });
    };
    if (name === 'git' || name === 'gh') {
      args.filter((word) => /\s/.test(word.text)).forEach((word) => text.add(word));
      after(
        '-m',
        '-am',
        '--message',
        '-t',
        '--title',
        '-b',
        '--body',
        '-n',
        '--notes',
        '--search',
        '-q',
        '--jq',
      );
      after('-s', '-g', '--grep', '-e');
      if (args[0]?.text === 'grep')
        text.add(args.slice(1).find((word) => !word.text.startsWith('-')));
    }
    if (SEARCHERS.has(name) || SCRIPTED.has(name)) {
      after(
        '-e',
        '--regexp',
        '-pattern',
        '--exclude',
        '--include',
        '--exclude-dir',
        '-g',
        '--glob',
        '-exclude',
      );
      const explicit = args.some((word) => /^(?:-e|--regexp|-pattern|-f)$/i.test(word.text));
      if (!explicit) text.add(args.find((word) => !word.text.startsWith('-') && !text.has(word)));
      args
        .filter((w) => /^--(?:exclude|include|glob|regexp)/.test(w.text))
        .forEach((w) => text.add(w));
    }
    if (name === 'find') after('-name', '-iname', '-path', '-wholename', '-regex');
    return text;
  }

  secrets({ name, args, dialect, command }) {
    if (SEARCHERS.has(name)) this.recursiveSearch(name, args, dialect);
    if (LISTERS.has(name)) return;
    const quiet = ['check-ignore', 'status', 'ls-files', 'log'];
    if (name === 'git' && quiet.includes(args.find((word) => !word.text.startsWith('-'))?.text))
      return;
    const runs = args.findIndex((word) => /^-(?:exec|ok)(?:dir)?$/.test(word.text));
    if (name === 'find' && runs < 0) return;
    const text =
      name === 'find' && !LISTERS.has(args[runs + 1]?.text)
        ? new Set()
        : this.textArguments(name, args);
    const words = dialect === 'powershell' && command.words[0].quoted ? command.words : args;
    for (const word of words) {
      if (text.has(word)) continue;
      const wildcards = word.glob || word.brace ? 'dot' : null;
      if (word.glob && dialect === 'powershell') {
        const path = this.absolute(word.text, dialect);
        if (path && this.paths.matchesEnv(path)) block('Ese fichero puede tener claves', 'secret');
      }
      const texts = word.brace ? expandBraces(word.text) : [word.text];
      const wildcard = word.brace && texts.some((part) => part.includes('*'));
      const path = !word.glob && !wildcard && this.absolute(word.text, dialect);
      // A link, or the short name of a file.
      if (path && isSecret(real(path))) block('Ese fichero puede tener claves', 'secret');
      if (texts.some((part) => isSecret(part, { wildcards })))
        block('Ese fichero puede tener claves', 'secret');
      for (const call of (word.calls ?? []).flat()) {
        if (call.expression && call.words.some((inner) => isSecret(inner.text))) {
          block('Ese fichero puede tener claves', 'secret');
        }
      }
    }
  }

  /** grep -r does not know .gitignore: from infra/ it would print the lines of the .env. */
  recursiveSearch(name, args, dialect) {
    const texts = args.map((word) => word.text);
    const recursive =
      name === 'rg'
        ? texts.some((text) => /^(?:--no-ignore.*|-u+|--unrestricted)$/.test(text)) &&
          texts.some((text) => /^(?:-u{2,}|--hidden|-\.)$/.test(text))
        : name === 'findstr'
          ? texts.some((text) => /^\/s$/i.test(text))
          : texts.some(
              (text) =>
                short(text, 'r') || short(text, 'R') || /^--(?:dereference-)?recursive$/.test(text),
            );
    if (
      !recursive ||
      texts.some((text) => short(text, 'l') || short(text, 'c') || short(text, 'q'))
    )
      return;
    if (texts.some((text) => /exclude\S*[= ]?['"]?\.env/.test(text))) return;
    if (
      args.some(
        (word, index) => word.text === '--exclude' && /^\.env/.test(args[index + 1]?.text ?? ''),
      )
    )
      return;
    const includes = texts.flatMap((text, index) =>
      text.startsWith('--include=')
        ? [text.slice(10)]
        : text === '--include'
          ? [texts[index + 1] ?? '']
          : [],
    );
    if (includes.length > 0 && !includes.some((glob) => globPattern(glob).test('.env'))) return;
    const pattern = this.textArguments(name, args);
    const folders = args.filter((word) => !word.text.startsWith('-') && !pattern.has(word));
    for (const word of folders.length > 0 ? folders : [makeWord('.')]) {
      const path = this.absolute(word.text, dialect);
      if (path && this.paths.secretsUnder(path).length > 0) {
        throw new Blocked(
          "Esa búsqueda recursiva leería los .env. Usa la herramienta Grep o «git grep», o añade --exclude='.env*'",
          'secret',
        );
      }
    }
  }

  protected(path) {
    block(`Cambia la protección del equipo (${basename(path)})`, 'protection');
  }

  protection({ name, args, dialect, command }) {
    const writes =
      args.some(
        ({ text }) => /^--(?:o|write$|fix)/.test(text) || WRITE_OPTIONS[name]?.test(text),
      ) ||
      (/^(?:uniq|xxd)$/.test(name) && args.filter(({ text }) => !text.startsWith('-')).length > 1);
    const reads =
      LISTERS.has(name) ||
      SEARCHERS.has(name) ||
      (READERS.has(name) && !writes) ||
      (SCRIPTED.has(name) && !args.some((word) => /^(?:-i|--in-place)/.test(word.text))) ||
      (name === 'git' &&
        !args.some((w) => /^(?:checkout|restore|rm|mv|apply|config)$/.test(w.text))) ||
      name === 'gh' ||
      SHELLS.has(name) ||
      PACKAGE_MANAGERS.has(name);
    if (reads) return;
    const copies = /^(?:cp|copy|copy-item|cpi|scp|install|xcopy)$/.test(name);
    let words = args;
    if (copies) {
      const { target, values } = copyPlaces(name, args, dialect);
      // `cp -r x/.claude .` writes inside .claude without naming it as the target.
      const inside = values.map(({ text }) =>
        makeWord(`${target?.text}/${text.split(/[\\/]/).pop()}`),
      );
      words = target ? [target, ...inside] : [];
    }
    for (const word of words) {
      for (const text of word.brace ? expandBraces(word.text) : [word.text]) {
        const wildcard = /[*?[]/.test(text);
        const plain = text.replace(/^--?[\w-]+[=:]/, '').replace(/[^\\/]*[*?[].*$/, '');
        const path = plain && this.absolute(plain, dialect);
        if (
          path &&
          (this.paths.isProtection(path) || (wildcard && this.paths.isProtection(`${path}/hooks`)))
        ) {
          this.protected(path);
        }
      }
    }
    if (name === 'tee') {
      const heredoc = command.redirects.find((redirect) => redirect.operator === '<<');
      const path = args[0] && this.absolute(args[0].text, dialect);
      if (path) this.state.files.set(path, heredoc?.body ?? UNKNOWN);
    }
  }

  // ---------------------------------------------------------------- shells and scripts

  shell({ args, command }) {
    const heredoc = command.redirects.find(({ operator }) => operator === '<<');
    const text = command.redirects.find(({ operator }) => operator === '<<<');
    const file = command.redirects.find(({ operator }) => operator === '<');
    // The options of the shell end where the script or the command starts.
    let index = 0;
    const flags = [];
    while (/^[-+]./.test(args[index]?.text ?? '') && args[index].text !== '--') {
      flags.push(args[index].text);
      const { text: flag } = args[index];
      // `-eo pipefail` takes a value too, and one for each "o".
      const taken = /^[-+][a-z]+$/i.test(flag) ? flag.match(/o/gi)?.length : 0;
      index += 1 + (/^--(?:rcfile|init-file)$/.test(flag) ? 1 : (taken ?? 0));
    }
    if (args[index]?.text === '--') index += 1;
    const [first] = args.slice(index);
    // `bash -n` only checks the syntax.
    if (flags.some((flag) => short(flag, 'n'))) return undefined;
    if (flags.some((flag) => short(flag, 'c'))) return this.text('bash', first ? [first] : []);
    if (first && !flags.includes('-s')) return this.script(first, 'bash', 'bash');
    if (heredoc) return this.source('bash', heredoc.body);
    if (text) return this.text('bash', [text.word]);
    if (file) return this.script(file.word, 'bash', 'bash');
    if (command.piped) block('No se ve qué comandos recibe el intérprete', 'script');
    return undefined;
  }

  /** A command given as a text: `bash -c`, `eval`, `iex`… */
  text(dialect, words) {
    if (words.length === 0) return;
    if (words.some((word) => word.unknown && /^\0+$/.test(word.text.trim()))) {
      block('No se puede saber qué comando se ejecuta', 'literal');
    }
    this.source(
      dialect,
      words.map((word) => word.text.replaceAll(UNKNOWN, '$UNKNOWN_VALUE')).join(' '),
    );
  }

  powershell({ args, command, dialect }) {
    const withValue = /^-(?:ex|ep|v|w|o|i|config|ps|wo)/i;
    for (let index = 0; index < args.length; index += 1) {
      const text = args[index].text;
      if (/^[-/](?:e|ec|en\w*)$/i.test(text)) block('El comando está codificado', 'literal');
      if (/^[-/]f(?:i|il|ile)?$/i.test(text)) {
        return args[index + 1] && this.script(args[index + 1], 'powershell', 'powershell');
      }
      if (/^[-/]c(?:o\w*)?$/i.test(text))
        return this.commandText(args.slice(index + 1), command, dialect);
      if (!text.startsWith('-')) return this.commandText(args.slice(index), command, dialect);
      if (withValue.test(text)) index += 1;
    }
    if (command.piped || command.redirects.length > 0) {
      const heredoc = command.redirects.find(({ operator }) => operator === '<<');
      if (heredoc) return this.source('powershell', heredoc.body);
      block('No se ve qué comandos recibe el intérprete', 'script');
    }
    return undefined;
  }

  commandText(words, command, dialect) {
    if (words[0]?.text === '-') {
      const heredoc = command.redirects.find(({ operator }) => operator === '<<');
      if (heredoc) return this.source('powershell', heredoc.body);
      return block('No se ve qué comandos recibe el intérprete', 'script');
    }
    // The commands of a { block } were already read with the rest of the line.
    if (dialect === 'powershell' && words[0]?.calls) return undefined;
    return this.text('powershell', words);
  }

  cmd({ args }) {
    const index = args.findIndex((word) => /^\/{1,2}[ckr]$/i.test(word.text));
    if (index < 0) return;
    const words = args.slice(index + 1);
    const line =
      words.length === 1
        ? words[0].text
        : words.map((w) => (w.quoted ? `"${w.text}"` : w.text)).join(' ');
    this.source('cmd', line);
  }

  wsl({ args, command }) {
    const { state } = this;
    if (args.some((word) => word.text === '--unregister')) {
      block('Borra una distribución de WSL con todos sus datos, también los de Docker', 'volumes');
    }
    let index = 0;
    while (args[index]?.text.startsWith('-')) {
      const text = args[index].text;
      index += /^(?:-d|--distribution|-u|--user|--cd|--shell-type)$/.test(text) ? 2 : 1;
      if (/^(?:-e|--exec|--)$/.test(text)) break;
    }
    const outer = state.wsl;
    state.wsl = true;
    try {
      const { redirects, piped } = command;
      this.rest(null, args.slice(index), { redirects, piped });
    } finally {
      state.wsl = outer;
    }
  }

  ssh({ args }) {
    const { state } = this;
    const { values } = split(args, [
      '-i',
      '-p',
      '-o',
      '-l',
      '-F',
      '-J',
      '-L',
      '-R',
      '-D',
      '-E',
      '-S',
    ]);
    const outer = state.remote;
    state.remote = true;
    try {
      this.text('bash', values.slice(1));
    } finally {
      state.remote = outer;
    }
  }

  evaluate({ args, dialect, command }) {
    const words = args.filter((word) => !/^-command$/i.test(word.text));
    if (words.length === 0 && command.piped) block('No se ve qué comando se ejecuta', 'literal');
    this.text(dialect === 'powershell' ? 'powershell' : 'bash', words);
  }

  trap({ args }) {
    if (args.length > 1 && args[0].text !== '-') this.text('bash', args.slice(0, 1));
  }

  startProcess({ args }) {
    const words = [];
    for (let index = 0; index < args.length; index += 1) {
      const text = args[index].text;
      if (/^-(?:filepath|argumentlist|args)$/i.test(text)) continue;
      if (/^-(?:wait|nonewwindow|passthru|usenewenvironment)$/i.test(text)) continue;
      if (/^-(?:verb|workingdirectory|windowstyle|redirect\w+|credential)$/i.test(text)) index += 1;
      else words.push(text.replaceAll(',', ' '));
    }
    this.text(
      'cmd',
      words.map((text) => makeWord(text)),
    );
  }

  xargs({ args, command }) {
    const words = xargsProgram(args);
    if (words.length === 0) return;
    const { piped } = command;
    this.rest(null, [...words, makeWord(UNKNOWN)], { piped });
  }

  find({ args, dialect }) {
    const first = args.findIndex((word) => /^[-(!]/.test(word.text));
    const folders = args.slice(0, first < 0 ? args.length : first);
    if (folders.length === 0) folders.push(makeWord('.'));
    if (args.some((word) => word.text === '-delete')) this.deletable(folders, dialect);
    args.forEach((word, index) => {
      if (!/^-(?:exec|ok)(?:dir)?$/.test(word.text)) return;
      const end = args.findIndex(
        (other, position) => position > index && /^[;+]$/.test(other.text),
      );
      const inner = args.slice(index + 1, end < 0 ? args.length : end);
      if (DELETERS.has(inner[0]?.text)) this.deletable(folders, dialect);
      else
        this.rest(
          null,
          inner.map((part) => (part.text === '{}' ? makeWord(UNKNOWN) : part)),
        );
    });
  }

  changeFolder({ args }) {
    const target = args.find((word) => !/^-(?:path|literalpath|P|L|passthru)$/i.test(word.text));
    const { state } = this;
    if (target?.text === '-') state.cwd = state.previous ?? null;
    else {
      const path = target ? this.absolute(target.text, 'bash') : this.paths.home;
      state.previous = state.cwd;
      // If the folder does not exist, the next commands may run in either place.
      state.cwd = path && existsSync(path) ? path : null;
    }
  }

  previousFolder() {
    this.state.cwd = this.state.previous ?? null;
  }

  declare({ args }) {
    for (const word of args) {
      if (/^[A-Za-z_]\w*\+?=/.test(word.text)) this.assign(word);
      else if (!word.text.startsWith('-')) this.state.vars.set(word.text, null);
    }
  }

  /** `export NAME` keeps the value it had. */
  exported({ args }) {
    this.declare({ args: args.filter((word) => word.text.includes('=')) });
  }

  sourced({ args, dialect }) {
    if (args[0]) this.script(args[0], dialect, dialect === 'powershell' ? 'powershell' : 'bash');
  }

  /** Reads a script that is not in Git. One in Git was reviewed in its pull request. */
  script(word, dialect, forced = null) {
    if (this.state.remote) return;
    const path = this.absolute(word.text, dialect);
    if (!path) block('No se puede saber qué script se ejecuta', 'script');
    const extension = /\.(\w+)$/.exec(path)?.[1].toLowerCase();
    const written = this.state.files.get(path);
    if (written === undefined) {
      if (/[\\/]node_modules[\\/]/.test(path)) return;
      if (!existsSync(path)) {
        if (forced || /^(?:sh|bash|ps1|bat|cmd)$/.test(extension ?? ''))
          block(`No se puede leer el script ${word.text}`, 'script');
        return;
      }
      if (!statSync(path).isFile() || /^(?:exe|dll|msi)$/.test(extension ?? '')) return;
    }
    let text = written ?? readFileSync(path, 'utf8');
    if (text === UNKNOWN) block(`No se ve qué contiene el script ${word.text}`, 'script');
    text = text.replace(/^\uFEFF/, '');
    const shebang = /^#!.*\b(bash|sh|zsh|dash|node|python3?)\b/.exec(text)?.[1];
    let language = { ps1: 'powershell', bat: 'cmd', cmd: 'cmd', sh: 'bash', bash: 'bash' }[
      extension
    ];
    if (forced) language = forced;
    language ??= shebang ? (/node|python/.test(shebang) ? 'code' : 'bash') : null;
    if (!language && dialect === 'bash' && extension === undefined && !text.includes('\0'))
      language = 'bash';
    if (!language) return;
    try {
      if (language === 'code') this.code(text, /python/.test(shebang));
      else this.source(language, text);
    } catch (error) {
      if (!(error instanceof Blocked)) throw error;
      if (written === undefined && this.isTracked(path)) return;
      throw new Blocked(
        `Dentro de ${word.text}: ${error.message} Es un script que no está en Git, o con cambios sin añadir`,
        'script',
      );
    }
  }

  /** In Git, and without changes that nobody has added: `ls-files -m` names it a second time. */
  isTracked(path) {
    if (!this.paths.isProject(path)) return false;
    try {
      const options = ['-C', dirname(path), 'ls-files', '-c', '-m', '--', basename(path)];
      const names = execFileSync('git', options, {
        encoding: 'utf8',
        stdio: ['ignore', 'pipe', 'ignore'],
        timeout: 5000,
        windowsHide: true,
      });
      return /^[^\n]+\n$/.test(names);
    } catch {
      return false;
    }
  }

  interpreter({ name, args, command, dialect }) {
    const python = /^py/.test(name);
    const inline = args.findIndex((word) => /^(?:-[a-z]*[ecp]|--eval|--print)$/.test(word.text));
    if (inline >= 0 && args[inline + 1]) this.code(args[inline + 1].text, python);
    const heredoc = command.redirects.find(({ operator }) => operator === '<<');
    if (heredoc) this.code(heredoc.body, python);
    if (inline >= 0) return;
    for (const word of args.filter(({ text }) => /\.(?:[cm]?[jt]s|py|pl|rb)$/i.test(text))) {
      const path = this.absolute(word.text, dialect);
      if (!path || /[\\/]node_modules[\\/]/.test(path)) continue;
      const written = this.state.files.get(path);
      if (written === undefined && !existsSync(path)) continue;
      try {
        this.code(written ?? readFileSync(path, 'utf8'), python);
      } catch (error) {
        if (!(error instanceof Blocked)) throw error;
        if (written === undefined && this.isTracked(path)) continue;
        throw new Blocked(
          `Dentro de ${word.text}: ${error.message} Es un script que no está en Git, o con cambios sin añadir`,
          'script',
        );
      }
    }
  }

  /**
   * JavaScript, Python…: only looks for the calls that would do the same harm. A program that
   * edits a document can have any of these names inside its texts, so a file counts only when
   * the whole string is its path.
   */
  code(text, python) {
    const deletes = python
      ? /\brmtree\s*\(/
      : /\brimraf\b|\bremoveSync\b|\bemptyDir|\brm(?:dir)?(?:Sync)?\s*\([^;]*?\brecursive\b\s*:\s*(?:true|!0)/;
    if (deletes.test(text)) block('Es un borrado recursivo que no se puede comprobar', 'delete');
    const secret =
      /[=(,[]\s*[rbf]?(['"`])(?:[^'"`\s]*[\\/])?(?:\.env(?:\.(?!example)[\w-]+)?|\.ssh(?:[\\/][^'"`\s]*)?)\1\s*[;),\]\n]/;
    if (secret.test(`${text}\n`)) block('Ese código puede leer claves', 'secret');
    if (
      /\.claude[\\/'", ]+(?:hooks|settings)/.test(text) &&
      /write|append|unlink|rename|copy|rm|remove|replace/i.test(text)
    ) {
      block('Ese código puede cambiar la protección del equipo', 'protection');
    }
    if (!/child_process|subprocess|\bsystem\b|execa|\bspawn|\bpopen|\bexec\s*\(|%x|qx/i.test(text))
      return;
    const plain = text.replace(/['"`,[\]()]+/g, ' ').replace(/\s+/g, ' ');
    if (/\brm -\w*r|\bRemove-Item [^;]*-r|\b(?:rd|rmdir) \/s/i.test(plain)) {
      block('Es un borrado recursivo que no se puede comprobar', 'delete');
    }
    if (
      /(?:^|[\s\\/])\.(?:env(?!\.example)|ssh)(?=[\s\\/.]|$)/.test(plain) &&
      /\b(?:cat|type|cp|Get-Content|source)\b/.test(plain)
    ) {
      block('Ese código puede leer claves', 'secret');
    }
    if (/\bgit (?:\S+ )*?push [^;]*?(?:-f\b|--force|--mirror|\+\w|\bmain\b)/.test(plain))
      block('Es un push forzado o a main', 'force');
    if (/\bgit (?:\S+ )*?(?:reset --hard|clean -\w*f)/.test(plain))
      block('Descarta trabajo sin guardar', 'discard');
    if (/\bgh pr merge\b/.test(plain)) block('Fusiona un pull request', 'merge');
    if (/\bgh issue close\b/.test(plain)) block('Cierra un issue', 'close');
    if (/\bdocker [^;]*?(?:\bprune\b|\bvolume rm\b|\bdown [^;]*?(?:-v\b|--volumes))/.test(plain))
      block('Borra volúmenes de Docker', 'volumes');
  }

  // ---------------------------------------------------------------- deleting

  remove({ name, args, dialect, command }) {
    if (dialect === 'powershell' && name !== 'rimraf' && name !== 'del-cli') {
      const targets = [];
      let recursive = false;
      for (let index = 0; index < args.length; index += 1) {
        const { text } = args[index];
        if (/^-r(?:e(?:c(?:u(?:r(?:se?)?)?)?)?)?(?::.*)?$/i.test(text)) recursive = true;
        else if (/^-(?:whatif|wi)$/i.test(text)) return;
        else if (
          /^-(?:include|exclude|filter|erroraction|ea|stream|credential|errorvariable|ev)$/i.test(
            text,
          )
        )
          index += 1;
        else if (/^@/.test(text)) block('No se ven los argumentos del borrado', 'delete');
        else if (!/^-(?!\0)/.test(text) || args[index].quoted) targets.push(args[index]);
      }
      if (recursive) this.deletable(targets, dialect);
      else if (command.piped) this.deleteListed(dialect);
      else if (this.state.block && targets.some((word) => word.unknown)) {
        this.deleteListed(dialect, this.state.block);
      }
      return;
    }
    if (dialect === 'cmd' || args.some((word) => /^\/{1,2}s$/i.test(word.text))) {
      if (args.some((word) => /^\/{1,2}s$/i.test(word.text))) {
        this.deletable(
          args.filter((word) => !/^\/{1,2}[a-z]$/i.test(word.text)),
          dialect,
        );
      }
      return;
    }
    if (name === 'rmdir' || name === 'rd') return;
    const { options, values } = split(args);
    const always = name === 'rimraf' || name === 'del-cli';
    const recursive = options.some(
      ({ name: option }) => /^--r/.test(option) || short(option, 'r') || short(option, 'R'),
    );
    // An option that comes from a variable could be -r.
    const hidden = args.some((word) => word.unknown && !word.quoted && /^\0|^-/.test(word.text));
    if (always || recursive) this.deletable(values, dialect);
    else if (command.piped && args.at(-1)?.unknown) this.deleteListed(dialect);
    else if (hidden && !command.piped && args.length > 1 && args[0].unknown) {
      block('No se puede saber qué borra', 'delete');
    }
  }

  deletable(words, dialect) {
    if (words.length === 0) block('No se puede saber qué carpeta borra', 'delete');
    for (const word of words) {
      const texts = word.brace ? expandBraces(word.text) : [word.text];
      for (const text of texts) {
        const path = this.absolute(text, dialect);
        if (!path) block('No se puede saber qué carpeta borra', 'delete');
        const reason = this.paths.whyNotDelete(path);
        if (reason) block(`No se puede borrar ${text}: ${reason}`, 'delete');
      }
    }
  }

  robocopy({ args, dialect }) {
    if (!args.some((word) => /^\/{1,2}(?:mir|purge)$/i.test(word.text))) return;
    this.deletable(
      args.filter((word) => !/^\/{1,2}\w+(?::.*)?$/.test(word.text)).slice(1, 2),
      dialect,
    );
  }

  rsync({ args, dialect }) {
    if (!args.some((word) => /^--del/.test(word.text))) return;
    this.deletable(args.filter((word) => !word.text.startsWith('-')).slice(-1), dialect);
  }

  // ---------------------------------------------------------------- packages

  packages({ name, args, dialect }) {
    const { values } = split(args, [
      '-C',
      '--dir',
      '--prefix',
      '--filter',
      '-F',
      '--package',
      '-p',
    ]);
    const [sub, ...others] = values;
    const runs = /^(?:npx|pnpx|bunx)$/.test(name);
    if (runs || ['exec', 'dlx', 'x'].includes(sub?.text)) {
      const start = args.indexOf(runs ? sub : others[0]);
      if (start >= 0)
        this.rest(null, args.slice(start), {
          dialect: dialect === 'cmd' ? 'bash' : dialect,
          call: true,
        });
      return;
    }
    const changes = set(
      'install i add ci update up upgrade remove rm uninstall un rebuild rb import dedupe prune link fetch',
    );
    if (this.state.wsl && (changes.has(sub?.text) || (name === 'yarn' && !sub))) {
      block(
        'Instalar desde WSL cambia el node_modules de Windows por paquetes de Linux',
        'install',
      );
    }
  }
}

const HANDLERS = {
  powershell: 'powershell',
  pwsh: 'powershell',
  cmd: 'cmd',
  wsl: 'wsl',
  ssh: 'ssh',
  eval: 'evaluate',
  iex: 'evaluate',
  'invoke-expression': 'evaluate',
  trap: 'trap',
  start: 'startProcess',
  saps: 'startProcess',
  'start-process': 'startProcess',
  xargs: 'xargs',
  find: 'find',
  cd: 'changeFolder',
  chdir: 'changeFolder',
  sl: 'changeFolder',
  'set-location': 'changeFolder',
  pushd: 'changeFolder',
  'push-location': 'changeFolder',
  popd: 'previousFolder',
  'pop-location': 'previousFolder',
  export: 'exported',
  local: 'declare',
  declare: 'declare',
  typeset: 'declare',
  readonly: 'declare',
  read: 'declare',
  mapfile: 'declare',
  unset: 'declare',
  robocopy: 'robocopy',
  rsync: 'rsync',
  docker: 'docker',
  podman: 'docker',
  'docker-compose': 'compose',
  git: 'git',
  gh: 'gh',
  '.': 'sourced',
  source: 'sourced',
};
