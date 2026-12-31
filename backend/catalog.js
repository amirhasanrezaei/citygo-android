import { transaction } from './database.js';
import { fail, flag, integer, page, paged, text } from './validation.js';

export const MAX_AMOUNT = 100_000_000;
const foodColumns = `f.id, f.restaurant_id AS restaurantId, f.name, f.description, f.price,
  f.available, r.open, r.name AS restaurantName, r.address AS restaurantAddress, r.version`;
const restaurantColumns = 'id, name, description, address, open, version, updated_at AS updatedAt';

function findRestaurant(db, id) {
  const result = db.prepare(`SELECT ${restaurantColumns} FROM restaurants WHERE id=?`).get(id);
  if (!result) fail(404, 'not_found');
  return result;
}

export function restaurantFor(db, accountId) {
  const result = db.prepare(`SELECT ${restaurantColumns} FROM restaurants WHERE owner=?`).get(accountId);
  if (!result) fail(404, 'not_found');
  return result;
}

function bumpVersion(db, id) {
  db.prepare('UPDATE restaurants SET version=version+1, updated_at=? WHERE id=?').run(Date.now(), id);
  return findRestaurant(db, id);
}

function checkVersion(restaurant, expected) {
  if (expected !== restaurant.version) fail(409, 'stale_menu');
}

export function editRestaurant(db, accountId, body) {
  const name = text(body.name, 100, true);
  const description = text(body.description, 500);
  const address = text(body.address, 200, true);
  const open = flag(body.open);
  return transaction(db, () => {
    const restaurant = restaurantFor(db, accountId);
    checkVersion(restaurant, body.version);
    db.prepare('UPDATE restaurants SET name=?,description=?,address=?,open=? WHERE id=?')
      .run(name, description, address, open, restaurant.id);
    return bumpVersion(db, restaurant.id);
  });
}

export function editFood(db, accountId, method, id, body) {
  return transaction(db, () => {
    const restaurant = restaurantFor(db, accountId);
    if (id !== null) {
      const current = db.prepare('SELECT restaurant_id FROM foods WHERE id=? AND deleted=0').get(id);
      if (!current) fail(404, 'not_found');
      if (current.restaurant_id !== restaurant.id) fail(403, 'forbidden');
    }
    checkVersion(restaurant, body.version);
    if (method === 'DELETE') {
      db.prepare('UPDATE foods SET deleted=1, available=0 WHERE id=?').run(id);
    } else {
      const name = text(body.name, 100, true);
      const description = text(body.description, 500);
      const price = integer(body.price, 1, MAX_AMOUNT);
      const available = flag(body.available);
      if (id === null) {
        db.prepare('INSERT INTO foods(name,description,price,available,restaurant_id) VALUES (?,?,?,?,?)')
          .run(name, description, price, available, restaurant.id);
      } else {
        db.prepare('UPDATE foods SET name=?,description=?,price=?,available=? WHERE id=?')
          .run(name, description, price, available, id);
      }
    }
    return bumpVersion(db, restaurant.id);
  });
}

export function menu(db, restaurantId, url) {
  const restaurant = findRestaurant(db, restaurantId);
  const expected = url.searchParams.get('version');
  if (expected !== null) checkVersion(restaurant, Number(expected));
  const [limit, offset] = page(url);
  const rows = db.prepare(`SELECT ${foodColumns} FROM foods f JOIN restaurants r ON r.id=f.restaurant_id
    WHERE f.restaurant_id=? AND f.deleted=0 ORDER BY f.id LIMIT ? OFFSET ?`).all(restaurantId, limit + 1, offset);
  return { restaurant, ...paged(rows, limit, offset) };
}

export function search(db, url) {
  const query = text(url.searchParams.get('q') ?? '', 100);
  const type = url.searchParams.get('type') ?? 'restaurants';
  const [limit, offset] = page(url);
  const term = `%${query.replace(/[\\%_]/g, '\\$&')}%`;
  const match = column => `replace(replace(${column}, 'ي', 'ی'), 'ك', 'ک') LIKE replace(replace(?, 'ي', 'ی'), 'ك', 'ک') ESCAPE '\\'`;
  if (type === 'restaurants') {
    const rows = db.prepare(`SELECT ${restaurantColumns} FROM restaurants WHERE ${match('name')} OR ${match('address')}
      ORDER BY id LIMIT ? OFFSET ?`).all(term, term, limit + 1, offset);
    return paged(rows, limit, offset);
  }
  if (type !== 'foods') fail(400, 'invalid_input');
  const rows = db.prepare(`SELECT ${foodColumns} FROM foods f JOIN restaurants r ON r.id=f.restaurant_id
    WHERE f.deleted=0 AND (${match('f.name')} OR ${match('f.description')}) ORDER BY f.id LIMIT ? OFFSET ?`)
    .all(term, term, limit + 1, offset);
  return paged(rows, limit, offset);
}

export function cart(db, accountId) {
  const items = db.prepare(`SELECT ${foodColumns}, c.quantity, f.deleted FROM cart c JOIN foods f ON f.id=c.food_id
    JOIN restaurants r ON r.id=f.restaurant_id WHERE c.account_id=? ORDER BY f.id`).all(accountId);
  return { items, total: items.reduce((total, item) => total + item.quantity * item.price, 0),
    valid: items.every(item => item.open && item.available && !item.deleted) };
}

export function updateCart(db, accountId, foodId, body) {
  const quantity = integer(body.quantity, 0, 99);
  return transaction(db, () => {
    if (quantity === 0) {
      db.prepare('DELETE FROM cart WHERE account_id=? AND food_id=?').run(accountId, foodId);
    } else {
      const food = db.prepare(`SELECT f.available,f.deleted,r.open FROM foods f JOIN restaurants r
        ON r.id=f.restaurant_id WHERE f.id=?`).get(foodId);
      const current = db.prepare('SELECT quantity FROM cart WHERE account_id=? AND food_id=?').get(accountId, foodId);
      if (!food || ((!food.available || food.deleted || !food.open) && quantity > (current?.quantity ?? 0))) {
        fail(409, 'food_unavailable');
      }
      if (!current && db.prepare('SELECT count(*) AS size FROM cart WHERE account_id=?').get(accountId).size >= 100) {
        fail(409, 'cart_full');
      }
      db.prepare(`INSERT INTO cart VALUES (?,?,?) ON CONFLICT(account_id,food_id) DO UPDATE SET quantity=excluded.quantity`)
        .run(accountId, foodId, quantity);
    }
    return cart(db, accountId);
  });
}
