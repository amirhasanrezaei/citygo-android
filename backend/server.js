import { createServer } from 'node:http';
import { DatabaseSync } from 'node:sqlite';

const database = new DatabaseSync(process.env.CITYGO_DB ?? 'citygo.sqlite');
database.exec('PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON;');

createServer((request, response) => {
  const healthy = request.method === 'GET' && request.url === '/health';
  response.writeHead(healthy ? 200 : 404, { 'Content-Type': 'application/json' });
  response.end(JSON.stringify(healthy ? database.prepare('SELECT 1 AS ok').get() : { error: 'not_found' }));
}).listen(Number(process.env.PORT ?? 8080), process.env.HOST ?? '127.0.0.1');
