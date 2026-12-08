// Runs `vitest run` from this package's directory with an upper-case drive letter.
//
// On Windows, a working directory spelled with a lower-case drive (d:\...), which Maven and some
// shells use, makes Vitest load its own modules twice and fail in every describe(). Starting it
// from one canonical spelling of the path avoids that; elsewhere this is a plain `vitest run`.
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const dir = fileURLToPath(new URL('..', import.meta.url)).replace(/^([a-z]):/, (_, d) => `${d.toUpperCase()}:`);
const result = spawnSync(process.execPath, ['node_modules/vitest/vitest.mjs', 'run', ...process.argv.slice(2)], {
  cwd: dir,
  stdio: 'inherit',
});
process.exit(result.status ?? 1);
