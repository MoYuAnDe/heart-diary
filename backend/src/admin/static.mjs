import {readFile} from 'node:fs/promises';
import {fail} from '../auth/authorize.mjs';

const adminAssets = new URL('../../../admin-web/src/',import.meta.url);
const assets = new Map([
  ['/admin/',['index.html','text/html; charset=utf-8']],
  ['/admin/styles.css',['styles.css','text/css; charset=utf-8']],
  ...['app','api','dom','devices','history','management','sticker-batch','admin-account','location','backup','apk-versions','member-names'].map(name => [`/admin/${name}.mjs`,[`${name}.mjs`,'text/javascript; charset=utf-8']]),
]);
const headers = Object.freeze({
  'cache-control':'no-store',
  'content-security-policy':"default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'; object-src 'none'",
  'cross-origin-resource-policy':'same-origin',
  'referrer-policy':'no-referrer',
  'x-content-type-options':'nosniff',
  'x-frame-options':'DENY',
});

export async function serveAdminWeb(req,res,url,config) {
  const path = url.pathname;
  if (!config.adminOrigin || url.search) fail(404,'NOT_FOUND');
  if (!['GET','HEAD'].includes(req.method)) fail(405,'METHOD_NOT_ALLOWED');
  if (path==='/admin') {
    res.writeHead(308,{...headers,location:'/admin/'});
    res.end();
    return;
  }
  const asset = assets.get(path);
  if (!asset) fail(404,'NOT_FOUND');
  const [name,mime] = asset;
  const bytes = await readFile(new URL(name,adminAssets)).catch(() => fail(503,'ADMIN_WEB_UNAVAILABLE'));
  res.writeHead(200,{...headers,'content-type':mime,'content-length':String(bytes.length)});
  res.end(req.method==='HEAD' ? undefined : bytes);
}
