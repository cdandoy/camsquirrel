// Makes the test environment: the first account and two cameras of the mock server, through the API, as a user does it.
// Use it on a new installation, while the backend runs: node mock-cameras/test-environment.mjs
import { pbkdf2Sync, randomBytes } from 'node:crypto';
import { resolve } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

// Only for a test environment on this computer.
const ACCOUNT = { name: 'admin', password: 'dev' };
const CAMERAS = 2;

function fail(message) {
  console.error(message);
  process.exit(1);
}

// Without this file, it would be the installation with the real cameras.
try {
  process.loadEnvFile(fileURLToPath(new URL('../.env', import.meta.url)));
} catch {
  fail('This folder has no file .env, see .env.example.');
}
const { MICRONAUT_SERVER_PORT: backend, CAMSQUIRREL_SIMULATED_CAMERA_PORT: cameraPort, CAMSQUIRREL_DATA_DIR: data } = process.env;
if (!backend || !cameraPort || !data) fail('The file .env needs MICRONAUT_SERVER_PORT, CAMSQUIRREL_SIMULATED_CAMERA_PORT and CAMSQUIRREL_DATA_DIR.');

/** Directly in the database: the application refuses such a short password. The format is that of Passwords.java. */
function setPassword() {
  const iterations = 600_000, salt = randomBytes(16);
  const hash = pbkdf2Sync(ACCOUNT.password, salt, iterations, 32, 'sha256');
  const database = new DatabaseSync(resolve(fileURLToPath(new URL('..', import.meta.url)), data, 'camsquirrel.db'), { timeout: 5000 });
  database.prepare('UPDATE app_user SET password = ? WHERE name = ?').run(`${iterations}$${salt.toString('base64')}$${hash.toString('base64')}`, ACCOUNT.name);
  database.close();
}

let cookie = '';
async function post(path, body) {
  const response = await fetch(`http://127.0.0.1:${backend}/api${path}`, {
    method: 'POST', headers: { 'Content-Type': 'application/json', Cookie: cookie }, body: JSON.stringify(body),
  }).catch(() => fail(`The backend does not answer on port ${backend}.`));
  const text = await response.text();
  if (!response.ok) fail(`${path}: ${response.status} ${text}`);
  cookie = response.headers.getSetCookie().map((c) => c.split(';')[0]).join('; ') || cookie;
  return text && JSON.parse(text);
}

await post('/auth/setup', { name: ACCOUNT.name, password: randomBytes(16).toString('hex') });
setPassword();
for (let i = 1; i <= CAMERAS; i++) {
  const camera = { name: `Camera ${i}`, host: '127.0.0.1', port: Number(cameraPort), path: `/stream${i}` };
  const test = await post('/cameras/test', { camera });
  console.log(`${camera.name}: ${test.message}`);
  await post('/cameras', camera);
}
console.log(`The test environment is ready. The account "${ACCOUNT.name}" is in mock-cameras/test-environment.mjs.`);
