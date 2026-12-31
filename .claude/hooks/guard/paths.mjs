// Turns the paths of a command into real paths, and says which ones may be deleted, mounted or
// read. Everything is compared after following links and junctions.
import { existsSync, readFileSync, readdirSync, realpathSync, statSync } from 'node:fs';
import { homedir, tmpdir } from 'node:os';
import { basename, dirname, isAbsolute, join, relative, resolve, sep } from 'node:path';

const WINDOWS = process.platform === 'win32';

// What a build or a test run writes again. node_modules is not here on purpose: deleting it
// from a session that cannot follow junctions leaves the computer without a working install.
export const GENERATED = [
  'backend/target',
  'frontend/dist',
  'frontend/.angular',
  'frontend/coverage',
  'frontend/generated',
  'e2e/test-results',
  'e2e/playwright-report',
];

const MAX_ENTRIES = 60_000;

/** The real path, even when its last parts do not exist yet. */
export function real(path) {
  const missing = [];
  for (let current = path; ; current = dirname(current)) {
    try {
      return join(realpathSync.native(current), ...missing);
    } catch {
      if (dirname(current) === current) return path;
      missing.unshift(basename(current));
    }
  }
}

/** Whether `path` is `folder` or is inside it. Both must be real paths. */
export function isInside(path, folder) {
  const way = relative(folder, path);
  return way === '' || (way !== '..' && !way.startsWith(`..${sep}`) && !isAbsolute(way));
}

export function expandBraces(text) {
  // {a..c} could give anything in between.
  text = text.replace(/\{[^{},]*\.\.[^{},]*\}/g, '*');
  const match = /^(.*?)\{([^{}]*,[^{}]*)\}(.*)$/s.exec(text);
  if (!match) return [text];
  return match[2].split(',').flatMap((part) => expandBraces(match[1] + part + match[3]));
}

export class Paths {
  constructor(root, { temp = tmpdir(), home = homedir() } = {}) {
    this.root = real(resolve(root));
    this.temp = real(temp);
    this.home = real(home);
    this.scratch = join(this.temp, 'claude');
    this.worktrees = `${this.root}-worktrees`;
  }

  /** The absolute path of a word, or null when it cannot be known. */
  absolute(text, { cwd, dialect, wsl = false, remote = false }) {
    let path = text
      .replace(/^filesystem::/i, '')
      .replace(/^[\\/]{2}[?.][\\/](?:UNC(?=[\\/]))?/i, (prefix) =>
        /UNC$/i.test(prefix) ? '\\' : '',
      )
      .replace(
        /^[\\/]{2}(?:localhost|127\.0\.0\.1|\[?::1\]?|[\w-]+)[\\/]([a-z])\$(?=[\\/]|$)/i,
        '$1:',
      );
    // A longer text is not a path but a list of them, such as a Java class path.
    if (remote || path.includes('\0') || path.length > 1000) return null;
    if (/^~(?=$|[\\/])/.test(path)) path = this.home + path.slice(1);
    if (WINDOWS) {
      if (dialect === 'bash') path = path.replace(/^\/\/(?=[a-z]\/)/i, '/');
      // A network path: looking at it could take seconds, and it is never part of the project.
      if (/^[\\/]{2}/.test(path)) return null;
      const drive = /^\/(?:mnt\/|cygdrive\/)?([a-z])(?=$|\/)/i.exec(path);
      if (drive && dialect !== 'cmd') path = `${drive[1]}:/${path.slice(drive[0].length)}`;
      else if (wsl && path.startsWith('/')) return null;
      else if (dialect === 'bash' && /^\/tmp(?=$|\/)/.test(path)) path = this.temp + path.slice(4);
      // "C:file" depends on the folder of that drive, and "HKCU:\x" is not a file.
      if (/^[a-z]:(?![\\/])./i.test(path) || /^\w{2,}:/.test(path)) return null;
      if (/^[a-z]:$/i.test(path)) path += '\\';
    }
    if (isAbsolute(path)) return resolve(path);
    return cwd ? resolve(cwd, path) : null;
  }

  isProject(path) {
    const target = real(path);
    return isInside(target, this.root) || isInside(target, real(this.worktrees));
  }

  /** Whether mounting this folder gives access to the project. */
  exposesProject(path) {
    const target = real(path);
    return this.isProject(path) || isInside(this.root, target);
  }

  /** The files that turn the protection on. */
  isProtection(path) {
    const target = real(path);
    const claude = join(this.root, '.claude');
    return (
      target === claude ||
      isInside(target, join(claude, 'hooks')) ||
      [
        join(claude, 'settings.json'),
        join(claude, 'settings.local.json'),
        join(this.home, '.claude', 'settings.json'),
      ].some((file) => isInside(target, file) || target.toLowerCase() === file.toLowerCase())
    );
  }

  /** Why `path` cannot be deleted recursively, or null when it can. */
  whyNotDelete(path) {
    // With a wildcard, what matters is the folder that holds it.
    const parts = path.split(/[\\/]/);
    const wildcard = parts.findIndex((part) => /[*?[\]]/.test(part) && !existsSync(path));
    if (wildcard >= 0) {
      if (parts.slice(wildcard).includes('..')) return 'la ruta sube de carpeta tras un comodín';
      path = parts.slice(0, wildcard).join(sep) + (wildcard === 1 ? sep : '');
    }
    const target = real(path);
    const scratch = real(this.scratch);
    // The scratch folder itself holds the files of other sessions too.
    const inScratch = target !== scratch && isInside(target, scratch);
    const generated = GENERATED.map((folder) => join(this.root, folder)).find((folder) =>
      isInside(target, folder),
    );
    if (!inScratch && !generated) {
      return isInside(target, this.root)
        ? 'no es una carpeta generada'
        : 'está fuera del repositorio y de %TEMP%\\claude';
    }
    if (!inScratch && relative(generated, target).split(sep).includes('node_modules')) {
      return 'es un node_modules';
    }
    return this.linkOut(target, inScratch ? scratch : generated);
  }

  /** Looks for a link or a junction that leaves `zone`. */
  linkOut(folder, zone) {
    const pending = [folder];
    let count = 0;
    while (pending.length > 0) {
      const current = pending.pop();
      let entries;
      try {
        entries = readdirSync(current, { withFileTypes: true });
      } catch (error) {
        if (['ENOENT', 'ENOTDIR'].includes(error.code)) continue;
        return `no se puede revisar ${current}`;
      }
      for (const entry of entries) {
        count += 1;
        if (count > MAX_ENTRIES)
          return 'tiene demasiados ficheros para revisarla; bórrala por partes';
        const path = join(current, entry.name);
        if (entry.isSymbolicLink()) {
          let target;
          try {
            target = realpathSync.native(path);
          } catch {
            // A broken link leads nowhere: deleting it deletes only the link.
            continue;
          }
          if (!isInside(target, zone)) return `contiene un enlace que lleva fuera: ${path}`;
        } else if (entry.isDirectory()) pending.push(path);
      }
    }
    return null;
  }

  /** The .env files and the .ssh folder that a recursive search from `folder` would read. */
  secretsUnder(folder) {
    const target = real(folder);
    const places = [
      '',
      'infra',
      'infra/staging',
      'infra/e2e',
      'frontend',
      'backend',
      'e2e',
      'mobile',
    ];
    const found = [];
    for (const place of places) {
      const path = join(this.root, place);
      if (!isInside(path, target)) continue;
      try {
        found.push(
          ...readdirSync(path)
            .filter(isEnvFile)
            .map((name) => join(path, name)),
        );
      } catch {
        // The folder does not exist.
      }
    }
    const ssh = join(this.home, '.ssh');
    if (isInside(ssh, target) && existsSync(ssh)) found.push(ssh);
    return found;
  }

  /** Whether a path with wildcards matches a .env that exists. */
  matchesEnv(path) {
    const pattern = globPattern(basename(path));
    try {
      return readdirSync(dirname(path)).some((name) => isEnvFile(name) && pattern.test(name));
    } catch {
      return false;
    }
  }

  /** The branch checked out in `folder`, read from .git without starting git. */
  branch(folder) {
    const checkout = this.checkout(folder);
    if (!checkout) return null;
    const git = join(checkout, '.git');
    const directory = statSync(git).isFile()
      ? resolve(checkout, /^gitdir: (.+)$/m.exec(readFileSync(git, 'utf8'))[1].trim())
      : git;
    const head = readFileSync(join(directory, 'HEAD'), 'utf8').trim();
    return /^ref: refs\/heads\/(.+)$/.exec(head)?.[1] ?? null;
  }

  /** The folder with the .git of the repository that `folder` is in, or null. */
  checkout(folder) {
    for (let current = real(folder); ; current = dirname(current)) {
      if (existsSync(join(current, '.git'))) return current;
      if (dirname(current) === current) return null;
    }
  }
}

export function isEnvFile(name) {
  // Windows ignores the dots and the spaces at the end of a name.
  const clean = name.replace(/[. ]+$/, '');
  return /^\.env(?:\..+)?$/i.test(clean) && !/\.example$/i.test(clean);
}

/**
 * Whether a word names a .env file or something in .ssh. With `wildcards`, also a pattern that
 * would match one: 'all' for any pattern, 'dot' as Bash does, where `*` skips hidden files.
 */
export function isSecret(text, { wildcards = null } = {}) {
  return text
    .replace(/::?\$DATA$/i, '')
    .replace(/\[\[:\w+:\]\]/g, '?')
    .split(/[\\/=:@,]/)
    .some((part) => {
      if (/^\.ssh[. ]*$/i.test(part) || isEnvFile(part)) return true;
      if (!wildcards || !/[*?[]/.test(part)) return false;
      if (wildcards === 'dot' && !part.startsWith('.')) return false;
      const pattern = globPattern(part);
      return ['.env', '.env.local', '.env.staging', '.ssh'].some((name) => pattern.test(name));
    });
}

/** A file name with wildcards, as a regular expression. */
export function globPattern(glob) {
  const source = glob.replace(/\[!?[^\]]*\]|[^]/g, (part) => {
    if (part === '*') return '.*';
    if (part === '?') return '.';
    if (part.length > 1) return part.replace(/^\[!/, '[^').replace(/\\/g, '\\\\');
    return part.replace(/[\\^$.|+(){}[\]]/, '\\$&');
  });
  try {
    return new RegExp(`^${source}$`, 'i');
  } catch {
    return /^/;
  }
}
