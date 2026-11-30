import assert from 'node:assert/strict';
import {once} from 'node:events';
import {createServer} from 'node:http';
import {seedCredentials} from '../../src/auth/sessions.mjs';
import {fail} from '../../src/auth/authorize.mjs';
import {deviceAuthRateLimiter} from '../../src/auth/device-binding.mjs';
import {readComments} from '../../src/features/comments.mjs';
import {commentIdValid} from '../../src/features/comments-contract.mjs';
import {businessDate} from '../../src/features/couple-contract.mjs';
import {readCouple, readHome} from '../../src/features/couple.mjs';
import {readDailyMoods} from '../../src/features/daily-moods.mjs';
import {readEvents} from '../../src/features/events.mjs';
import {noteIdValid} from '../../src/features/notes-contract.mjs';
import {readNote, readNotes} from '../../src/features/notes.mjs';
import {readNotifications, readReceipts} from '../../src/features/notifications.mjs';
import {readQuestions} from '../../src/features/questions.mjs';
import {contractHttp} from './arch-01-http.mjs';
import {seedPagination} from './arch-02-seed.mjs';

assert.equal(process.argv[2], '--synthetic-loopback', 'Requires an explicit synthetic-only invocation');
const now = Date.now;
const services = {
  serveAndroidUpdates: async () => false,
  limitDeviceAuth: deviceAuthRateLimiter(),
  // The loopback test APK uses the existing legacy fixture login.
  createDeviceChallenge: () => fail(426, 'SCHEMA_UPGRADE_REQUIRED'),
  readHome, readCouple, readEvents, readDailyMoods, readQuestions,
  readNotes, readNote, noteIdValid, readNotifications, readReceipts, readComments, commentIdValid,
};
const cleanups = [];
const {db, handler} = contractHttp({after: action => cleanups.push(action)}, {now, services});
const date = businessDate(now());
const adjacent = new Date(Date.parse(date + 'T00:00:00Z') + 86_400_000).toISOString().slice(0, 10);
const entries = Array.from({length: 32}, (_, index) => ({
  id: 'arch02-entry-' + String(index).padStart(2, '0'),
  date, time: '20:' + String(index).padStart(2, '0'),
  text: '分页验收合成日记 ' + String(index).padStart(2, '0') + '。用这段文字验证翻页及详情返回的位置。',
  why: '', mood: null, moodOptionId: null, stickerId: null, favorite: index % 3 === 0,
  photos: [], owner_role: index % 2 === 0 ? 'peng' : 'ping', revision: index === 6 ? 2 : 1,
  orderRevision: 0, apiVersion: 2,
}));
entries.push({...entries[0], id: 'arch02-adjacent', date: adjacent, text: '相邻日期的合成日记'});
seedPagination(db, {entries}, now());
const previous = {...entries[6], text: '分页验收合成日记 06 的上一个版本'};
db.prepare('INSERT INTO entity_history VALUES (?,?,?,?,?,?,?,?,?,?)').run(
  'arch02-history-06', 'couple-lab', 'entry', previous.id, 1, 2, 'peng', 'arch02-operation-06', now(),
  JSON.stringify({entry: previous, links: [], deleted: false}),
);
seedCredentials(db, {
  peng: 'arch02-peng-synthetic', ping: 'arch02-ping-synthetic', admin: 'arch02-admin-synthetic',
});

const server = createServer(async (request, response) => {
  try {
    const url = new URL(request.url, 'http://127.0.0.1');
    if (!url.pathname.startsWith('/api/')) {
      response.writeHead(404).end();
      return;
    }
    await handler(request, response);
    if (url.pathname.startsWith('/api/v3/') || url.pathname.startsWith('/api/v2/entries/')) {
      process.stdout.write(JSON.stringify({
        path: url.pathname, date: url.searchParams.get('date'), month: url.searchParams.get('month'),
        continuation: url.searchParams.has('cursor'), anchor: url.searchParams.has('anchorId'),
        conditional: !!request.headers['if-none-match'], status: response.statusCode,
      }) + '\n');
    }
  } catch (error) {
    process.stderr.write(String(error) + '\n');
    response.destroy();
  }
});
server.listen(0, '127.0.0.1');
await once(server, 'listening');
process.stdout.write(JSON.stringify({ready: true, port: server.address().port, date, adjacent, entries: entries.length}) + '\n');
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.once(signal, () => {
    server.close(() => { for (const action of cleanups) action(); });
  });
}
