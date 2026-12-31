import assert from 'node:assert/strict';
import { once } from 'node:events';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { authentication, hash, phoneNumber } from './auth.js';
import { openDatabase } from './database.js';
import { queueNotifications } from './notifications.js';
import { createApi } from './server.js';
import { postTransaction } from './wallet.js';

const phone = index => `+98912000000${index}`;

async function fixture(t, development = true, databasePath = ':memory:') {
  const db = openDatabase(databasePath, true);
  const codes = new Map();
  let clock = Date.now();
  const api = createApi(db, { development, otpSecret: 'test-only', now: () => clock,
    sendOtp: async (destination, code) => codes.set(destination, code) });
  api.listen(0, '127.0.0.1');
  await once(api, 'listening');
  t.after(async () => { await new Promise(resolve => api.close(resolve)); db.close(); });
  const origin = `http://127.0.0.1:${api.address().port}`;
  async function request(path, { method = 'GET', body, token, key } = {}) {
    const response = await fetch(`${origin}${path}`, { method,
      headers: { ...(token && { Authorization: `Bearer ${token}` }),
        ...(key && { 'Idempotency-Key': key }), 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body) });
    return { status: response.status, data: await response.json() };
  }
  const post = (path, body, token, key) => request(path, { method: 'POST', body, token, key });
  async function login(index) {
    const number = phone(index);
    assert.equal((await post('/otp/request', { phone: number })).status, 200);
    const result = await post('/otp/verify', { phone: number, code: codes.get(number) });
    assert.equal(result.status, 200);
    return result.data.token;
  }
  return { api, db, request, post, login, codes, advance: ms => { clock += ms; } };
}

test('normalizes Persian and Arabic phone digits and rejects malformed input', () => {
  assert.equal(phoneNumber('۰۹۱۲ ۰۰۰ ۰۰۰۱'), phone(1));
  assert.equal(phoneNumber('٠٩١٢٠٠٠٠٠٠١'), phone(1));
  assert.throws(() => phoneNumber('123'), /invalid_phone/);
});

test('OTP expiry, invalid code, resend cooldown, single use, profile and revocation', async t => {
  const { post, request, codes, advance } = await fixture(t);
  const number = phone(1);
  const start = await post('/otp/request', { phone: number });
  assert.deepEqual(start.data, { expiresIn: 180, resendIn: 30 });
  assert.equal((await post('/otp/request', { phone: number })).status, 429);
  assert.equal((await post('/otp/verify', { phone: number, code: 'bad' })).data.error, 'otp_invalid');
  advance(181_000);
  assert.equal((await post('/otp/verify', { phone: number, code: codes.get(number) })).data.error, 'otp_expired');
  assert.equal((await post('/otp/request', { phone: number })).status, 200);
  const payload = { phone: number, code: codes.get(number) };
  const { data: { token } } = await post('/otp/verify', payload);
  assert.equal((await post('/otp/verify', payload)).status, 400);
  const edit = await request('/me', { method: 'PUT', token, body: { name: 'New name', email: 'test@example.com', role: 'restaurant' } });
  assert.equal(edit.data.role, 'customer');
  assert.equal((await request('/me', { token })).data.name, 'New name');
  await post('/logout', {}, token);
  assert.equal((await request('/me', { token })).status, 401);
});

test('all roles, paged bilingual search, menu ownership and version checks, cart repricing and validation', async t => {
  const { login, post, request } = await fixture(t);
  const [customer, driver, owner, courier, otherOwner, otherCustomer] = await Promise.all([1, 2, 3, 4, 5, 6].map(login));
  for (const [index, token] of [customer, driver, owner, courier].entries()) {
    assert.equal((await request('/me', { token })).data.role, ['customer', 'driver', 'restaurant', 'courier'][index]);
    assert.equal((await request('/wallet', { token })).status, 200);
  }
  for (const token of [driver, owner, courier]) assert.equal((await request('/search', { token })).status, 403);
  const found = await request(`/search?type=foods&limit=5&q=${encodeURIComponent('كباب')}`, { token: customer });
  assert.equal(found.data.items.length, 5);
  const second = await request(`/search?type=foods&limit=5&offset=${found.data.next}&q=${encodeURIComponent('کباب')}`, { token: customer });
  assert.ok(second.data.items.every(item => !found.data.items.some(first => first.id === item.id)));
  assert.deepEqual((await request('/search?q=%25', { token: customer })).data.items, []);
  const { data: first } = await request('/restaurant', { token: owner });
  const restaurantId = first.restaurant.id;
  const food = first.items[0];
  const put = (path, body, token) => request(path, { method: 'PUT', token, body });
  const edit = { ...food, price: 200000, available: true, version: first.restaurant.version };
  assert.equal((await put(`/restaurant/foods/${food.id}`, edit, customer)).status, 403);
  assert.equal((await put(`/restaurant/foods/${food.id}`, edit, otherOwner)).status, 403);
  const priceChange = await put(`/restaurant/foods/${food.id}`, edit, owner);
  assert.equal(priceChange.data.version, edit.version + 1);
  assert.equal((await put(`/restaurant/foods/${food.id}`, edit, owner)).data.error, 'stale_menu');
  assert.equal((await request(`/restaurants/${restaurantId}?version=${edit.version}`, { token: customer })).status, 409);
  assert.equal((await put(`/cart/${food.id}`, { quantity: 2 }, customer)).data.total, 400000);
  assert.deepEqual((await request('/cart', { token: otherCustomer })).data.items, []);
  const sold = await put(`/restaurant/foods/${food.id}`, { ...edit, version: priceChange.data.version, available: false }, owner);
  assert.equal((await put(`/cart/${food.id}`, { quantity: 3 }, customer)).data.error, 'food_unavailable');
  assert.equal((await request('/cart', { token: customer })).data.valid, false);
  assert.equal((await put(`/cart/${food.id}`, { quantity: 1 }, customer)).data.total, 200000);
  assert.equal((await put(`/cart/${food.id}`, { quantity: 0 }, customer)).data.total, 0);
  const created = await post('/restaurant/foods', { ...edit, name: 'Special', version: sold.data.version }, owner);
  const current = await request('/restaurant', { token: owner });
  const special = current.data.items.find(item => item.name === 'Special');
  const deleted = await request(`/restaurant/foods/${special.id}`, { method: 'DELETE', token: owner, body: { version: created.data.version } });
  const closed = await put('/restaurant', { ...deleted.data, open: false }, owner);
  assert.equal(closed.data.open, 0);
  const final = await request(`/restaurants/${restaurantId}`, { token: customer });
  assert.equal(final.data.items.some(item => item.id === special.id), false);
  assert.equal(final.data.restaurant.version, 6);
});

test('Figure 5: response lost after commit, retry same key, then new key', async t => {
  const { api, post, login, request } = await fixture(t);
  const token = await login(1);
  const key = 'lost-charge-id';
  api.prependOnceListener('request', (incoming, outgoing) => {
    assert.equal(incoming.headers['idempotency-key'], key);
    outgoing.end = () => outgoing.destroy();
  });
  await assert.rejects(post('/wallet/topup', { amount: 100000 }, token, key));
  const { data: afterDrop } = await request('/wallet', { token });
  assert.equal(afterDrop.balance, 100000);
  assert.equal(afterDrop.items.length, 1);
  const retry = await post('/wallet/topup', { amount: 100000 }, token, key);
  assert.deepEqual(retry.data, afterDrop.items[0]);
  assert.equal((await post('/wallet/topup', { amount: 1 }, token, key)).status, 409);
  await post('/wallet/topup', { amount: 100000 }, token, 'new-charge-id');
  const { data: final } = await request('/wallet', { token });
  assert.equal(final.balance, 200000);
  assert.equal(final.items.length, 2);
});

test('two concurrent 80,000 withdrawals from 100,000 leave 20,000 with one success', async t => {
  const { post, login, request } = await fixture(t);
  const token = await login(1);
  await post('/wallet/topup', { amount: 100000 }, token, 'initial-credit');
  const [first, second] = await Promise.all(['withdrawal-a', 'withdrawal-b'].map(key =>
    post('/wallet/test-withdrawal', { amount: 80000 }, token, key)));
  assert.deepEqual([first.data.status, second.data.status].sort(), ['insufficient_funds', 'succeeded']);
  assert.equal((await request('/wallet', { token })).data.balance, 20000);
});

test('withdrawal test endpoint is absent outside development', async t => {
  const { post, login } = await fixture(t, false);
  const token = await login(1);
  assert.equal((await post('/wallet/test-withdrawal', { amount: 80000 }, token, 'withdrawal-a')).status, 404);
});

test('notification delivery and acknowledgement are session-scoped after account switching', async t => {
  const { db, login, post, request, advance } = await fixture(t);
  const a = await login(1);
  await post('/notifications/test', { delay: 0 }, a);
  assert.equal((await request('/notifications', { token: a })).data.items.length, 1);
  advance(31_000);
  const otherDevice = await login(1);
  await post('/logout', {}, a);
  const b = await login(4);
  queueNotifications(db, [a, b, otherDevice].map(token => ({ token_hash: hash(token) })));
  assert.equal((await request('/notifications', { token: a })).status, 401);
  const old = (await request('/notifications', { token: otherDevice })).data.items[0];
  await request(`/notifications/${old.id}`, { method: 'DELETE', token: b });
  assert.equal((await request('/notifications', { token: otherDevice })).data.items.length, 1);
  assert.equal((await request('/notifications', { token: b })).data.items.length, 1);
});

test('wallet rolls back a balance change when the ledger write fails', () => {
  const db = openDatabase(':memory:', true);
  try {
    db.exec("CREATE TRIGGER fail_ledger BEFORE INSERT ON ledger BEGIN SELECT RAISE(ABORT, 'test failure'); END;");
    assert.throws(() => postTransaction(db, 1, 'topup', 100000, 'failed-operation'), /test failure/);
    assert.equal(db.prepare('SELECT balance FROM accounts WHERE id=1').get().balance, 0);
    assert.equal(db.prepare('SELECT count(*) AS count FROM ledger').get().count, 0);
  } finally {
    db.close();
  }
});

test('simultaneous repeats of the same top-up key return the same receipt', async t => {
  const { post, login, request } = await fixture(t);
  const token = await login(1);
  const responses = await Promise.all(Array.from({ length: 8 }, () =>
    post('/wallet/topup', { amount: 100000 }, token, 'identical-topup')));
  for (const response of responses) assert.deepEqual(response.data, responses[0].data);
  const { data } = await request('/wallet', { token });
  assert.equal(data.balance, 100000);
  assert.equal(data.items.length, 1);
});

test('persistent sessions and idempotency survive reopening the database', async t => {
  const directory = mkdtempSync(join(tmpdir(), 'citygo-test-'));
  const path = join(directory, 'wallet.sqlite');
  const db = openDatabase(path, true);
  let token;
  let original;
  try {
    const auth = authentication(db, { otpSecret: 'test-only', generateCode: () => 135790, sendOtp: async () => {} });
    await auth.request(phone(1));
    const login = auth.verify(phone(1), '135790');
    token = login.token;
    original = postTransaction(db, login.account.id, 'topup', 100000, 'persistent-topup');
  } finally {
    db.close();
  }
  try {
    await t.test('reopened API recognizes the original session and receipt', async subtest => {
      const { post, request } = await fixture(subtest, true, path);
      assert.equal((await request('/me', { token })).data.phone, phone(1));
      const retry = await post('/wallet/topup', { amount: 100000 }, token, 'persistent-topup');
      assert.deepEqual(retry.data, { ...original });
      const { data } = await request('/wallet', { token });
      assert.equal(data.balance, 100000);
      assert.equal(data.items.length, 1);
    });
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
});
