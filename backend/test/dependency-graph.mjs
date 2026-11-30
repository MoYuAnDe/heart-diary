import {readFileSync, readdirSync} from 'node:fs';
import {join, relative, resolve} from 'node:path';
import {fileURLToPath, pathToFileURL} from 'node:url';
import {SourceTextModule} from 'node:vm';

const root = resolve(process.argv[2] ?? fileURLToPath(new URL('../../', import.meta.url)));
const name = file => relative(root, file).replaceAll('\\', '/');
const src = join(root, 'backend/src');
const initial = readdirSync(src, {recursive: true, withFileTypes: true})
  .filter(entry => entry.isFile() && entry.name.endsWith('.mjs'))
  .map(entry => name(join(entry.parentPath, entry.name))).sort();
const modules = new Map();
const unresolved = [];
const dynamic = [];
const external = [];

function scan(file) {
  if (modules.has(file)) return;
  const absolute = join(root, file);
  const source = readFileSync(absolute, 'utf8');
  const edges = [];
  modules.set(file, edges);
  function add(specifier, kind) {
    if (!specifier.startsWith('.')) {
      external.push({from: file, specifier, kind});
      return;
    }
    const target = name(fileURLToPath(new URL(specifier, pathToFileURL(absolute))));
    edges.push({to: target, kind});
    if (target.endsWith('.mjs')) scan(target);
  }
  for (const {specifier} of new SourceTextModule(source, {identifier: file}).moduleRequests) {
    add(specifier, 'static');
  }
  // The parser reports static requests. Audit dynamic import and require call
  // sites separately, including the existing process launcher's computed target.
  for (const match of source.matchAll(/\b(import|require)\s*\(([^\n)]*)\)/g)) {
    const [, kind, expression] = match;
    const literal = /^\s*(['"])([^'"\\]+)\1\s*$/.exec(expression);
    if (literal) {
      add(literal[2], kind === 'import' ? 'dynamic' : 'require');
      if (kind === 'import') dynamic.push({from: file, targets: [literal[2]]});
    } else if (file === 'backend/src/restore/run-as.mjs' && kind === 'import' && expression === 'module') {
      // restore/manager.mjs supplies these two targets in separate processes.
      const targets = ['../server.mjs', '../backup/worker.mjs'];
      dynamic.push({from: file, targets, launcher: 'backend/src/restore/manager.mjs'});
      for (const target of targets) add(target, 'process-import');
    } else {
      unresolved.push({file, kind, expression});
    }
  }
}

for (const file of initial) scan(file);
const graph = new Map([...modules].sort().map(([file, edges]) =>
  [file, [...new Set(edges.map(edge => edge.to).filter(target => modules.has(target)))].sort()]));
const stack = [];
const active = new Set();
const index = new Map();
const low = new Map();
const cycles = [];

function visit(file) {
  index.set(file, index.size);
  low.set(file, index.get(file));
  stack.push(file);
  active.add(file);
  for (const target of graph.get(file)) {
    if (!index.has(target)) {
      visit(target);
      low.set(file, Math.min(low.get(file), low.get(target)));
    } else if (active.has(target)) {
      low.set(file, Math.min(low.get(file), index.get(target)));
    }
  }
  if (low.get(file) !== index.get(file)) return;
  const component = [];
  let member;
  do {
    member = stack.pop();
    active.delete(member);
    component.push(member);
  } while (member !== file);
  if (component.length > 1 || graph.get(file).includes(file)) cycles.push(component.sort());
}

for (const file of graph.keys()) if (!index.has(file)) visit(file);
const edges = [...modules].sort().flatMap(([from, targets]) =>
  targets.map(({to, kind}) => ({from, to, kind})));
const reverseAssembly = edges.filter(edge => edge.to === 'backend/src/server.mjs' && edge.kind !== 'process-import');
const serviceBoundaryViolations = edges.filter(({from, to}) =>
  (/^backend\/src\/entries\/(service|v2|favorite)\.mjs$/.test(from) && to === 'backend/src/history/service.mjs') ||
  (/^backend\/src\/(trash\/service|commands\/execute)\.mjs$/.test(from) && to === 'backend/src/features/wishes.mjs'));
const runtimeBoundaryViolations = edges.filter(({from, to}) => from.startsWith('backend/src/') &&
  !to.startsWith('backend/src/') && !to.startsWith('protocol/'));
console.log(JSON.stringify({
  backendModules: initial.length, scannedModules: modules.size, edges, cycles,
  dynamic, unresolved, reverseAssembly, serviceBoundaryViolations, runtimeBoundaryViolations,
  externalSpecifiers: [...new Set(external.map(edge => edge.specifier))].sort(),
}, null, 2));
if (cycles.length || unresolved.length || reverseAssembly.length || serviceBoundaryViolations.length || runtimeBoundaryViolations.length) process.exitCode = 1;
