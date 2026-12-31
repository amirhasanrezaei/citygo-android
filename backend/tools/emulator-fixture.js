// Isolated loopback-only fixture for emulator tests. Never used by npm start.
import { openDatabase } from '../database.js';
import { queueNotifications } from '../notifications.js';
import { createApi } from '../server.js';

const db = openDatabase(':memory:', true);
const api = createApi(db, {
  development: true, otpSecret: 'emulator-fixture-only', generateCode: () => 135790,
  sendOtp: async () => {}, resend: 0,
});
const [handleApi] = api.listeners('request');
api.removeListener('request', handleApi);
const droppedWalletKeys = new Set();
const droppedSearches = new Set();
const restaurantOffsets = new Set();
let timedOutSearch = false;
let catalogOffline = false;
api.on('request', (request, response) => {
  const url = new URL(request.url, 'http://127.0.0.1');
  if (request.method === 'GET' && url.pathname === '/fixture/restaurant-pages') {
    response.writeHead(200, { 'Content-Type': 'application/json' });
    response.end(JSON.stringify({ offsets: [...restaurantOffsets] }));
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
  if (url.pathname === '/wallet/topup') {
    const end = response.end.bind(response);
    response.end = payload => {
      const key = request.headers['idempotency-key'];
      const receipt = JSON.parse(payload);
      if (receipt.amount === 23456 && !droppedWalletKeys.has(key)) {
        droppedWalletKeys.add(key);
        response.destroy();
      } else end(payload);
    };
  }
  const query = url.searchParams.get('q');
  if (url.pathname === '/search' && catalogOffline) {
    response.destroy();
    return;
  }
  if (url.pathname === '/search' && query === 'qa-timeout' && !timedOutSearch) {
    timedOutSearch = true;
    // Leave the socket open to exercise the Android client's real call timeout.
    return;
  }
  if (url.pathname === '/search' && url.searchParams.get('type') === 'restaurants') {
    restaurantOffsets.add(Number(url.searchParams.get('offset')));
  }
  if (url.pathname === '/search' && query?.startsWith('offline-fixture-') && !droppedSearches.has(query)) {
    droppedSearches.add(query);
    response.destroy();
    return;
  }
  const slowSearch = url.pathname === '/search' && query === 'pizza';
  if (slowSearch) setTimeout(() => handleApi(request, response), 1200);
  else handleApi(request, response);
});
const port = Number(process.env.PORT ?? 8081);
api.listen(port, '127.0.0.1', () => console.log(`CityGo emulator fixture: http://127.0.0.1:${port}`));
