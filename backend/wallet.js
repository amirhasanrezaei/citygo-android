import { MAX_AMOUNT } from './catalog.js';
import { transaction } from './database.js';
import { fail, integer, page, paged } from './validation.js';

const ledgerFields = 'id, amount, kind, status, balance_after AS balanceAfter, created_at AS createdAt';
const maxBalance = 1_000_000_000_000;

function validateKey(key) {
  if (typeof key !== 'string' || !/^[a-zA-Z0-9_-]{8,80}$/.test(key)) fail(400, 'invalid_key');
}

function findReceipt(db, accountId, key) {
  return db.prepare(`SELECT ${ledgerFields} FROM ledger WHERE account_id=? AND request_key=?`).get(accountId, key);
}

export function topUpResult(db, accountId, key) {
  validateKey(key);
  const receipt = findReceipt(db, accountId, key);
  return { receipt: receipt?.kind === 'topup' ? receipt : null };
}

export function postTransaction(db, accountId, kind, inputAmount, key) {
  validateKey(key);
  if (kind !== 'topup' && kind !== 'withdrawal') fail(400, 'invalid_input');
  const amount = integer(inputAmount, 1, MAX_AMOUNT);
  return transaction(db, () => {
    const existing = findReceipt(db, accountId, key);
    if (existing) {
      if (existing.kind !== kind || existing.amount !== amount) fail(409, 'key_conflict');
      return existing;
    }
    const { balance } = db.prepare('SELECT balance FROM accounts WHERE id=?').get(accountId);
    const changed = kind === 'topup' ? balance + amount : balance - amount;
    const status = changed < 0 ? 'insufficient_funds' : changed > maxBalance ? 'balance_limit' : 'succeeded';
    const balanceAfter = status === 'succeeded' ? changed : balance;
    if (status === 'succeeded') db.prepare('UPDATE accounts SET balance=? WHERE id=?').run(balanceAfter, accountId);
    const result = db.prepare(`INSERT INTO ledger(account_id,request_key,kind,amount,status,balance_after,created_at)
      VALUES (?,?,?,?,?,?,?) RETURNING ${ledgerFields}`).get(accountId, key, kind, amount, status, balanceAfter, Date.now());
    return result;
  });
}

export function wallet(db, accountId, url) {
  const [limit, offset] = page(url);
  const rows = db.prepare(`SELECT ${ledgerFields} FROM ledger WHERE account_id=? ORDER BY id DESC LIMIT ? OFFSET ?`)
    .all(accountId, limit + 1, offset);
  return { ...db.prepare('SELECT balance FROM accounts WHERE id=?').get(accountId), ...paged(rows, limit, offset) };
}
