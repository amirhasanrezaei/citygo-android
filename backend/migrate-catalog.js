import { closeSync, openSync, statSync } from 'node:fs';
import { DatabaseSync, backup } from 'node:sqlite';
import { pathToFileURL } from 'node:url';
import { legacyCatalog } from './legacy-seed-catalog.js';
import { catalog, dishes } from './seed-catalog.js';
import { CATALOG_UPGRADE } from './seed.js';

function upgradeUnchangedRestaurants(db) {
  const restaurant = db.prepare(`SELECT r.name,r.description,r.address,r.open,r.version,a.phone AS ownerPhone
    FROM restaurants r LEFT JOIN accounts a ON a.id=r.owner WHERE r.id=?`);
  const menu = db.prepare('SELECT id,name,description,price,available,deleted FROM foods WHERE restaurant_id=? ORDER BY id');
  const inCart = db.prepare('SELECT 1 FROM cart JOIN foods ON foods.id=cart.food_id WHERE foods.restaurant_id=? LIMIT 1');
  const updateRestaurant = db.prepare(`UPDATE restaurants SET name=?,description=?,address=?,version=version+1,updated_at=?
    WHERE id=?`);
  const updateFood = db.prepare('UPDATE foods SET name=?,description=?,price=? WHERE id=?');
  const preserved = [];

  for (const { id, foods, ...fields } of legacyCatalog) {
    const current = restaurant.get(id);
    const currentMenu = menu.all(id);
    const matches = current?.version === 1 && Object.keys(fields).every(key => current[key] === fields[key]) &&
      foods.length === currentMenu.length && foods.every((food, index) =>
        Object.keys(food).every(key => currentMenu[index][key] === food[key]));
    if (!matches || inCart.get(id)) {
      preserved.push(id);
      continue;
    }

    const [name, description, address, replacements] = catalog[id - 1];
    updateRestaurant.run(name, description, address, Date.now(), id);
    for (const [index, food] of foods.entries()) {
      updateFood.run(...dishes[replacements[index]], food.id);
    }
  }
  return { updated: legacyCatalog.length - preserved.length, preserved };
}

export async function migrateCatalog(path, backupPath) {
  if (!statSync(path).isFile()) throw new Error('Expected an existing development SQLite file.');
  const db = new DatabaseSync(path);
  try {
    db.exec('PRAGMA busy_timeout=5000; BEGIN IMMEDIATE');
    try {
      const marker = db.prepare('SELECT 1 FROM development_seed WHERE id=?');
      if (!marker.get(1)) throw new Error('This database does not contain the original development seed marker.');
      if (marker.get(CATALOG_UPGRADE)) {
        db.exec('COMMIT');
        return { alreadyApplied: true };
      }

      // Reserve a new destination. Read through a second connection so the backup
      // includes committed WAL data while this transaction prevents other writes.
      closeSync(openSync(backupPath, 'wx'));
      const snapshot = new DatabaseSync(path, { readOnly: true });
      try {
        await backup(snapshot, backupPath);
      } finally {
        snapshot.close();
      }

      const saved = new DatabaseSync(backupPath, { readOnly: true });
      try {
        if (saved.prepare('PRAGMA quick_check').get().quick_check !== 'ok') {
          throw new Error('The development database backup failed its integrity check.');
        }
      } finally {
        saved.close();
      }

      const result = upgradeUnchangedRestaurants(db);
      db.prepare('INSERT INTO development_seed VALUES (?)').run(CATALOG_UPGRADE);
      db.exec('COMMIT');
      return result;
    } catch (error) {
      db.exec('ROLLBACK');
      throw error;
    }
  } finally {
    db.close();
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [path, backupPath] = process.argv.slice(2);
  if (!path || !backupPath) throw new Error('Usage: node backend/migrate-catalog.js <development-db> <new-backup-file>');
  console.log(JSON.stringify(await migrateCatalog(path, backupPath)));
}
