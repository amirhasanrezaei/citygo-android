import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { test } from 'node:test';
import { openDatabase, transaction } from './database.js';
import { legacyCatalog } from './legacy-seed-catalog.js';
import { migrateCatalog } from './migrate-catalog.js';
import { postTransaction } from './wallet.js';

test('fresh development restaurants have separate bilingual addresses and varied cuisine-specific menus', () => {
  const db = openDatabase(':memory:', true);
  try {
    const restaurants = db.prepare('SELECT * FROM restaurants ORDER BY id').all();
    const menu = db.prepare('SELECT name FROM foods WHERE restaurant_id=? ORDER BY id');
    assert.equal(restaurants.length, 32);
    assert.equal(new Set(restaurants.map(row => row.address)).size, 32);
    assert.ok(restaurants.every(row => row.address.includes(' | ') && !row.name.includes(row.address)));
    const menus = restaurants.map(row => menu.all(row.id).map(food => food.name));
    assert.equal(new Set(menus.map(items => items.join('\n'))).size, 32);
    assert.ok(menus.every(items => items.length === 6 && new Set(items).size === 6));
    assert.match(menus[0][0], /Saffron chicken kebab/);
    assert.ok(!menus[0].some(name => name.includes('pizza')));
    assert.match(menus[3][0], /Margherita pizza/);
    assert.match(menus[4][0], /Caspian whitefish/);
    assert.match(menus[5][0], /Persian black tea/);
    assert.match(menus[6][0], /Roast beef sandwich/);
    assert.match(menus[8][0], /Double smash burger/);
  } finally {
    db.close();
  }
});

test('legacy upgrade backs up WAL data and preserves edited, custom and cart-linked records', async t => {
  const directory = mkdtempSync(join(tmpdir(), 'citygo-catalog-upgrade-'));
  const path = join(directory, 'development.sqlite');
  const backupPath = join(directory, 'before-upgrade.sqlite');
  const occupied = join(directory, 'existing.sqlite');
  writeFileSync(occupied, 'existing backup');
  const db = openDatabase(path, true);
  t.after(() => {
    db.close();
    rmSync(directory, { recursive: true, force: true });
  });
  const tables = ['development_seed', 'accounts', 'restaurants', 'foods', 'cart', 'ledger', 'sessions'];
  const snapshot = connection => Object.fromEntries(tables.map(table =>
    [table, connection.prepare(`SELECT * FROM ${table} ORDER BY rowid`).all()]));
  transaction(db, () => {
    const restaurant = db.prepare('UPDATE restaurants SET name=?,description=?,address=?,open=? WHERE id=?');
    const food = db.prepare('UPDATE foods SET name=?,description=?,price=?,available=? WHERE id=?');
    for (const row of legacyCatalog) {
      restaurant.run(row.name, row.description, row.address, row.open, row.id);
      for (const item of row.foods) food.run(item.name, item.description, item.price, item.available, item.id);
    }
    db.exec(`
      DELETE FROM development_seed WHERE id=2;
      UPDATE restaurants SET version=2,address='Operator edit' WHERE id=1;
      UPDATE foods SET price=251000 WHERE id=1;
      INSERT INTO foods(restaurant_id,name,description,price,available) VALUES (1,'Custom owner dish','',90000,1);
      INSERT INTO cart VALUES (1,19,2);
      UPDATE foods SET available=0,deleted=1 WHERE id=25;
      INSERT INTO restaurants(name,description,address,open,updated_at) VALUES ('User restaurant','','User address',1,1);
      INSERT INTO foods(restaurant_id,name,description,price,available) VALUES (33,'User dish','',100000,1);
      INSERT INTO sessions(token_hash,account_id) VALUES ('fixture-session',1);
    `);
  });
  postTransaction(db, 1, 'topup', 100_000, 'existing-ledger-entry');
  const before = snapshot(db);
  await assert.rejects(migrateCatalog(path, occupied), { code: 'EEXIST' });
  assert.equal(readFileSync(occupied, 'utf8'), 'existing backup');
  assert.deepEqual(snapshot(db), before);
  assert.deepEqual(await migrateCatalog(path, backupPath), { updated: 29, preserved: [1, 4, 5] });

  const saved = new DatabaseSync(backupPath, { readOnly: true });
  try {
    assert.deepEqual(snapshot(saved), before);
    assert.equal(saved.prepare('PRAGMA quick_check').get().quick_check, 'ok');
  } finally {
    saved.close();
  }
  const after = snapshot(db);
  for (const table of ['accounts', 'cart', 'ledger', 'sessions']) assert.deepEqual(after[table], before[table]);
  assert.deepEqual(after.restaurants.map(row => [row.id, row.owner, row.open]),
    before.restaurants.map(row => [row.id, row.owner, row.open]));
  assert.deepEqual(after.foods.map(row => [row.id, row.restaurant_id, row.available, row.deleted]),
    before.foods.map(row => [row.id, row.restaurant_id, row.available, row.deleted]));
  for (const id of [1, 4, 5, 33]) {
    assert.deepEqual(after.restaurants.find(row => row.id === id), before.restaurants.find(row => row.id === id));
    assert.deepEqual(after.foods.filter(row => row.restaurant_id === id), before.foods.filter(row => row.restaurant_id === id));
  }
  const upgraded = after.restaurants.find(row => row.id === 32);
  assert.equal(upgraded.name.split(' | ')[0], 'Bread & Salt Kitchen');
  assert.equal(upgraded.version, 2);
  assert.equal(db.prepare('PRAGMA foreign_key_check').all().length, 0);
  const unusedBackup = join(directory, 'second-backup.sqlite');
  assert.deepEqual(await migrateCatalog(path, unusedBackup), { alreadyApplied: true });
  assert.ok(!existsSync(unusedBackup));
  assert.deepEqual(snapshot(db), after);
});
