import { integer } from './validation.js';

export function queueNotifications(db, sessions, delaySeconds = 0) {
  const due = Date.now() + integer(delaySeconds, 0, 300) * 1000;
  const insert = db.prepare('INSERT INTO notifications(session_hash,due_at) SELECT token_hash,? FROM sessions WHERE token_hash=?');
  let queued = 0;
  for (const { token_hash: hash } of sessions) queued += insert.run(due, hash).changes;
  return { queued };
}

export function pendingNotifications(db, hash) {
  return { items: db.prepare('SELECT id FROM notifications WHERE session_hash=? AND due_at<=? ORDER BY id LIMIT 30')
    .all(hash, Date.now()) };
}

// Push wakes the app. It never includes private content or grants access to the inbox.
export function startPushDispatcher(db, projectId) {
  if (!projectId) return;
  let busy = false;
  let credentials;
  const sent = new Set();
  const timer = setInterval(async () => {
    if (busy) return;
    busy = true;
    try {
      const entries = db.prepare(`SELECT n.id,s.push_token FROM notifications n JOIN sessions s
        ON s.token_hash=n.session_hash WHERE n.due_at<=? AND s.push_token IS NOT NULL ORDER BY n.id`).all(Date.now());
      const pending = new Set(entries.map(entry => entry.id));
      for (const id of sent) if (!pending.has(id)) sent.delete(id);
      for (const { id, push_token: token } of entries) {
        if (sent.has(id)) continue;
        if (!credentials) {
          const { GoogleAuth } = await import('google-auth-library');
          credentials = new GoogleAuth({ scopes: ['https://www.googleapis.com/auth/firebase.messaging'] });
        }
        const access = await credentials.getAccessToken();
        const response = await fetch(`https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`, {
          method: 'POST', signal: AbortSignal.timeout(5000),
          headers: { Authorization: `Bearer ${access}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ message: { token, data: { citygo: 'inbox' }, android: { priority: 'high', ttl: '60s' } } }),
        });
        if (response.ok) sent.add(id);
        else if (response.status === 404) {
          db.prepare('UPDATE sessions SET push_token=NULL WHERE push_token=?').run(token);
        } else console.error(`FCM delivery failed: ${response.status}`);
      }
    } catch (error) {
      console.error(`FCM delivery unavailable: ${error.name}`);
    } finally {
      busy = false;
    }
  }, 3000);
  timer.unref();
}
