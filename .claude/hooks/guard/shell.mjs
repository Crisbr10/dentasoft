// Splits a Bash, PowerShell or cmd command line into the simple commands it runs, so that the
// rules look at what is executed and not at text that only mentions a command (a commit
// message, a heredoc, a grep pattern). Not a full parser: what it cannot read throws
// UnreadableCommand, and the hook blocks it.
//
// `state` holds what a real shell would know: `vars` (name -> list of values, or null when the
// value is unknown), `cwd` and `read(path)`, the text of a small file or null. `run(command)` is called for each command in execution order,
// nested ones first, and may change `state`. A command is
//   { dialect, words, redirects, piped, and, call }
// and a word is { text, unknown, quoted, glob, brace, calls }, with UNKNOWN in `text` where a
// value cannot be known without running the command.

export const UNKNOWN = '\0';

export class UnreadableCommand extends Error {}

const newWord = () => ({
  text: '',
  unknown: false,
  quoted: false,
  glob: false,
  brace: false,
  calls: null,
});

export function makeWord(text, extra = {}) {
  return { ...newWord(), text, unknown: text.includes(UNKNOWN), ...extra };
}

/** The items of a PowerShell list. A comma inside quotes is part of the name. */
export function listItems(word) {
  if (!word.commas) return [word];
  const ends = [...word.commas, word.text.length];
  return ends
    .map((end, index) => word.text.slice(index ? ends[index - 1] + 1 : 0, end))
    .filter(Boolean)
    .map((text) => ({ ...word, text, unknown: text.includes(UNKNOWN), commas: null }));
}

/** The value of `$(…)` or `(…)` when it is one of the few that can be known. */
function substitute(commands, state) {
  if (commands.length !== 1) return null;
  const { words, expression } = commands[0];
  if (words.length === 0) return null;
  if (expression) {
    const single = words.length === 1 && !words[0].unknown && !words[0].commas;
    return single ? words[0].text : null;
  }
  const name = words[0].text.toLowerCase();
  const args = words.slice(1);
  const values = args.filter((word) => !word.text.startsWith('-'));
  if (name === 'pwd' || name === 'get-location') return state.cwd;
  if (args.some((word) => word.unknown)) return null;
  if (['cygpath', 'realpath', 'resolve-path', 'get-item', 'echo'].includes(name)) {
    return values.length === 1 ? values[0].text : null;
  }
  if (name === 'cat') return values.length === 1 ? state.read(values[0].text) : null;
  if (name === 'mktemp') {
    // The random part does not matter to know in which folder it is.
    const folder = args.findIndex((word) => word.text === '-p');
    if (folder >= 0) return `${args[folder + 1]?.text}/tmp.XXXXXXXXXX`;
    return values.length === 1 ? values[0].text : null;
  }
  if (name === 'join-path') return values.length > 1 ? values.map((w) => w.text).join('/') : null;
  if (name === 'git' && args.map((w) => w.text).join(' ') === 'rev-parse --show-toplevel') {
    return state.root;
  }
  return null;
}

class Parser {
  constructor(source, state, run) {
    this.source = source;
    this.state = state;
    this.run = run;
    // Where the last expansion ended: a # there goes on with the word, even if it gave nothing.
    this.expanded = -1;
    // Newline where a heredoc body starts -> where the command goes on.
    this.heredocs = new Map();
  }

  lookup(name) {
    return this.state.vars.get(this.key(name)) ?? null;
  }

  /** With two different values, which one is in force may depend on a condition. */
  remember(name, values) {
    const { vars } = this.state;
    const same = !vars.has(name) || vars.get(name)?.join('\n') === values?.join('\n');
    vars.set(name, same ? values : null);
  }

  fail(what) {
    throw new UnreadableCommand(what);
  }

  append(word, text, { quoted = false } = {}) {
    word.text += text;
    if (text.includes(UNKNOWN)) word.unknown = true;
    if (quoted) word.quoted = true;
  }

  /** Runs what is inside parentheses or braces. A `cd` in there does not leave them. */
  nested(index, close, options) {
    // What is inside starts joined to the command before it, just as its own command is.
    const { cwd, listed, block, and } = this.state;
    const seen = [];
    // `(a; b) | c` sends to `c` what both list.
    const group = options?.group ?? false;
    const outer = this.state.group;
    this.state.group = group;
    if (group && !options.piped) this.state.listed = null;
    // Inside `… | % { }`, `$_` is each name that was listed.
    if (options?.block) this.state.block = { listed };
    const end = this.parse(index, close, { ...options, seen });
    const sent = group ? this.state.listed : listed;
    Object.assign(this.state, { cwd, listed: sent, block, and, group: outer });
    return { end, seen };
  }
}

class Bash extends Parser {
  dialect = 'bash';

  key(name) {
    return name;
  }

  parse(index, close = null, { seen = null, list = null, piped = false } = {}) {
    const { source } = this;
    let words = [];
    let redirects = [];
    let word = null;
    let redirect = null;
    let cases = 0;

    const endWord = () => {
      if (!word) return;
      if (redirect) {
        redirects.push({ ...redirect, word });
        redirect = null;
      } else {
        words.push(word);
        if (words.length === 1 && !word.quoted) {
          if (word.text === 'case') cases += 1;
          if (word.text === 'esac') cases -= 1;
        }
      }
      word = null;
    };
    const endCommand = () => {
      endWord();
      if (redirect) this.fail('a redirection without a target');
      if (list) list.push(...words);
      else if (words.length > 0 || redirects.length > 0) {
        const command = { dialect: 'bash', words, redirects, piped, and: this.state.and };
        seen?.push(command);
        this.run(command);
        piped = false;
        this.state.and = false;
      }
      words = [];
      redirects = [];
    };
    // An unquoted value is split at its spaces, as the shell does.
    const expand = (values) => {
      const assignment = word && /^\w+\+?=/.test(word.text);
      const parts = assignment ? [values.join(' ')] : values.flatMap((v) => v.split(/\s+/));
      parts.forEach((part, position) => {
        if (position > 0) endWord();
        if (part !== '' || position > 0) this.append((word ??= newWord()), part);
      });
    };

    while (index < source.length) {
      const char = source[index];
      const next = source[index + 1];

      if (char === '\n') {
        endCommand();
        index = this.heredocs.get(index) ?? index + 1;
      } else if (char === ' ' || char === '\t' || char === '\r') {
        endWord();
        index += 1;
      } else if (char === '\\') {
        if (next === '\n') index += 2;
        else if (next === '\r' && source[index + 2] === '\n') index += 3;
        else {
          this.append((word ??= newWord()), next ?? '', { quoted: true });
          index += 2;
        }
      } else if (
        char === '#' &&
        !word &&
        index !== this.expanded &&
        /[\s;|&(){}]/.test(source[index - 1] ?? ' ')
      ) {
        while (index < source.length && source[index] !== '\n') index += 1;
      } else if (char === "'") {
        const end = source.indexOf("'", index + 1);
        if (end < 0) this.fail('a quote that is not closed');
        this.append((word ??= newWord()), source.slice(index + 1, end), { quoted: true });
        index = end + 1;
      } else if (char === '"') {
        word ??= newWord();
        index = this.doubleQuoted(index + 1, word);
      } else if (char === '$' && next === "'") {
        const end = /(?:[^'\\]|\\[^])*/y;
        end.lastIndex = index + 2;
        const [body] = end.exec(source);
        if (source[end.lastIndex] !== "'") this.fail('a quote that is not closed');
        const text = body.replace(
          /\\(x[0-9a-f]{1,2}|u[0-9a-f]{1,4}|U[0-9a-f]{1,8}|[0-7]{1,3}|[^])/gi,
          (_, code) => {
            if (/^[xu]./i.test(code)) return String.fromCodePoint(parseInt(code.slice(1), 16));
            if (/^[0-7]/.test(code)) return String.fromCharCode(parseInt(code, 8));
            const plain = {
              n: '\n',
              t: '\t',
              r: '\r',
              a: '\x07',
              b: '\b',
              e: '\x1b',
              E: '\x1b',
              f: '\f',
              v: '\v',
            };
            if (code in plain) return plain[code];
            return /[\\'"?]/.test(code) ? code : this.fail('an escape sequence');
          },
        );
        this.append((word ??= newWord()), text, { quoted: true });
        index = end.lastIndex + 1;
      } else if (char === '$' || char === '`') {
        const { end, values } = this.expansion(index);
        expand(values);
        index = end;
        this.expanded = end;
      } else if (char === ';' || char === '|' || (char === '&' && next !== '>')) {
        endCommand();
        if (char === '|' && next !== '|') piped = true;
        this.state.and = char === '&' && next === '&';
        index += next === char || (char === '|' && next === '&') ? 2 : 1;
      } else if (char === '<' || char === '>' || char === '&') {
        if (next === '(' && char !== '&') {
          index = this.nested(index + 2, ')').end;
          this.append((word ??= newWord()), UNKNOWN);
          continue;
        }
        if (word && !word.quoted && /^\d+$/.test(word.text)) word = null;
        endWord();
        const [operator] = /^(?:<<<|<<-?|<&|<>|<|&>>|&>|>>|>\||>&|>)/.exec(
          source.slice(index, index + 3),
        );
        index += operator.length;
        if (operator === '<<' || operator === '<<-') {
          const heredoc = this.heredoc(index, operator === '<<-');
          redirects.push({ operator: '<<', body: heredoc.body });
          index = heredoc.end;
        } else redirect = { operator };
      } else if (char === '(') {
        if (word && word.text.endsWith('=') && !word.quoted) {
          const values = [];
          index = this.nested(index + 1, ')', { list: values }).end;
          const name = word.text.replace(/\+?=$/, '');
          const known = !word.text.endsWith('+=') && values.every((v) => !v.unknown);
          this.remember(name, known ? values.map((v) => v.text) : null);
          word = null;
        } else if (/^\s*\)/.test(source.slice(index + 1, index + 20)) && (word || words.length)) {
          // The name of a function; its body is read as any other command.
          word = null;
          words = [];
          index = source.indexOf(')', index) + 1;
        } else {
          endCommand();
          index = this.nested(index + 1, ')', { list, group: !list, piped }).end;
          this.state.and = false;
        }
      } else if (char === ')') {
        endCommand();
        index += 1;
        if (close === ')' && cases <= 0) return index;
      } else {
        word ??= newWord();
        if ('*?['.includes(char)) word.glob = true;
        if (char === '{') word.brace = true;
        this.append(word, char);
        index += 1;
      }
    }
    if (close) this.fail('a parenthesis that is not closed');
    endCommand();
    return index;
  }

  doubleQuoted(index, word) {
    const { source } = this;
    word.quoted = true;
    while (index < source.length) {
      const char = source[index];
      if (char === '"') return index + 1;
      if (char === '\\' && '$`"\\\n'.includes(source[index + 1])) {
        if (source[index + 1] !== '\n') this.append(word, source[index + 1]);
        index += 2;
      } else if (char === '$' || char === '`') {
        const { end, values } = this.expansion(index);
        this.append(word, values.join(' '));
        index = end;
      } else {
        this.append(word, char);
        index += 1;
      }
    }
    return this.fail('a quote that is not closed');
  }

  /** `$name`, `${…}`, `$(…)`, `$((…))` or backticks, starting at `index`. */
  expansion(index) {
    const { source, state } = this;
    const rest = source.slice(index, index + 200);
    if (source[index] === '`') {
      const end = /(?:[^`\\]|\\[^])*/y;
      end.lastIndex = index + 1;
      const [body] = end.exec(source);
      if (source[end.lastIndex] !== '`') this.fail('a backtick that is not closed');
      const seen = [];
      const { cwd, and } = state;
      new Bash(body.replace(/\\([`$\\])/g, '$1'), state, this.run).parse(0, null, { seen });
      Object.assign(state, { cwd, and });
      return { end: end.lastIndex + 1, values: [substitute(seen, state) ?? UNKNOWN] };
    }
    if (rest.startsWith('$((')) {
      let depth = 0;
      for (let end = index + 1; end < source.length; end += 1) {
        if (source[end] === '(') depth += 1;
        if (source[end] === ')') depth -= 1;
        // `$((a) ; (b))` is a command substitution: its two last parentheses are not a pair.
        if (depth === 1 && end > index + 2 && source[end + 1] !== ')') break;
        if (depth === 0) {
          const inner = source.slice(index + 3, end - 1);
          // A quote may hide a parenthesis: it is read as commands, which is the strict way.
          if (/['"\\;\n]/.test(inner)) {
            // Unless commands would hide the rest, with a comment or a heredoc.
            if (/#|<</.test(inner)) this.fail('an arithmetic expression');
            break;
          }
          this.scan(inner);
          return { end: end + 1, values: [UNKNOWN] };
        }
      }
    }
    if (rest.startsWith('$(')) {
      const { end, seen } = this.nested(index + 2, ')');
      return { end, values: [substitute(seen, state) ?? UNKNOWN] };
    }
    if (rest.startsWith('${')) {
      let depth = 0;
      for (let end = index + 1; end < source.length; end += 1) {
        if (source[end] === '{') depth += 1;
        if (source[end] === '}') depth -= 1;
        if (depth === 0) {
          const inner = source.slice(index + 2, end);
          const name = /^(\w+)(?:\[[@*]\])?$/.exec(inner)?.[1];
          if (!name) this.scan(inner);
          return { end: end + 1, values: (name && this.lookup(name)) ?? [UNKNOWN] };
        }
      }
      return this.fail('a brace that is not closed');
    }
    const name = /^\$(\w+|[@*#?$!-])/.exec(rest);
    if (!name) return { end: index + 1, values: ['$'] };
    return { end: index + name[0].length, values: this.lookup(name[1]) ?? [UNKNOWN] };
  }

  /** Runs the substitutions inside a text that is not a command by itself. */
  scan(text) {
    const inner = new Bash(text, this.state, this.run);
    for (let index = 0; index < text.length;) {
      if (text[index] === '\\') index += 2;
      else if (text.startsWith('$(', index) || text[index] === '`')
        index = inner.expansion(index).end;
      else index += 1;
    }
  }

  heredoc(index, indented) {
    const { source } = this;
    const match = /^[ \t]*(?:'([^'\n]+)'|"([^"\n]+)"|(\\?[^\s;&|<>()'"]+))/.exec(
      source.slice(index),
    );
    if (
      !match ||
      !/^(?:$|[\s;&|<>()])/.test(source.slice(index + match[0].length, index + match[0].length + 1))
    ) {
      this.fail('the delimiter of a heredoc');
    }
    if (/\\/.test(match[3]?.slice(1) ?? '')) this.fail('the delimiter of a heredoc');
    const delimiter = match[1] ?? match[2] ?? match[3].replace(/^\\/, '');
    const literal = match[3] === undefined || match[3].startsWith('\\');
    const newline = source.indexOf('\n', index + match[0].length);
    if (newline < 0) this.fail('a heredoc without a body');
    const lines = [];
    let position = this.heredocs.get(newline) ?? newline + 1;
    for (;;) {
      if (position >= source.length) this.fail('a heredoc that is not closed');
      const end = source.indexOf('\n', position);
      const raw = source.slice(position, end < 0 ? source.length : end).replace(/\r$/, '');
      const line = indented ? raw.replace(/^\t+/, '') : raw;
      position = end < 0 ? source.length : end + 1;
      if (line === delimiter) break;
      lines.push(line);
    }
    // The closing line may be followed by the ")" of a $(…), so the newline before it counts.
    this.heredocs.set(newline, position);
    const body = lines.join('\n');
    if (!literal) this.scan(body);
    return { end: index + match[0].length, body };
  }
}

class PowerShell extends Parser {
  dialect = 'powershell';

  key(name) {
    return name.toLowerCase();
  }

  parse(index, close = null, { seen = null } = {}) {
    const { source } = this;
    let words = [];
    let redirects = [];
    let word = null;
    let redirect = null;
    let piped = false;
    let call = false;
    let assignment = null;

    const endWord = () => {
      if (!word) return;
      if (redirect) {
        redirects.push({ ...redirect, word });
        redirect = null;
      } else words.push(word);
      word = null;
    };
    const endCommand = () => {
      endWord();
      redirect = null;
      const expression = !call && words.length > 0 && (words[0].quoted || words[0].variable);
      if (assignment) {
        const [value] = words;
        const single = words.length === 1 && !value.unknown && !value.commas;
        const known = assignment.plain && single && expression;
        this.remember(assignment.name, known ? [words[0].text] : null);
      }
      if (words.length > 0 || redirects.length > 0) {
        const command = {
          dialect: 'powershell',
          words,
          redirects,
          piped,
          and: this.state.and,
          call,
          expression,
        };
        seen?.push(command);
        this.run(command);
        piped = false;
        this.state.and = false;
      }
      words = [];
      redirects = [];
      call = false;
      assignment = null;
    };

    while (index < source.length) {
      const char = source[index];
      const next = source[index + 1];

      if (char === '\n' || char === ';') {
        endCommand();
        index += 1;
      } else if (/\s/.test(char)) {
        endWord();
        index += 1;
      } else if (char === '`') {
        if (next === '\n') index += 2;
        else if (next === '\r' && source[index + 2] === '\n') index += 3;
        else {
          this.append((word ??= newWord()), next ?? '');
          index += 2;
        }
      } else if (source.startsWith('<#', index)) {
        const end = source.indexOf('#>', index + 2);
        if (end < 0) this.fail('a comment that is not closed');
        index = end + 2;
      } else if (
        char === '#' &&
        !word &&
        index !== this.expanded &&
        /[\s;|&(){}]/.test(source[index - 1] ?? ' ')
      ) {
        while (index < source.length && source[index] !== '\n') index += 1;
      } else if (/^@['"][ \t\r]*\n/.test(source.slice(index, index + 80))) {
        const start = source.indexOf('\n', index) + 1;
        const end = source.indexOf(`\n${next}@`, start - 1);
        if (end < 0) this.fail('a here-string that is not closed');
        const body = source.slice(start, Math.max(start, end));
        word ??= newWord();
        word.quoted = true;
        if (next === "'") this.append(word, body);
        else new PowerShell(`${body}"`, this.state, this.run).doubleQuoted(0, word, true);
        index = end + 3;
      } else if (/['‘’‚‛]/.test(char)) {
        word ??= newWord();
        word.quoted = true;
        for (index += 1; ; index += 1) {
          if (index >= source.length) this.fail('a quote that is not closed');
          if (/['‘’‚‛]/.test(source[index])) {
            if (!/['‘’‚‛]/.test(source[index + 1] ?? '')) break;
            index += 1;
          }
          this.append(word, source[index]);
        }
        index += 1;
      } else if (/["“”„]/.test(char)) {
        word ??= newWord();
        index = this.doubleQuoted(index + 1, word);
      } else if (char === '$') {
        const target = /^\$\{?([\w:]+)\}?\s*([-+*/%]|\?\?)?=(?!=)/.exec(
          source.slice(index, index + 200),
        );
        if (target && !word && words.length === 0 && !call) {
          assignment = { name: this.key(target[1]), plain: !target[2] };
          index += target[0].length;
          continue;
        }
        const first = !word;
        word ??= newWord();
        if (first) word.variable = true;
        const { end, value } = this.expansion(index);
        this.append(word, value);
        index = end;
        this.expanded = end;
      } else if (char === '|' || char === '&') {
        if (char === '&' && next !== '&' && !word && words.length === 0) {
          call = true;
          index += 1;
          continue;
        }
        endCommand();
        if (char === '|' && next !== '|') piped = true;
        this.state.and = char === '&' && next === '&';
        index += next === char ? 2 : 1;
      } else if (char === '>') {
        if (word && !word.quoted && /^[\d*]$/.test(word.text)) word = null;
        endWord();
        const [operator] = /^(?:>>|>&\d|>)/.exec(source.slice(index, index + 3));
        index += operator.length;
        if (!operator.includes('&')) redirect = { operator };
      } else if (char === '(' || char === '{' || (char === '@' && (next === '(' || next === '{'))) {
        const open = char === '@' ? next : char;
        const attached = word !== null && open === '(';
        if (!attached) endWord();
        const { end, seen: calls } = this.nested(
          index + (char === '@' ? 2 : 1),
          open === '(' ? ')' : '}',
          {
            block: piped && open === '{',
            // As an argument, it is not a stage of the pipeline.
            group: open === '(' && !attached && char !== '@' && words.length === 0,
            piped: piped && open === '(' && words.length === 0,
          },
        );
        word ??= newWord();
        const value =
          attached || open === '{' || char === '@' ? null : substitute(calls, this.state);
        if (value === null) {
          word.calls = [...(word.calls ?? []), calls];
          this.append(word, UNKNOWN);
        } else this.append(word, value);
        word.variable = true;
        index = end;
        if (open === '{') endWord();
      } else if (char === ')' || char === '}') {
        endCommand();
        index += 1;
        if (char === close) return index;
      } else {
        word ??= newWord();
        if ('*?['.includes(char)) word.glob = true;
        if (char === ',') word.commas = [...(word.commas ?? []), word.text.length];
        this.append(word, char);
        index += 1;
      }
    }
    if (close) this.fail('a parenthesis or a brace that is not closed');
    endCommand();
    return index;
  }

  doubleQuoted(index, word, hereString = false) {
    const { source } = this;
    word.quoted = true;
    while (index < source.length) {
      const char = source[index];
      if (/["“”„]/.test(char) && (!hereString || index === source.length - 1)) {
        if (!/["“”„]/.test(source[index + 1] ?? '')) return index + 1;
        this.append(word, char);
        index += 2;
      } else if (char === '`') {
        const code = source[index + 1] ?? '';
        this.append(word, { n: '\n', t: '\t', r: '\r', 0: '' }[code] ?? code);
        index += 2;
      } else if (char === '$') {
        const { end, value } = this.expansion(index);
        this.append(word, value);
        index = end;
      } else {
        this.append(word, char);
        index += 1;
      }
    }
    return this.fail('a quote that is not closed');
  }

  expansion(index) {
    const { source, state } = this;
    if (source[index + 1] === '(') {
      const { end, seen } = this.nested(index + 2, ')');
      return { end, value: substitute(seen, state) ?? UNKNOWN };
    }
    const match = /^\$(?:\{([^}]+)\}|((?:[a-z]+:)?\w+)|[$?^])/i.exec(
      source.slice(index, index + 200),
    );
    if (!match) return { end: index + 1, value: '$' };
    const name = match[1] ?? match[2];
    if (/^(true|false|null)$/i.test(name ?? '')) {
      return { end: index + match[0].length, value: `$${name.toLowerCase()}` };
    }
    return {
      end: index + match[0].length,
      value: (name && this.lookup(name))?.join(' ') ?? UNKNOWN,
    };
  }
}

/** cmd.exe: enough for `cmd /c "…"` and short batch files. */
function parseCmd(source, state, run) {
  for (const line of source.split(/\r?\n/)) {
    if (/^\s*(?:@?rem\b|::)/i.test(line)) continue;
    let words = [];
    let redirects = [];
    let redirect = null;
    let word = null;
    let quoted = false;
    let piped = false;
    const endWord = () => {
      if (word && redirect) redirects.push({ ...redirect, word });
      else if (word) words.push(word);
      if (word) redirect = null;
      word = null;
    };
    const endCommand = () => {
      endWord();
      if (words.length > 0 || redirects.length > 0) {
        run({ dialect: 'cmd', words, redirects, piped });
      }
      words = [];
      redirects = [];
    };
    const text = line.replace(/^\s*@/, '').replace(/%([^%\s]+)%/g, (_, name) => {
      const value = state.vars.get(`env:${name.toLowerCase()}`);
      return value ? value.join(' ') : UNKNOWN;
    });
    for (let index = 0; index < text.length; index += 1) {
      const char = text[index];
      if (char === '"') {
        quoted = !quoted;
        word ??= newWord();
        word.quoted = true;
      } else if (!quoted && char === '^') {
        index += 1;
        word = makeWord((word?.text ?? '') + (text[index] ?? ''));
      } else if (!quoted && /[&|()]/.test(char)) {
        endCommand();
        piped = char === '|' && text[index + 1] !== '|';
      } else if (!quoted && /[<>]/.test(char)) {
        if (word && /^\d$/.test(word.text)) word = null;
        endWord();
        const [operator] = /^(?:>>|[<>]&?)/.exec(text.slice(index));
        redirect = { operator };
        index += operator.length - 1;
      } else if (!quoted && /[\s,;=]/.test(char)) {
        endWord();
      } else {
        word ??= newWord();
        word.text += char;
        if (char === UNKNOWN || char === '%' || char === '!') word.unknown = true;
        if (!quoted && '*?'.includes(char)) word.glob = true;
      }
    }
    if (quoted) throw new UnreadableCommand('a quote that is not closed');
    endCommand();
  }
}

export function parseShell(dialect, source, state, run) {
  if (dialect === 'cmd') parseCmd(source, state, run);
  else new (dialect === 'powershell' ? PowerShell : Bash)(source, state, run).parse(0);
}
