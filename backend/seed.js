import { catalog, dishes } from './seed-catalog.js';

export const CATALOG_UPGRADE = 2;

const demoAccounts = [
  ['customer', 'Nika Ahmadi'], ['driver', 'Arman Kazemi'], ['restaurant', 'Cedar Kitchen'],
  ['courier', 'Sara Moradi'], ['restaurant', 'Saffron House'], ['customer', 'Kian Rahimi'],
];

export function seed(db) {
  const account = db.prepare('INSERT INTO accounts(phone, role, name) VALUES (?, ?, ?)');
  const owners = demoAccounts.map(([role, name], index) =>
    account.run(`+98912000000${index + 1}`, role, name).lastInsertRowid);
  const restaurant = db.prepare('INSERT INTO restaurants(owner, name, description, address, open, updated_at) VALUES (?, ?, ?, ?, ?, ?)');
  const food = db.prepare('INSERT INTO foods(restaurant_id, name, description, price, available) VALUES (?, ?, ?, ?, ?)');

  for (const [index, [name, description, address, menu]] of catalog.entries()) {
    const owner = index === 0 ? owners[2] : index === 1 ? owners[4] : null;
    const id = restaurant.run(owner, name, description, address, Number(index % 8 !== 7), Date.now()).lastInsertRowid;
    for (const [position, dish] of menu.entries()) {
      food.run(id, ...dishes[dish], Number(position !== menu.length - 1 || index % 2 !== 0));
    }
  }
  db.prepare('INSERT INTO development_seed VALUES (?)').run(CATALOG_UPGRADE);
}
