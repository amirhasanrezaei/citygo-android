// Isolated loopback-only fixture for emulator tests. Never used by npm start.
import { openDatabase } from '../database.js';
import { queueNotifications } from '../notifications.js';
import { createApi } from '../server.js';

const db = openDatabase(':memory:', true);
const api = createApi(db, {
  development: true, otpSecret: 'emulator-fixture-only', generateCode: () => 135790,
  sendOtp: async () => {}, resend: 0, traceHttp: true,
});
const [handleApi] = api.listeners('request');
api.removeListener('request', handleApi);
const droppedWalletKeys = new Set();
const droppedSearches = new Map();
const catalogPages = { restaurants: [], foods: [] };
const warmedSockets = new WeakSet();
const seenSockets = new WeakSet();
const authenticationWrites = new Set(['/otp/request', '/otp/verify', '/logout']);
let authenticationFault;
let verificationRequests = 0;
let timedOutSearch = false;
let catalogOffline = false;
let walletFault;
let walletStats;
function resetWalletStats() {
  walletStats = { posts: 0, reusedPosts: 0, lookups: 0, profileReads: 0, balanceReads: 0,
    canceledWalletReads: 0, postKeys: new Set(), lookupKeys: new Set() };
}
resetWalletStats();
api.on('request', (request, response) => {
  const url = new URL(request.url, 'http://127.0.0.1');
  const reused = seenSockets.has(request.socket);
  seenSockets.add(request.socket);
  const query = url.searchParams.get('q');
  const trace = request.headers['x-citygo-trace'];
  const reply = (data, status = 200) => {
    response.writeHead(status, { 'Content-Type': 'application/json' });
    response.end(JSON.stringify(data));
  };
  const fault = (kind, status = null) =>
    console.log(JSON.stringify({ trace, method: request.method, path: url.pathname, kind, status }));
  if (request.method === 'POST' && url.pathname === '/fixture/authentication-fault') {
    authenticationFault = url.searchParams.get('fault');
    reply({});
    return;
  }
  if (url.pathname === '/fixture/authentication-state') {
    const phone = url.searchParams.get('phone');
    const sessions = db.prepare(`SELECT count(*) AS total FROM sessions
      JOIN accounts ON accounts.id=sessions.account_id WHERE accounts.phone=?`).get(phone).total;
    const codes = db.prepare('SELECT count(*) AS total FROM otp WHERE phone=?').get(phone).total;
    reply({ sessions, codes, verificationRequests });
    return;
  }
  if (request.method === 'POST' && authenticationWrites.has(url.pathname)) {
    if (url.pathname === '/otp/verify') verificationRequests++;
    if (authenticationFault === 'closed-idle' && reused) {
      fault('auth_stale_socket');
      response.destroy();
      return;
    }
    if (authenticationFault === 'retry-after' && url.pathname === '/otp/verify') {
      authenticationFault = undefined;
      fault('auth_http_503', 503);
      response.setHeader('Retry-After', '0');
      reply({ error: 'server_error' }, 503);
      return;
    }
    if (authenticationFault === 'lost-verify' && url.pathname === '/otp/verify') {
      authenticationFault = undefined;
      const end = response.end.bind(response);
      response.end = payload => {
        if (response.statusCode !== 200) return end(payload);
        fault('auth_verify_committed_response_lost', 200);
        response.destroy();
      };
    }
  }
  if (url.pathname === '/fixture/pages') {
    reply(catalogPages);
    return;
  }
  if (url.pathname === '/fixture/warm') {
    warmedSockets.add(request.socket);
    if (url.searchParams.has('hold')) setTimeout(() => reply({}), 250);
    else reply({});
    return;
  }
  if (url.pathname === '/fixture/disconnect') {
    if (warmedSockets.delete(request.socket)) {
      fault('pooled_disconnect');
      response.destroy();
    } else reply({ fresh: true });
    return;
  }
  if (url.pathname === '/fixture/http-error') {
    const status = Number(url.searchParams.get('status'));
    fault('non_json_response', status);
    response.writeHead(status, { 'Content-Type': 'text/plain' });
    response.end('upstream error');
    return;
  }
  if (request.method === 'POST' && url.pathname === '/fixture/catalog-network') {
    catalogOffline = url.searchParams.get('offline') === 'true';
    response.writeHead(200, { 'Content-Type': 'application/json' });
    response.end('{}');
    return;
  }
  if (request.method === 'POST' && url.pathname === '/fixture/notify') {
    const sessions = db.prepare(`SELECT s.token_hash FROM sessions s JOIN accounts a ON a.id=s.account_id
      WHERE a.phone=?`).all(url.searchParams.get('phone'));
    queueNotifications(db, sessions);
    const ids = sessions.flatMap(({ token_hash: hash }) => db.prepare(`SELECT id FROM notifications
      WHERE session_hash=? ORDER BY id DESC LIMIT 1`).all(hash).map(row => row.id));
    response.writeHead(200, { 'Content-Type': 'application/json' });
    response.end(JSON.stringify({ ids }));
    return;
  }
  if (request.method === 'POST' && url.pathname === '/fixture/wallet-fault') {
    walletFault = url.searchParams.get('fault');
    if (url.searchParams.has('reset')) resetWalletStats();
    reply({});
    return;
  }
  if (url.pathname === '/fixture/wallet-state') {
    const { postKeys, lookupKeys, ...counts } = walletStats;
    reply({ ...counts, postKeys: postKeys.size, lookupKeys: lookupKeys.size,
      sameKey: postKeys.size === 1 && lookupKeys.size === 1 && postKeys.has([...lookupKeys][0]) });
    return;
  }
  if (request.method === 'GET' && url.pathname === '/wallet') {
    const stats = walletStats;
    if (url.searchParams.get('limit') === '1') stats.balanceReads++;
    if (walletFault === 'hold-reads') {
      response.on('close', () => {
        if (!response.writableFinished) {
          stats.canceledWalletReads++;
          fault('wallet_read_canceled');
        }
      });
      return; // The test leaves Wallet while its reads are still in flight.
    }
    if (walletFault === 'balance-error' && stats.posts > 0 && url.searchParams.get('limit') === '1') {
      walletFault = undefined;
      fault('balance_read_error', 503);
      reply({ error: 'server_error' }, 503);
      return;
    }
  }
  if (request.method === 'GET' && url.pathname === '/me') {
    walletStats.profileReads++;
    if (walletFault === 'profile-error') {
      walletFault = undefined;
      fault('profile_http_503', 503);
      reply({ error: 'server_error' }, 503);
      return;
    }
  }
  if (url.pathname === '/wallet/topup') {
    const key = request.headers['idempotency-key'];
    if (request.method === 'GET') {
      walletStats.lookups++;
      walletStats.lookupKeys.add(key);
      if (walletFault === 'hold-confirmation') {
        fault('topup_lookup_unavailable', 503);
        reply({ error: 'server_error' }, 503);
        return;
      }
    } else if (request.method === 'POST') {
      walletStats.posts++;
      if (reused) walletStats.reusedPosts++;
      walletStats.postKeys.add(key);
      if ((walletFault === 'reject-reused' && reused) ||
          (walletFault === 'drop-before-commit' && walletStats.posts === 1)) {
        fault(reused ? 'topup_stale_socket_before_commit' : 'topup_disconnected_before_commit');
        response.destroy();
        return;
      }
      const end = response.end.bind(response);
      response.end = payload => {
        const receipt = JSON.parse(payload);
        if (response.statusCode === 200 &&
            (walletFault === 'hold-confirmation' || receipt.amount === 23456) && !droppedWalletKeys.has(key)) {
          droppedWalletKeys.add(key);
          fault('topup_committed_response_lost', 200);
          response.destroy();
        } else end(payload);
      };
    }
  }
  if (url.pathname === '/search' && catalogOffline) {
    fault('catalog_offline');
    response.destroy();
    return;
  }
  if (url.pathname === '/search' && query === 'qa-timeout' && !timedOutSearch) {
    timedOutSearch = true;
    fault('no_response');
    // Leave the socket open to exercise the Android client's real call timeout.
    return;
  }
  if (url.pathname === '/search') {
    const pages = catalogPages[url.searchParams.get('type')];
    pages?.push({ query, offset: Number(url.searchParams.get('offset')) });
    if (query?.startsWith('offline-fixture-')) {
      if (!droppedSearches.has(query)) droppedSearches.set(query, trace);
      if (droppedSearches.get(query) === trace) {
        fault('search_disconnect');
        response.destroy();
        return;
      }
    }
    if (query === 'qa-stale-error') {
      setTimeout(() => {
        fault('stale_error', 503);
        if (!response.destroyed) reply({ error: 'server_error' }, 503);
      }, 1200);
      return;
    }
    if (query === 'pizza') {
      setTimeout(() => { if (!response.destroyed) handleApi(request, response); }, 1200);
      return;
    }
  }
  handleApi(request, response);
});
const port = Number(process.env.PORT ?? 8081);
api.listen(port, '127.0.0.1', () => console.log(`CityGo emulator fixture: http://127.0.0.1:${port}`));
