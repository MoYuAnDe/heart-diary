import {createRequire} from 'node:module';
import {dirname, join} from 'node:path';

const require = createRequire(import.meta.url);
const NativeDatabase = require('better-sqlite3');
export const bindingPath = join(dirname(require.resolve('better-sqlite3/package.json')),
  'build', 'Release', 'better_sqlite3.node');

export default function Database(file, options = {}) {
  return new NativeDatabase(file, {...options, nativeBinding: bindingPath});
}
