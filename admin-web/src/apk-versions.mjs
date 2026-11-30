import {el} from './dom.mjs';

const endpoint = '/apk-versions';
const maxApkBytes = 256 * 1024 * 1024;
const date = new Intl.DateTimeFormat('zh-CN', {dateStyle:'short',timeStyle:'short',timeZone:'Asia/Shanghai'});
const numbers = new Intl.NumberFormat('zh-CN');
const stateLabels = {draft:'草稿',published:'已发布',withdrawn:'已撤回'};
const formatTime = value => value && Number.isFinite(Date.parse(value)) ? date.format(new Date(value)) : '—';
const formatSize = value => Number.isSafeInteger(value) ? numbers.format(value) + ' 字节' : '—';

function button(label, action, kind = 'quiet') {
  const node = el('button',{type:'button',class:'button ' + kind},label);
  node.addEventListener('click',action);
  return node;
}

function facts(rows) {
  return el('dl',{class:'facts'},rows.map(([term,value]) =>
    el('div',{},el('dt',{},term),el('dd',{},value ?? '—'))));
}

function stateBadge(status) {
  return el('span',{class:status === 'published' ? 'badge positive' : 'badge'},stateLabels[status] ?? '未知');
}

function versionName(version) {
  return `${version.versionName}（${version.versionCode}）`;
}

function downloadAccess(version) {
  if (!version.apkUrl || !Number.isSafeInteger(version.versionCode)) return null;
  return el('span',{class:'muted'},'由已绑定的 App 下载');
}

function livePanel(latest) {
  return el('section',{id:'apk-live',class:'panel'},
    el('div',{class:'section-heading'},el('h2',{},'当前线上版本'),latest ? downloadAccess(latest) : null),
    latest ? facts([['版本',versionName(latest)],['大小',formatSize(latest.apkSizeBytes)],
      ['最低支持版本',latest.minSupportedVersionCode ?? '—'],['发布时间',formatTime(latest.publishedAt)]])
      : el('p',{class:'muted'},'当前没有已发布的稳定版。'));
}

function historyPanel(versions, select) {
  const columns = ['版本','状态','大小','上传时间','发布时间','操作'];
  return el('section',{id:'apk-history',class:'panel'},
    el('div',{class:'section-heading'},el('h2',{},'版本历史')),
    versions.length ? el('div',{class:'table-wrap'},el('table',{class:'table'},
      el('thead',{},el('tr',{},columns.map(label=>el('th',{scope:'col'},label)))),
      el('tbody',{},versions.map(version=>el('tr',{},
        el('th',{scope:'row'},versionName(version)),el('td',{},stateBadge(version.status)),
        el('td',{},formatSize(version.apkSizeBytes)),el('td',{},formatTime(version.uploadedAt)),
        el('td',{},formatTime(version.publishedAt)),
        el('td',{},button('查看 '+version.versionName,()=>select(version.versionCode))))))))
      : el('p',{class:'muted'},'暂无托管版本。'));
}

function settingsForm(version, save, onEdit) {
  const title = el('input',{name:'releaseTitle',type:'text',required:true,maxlength:120,value:version.releaseTitle});
  const notes = el('textarea',{name:'releaseNotes',rows:4,maxlength:4000},version.releaseNotes);
  const minimum = el('input',{name:'minSupportedVersionCode',type:'number',min:1,max:version.versionCode,
    step:1,value:version.minSupportedVersionCode});
  const force = el('input',{name:'forceUpdate',type:'checkbox',checked:version.forceUpdate});
  const backend = el('input',{name:'requiresBackendUpdate',type:'checkbox',checked:version.requiresBackendUpdate});
  const submit = el('button',{type:'submit',class:'button primary'},'保存版本设置');
  const form = el('form',{class:'stack'},
    el('label',{class:'field'},'发布标题',title),
    el('label',{class:'field'},'更新说明',notes),
    el('label',{class:'field'},'最低支持版本',minimum),
    el('label',{class:'apk-check'},force,'强制更新'),
    el('label',{class:'apk-check'},backend,'需要后端配套更新'),
    el('p',{class:'muted'},'强制更新将最低支持版本设为本版。旧客户端可能只显示更新提醒。'),
    el('div',{class:'actions'},submit));
  form.addEventListener('input',onEdit);
  form.addEventListener('submit',async event=>{
    event.preventDefault();
    if (submit.disabled || !form.reportValidity()) return;
    submit.disabled = true;
    try {
      await save({revision:version.revision,releaseTitle:title.value,releaseNotes:notes.value,
        minSupportedVersionCode:minimum.value === '' ? null : minimum.valueAsNumber,
        forceUpdate:force.checked,requiresBackendUpdate:backend.checked});
    } finally { submit.disabled = false; }
  });
  return form;
}

function versionDetails(version, {enabled,save,confirm}) {
  const canEdit = enabled && version.status === 'draft';
  const publish = canEdit && !version.requiresBackendUpdate
    ? button('发布版本',()=>confirm('publish',version),'primary') : null;
  const unsaved = el('p',{class:'muted',role:'status',hidden:true},'保存版本设置后可以打开发布确认页。');
  const onEdit = () => {
    if (publish) publish.disabled = true;
    unsaved.hidden = false;
  };
  return el('section',{id:'apk-detail',class:'panel stack'},
    el('div',{class:'section-heading'},el('h2',{},versionName(version)),stateBadge(version.status)),
    facts([['包名',version.packageName],['文件大小',formatSize(version.apkSizeBytes)],
      ['SHA-256',el('code',{class:'apk-digest'},version.sha256)],
      ['签名证书',el('code',{class:'apk-digest'},version.signerCertSha256)],
      ['上传时间',formatTime(version.uploadedAt)],['发布时间',formatTime(version.publishedAt)],
      ['发布管理员',version.publishedBy]]),
    canEdit ? settingsForm(version,save,onEdit) :
      facts([['发布标题',version.releaseTitle],['更新说明',el('span',{class:'apk-notes'},version.releaseNotes || '—')],
        ['最低支持版本',version.forceUpdate ? version.versionCode : version.minSupportedVersionCode],
        ['强制更新',version.forceUpdate ? '开启' : '关闭']]),
    version.requiresBackendUpdate ? el('p',{class:'notice warning'},'此版本需要后端配套更新，独立发布已停用。') : null,
    unsaved,
    el('div',{class:'actions'},downloadAccess(version),publish,
      enabled && version.status === 'published'
        ? button('撤回版本',()=>confirm('withdraw',version),'danger') : null));
}

function uploadPanel(upload) {
  const file = el('input',{name:'apk',type:'file',accept:'.apk,application/vnd.android.package-archive',required:true});
  const submit = el('button',{type:'submit',class:'button primary'},'上传并校验 APK');
  const progress = el('progress',{hidden:true,value:0,'aria-label':'APK 上传进度'});
  const description = el('p',{class:'muted',role:'status'});
  const cancel = button('取消上传',()=>abort?.abort());
  cancel.hidden = true;
  let abort = null;
  const form = el('form',{class:'stack'},
    el('label',{class:'field'},'选择 APK',file),description,progress,
    el('div',{class:'actions'},submit,cancel));
  file.addEventListener('change',()=>{
    const selected = file.files[0];
    description.textContent = selected ? formatSize(selected.size)+' · '+selected.name : '';
  });
  form.addEventListener('submit',async event=>{
    event.preventDefault();
    const selected = file.files[0];
    if (!selected || abort) return;
    if (selected.size < 1 || selected.size > maxApkBytes) {
      description.textContent = 'APK 必须大于 0 字节，且不超过 256 MiB。';
      return;
    }
    abort = new AbortController();
    file.disabled = submit.disabled = true;
    cancel.hidden = false;
    progress.hidden = false;
    progress.max = selected.size;
    progress.value = 0;
    description.textContent = '正在上传 ' + selected.name;
    try {
      await upload(selected,abort.signal,loaded=>{
        progress.value = Math.min(loaded,selected.size);
        description.textContent = progress.value === selected.size
          ? '文件已发送，服务器正在校验 APK。' : `${formatSize(progress.value)} / ${formatSize(selected.size)}`;
      });
      if (abort.signal.aborted) description.textContent = '上传已取消。刷新列表可核对服务器收到的结果。';
    } finally {
      abort = null;
      file.disabled = submit.disabled = false;
      cancel.hidden = progress.hidden = true;
    }
  });
  return {node:el('section',{class:'panel'},el('div',{class:'section-heading'},el('h2',{},'上传 APK')),form),
    abort:()=>abort?.abort()};
}

export async function renderApkVersions({root,request,isCurrent,onDispose,notify,setPendingWrite}) {
  let state, selected, busy = false, stopUpload;
  onDispose(()=>stopUpload?.());

  async function refresh(code = selected) {
    const data = await request(endpoint);
    if (!isCurrent()) return;
    state = data;
    select(code);
  }

  async function write(options, path, message, code = selected) {
    if (busy) return;
    busy = true;
    setPendingWrite(true);
    try {
      const result = await request(path,options);
      if (!isCurrent()) return;
      try { await refresh(result.version?.versionCode ?? code); }
      catch { notify(message+'列表刷新失败，请手动刷新。','warning'); return; }
      notify(message);
    } catch (error) {
      if (!options.signal?.aborted) notify(error.message,'error');
    } finally {
      busy = false;
      setPendingWrite(false);
    }
  }

  function confirm(action, version) {
    if (busy) return;
    const publishing = action === 'publish';
    const dialog = el('dialog',{class:'apk-dialog','aria-labelledby':'apk-confirm-title'},
      el('h2',{id:'apk-confirm-title'},publishing?'确认发布版本':'确认撤回版本'),
      facts([['版本',versionName(version)],['包名',version.packageName],['大小',formatSize(version.apkSizeBytes)],
        ['SHA-256',el('code',{class:'apk-digest'},version.sha256)],
        ['最低支持版本',version.forceUpdate ? version.versionCode : version.minSupportedVersionCode],
        ['更新说明',el('span',{class:'apk-notes'},version.releaseNotes || '—')]]),
      el('p',{class:'muted'},publishing?'确认后，应用检查更新时可看到此版本。':'撤回后，此版本不再参与应用更新。历史记录和文件会保留。'),
      el('div',{class:'actions'},button('取消',()=>dialog.close()),
        button(publishing?'确认发布':'确认撤回',()=>{
          dialog.close();
          void write({method:'POST',body:{revision:version.revision}},
            `${endpoint}/${version.versionCode}/${action}`,publishing?'版本已发布。':'版本已撤回。');
        },publishing?'primary':'danger')));
    dialog.addEventListener('close',()=>dialog.remove(),{once:true});
    root.append(dialog);
    dialog.showModal();
  }

  function select(code) {
    selected = code;
    const {latest,versions,enabled} = state;
    const version = versions.find(item=>item.versionCode===code);
    const upload = enabled ? uploadPanel((binary,signal,onUploadProgress)=>write(
      {method:'POST',binary,signal,onUploadProgress},endpoint,'APK 已校验并保存为草稿。')) : null;
    stopUpload = upload?.abort;
    root.replaceChildren(el('div',{class:'dashboard-columns'},livePanel(latest),upload?.node ??
      el('section',{class:'panel'},el('p',{class:'muted'},'当前环境未启用 APK 管理'))),
    historyPanel(versions,code=>{ if (!busy) select(code); }),version ? versionDetails(version,{
      enabled,confirm,save:body=>write({method:'PATCH',body},`${endpoint}/${version.versionCode}`,'版本设置已保存。'),
    }) : null);
  }

  await refresh();
}
