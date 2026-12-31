import { DatabaseSync } from 'node:sqlite';
import { seed } from './seed.js';

export function openDatabase(path, development) {
  const db = new DatabaseSync(path);
  db.exec(`
    PRAGMA journal_mode=WAL;
    PRAGMA busy_timeout=5000;
    PRAGMA foreign_keys=ON;
    CREATE TABLE IF NOT EXISTS accounts (
      id INTEGER PRIMARY KEY, phone TEXT UNIQUE NOT NULL, role TEXT NOT NULL,
      name TEXT NOT NULL, email TEXT NOT NULL DEFAULT '', balance INTEGER NOT NULL DEFAULT 0 CHECK(balance >= 0)
    );
    CREATE TABLE IF NOT EXISTS sessions (
      token_hash TEXT PRIMARY KEY, account_id INTEGER NOT NULL REFERENCES accounts(id), push_token TEXT UNIQUE
    );
    CREATE TABLE IF NOT EXISTS otp (
      phone TEXT PRIMARY KEY, digest TEXT NOT NULL, expires INTEGER NOT NULL,
      resend INTEGER NOT NULL, attempts INTEGER NOT NULL DEFAULT 0
    );
    CREATE TABLE IF NOT EXISTS restaurants (
      id INTEGER PRIMARY KEY, owner INTEGER UNIQUE REFERENCES accounts(id), name TEXT NOT NULL,
      description TEXT NOT NULL, address TEXT NOT NULL, open INTEGER NOT NULL,
      version INTEGER NOT NULL DEFAULT 1, updated_at INTEGER NOT NULL
    );
    CREATE TABLE IF NOT EXISTS foods (
      id INTEGER PRIMARY KEY AUTOINCREMENT, restaurant_id INTEGER NOT NULL REFERENCES restaurants(id),
      name TEXT NOT NULL, description TEXT NOT NULL, price INTEGER NOT NULL CHECK(price > 0),
      available INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0
    );
    CREATE INDEX IF NOT EXISTS foods_restaurant ON foods(restaurant_id, deleted, id);
    CREATE TABLE IF NOT EXISTS cart (
      account_id INTEGER NOT NULL REFERENCES accounts(id), food_id INTEGER NOT NULL REFERENCES foods(id),
      quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 99), PRIMARY KEY(account_id, food_id)
    );
    CREATE TABLE IF NOT EXISTS ledger (
      id INTEGER PRIMARY KEY AUTOINCREMENT, account_id INTEGER NOT NULL REFERENCES accounts(id),
      request_key TEXT NOT NULL, kind TEXT NOT NULL, amount INTEGER NOT NULL, status TEXT NOT NULL,
      balance_after INTEGER NOT NULL, created_at INTEGER NOT NULL, UNIQUE(account_id, request_key)
    );
    CREATE INDEX IF NOT EXISTS ledger_account ON ledger(account_id, id DESC);
    CREATE TABLE IF NOT EXISTS notifications (
      id INTEGER PRIMARY KEY AUTOINCREMENT, session_hash TEXT NOT NULL REFERENCES sessions(token_hash) ON DELETE CASCADE,
      due_at INTEGER NOT NULL
    );
    CREATE TABLE IF NOT EXISTS development_seed (id INTEGER PRIMARY KEY);
  `);
  if (development) transaction(db, () => {
    if (db.prepare('INSERT OR IGNORE INTO development_seed VALUES (1)').run().changes) seed(db);
  });
  return db;
}

export function transaction(db, apply) {
  db.exec('BEGIN IMMEDIATE');
  try {
    const result = apply();
    db.exec('COMMIT');
    return result;
  } catch (error) {
    db.exec('ROLLBACK');
    throw error;
  }
}
