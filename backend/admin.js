import { phoneNumber } from './auth.js';
import { openDatabase, transaction } from './database.js';
import { queueNotifications } from './notifications.js';

const [command, value, role] = process.argv.slice(2);
if (!value || !['notify', 'provision'].includes(command)) throw new Error('Usage: node admin.js notify PHONE | provision PHONE ROLE');
const development = process.env.CITYGO_MODE === 'development';
const db = openDatabase(process.env.CITYGO_DB ?? (development ? 'citygo-dev.sqlite' : 'citygo.sqlite'), development);
const phone = phoneNumber(value);
if (command === 'notify') {
  const sessions = db.prepare('SELECT s.token_hash FROM sessions s JOIN accounts a ON a.id=s.account_id WHERE a.phone=?').all(phone);
  console.log(queueNotifications(db, sessions));
} else {
  if (!['customer', 'restaurant', 'driver', 'courier'].includes(role)) throw new Error('Unknown role');
  transaction(db, () => {
    const account = db.prepare('INSERT INTO accounts(phone,role,name) VALUES (?,?,?) RETURNING id').get(phone, role, '');
    if (role === 'restaurant') {
      db.prepare('INSERT INTO restaurants(owner,name,description,address,open,updated_at) VALUES (?,?,?,?,?,?)')
        .run(account.id, 'CityGo', '', '', 0, Date.now());
    }
  });
  console.log('Account provisioned');
}
db.close();
