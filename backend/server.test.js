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

async function fixture(t, development = true, databasePath = ':memory:', authOptions = {}) {
  const db = openDatabase(databasePath, true);
  const codes = new Map();
  let clock = Date.now();
  const api = createApi(db, { development, otpSecret: 'test-only', now: () => clock,
    sendOtp: async (destination, code) => codes.set(destination, code), ...authOptions });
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
  const { post, request, login, codes, advance } = await fixture(t);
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
  advance(31_000);
  const renewed = await post('/otp/request', { phone: number });
  assert.equal(renewed.status, 200);
  const nextLogin = await post('/otp/verify', { phone: number, code: codes.get(number) });
  assert.equal(nextLogin.status, 200);
  assert.equal(nextLogin.data.account.name, 'New name');
  assert.equal(nextLogin.data.account.email, 'test@example.com');
  const other = (await request('/me', { token: await login(6) })).data;
  assert.equal(other.name, 'Kian Rahimi');
  assert.equal(other.email, '');
});

test('resending during the validity window makes even a repeated random draw unusable', async t => {
  const { post, codes, advance } = await fixture(t, true, ':memory:', { generateCode: () => 345678 });
  const number = phone(1);
  assert.equal((await post('/otp/request', { phone: number })).status, 200);
  const oldCode = codes.get(number);
  advance(31_000);
  assert.equal((await post('/otp/request', { phone: number })).status, 200);
  assert.notEqual(codes.get(number), oldCode);
  assert.equal((await post('/otp/verify', { phone: number, code: oldCode })).data.error, 'otp_invalid');
  assert.equal((await post('/otp/verify', { phone: number, code: codes.get(number) })).status, 200);
});

test('five logout and login cycles revoke the old session for the same or a different account', async t => {
  const { db, login, post, request } = await fixture(t);
  let token = await login(1);
  for (const account of [1, 6, 6, 4, 1]) {
    assert.equal((await post('/logout', {}, token)).status, 200);
    assert.equal((await request('/me', { token })).status, 401);
    assert.equal(db.prepare('SELECT count(*) AS total FROM sessions').get().total, 0);
    const nextToken = await login(account);
    assert.notEqual(nextToken, token);
    assert.equal((await request('/me', { token: nextToken })).data.phone, phone(account));
    assert.equal(db.prepare('SELECT count(*) AS total FROM sessions').get().total, 1);
    token = nextToken;
  }
});

test('losing the successful OTP verification response still consumes the code and creates one session', async t => {
  const { api, db, codes, post, login, request } = await fixture(t);
  const number = phone(6);
  assert.equal((await post('/otp/request', { phone: number })).status, 200);
  const payload = { phone: number, code: codes.get(number) };
  api.prependOnceListener('request', (incoming, outgoing) => {
    assert.equal(incoming.url, '/otp/verify');
    outgoing.end = () => outgoing.destroy();
  });
  await assert.rejects(post('/otp/verify', payload), /fetch failed/);
  assert.equal(db.prepare('SELECT count(*) AS total FROM otp WHERE phone=?').get(number).total, 0);
  const committed = db.prepare('SELECT token_hash,account_id FROM sessions').all();
  assert.equal(committed.length, 1);
  assert.equal(committed[0].account_id, 6);
  const replay = await post('/otp/verify', payload);
  assert.equal(replay.status, 400);
  assert.equal(replay.data.error, 'otp_expired');
  assert.deepEqual(db.prepare('SELECT token_hash,account_id FROM sessions').all(), committed);

  const recovered = await login(6);
  assert.equal((await request('/me', { token: recovered })).data.phone, number);
});

test('anonymous and wrong-role API calls are rejected for catalog, cart and menu operations', async t => {
  const { login, request } = await fixture(t);
  assert.equal((await request('/wallet')).status, 401);
  const tokens = await Promise.all([1, 2, 3, 4].map(login));
  for (const [index, token] of tokens.entries()) {
    for (const [method, path, allowed] of [
      ['GET', '/search', 0], ['GET', '/cart', 0], ['PUT', '/cart/1', 0],
      ['GET', '/restaurants/1', 0], ['GET', '/restaurant', 2],
      ['PUT', '/restaurant', 2], ['POST', '/restaurant/foods', 2],
      ['PUT', '/restaurant/foods/1', 2], ['DELETE', '/restaurant/foods/1', 2],
    ]) {
      if (index !== allowed) assert.equal((await request(path, { method, token })).status, 403, `${index}: ${method} ${path}`);
    }
  }
});

test('restaurant paging, invalid quantities, and existing cart repricing and closure', async t => {
  const { login, request } = await fixture(t);
  const [customer, owner] = await Promise.all([1, 3].map(login));
  const first = (await request('/search?type=restaurants&limit=3', { token: customer })).data;
  const second = (await request(`/search?type=restaurants&limit=3&offset=${first.next}`, { token: customer })).data;
  assert.equal(first.items.length, 3);
  assert.equal(second.items.length, 3);
  assert.equal(new Set([...first.items, ...second.items].map(row => row.id)).size, 6);
  const filtered = (await request('/search?type=restaurants&q=Cedar', { token: customer })).data.items;
  assert.ok(filtered.length && filtered.every(row => row.name.includes('Cedar')));
  const { data: menu } = await request('/restaurant', { token: owner });
  const food = menu.items.find(row => row.available && row.open);
  const put = (path, token, body) => request(path, { method: 'PUT', token, body });
  const cartPath = `/cart/${food.id}`;
  await put(cartPath, customer, { quantity: 2 });
  for (const quantity of [-1, 100, 1.5, '2', null]) {
    assert.equal((await put(cartPath, customer, { quantity })).status, 400, String(quantity));
  }
  assert.equal((await request('/cart', { token: customer })).data.total, food.price * 2);
  const price = food.price + 5000;
  const edited = (await put(`/restaurant/foods/${food.id}`, owner, {
    ...food, price, available: true, version: menu.restaurant.version,
  })).data;
  assert.equal((await request('/cart', { token: customer })).data.total, price * 2);
  assert.equal((await put('/restaurant', owner, { ...edited, open: false })).status, 200);
  assert.equal((await put(cartPath, customer, { quantity: 3 })).data.error, 'food_unavailable');
  const reduced = (await put(cartPath, customer, { quantity: 1 })).data;
  assert.equal(reduced.total, price);
  assert.equal(reduced.valid, false);
});

test('catalog pages preserve every ordered ID and the distinct seeded restaurant names', async t => {
  const { db, login, request } = await fixture(t);
  const token = await login(1);
  for (const [type, query, limit, sql] of [
    ['restaurants', '', 15, 'SELECT id FROM restaurants ORDER BY id'],
    ['foods', '', 15, 'SELECT id FROM foods WHERE deleted=0 ORDER BY id'],
    ['restaurants', 'Vanak', 2, "SELECT id FROM restaurants WHERE address LIKE '%Vanak%' ORDER BY id"],
    ['foods', 'pizza', 10, "SELECT id FROM foods WHERE name LIKE '%pizza%' AND deleted=0 ORDER BY id"],
  ]) {
    const expected = db.prepare(sql).all().map(row => row.id);
    const rows = [];
    for (let offset = 0; offset < expected.length; offset += limit) {
      const path = `/search?type=${type}&q=${query}&limit=${limit}&offset=${offset}`;
      const { status, data } = await request(path, { token });
      assert.equal(status, 200);
      assert.deepEqual(data.items.map(row => row.id), expected.slice(offset, offset + limit));
      assert.equal(data.next, offset + limit < expected.length ? offset + limit : null);
      assert.deepEqual((await request(path, { token })).data, data);
      rows.push(...data.items);
    }
    assert.ok(expected.length > 2 * limit);
    assert.equal(new Set(rows.map(row => row.id)).size, expected.length);
    if (type === 'restaurants' && !query) {
      for (const language of [0, 1]) {
        assert.equal(new Set(rows.map(row => row.name.split(' | ')[language])).size, 32);
      }
    }
    if (query === 'Vanak') assert.ok(rows.every(row => row.address.includes('Vanak') && !row.name.includes('Vanak')));
    if (query === 'pizza') {
      const restaurants = new Map(db.prepare('SELECT id,address FROM restaurants').all().map(row => [row.id, row.address]));
      assert.ok(rows.every(row => row.restaurantAddress === restaurants.get(row.restaurantId)));
      assert.equal(new Set(rows.map(row => row.restaurantName)).size, 5);
    }
  }
});

test('reopening the development database does not reseed the catalog', t => {
  const directory = mkdtempSync(join(tmpdir(), 'citygo-catalog-qa-'));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const path = join(directory, 'qa.sqlite');
  for (let opening = 0; opening < 2; opening++) {
    const db = openDatabase(path, true);
    try {
      assert.equal(db.prepare('SELECT count(*) AS total FROM restaurants').get().total, 32);
      assert.equal(db.prepare('SELECT count(*) AS total FROM foods').get().total, 192);
      assert.deepEqual(db.prepare('SELECT id FROM development_seed ORDER BY id').all().map(row => row.id), [1, 2]);
    } finally {
      db.close();
    }
  }
});

test('invalid wallet amounts do not create a ledger entry or affect the balance', async t => {
  const { login, post, request } = await fixture(t);
  const token = await login(1);
  for (const amount of [0, -100, 1.5, '1000', 100_000_001, null]) {
    assert.equal((await post('/wallet/topup', { amount }, token, 'invalid-amount')).status, 400, String(amount));
  }
  const wallet = (await request('/wallet', { token })).data;
  assert.equal(wallet.balance, 0);
  assert.deepEqual(wallet.items, []);
});

test('all roles, paged bilingual search, menu ownership and version checks, cart repricing and validation', async t => {
  const { login, post, request } = await fixture(t);
  const [customer, driver, owner, courier, otherOwner, otherCustomer] = await Promise.all([1, 2, 3, 4, 5, 6].map(login));
  for (const [index, token] of [customer, driver, owner, courier].entries()) {
    assert.equal((await request('/me', { token })).data.role, ['customer', 'driver', 'restaurant', 'courier'][index]);
    assert.equal((await request('/wallet', { token })).status, 200);
  }
  for (const token of [driver, owner, courier]) assert.equal((await request('/search', { token })).status, 403);
  for (const [type, english, persian, expectedIds] of [
    ['restaurants', 'Woodfire Pizza', 'پیتزا چوبی', [4]],
    ['restaurants', 'Qeytarieh', 'قیطریه', [4]],
    ['foods', 'Margherita', 'مارگاریتا', [19, 62, 98, 143]],
  ]) {
    for (const query of [english, persian]) {
      const { status, data } = await request(`/search?type=${type}&q=${encodeURIComponent(query)}`, { token: customer });
      assert.equal(status, 200);
      assert.deepEqual(data.items.map(row => row.id), expectedIds);
    }
  }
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
  for (let attempt = 0; attempt < 2; attempt++) {
    const lookup = await request('/wallet/topup', { token, key });
    assert.equal(lookup.status, 200);
    assert.deepEqual(lookup.data.receipt, afterDrop.items[0]);
  }
  const retry = await post('/wallet/topup', { amount: 100000 }, token, key);
  assert.deepEqual(retry.data, afterDrop.items[0]);
  assert.equal((await post('/wallet/topup', { amount: 1 }, token, key)).status, 409);
  await post('/wallet/topup', { amount: 100000 }, token, 'new-charge-id');
  const { data: final } = await request('/wallet', { token });
  assert.equal(final.balance, 200000);
  assert.equal(final.items.length, 2);
});

test('top-up lookup is read-only, authenticated and scoped to the owning account', async t => {
  const { post, login, request, db } = await fixture(t);
  const owner = await login(1);
  const other = await login(4);
  const key = 'private-charge-id';
  assert.equal((await request('/wallet/topup', { key })).status, 401);
  assert.equal((await request('/wallet/topup', { token: owner })).status, 400);
  assert.deepEqual((await request('/wallet/topup', { token: owner, key })).data, { receipt: null });
  assert.equal((await request('/wallet', { token: owner })).data.items.length, 0);
  db.prepare('UPDATE accounts SET balance = 1000000000000 WHERE id=1').run();
  const declined = await post('/wallet/topup', { amount: 1 }, owner, key);
  assert.equal(declined.data.status, 'balance_limit');
  assert.deepEqual((await request('/wallet/topup', { token: owner, key })).data.receipt, declined.data);
  assert.deepEqual((await request('/wallet/topup', { token: other, key })).data, { receipt: null });
  await post('/wallet/test-withdrawal', { amount: 1 }, owner, 'withdrawal-only-id');
  assert.deepEqual((await request('/wallet/topup', { token: owner, key: 'withdrawal-only-id' })).data, { receipt: null });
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
