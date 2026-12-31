// The screens of the application, read from its routes with the TypeScript parser: app.routes.ts
// and every file it loads, with the sections of «Configuración». A redirection is not a screen, and
// neither is the frame around other routes.
//
// A route written in a way this does not know is an error, never a screen left out: otherwise a new
// screen could go without its page in the guide and nobody would hear of it.
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import ts from 'typescript';

/** What a route may have and does not change which screens there are. */
const IGNORED = new Set([
  'canActivate',
  'canActivateChild',
  'canDeactivate',
  'canMatch',
  'data',
  'pathMatch',
  'providers',
  'resolve',
  'title',
]);
const KNOWN = new Set([
  'path',
  'redirectTo',
  'children',
  'loadChildren',
  'component',
  'loadComponent',
]);

/** The addresses of every screen, such as `/pacientes/:id`, in the order of the routes. */
export function readScreens(app) {
  const screens = readRoutes(join(app, 'app.routes.ts'), 'routes', '', app);
  return [...new Set(screens)];
}

function readRoutes(path, name, parent, app) {
  const file = parse(path);
  return fromArray(constant(file, name, app), { file, parent, app });
}

function parse(path) {
  if (!existsSync(path)) {
    throw new Error(`no existe ${path}`);
  }
  return ts.createSourceFile(path, readFileSync(path, 'utf8'), ts.ScriptTarget.Latest, true);
}

function fail(node, file, app, why) {
  const { line } = file.getLineAndCharacterOfPosition(node.getStart(file));
  const where = `${relative(app, file.fileName).replaceAll('\\', '/')}:${line + 1}`;
  throw new Error(`${where}: ${why}. Enseña a leerlo a frontend/scripts/guide/screens.mjs`);
}

/** What a constant of the file is initialised with. */
function constant(file, name, app) {
  for (const statement of file.statements) {
    if (!ts.isVariableStatement(statement)) continue;
    for (const declaration of statement.declarationList.declarations) {
      if (declaration.name.getText(file) === name && declaration.initializer) {
        return declaration.initializer;
      }
    }
  }
  return fail(file, file, app, `no se encuentra la constante «${name}»`);
}

function fromArray(node, context) {
  const { file, app } = context;
  if (!ts.isArrayLiteralExpression(node)) {
    fail(node, file, app, 'las rutas no son una lista escrita en el fichero');
  }
  return node.elements.flatMap((element) => {
    if (ts.isObjectLiteralExpression(element)) return fromRoute(element, context);
    if (ts.isSpreadElement(element)) return fromSections(element.expression, context);
    return fail(element, file, app, 'no se entiende esta ruta');
  });
}

/** The properties of an object, by name. */
function properties(node, { file, app }) {
  return new Map(
    node.properties.map((property) => {
      if (!ts.isPropertyAssignment(property)) {
        fail(property, file, app, 'la ruta tiene algo que no es «propiedad: valor»');
      }
      return [property.name.getText(file), property.initializer];
    }),
  );
}

function fromRoute(node, context) {
  const { file, parent, app } = context;
  const route = properties(node, context);
  for (const name of route.keys()) {
    if (!KNOWN.has(name) && !IGNORED.has(name)) {
      fail(node, file, app, `no se sabe si «${name}» cambia qué pantallas hay`);
    }
  }
  if (route.has('redirectTo')) return [];
  const path = route.get('path');
  if (!path || !ts.isStringLiteralLike(path)) {
    fail(node, file, app, 'la ruta no tiene un «path» escrito como texto');
  }
  const address = path.text === '' ? parent : `${parent}/${path.text}`;
  if (route.has('children')) {
    // With a component it is the frame of the routes inside, unless its own address has none.
    if (
      (route.has('component') || route.has('loadComponent')) &&
      !hasOwnAddress(route.get('children'), context)
    ) {
      fail(node, file, app, 'la ruta tiene pantalla y rutas dentro, pero ninguna con «path» vacío');
    }
    return fromArray(route.get('children'), { ...context, parent: address });
  }
  if (route.has('loadChildren')) {
    const { from, name } = lazy(route.get('loadChildren'), context);
    return readRoutes(resolve(dirname(file.fileName), `${from}.ts`), name, address, app);
  }
  if (!route.has('component') && !route.has('loadComponent')) {
    fail(node, file, app, 'la ruta no tiene pantalla, rutas dentro ni redirección');
  }
  return [address === '' ? '/' : address];
}

/** Tells whether one of the routes is the one with an empty path. */
function hasOwnAddress(children, { file }) {
  return (
    ts.isArrayLiteralExpression(children) &&
    children.elements.some(
      (child) =>
        ts.isObjectLiteralExpression(child) &&
        child.properties.some(
          (property) =>
            ts.isPropertyAssignment(property) &&
            property.name.getText(file) === 'path' &&
            ts.isStringLiteralLike(property.initializer) &&
            property.initializer.text === '',
        ),
    )
  );
}

/** `() => import('./file').then((m) => m.NAME)`. */
function lazy(node, { file, app }) {
  const text = node.getText(file).replace(/\s+/g, ' ');
  const match =
    /^\(\) => import\( ?'(\.[^']+)' ?\) ?\.then\( ?\(?(\w+)\)? => \2\.(\w+),? ?\)$/.exec(text);
  return match
    ? { from: match[1], name: match[3] }
    : fail(node, file, app, 'no se entiende de dónde se cargan las rutas');
}

/** `...SECTIONS.map(sectionRoute)`: one screen per entry, whose address is its `path`. */
function fromSections(node, context) {
  const { file, parent, app } = context;
  const [, list, builder] = /^(\w+)\.map\((\w+)\)$/.exec(node.getText(file)) ?? [];
  const build = file.statements.find(
    (statement) => ts.isFunctionDeclaration(statement) && statement.name?.text === builder,
  );
  const [parameter] = build?.parameters ?? [];
  const returned = build?.body?.statements[0];
  if (
    !parameter ||
    build.body.statements.length !== 1 ||
    !ts.isReturnStatement(returned) ||
    !returned.expression ||
    !ts.isObjectLiteralExpression(returned.expression)
  ) {
    fail(node, file, app, 'no se entiende de dónde salen estas rutas');
  }
  const route = properties(returned.expression, context);
  const simple =
    route.get('path')?.getText(file) === `${parameter.name.getText(file)}.path` &&
    route.has('loadComponent') &&
    [...route.keys()].every(
      (name) => ['path', 'loadComponent'].includes(name) || IGNORED.has(name),
    );
  if (!simple) {
    fail(returned, file, app, 'la ruta de cada sección ya no es su «path» con una pantalla');
  }

  const source = importedFrom(file, list) ?? file;
  const entries = constant(source, list, app);
  if (!ts.isArrayLiteralExpression(entries)) {
    fail(entries, source, app, `«${list}» no es una lista escrita en el fichero`);
  }
  return entries.elements.map((entry) => {
    const path = ts.isObjectLiteralExpression(entry)
      ? properties(entry, { file: source, app }).get('path')
      : undefined;
    return path && ts.isStringLiteralLike(path)
      ? `${parent}/${path.text}`
      : fail(entry, source, app, 'la sección no tiene un «path» escrito como texto');
  });
}

function importedFrom(file, name) {
  for (const statement of file.statements) {
    const bindings = ts.isImportDeclaration(statement) && statement.importClause?.namedBindings;
    if (
      bindings &&
      ts.isNamedImports(bindings) &&
      bindings.elements.some((element) => element.name.text === name)
    ) {
      return parse(resolve(dirname(file.fileName), `${statement.moduleSpecifier.text}.ts`));
    }
  }
  return null;
}
