import {AdminApiError} from './api.mjs';

export const stickerTypes = ['image/png','image/jpeg','image/webp'];
const stickerLimit = 12 * 1024 * 1024;
const uploadId = /^[A-Za-z0-9_-]{1,80}$/;
const orderingConflicts = new Set(['REVISION_CONFLICT','CATALOG_ORDER_CONFLICT']);
const terminalFailures = new Set(['INVALID_UPLOAD','ORIGINAL_TOO_LARGE','INVALID_IMAGE_CONTENT','CONTENT_IDENTITY_MISMATCH']);

async function inspect(file, assetId) {
  if (file.size < 1) throw new AdminApiError(400,'INVALID_UPLOAD');
  if (file.size > stickerLimit) throw new AdminApiError(413,'ORIGINAL_TOO_LARGE');
  const bytes = new Uint8Array(await file.slice(0,12).arrayBuffer());
  let mime;
  if ([137,80,78,71,13,10,26,10].every((byte,index) => bytes[index] === byte)) mime = 'image/png';
  else if (bytes[0] === 255 && bytes[1] === 216 && bytes[2] === 255) mime = 'image/jpeg';
  else if ([82,73,70,70].every((byte,index) => bytes[index] === byte) &&
      [87,69,66,80].every((byte,index) => bytes[index + 8] === byte)) mime = 'image/webp';
  else throw new AdminApiError(400,'INVALID_UPLOAD');
  const digest = await crypto.subtle.digest('SHA-256',await file.arrayBuffer());
  const sha256 = Array.from(new Uint8Array(digest),byte => byte.toString(16).padStart(2,'0')).join('');
  return {assetId,sha256,bytes:file.size,mime};
}

function unknownResult(error) {
  return error.status === 0 || error.status >= 500 || error.code === 'INVALID_RESPONSE';
}

export function createStickerBatch({request,isCurrent,onChange = () => {},onPreview = async () => {},onCatalog = () => {}}) {
  const items = [];
  const hashes = new Map();
  let working = false;
  let refreshError = null;

  const current = item => isCurrent() && item.status !== 'cancelled';
  const notify = () => { if (isCurrent()) onChange(); };
  function set(item,status,error = null) {
    item.status = status;
    item.error = error;
    item.retryable = status === 'failed' && !terminalFailures.has(error?.code);
    notify();
  }

  function add(files,enabled = true) {
    if (working || !isCurrent()) return [];
    const added = Array.from(files,file => ({file,name:file.name,id:crypto.randomUUID(),assetId:crypto.randomUUID(),enabled,
      status:'waiting',error:null,retryable:false,unconfirmed:false}));
    items.push(...added);
    notify();
    return added;
  }

  function cancel(item) {
    if (!items.includes(item) || !current(item) || item.unconfirmed || ['registering','success'].includes(item.status)) return false;
    item.controller?.abort();
    if (item.metadata && hashes.get(item.metadata.sha256) === item) hashes.delete(item.metadata.sha256);
    item.file = null;
    set(item,'cancelled');
    return true;
  }

  async function upload(item, signal) {
    if (!item.intent) {
      const response = await request('/sticker-uploads',{method:'POST',body:item.metadata,signal});
      if (response.assetId !== item.assetId || !uploadId.test(response.uploadId)) {
        throw new AdminApiError(200,'INVALID_RESPONSE');
      }
      item.intent = response;
    }
    if (!current(item)) return;
    const path = '/sticker-uploads/' + item.intent.uploadId;
    async function complete() {
      set(item,'verifying');
      const response = await request(path + '/complete',{method:'POST',signal});
      if (response.assetId !== item.assetId || response.state !== 'verified') {
        throw new AdminApiError(200,'INVALID_RESPONSE');
      }
    }
    // If the byte response was lost, completion can recover already received bytes.
    if (item.attemptedBytes || item.intent.state === 'verified') {
      try {
        await complete();
        return;
      } catch (error) {
        if (error.code !== 'UPLOAD_NOT_RECEIVED') throw error;
      }
    }
    if (!current(item)) return;
    set(item,'uploading');
    item.attemptedBytes = true;
    await request(path + '/bytes',{method:'PUT',binary:item.file,signal});
    if (current(item)) await complete();
  }

  async function register(item) {
    set(item,'registering');
    for (let attempt = 0; attempt < 2; attempt++) {
      if (!item.command) {
        const latest = await request('/catalogs');
        if (!current(item)) return;
        const later = items.slice(items.indexOf(item) + 1);
        const before = later.find(row => latest.stickers.some(sticker => sticker.id === row.id && sticker.asset_id === row.assetId));
        const payload = {kind:'sticker',action:'create',id:item.id,assetId:item.assetId,label:'表情包 ' + item.id,enabled:item.enabled};
        if (before) payload.beforeId = before.id;
        item.command = {operationId:crypto.randomUUID(),expectedRevision:latest.revision,payload};
      }
      try {
        const result = await request('/catalogs',{method:'PUT',body:item.command});
        if (result.kind !== 'catalog' || result.id !== item.id || !Number.isSafeInteger(result.revision)) {
          throw new AdminApiError(200,'INVALID_RESPONSE');
        }
        item.unconfirmed = false;
        item.command = null;
        item.file = null;
        if (current(item)) set(item,'success');
        return;
      } catch (error) {
        if (orderingConflicts.has(error.code)) {
          // The exact request was rejected, so the next request may use a fresh revision.
          item.command = null;
          item.unconfirmed = false;
          if (attempt === 0 && current(item)) continue;
        } else if (unknownResult(error)) {
          item.unconfirmed = true;
        }
        throw error;
      }
    }
  }

  async function run(selected) {
    if (working || !isCurrent() || !selected.length) return;
    working = true;
    refreshError = null;
    for (const item of selected) set(item,'waiting');
    let next = 0;
    let preparing = Promise.resolve();
    function prepare(item) {
      // Hash in selection order to give the first copy ownership regardless of media timing.
      const result = preparing.then(async () => {
        if (item.metadata || !current(item)) return;
        set(item,'checking');
        const metadata = await inspect(item.file,item.assetId);
        if (!current(item)) return;
        if (hashes.has(metadata.sha256)) {
          item.duplicateOf = hashes.get(metadata.sha256);
          item.file = null;
          set(item,'duplicate');
          return;
        }
        hashes.set(metadata.sha256,item);
        item.metadata = metadata;
      });
      preparing = result.catch(() => {});
      return result;
    }
    async function worker() {
      while (isCurrent() && next < selected.length) {
        const item = selected[next++];
        if (!current(item) || item.verified) continue;
        const controller = new AbortController();
        item.controller = controller;
        try {
          await prepare(item);
          if (!current(item) || item.status === 'duplicate') continue;
          if (!item.previewed) {
            await onPreview(item);
            item.previewed = true;
          }
          if (!current(item)) continue;
          set(item,'uploading');
          await upload(item,controller.signal);
          if (!current(item)) continue;
          item.verified = true;
          set(item,'verified');
        } catch (error) {
          if (current(item)) set(item,'failed',error);
        } finally {
          item.controller = null;
        }
      }
    }

    try {
      await Promise.all([worker(),worker()]);
      // Catalog writes share one revision, so register verified items in selection order.
      for (const item of selected) {
        if (!current(item) || !item.verified) continue;
        try { await register(item); }
        catch (error) { if (current(item)) set(item,'failed',error); }
      }
      if (isCurrent()) {
        try {
          const latest = await request('/catalogs');
          if (isCurrent()) onCatalog(latest);
        } catch (error) { refreshError = error; }
      }
    } finally {
      working = false;
      notify();
    }
  }

  return {items,add,cancel,
    start:() => run(items.filter(item => item.status === 'waiting')),
    retry:item => items.includes(item) && item.retryable ? run([item]) : undefined,
    get working() { return working; },
    get unconfirmed() { return items.some(item => item.unconfirmed); },
    get refreshError() { return refreshError; },
  };
}
