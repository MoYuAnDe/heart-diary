import {fail} from '../auth/authorize.mjs';
import {executeCatalogCommand, readAdminCatalogs} from '../catalogs/admin.mjs';
import {executeCoupleCommand, readCouple} from '../features/couple.mjs';
import {executeQuestionCommand, previewQuestionImport, readQuestionCatalog} from '../features/questions.mjs';
import {webQuestionCatalogPath} from '../features/questions-contract.mjs';
import {questionFileLimit,readQuestionFile} from '../features/question-import.mjs';
import {openMedia} from '../media/read.mjs';
import {recordAdminEvent} from './audit.mjs';

// A stable receipt and upload namespace for the single Web administrator.
// It never creates an Android installation, device, or bearer session.
const webDeviceId = 'admin-web';
const base = '/api/admin/v1';
const uploadPath = /^\/api\/admin\/v1\/sticker-uploads\/([A-Za-z0-9_-]{1,80})\/(bytes|complete)$/;
const assetPath = /^\/api\/admin\/v1\/sticker-assets\/([A-Za-z0-9_-]{1,80})\/thumb$/;

const endpoints = {
  [base + '/catalogs']: {
    method: 'PUT',
    limit: 1_048_576,
    target: 'catalog',
    event: 'CATALOG_UPDATED',
    read: (db, actor) => readAdminCatalogs(db, actor),
    write: executeCatalogCommand,
  },
  [webQuestionCatalogPath]: {
    method: 'PATCH',
    limit: 524_288,
    target: 'question_catalog',
    event: 'QUESTION_CATALOG_UPDATED',
    read: (db, actor) => readQuestionCatalog(db, actor),
    write: (db, actor, input, at, abort) => executeQuestionCommand(db, actor, input, 'PATCH', webQuestionCatalogPath, at, abort),
  },
  [base + '/relationship-start']: {
    method: 'PUT',
    limit: 8192,
    target: 'relationship',
    event: 'RELATIONSHIP_START_UPDATED',
    read: (db, _actor, at) => {
      const {start, today, daysTogether, profiles} = readCouple(db, at);
      return {...start, today, daysTogether, profiles};
    },
    write: (db, actor, input, at, abort) => executeCoupleCommand(db, actor, input, '/api/v2/start', at, abort),
  },
};

function exactObject(value, fields, code) {
  if (!value || typeof value !== 'object' || Array.isArray(value) ||
      Object.keys(value).length !== fields.length || fields.some(field => !Object.hasOwn(value, field))) fail(400, code);
}

function actorFrom(context) {
  return {...context.reauthorize(), deviceId: webDeviceId};
}

function serverIdentity(actor) {
  return {deviceId: actor.deviceId, datasetEpoch: actor.datasetEpoch};
}

async function manage(context, endpoint) {
  const {db, req, res, now, json, send} = context;
  if (req.method === 'GET') {
    send(res, 200, endpoint.read(db, actorFrom(context), now()));
    return;
  }
  if (req.method !== endpoint.method) fail(405, 'METHOD_NOT_ALLOWED');
  const input = await json(req, endpoint.limit);
  exactObject(input, ['operationId', 'expectedRevision', 'payload'], 'INVALID_COMMAND');
  const actor = actorFrom(context);
  const at = now();
  const reply = db.transaction(() => {
    const result = endpoint.write(db, actor, {...input, ...serverIdentity(actor)}, at, context.injectTransactionFailure);
    if (!result.replayed) {
      recordAdminEvent(db, context.publication, context.meta, {
        actor: actor.adminId, eventType: endpoint.event, result: 'success', targetType: endpoint.target,
        targetId: result.result.id ?? input.payload.kind, operationId: input.operationId,
        before: {revision: input.expectedRevision}, after: {revision: result.result.revision},
      }, at);
    }
    return result;
  }).immediate();
  send(res, reply.status, {...reply.result, replayed: reply.replayed});
}

async function stickerUpload(context, upload) {
  const {db, req, res, now, json, send, media} = context;
  if (!upload) {
    if (req.method !== 'POST') fail(405, 'METHOD_NOT_ALLOWED');
    const input = await json(req, 8192);
    exactObject(input, ['assetId', 'sha256', 'bytes', 'mime'], 'INVALID_UPLOAD');
    const actor = actorFrom(context);
    send(res, 200, media.begin(actor, {...input, ...serverIdentity(actor)}, now(), 'sticker'));
    return;
  }
  const [, id, action] = upload;
  if (req.method !== (action === 'bytes' ? 'PUT' : 'POST')) fail(405, 'METHOD_NOT_ALLOWED');
  const recheck = () => actorFrom(context);
  const actor = recheck();
  const exists = db.prepare(`SELECT 1 FROM upload_intents u JOIN media_assets a ON a.asset_id=u.asset_id
    WHERE u.upload_id=? AND u.owner_role='admin' AND u.device_id=? AND u.dataset_epoch=? AND a.origin_kind='sticker-upload'`)
    .get(id, actor.deviceId, actor.datasetEpoch);
  if (!exists) fail(404, 'NOT_FOUND');
  const identity = serverIdentity(actor);
  if (action === 'bytes') {
    if (req.headers['content-type'] !== 'application/octet-stream') fail(400, 'INVALID_UPLOAD');
    send(res, 200, await media.receive(actor, id, req, recheck, identity));
  } else {
    send(res, 200, await media.complete(actor, id, identity, recheck));
  }
}

export async function serveAdminManagement(context) {
  const {db, req, res, url, mediaRoot} = context;
  if (url.pathname === webQuestionCatalogPath + '/import-preview') {
    if (req.method !== 'POST') fail(405,'METHOD_NOT_ALLOWED');
    const query = url.searchParams;
    if ([...query].length !== 2 || !query.has('format') || !query.has('threshold')) fail(400,'INVALID_QUERY');
    if (req.headers['content-type'] !== 'application/octet-stream') fail(415,'INVALID_QUESTION_FILE');
    const threshold = Number(query.get('threshold'));
    actorFrom(context);
    const rows = await readQuestionFile(await context.readBytes(req,questionFileLimit),query.get('format'),threshold);
    context.send(res,200,previewQuestionImport(db,actorFrom(context),rows,threshold));
    return true;
  }
  const endpoint = Object.hasOwn(endpoints, url.pathname) ? endpoints[url.pathname] : null;
  const upload = uploadPath.exec(url.pathname);
  const asset = assetPath.exec(url.pathname);
  if (!endpoint && !upload && !asset && url.pathname !== base + '/sticker-uploads') return false;
  if (url.search) fail(400, 'INVALID_QUERY');
  if (endpoint) {
    try { await manage(context, endpoint); }
    catch (error) {
      if (url.pathname !== webQuestionCatalogPath || error.code !== 'QUESTION_DUPLICATE' || !error.question) throw error;
      context.send(res, 409, {code:error.code, question:error.question});
    }
  }
  else if (asset) {
    if (req.method !== 'GET') fail(405, 'METHOD_NOT_ALLOWED');
    const actor = actorFrom(context);
    if (!db.prepare("SELECT 1 FROM stickers WHERE asset_id=? AND state='ready'").get(asset[1])) fail(404, 'NOT_FOUND');
    const image = openMedia(db, actor, mediaRoot, asset[1], 'thumb', req.headers);
    res.writeHead(image.status, {...image.headers, 'cache-control': 'no-store'});
    res.end(image.bytes);
  } else {
    await stickerUpload(context, upload);
  }
  return true;
}
