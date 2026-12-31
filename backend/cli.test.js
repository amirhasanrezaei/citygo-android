import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createInterface } from 'node:readline';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

test('the development CLI recovers after a real outage and preserves login and wallet', { timeout: 15000 }, async t => {
  const directory = mkdtempSync(join(tmpdir(), 'citygo-cli-qa-'));
  const processes = [];
  async function stop(process) {
    if (process.exitCode !== null || process.signalCode !== null) return;
    const exited = once(process, 'exit');
    process.kill();
    await exited;
  }
  t.after(async () => {
    for (const child of processes) await stop(child);
    rmSync(directory, { recursive: true, force: true });
  });

  async function start(port) {
    const child = spawn(process.execPath, [fileURLToPath(new URL('./server.js', import.meta.url))], {
      env: { ...process.env, HOST: '127.0.0.1', PORT: String(port), CITYGO_MODE: 'development',
        CITYGO_DB: join(directory, 'qa.sqlite'), FCM_PROJECT_ID: '' },
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    processes.push(child);
    let errors = '';
    child.stderr.setEncoding('utf8').on('data', chunk => { errors += chunk; });
    const lines = createInterface({ input: child.stdout })[Symbol.asyncIterator]();
    async function match(pattern) {
      for (let line = await lines.next(); !line.done; line = await lines.next()) {
        const found = pattern.exec(line.value);
        if (found) return found[1];
      }
      assert.fail(`Development server ended before ${pattern}: ${errors}`);
    }
    const assignedPort = Number(await match(/CityGo API listening on 127\.0\.0\.1:(\d+)/));
    return { child, match, assignedPort, root: `http://127.0.0.1:${assignedPort}` };
  }

  const first = await start(0);
  async function call(path, body, headers = {}) {
    const response = await fetch(first.root + path, {
      method: body === undefined ? 'GET' : 'POST',
      headers: { 'Content-Type': 'application/json', ...headers },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(3000),
    });
    assert.equal(response.status, 200, path);
    return response.json();
  }
  assert.deepEqual(await call('/health'), { ok: true });
  const phone = '09120000001';
  // Register the stdout reader before requesting delivery.
  const pendingCode = first.match(/DEV OTP \+989120000001: (\d{6})/);
  await call('/otp/request', { phone });
  const session = await call('/otp/verify', { phone, code: await pendingCode });
  const headers = { Authorization: `Bearer ${session.token}`, 'Idempotency-Key': 'cli-restart-topup' };
  const receipt = await call('/wallet/topup', { amount: 100_000 }, headers);
  await stop(first.child);
  await assert.rejects(call('/health'), /fetch failed/);
  await assert.rejects(call('/otp/request', { phone }), /fetch failed/);
  await assert.rejects(call('/otp/verify', { phone, code: '000000' }), /fetch failed/);

  await start(first.assignedPort);
  assert.deepEqual(await call('/health'), { ok: true });
  assert.equal((await call('/me', undefined, headers)).id, session.account.id);
  assert.deepEqual(await call('/wallet/topup', { amount: 100_000 }, headers), receipt);
  const wallet = await call('/wallet', undefined, headers);
  assert.equal(wallet.balance, 100_000);
  assert.deepEqual(wallet.items, [receipt]);
});
