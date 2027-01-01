import { createServer } from 'node:http';
import { performance } from 'node:perf_hooks';
import { randomBytes, randomUUID } from 'node:crypto';
import { pathToFileURL } from 'node:url';
import { authentication, hash, smsSender } from './auth.js';
import { cart, editFood, editRestaurant, menu, restaurantFor, search, updateCart } from './catalog.js';
import { openDatabase, transaction } from './database.js';
import { pendingNotifications, queueNotifications, startPushDispatcher } from './notifications.js';
import { ApiError, fail, text } from './validation.js';
import { postTransaction, topUpResult, wallet } from './wallet.js';

async function jsonBody(request) {
  const chunks = [];
  let size = 0;
  for await (const chunk of request) {
    size += chunk.length;
    if (size > 16_384) fail(413, 'invalid_input');
    chunks.push(chunk);
  }
  let body;
  try { body = JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}'); }
  catch { fail(400, 'invalid_input'); }
  if (!body || typeof body !== 'object' || Array.isArray(body)) fail(400, 'invalid_input');
  return body;
}

export function createApi(db, options) {
  const auth = authentication(db, options);
  async function route(request) {
    const url = new URL(request.url, 'http://localhost');
    const path = url.pathname;
    const method = request.method;
    const action = `${method} ${path}`;
    const body = ['POST', 'PUT', 'DELETE'].includes(method) ? await jsonBody(request) : {};
    if (action === 'GET /health') return { ok: true };
    if (action === 'POST /otp/request') return auth.request(body.phone);
    if (action === 'POST /otp/verify') return auth.verify(body.phone, body.code);

    const token = /^Bearer ([a-f0-9]{64})$/.exec(request.headers.authorization ?? '')?.[1];
    const sessionHash = token && hash(token);
    const account = sessionHash && db.prepare(`SELECT a.id,a.phone,a.name,a.email,a.role FROM accounts a
      JOIN sessions s ON s.account_id=a.id WHERE s.token_hash=?`).get(sessionHash);
    if (!account) fail(401, 'unauthorized');
    const requireRole = role => { if (account.role !== role) fail(403, 'forbidden'); };
    const id = account.id;
    switch (action) {
      case 'GET /me': return account;
      case 'PUT /me': {
        const name = text(body.name, 100, true);
        const email = text(body.email, 150);
        if (email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) fail(400, 'invalid_input');
        db.prepare('UPDATE accounts SET name=?,email=? WHERE id=?').run(name, email, id);
        return { ...account, name, email };
      }
      case 'POST /logout':
        db.prepare('DELETE FROM sessions WHERE token_hash=?').run(sessionHash);
        return { ok: true };
      case 'GET /wallet': return wallet(db, id, url);
      case 'GET /wallet/topup': return topUpResult(db, id, request.headers['idempotency-key']);
      case 'POST /wallet/topup': return postTransaction(db, id, 'topup', body.amount, request.headers['idempotency-key']);
      case 'POST /wallet/test-withdrawal':
        if (!options.development) fail(404, 'not_found');
        return postTransaction(db, id, 'withdrawal', body.amount, request.headers['idempotency-key']);
      case 'GET /search': requireRole('customer'); return search(db, url);
      case 'GET /cart': requireRole('customer'); return cart(db, id);
      case 'GET /restaurant': requireRole('restaurant'); return menu(db, restaurantFor(db, id).id, url);
      case 'PUT /restaurant': requireRole('restaurant'); return editRestaurant(db, id, body);
      case 'POST /restaurant/foods': requireRole('restaurant'); return editFood(db, id, method, null, body);
      case 'PUT /notifications/device': {
        const push = text(body.token, 512, true);
        transaction(db, () => {
          db.prepare('UPDATE sessions SET push_token=NULL WHERE push_token=?').run(push);
          db.prepare('UPDATE sessions SET push_token=? WHERE token_hash=?').run(push, sessionHash);
        });
        return { ok: true };
      }
      case 'POST /notifications/test':
        return queueNotifications(db, [{ token_hash: sessionHash }], body.delay ?? 10);
      case 'GET /notifications': return pendingNotifications(db, sessionHash);
    }
    let match = /^\/restaurants\/(\d+)$/.exec(path);
    if (match && method === 'GET') { requireRole('customer'); return menu(db, Number(match[1]), url); }
    match = /^\/restaurant\/foods\/(\d+)$/.exec(path);
    if (match && (method === 'PUT' || method === 'DELETE')) {
      requireRole('restaurant');
      return editFood(db, id, method, Number(match[1]), body);
    }
    match = /^\/cart\/(\d+)$/.exec(path);
    if (match && method === 'PUT') { requireRole('customer'); return updateCart(db, id, Number(match[1]), body); }
    match = /^\/notifications\/(\d+)$/.exec(path);
    if (match && method === 'DELETE') {
      db.prepare('DELETE FROM notifications WHERE id=? AND session_hash=?').run(Number(match[1]), sessionHash);
      return { ok: true };
    }
    fail(404, 'not_found');
  }

  return createServer(async (request, response) => {
    const requestId = randomUUID();
    if (options.traceHttp) {
      const started = performance.now();
      const trace = request.headers['x-citygo-trace'];
      const validTrace = typeof trace === 'string' && /^[a-f0-9-]{36}$/.test(trace);
      response.once('close', () => {
        console.log(JSON.stringify({
          method: request.method, path: request.url.split('?')[0], requestId,
          trace: validTrace ? trace : undefined, status: response.headersSent ? response.statusCode : null,
          finished: response.writableFinished, elapsedMs: Math.round(performance.now() - started),
        }));
      });
    }
    const send = (status, value) => {
      response.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8',
        'Cache-Control': 'no-store', 'X-Request-Id': requestId });
      response.end(JSON.stringify(value));
    };
    try { send(200, await route(request)); }
    catch (error) {
      if (error instanceof ApiError) send(error.status, { error: error.message, requestId });
      else {
        console.error(`Request ${requestId}:`, error);
        send(500, { error: 'server_error', requestId });
      }
    }
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const env = process.env;
  const development = env.CITYGO_MODE === 'development';
  if (!development && (env.OTP_SECRET?.length ?? 0) < 32) throw new Error('Set OTP_SECRET (32+ characters)');
  const sendOtp = smsSender(env, development);
  const db = openDatabase(env.CITYGO_DB ?? (development ? 'citygo-dev.sqlite' : 'citygo.sqlite'), development);
  const server = createApi(db, { development, sendOtp, otpSecret: env.OTP_SECRET ?? randomBytes(32),
    traceHttp: env.CITYGO_HTTP_TRACE === '1' });
  startPushDispatcher(db, env.FCM_PROJECT_ID);
  server.listen(Number(env.PORT ?? 8080), env.HOST ?? '127.0.0.1', () => {
    console.log(`CityGo API listening on ${server.address().address}:${server.address().port}`);
  });
}
