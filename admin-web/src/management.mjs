import {AdminApiError} from './api.mjs';
import {el} from './dom.mjs';
import {createStickerBatch,stickerTypes} from './sticker-batch.mjs';

const deleteWarning = '这个操作无法撤销。';
const moodSegments = new Intl.Segmenter('zh-CN',{granularity:'grapheme'});
const managementErrors = {
  INVALID_CATALOG:'名称或目录内容有误，请检查后重试。',
  CATALOG_LABEL_EXISTS:'这个心情名称已存在。',
  CATALOG_IN_USE:'这个项目已有使用记录，无法删除。',
  INVALID_QUESTION:'请输入 1–200 字的题目。',
  INVALID_QUESTION_FILE:'无法读取文件。请使用模板，最多 300 条题目，文件不超过 1 MiB。',
  INVALID_QUESTION_IMPORT:'请核对文件类型、导入内容和重复度阈值。',
  QUESTION_IMPORT_BUSY:'题库正在解析其他文件，请稍后重试。',
  QUESTION_IMPORT_EMPTY:'没有选中的可导入题目。',
  QUESTION_MINIMUM:'至少保留一道启用题目。',
  INVALID_DATE:'请选择有效日期。',
  FUTURE_DATE:'请选择今天或更早的日期。',
  STICKER_MEDIA_NOT_READY:'表情包图片尚未通过验证。',
  INVALID_UPLOAD:'请选择有效的 PNG、JPEG 或 WebP 图片。',
  ORIGINAL_TOO_LARGE:'表情包图片不得超过 12 MiB。',
  INVALID_IMAGE_CONTENT:'图片无法读取，请换一张有效的 PNG、JPEG 或 WebP 图片。',
  CONTENT_IDENTITY_MISMATCH:'图片传输校验失败，请重新选择文件。',
};
const conflictMessages = {
  REVISION_CONFLICT:'数据已更新。请加载最新数据后再编辑。',
  CATALOG_ORDER_CONFLICT:'目录顺序已更新。请加载最新数据后再排序。',
  QUESTION_ORDER_CONFLICT:'题目顺序已更新。请加载最新数据后再排序。',
  QUESTION_IMPORT_CHANGED:'题库在预检后发生变化。请重新读取并预检。',
  DATASET_CHANGED:'数据集已更新。请加载最新数据后再编辑。',
  IDEMPOTENCY_MISMATCH:'此操作的保存状态已变化。请加载最新数据后再编辑。',
};

function control(text, testId, activate, attrs = {}) {
  const button = el('button',{type:'button',class:'button','data-testid':testId,...attrs},text);
  button.addEventListener('click',activate);
  return button;
}

function feedbackAt(container, text, tone, action) {
  container.replaceChildren(el('p',{class:`notice ${tone}`,role:tone === 'error' ? 'alert' : 'status'},text));
  if (action) container.append(el('div',{class:'toolbar'},action));
}

function messageFor(error) {
  if (error.code === 'QUESTION_DUPLICATE') {
    const item = error.question;
    return item?.text ? `题面重复，对应题目「${item.text}」。${questionAppearanceText(item.appearance)}。` :
      '题面与题库或已分配历史中的题目重复。';
  }
  return Object.hasOwn(managementErrors,error.code) ? managementErrors[error.code] :
    error instanceof AdminApiError ? error.message : '操作未能完成，请稍后重试。';
}

function isUncertain(error) {
  return error.status === 0 || error.status >= 500 || error.code === 'INVALID_RESPONSE' ||
    ['UPLOAD_BUSY','UPLOAD_NOT_RECEIVED'].includes(error.code);
}

function focusAfterPaint(root, previous) {
  const testId = previous?.dataset.testid;
  if (!testId) return;
  const id = previous.closest('[data-item-id]')?.dataset.itemId;
  const selector = `[data-testid="${CSS.escape(testId)}"]`;
  const item = id ? root.querySelector(`[data-item-id="${CSS.escape(id)}"]`) : root;
  const replacement = item?.querySelector(selector + ':enabled') ??
    item?.querySelector('[data-testid="management-edit"]:enabled');
  replacement?.focus({preventScroll:true});
}

async function management(context, path, method, paint) {
  const {root,request,isCurrent,setPendingWrite} = context;
  let data = await request(path);
  if (!isCurrent()) return;

  const feedback = el('div',{class:'stack management-feedback','data-testid':'management-feedback'});
  const controls = el('fieldset',{class:'management-controls stack'});
  let mode = 'ready';
  let opened = null;

  function setMode(next) {
    mode = next;
    controls.disabled = mode !== 'ready';
    if (opened) {
      opened.fields.disabled = mode !== 'ready';
      opened.cancel.disabled = mode === 'working';
      opened.updateSubmit();
    }
    setPendingWrite?.(mode === 'working' || mode === 'uncertain');
  }

  function currentFeedback() {
    return opened?.dialog.open ? opened.feedback : feedback;
  }

  function open(title, fields, submit, {button = '保存', tone = 'primary', confirmation, canSubmit} = {}) {
    if (mode !== 'ready' || opened || !isCurrent()) return;
    const dialogFeedback = el('div',{class:'stack management-feedback','data-testid':'management-dialog-feedback'});
    const save = el('button',{type:'submit',class:`button ${tone}`,'data-testid':'management-submit'},button);
    const updateSubmit = () => { save.disabled = mode !== 'ready' || Boolean(confirmation && confirmation.value !== deleteWarning) || canSubmit?.() === false; };
    confirmation?.addEventListener('input',updateSubmit);
    updateSubmit();
    const cancel = control('取消','management-cancel',() => dialog.close());
    const group = el('fieldset',{class:'management-controls stack'},fields);
    const form = el('form',{class:'stack'},group,dialogFeedback,el('div',{class:'toolbar'},save,cancel));
    const dialog = el('dialog',{class:'modal','aria-labelledby':'management-dialog-title','data-testid':'management-dialog'},
      el('div',{class:'stack'},
        el('h2',{id:'management-dialog-title'},title),form));
    const trigger = document.activeElement;
    opened = {dialog,feedback:dialogFeedback,fields:group,cancel,trigger,updateSubmit};
    dialog.addEventListener('cancel',event => {
      if (mode === 'working') event.preventDefault();
    });
    dialog.addEventListener('close',() => {
      if (mode !== 'ready' && dialogFeedback.hasChildNodes()) {
        feedback.replaceChildren(...dialogFeedback.childNodes);
      }
      if (opened?.dialog === dialog) opened = null;
      dialog.remove();
    });
    form.addEventListener('submit',event => {
      event.preventDefault();
      if (mode === 'ready' && !save.disabled) submit(dialogFeedback);
    });
    feedback.replaceChildren();
    root.append(dialog);
    dialog.showModal();
    return updateSubmit;
  }

  function paintData() {
    controls.replaceChildren(...[paint(data,{open,write,replaceData})].flat());
  }

  function replaceData(next) {
    if (!isCurrent()) return;
    data = next;
    paintData();
  }

  async function reload(success, previous) {
    setMode('working');
    feedbackAt(currentFeedback(),success ? '已保存，正在加载最新数据…' : '正在加载最新数据…','info');
    try {
      const latest = await request(path);
      if (!isCurrent()) return;
      data = latest;
    } catch (error) {
      if (!isCurrent()) return;
      setMode('stale');
      feedbackAt(currentFeedback(),success ? '已保存，但最新数据加载失败。请重新加载。' : messageFor(error),'error',
        control('重新加载','management-reload',() => reload(success,previous)));
      return;
    }
    const dialog = opened?.dialog;
    setMode('ready');
    dialog?.close();
    paintData();
    feedbackAt(feedback,success ?? '已加载最新数据。','success');
    focusAfterPaint(controls,previous);
  }

  function write(payload, success) {
    if (mode !== 'ready' || !isCurrent()) return;
    const envelope = {operationId:crypto.randomUUID(),expectedRevision:data.revision,payload};
    const previous = opened?.trigger ?? document.activeElement;
    async function save() {
      if (mode === 'working' || !isCurrent()) return;
      setMode('working');
      feedbackAt(currentFeedback(),'正在保存…','info');
      try {
        const result = await request(path,{method,body:envelope});
        if (typeof success === 'function') success = success(result);
      } catch (error) {
        if (!isCurrent()) return;
        if (Object.hasOwn(conflictMessages,error.code)) {
          setMode('stale');
          feedbackAt(currentFeedback(),conflictMessages[error.code],'error',
            control('重新加载最新数据','management-reload',() => reload(null,previous)));
        } else if (isUncertain(error)) {
          setMode('uncertain');
          feedbackAt(currentFeedback(),'暂时无法确认保存结果，请重试此操作。','error',
            control('重试此操作','management-retry',save,{class:'button primary'}));
        } else {
          setMode('ready');
          feedbackAt(currentFeedback(),messageFor(error),'error');
        }
        return;
      }
      if (isCurrent()) await reload(success,previous);
    }

    void save();
  }

  paintData();
  root.replaceChildren(feedback,controls);
}

function field(text, input, hint) {
  return el('label',{class:'field',for:input.id},el('span',{},text),input,
    hint ? el('small',{class:'muted',id:input.getAttribute('aria-describedby')},hint) : null);
}

function checkbox(text, testId, checked = false) {
  const input = el('input',{type:'checkbox',checked,'data-testid':testId});
  return {input,label:el('label',{class:'management-check'},input,el('span',{},text))};
}

function enabledBadge(enabled) {
  return el('span',{class:enabled ? 'badge positive' : 'badge'},enabled ? '已启用' : '已停用');
}

function manageList({kind,title,addText,summary,items,describe,edit,remove,move,add}) {
  return el('section',{class:'panel management-panel','aria-labelledby':kind + '-heading','data-testid':kind + '-panel'},
    el('div',{class:'section-heading'},
      el('div',{class:'management-heading'},el('h2',{id:kind + '-heading'},title),
        el('p',{class:'muted'},summary)),
      control(addText,kind + '-add',add,{class:'button primary'})),
    items.length ? el('ol',{class:'management-list',role:'list'},items.map((item,index) =>
      el('li',{class:'management-row','data-testid':kind + '-item','data-item-id':item.id},
        describe(item),el('div',{class:'management-actions'},
          control('上移','management-up',() => move(index,-1),{disabled:index === 0,'aria-label':`上移：${item.label ?? item.text}`}),
          control('下移','management-down',() => move(index,1),{disabled:index === items.length - 1,'aria-label':`下移：${item.label ?? item.text}`}),
          control('编辑','management-edit',() => edit(item),{'aria-label':`编辑：${item.label ?? item.text}`}),
          item.canDelete && remove ? control('删除','management-delete',() => remove(item),
            {class:'button danger','aria-label':`删除：${item.label}`}) : null)))) :
      el('p',{class:'empty muted'},`暂无${title}。`));
}

function moveItem(items, index, step) {
  const ids = items.map(item => item.id);
  [ids[index],ids[index + step]] = [ids[index + step],ids[index]];
  return ids;
}

function describeMaterial(item, kind) {
  let thumbnail;
  if (kind === 'sticker') {
    const placeholder = el('span',{class:'management-thumbnail-fallback'},'无图');
    const media = el('img',{class:'management-thumbnail',
      src:`/api/admin/v1/sticker-assets/${encodeURIComponent(item.asset_id)}/thumb`,
      alt:'',width:48,height:48,loading:'lazy','data-testid':'sticker-thumbnail'});
    media.addEventListener('error',() => media.replaceWith(placeholder),{once:true});
    thumbnail = el('div',{class:'management-thumbnail-box'},item.asset_id && item.state === 'ready' ? media : placeholder);
  }
  const usage = item.hasBeenUsed === null ? '使用记录未知' : item.hasBeenUsed ?
    `已使用 · 当前引用 ${item.usageCount} 次` : '未使用';
  return el('div',{class:'management-item-summary'},thumbnail,
    el('div',{class:'management-item-text'},
      el('div',{class:'management-item-title'},el('strong',{},item.label),enabledBadge(item.enabled)),
      el('p',{class:'muted'},usage)));
}

function validMood(label) {
  return label.length <= 512 && !/[\p{Cc}\u2028\u2029]/u.test(label) &&
    Boolean(label.replace(/[\p{White_Space}\p{Default_Ignorable_Code_Point}\p{Mark}]/gu,'')) &&
    Array.from(moodSegments.segment(label)).length <= 5;
}

const stickerStatus = {
  waiting:'等待上传',checking:'正在检查',uploading:'上传中',verifying:'校验中',verified:'校验通过，等待登记',
  registering:'正在登记',success:'已上传',duplicate:'内容重复，已跳过',failed:'上传失败',cancelled:'已取消',
};

function stickerBatchDialog(context, onCatalog) {
  const {root,request,isCurrent,setPendingWrite} = context;
  const files = el('input',{id:'management-sticker-file',type:'file',multiple:true,
    'data-testid':'management-sticker-file',accept:stickerTypes.join(','),'aria-describedby':'management-sticker-hint'});
  const enabled = checkbox('上传后启用','management-enabled',true);
  const feedback = el('div',{class:'stack management-feedback','data-testid':'management-dialog-feedback'});
  const rows = el('ol',{class:'management-list sticker-upload-list',role:'list','aria-label':'本批表情包'});
  const submit = el('button',{type:'submit',class:'button primary','data-testid':'management-submit'},'上传所选表情包');
  const close = control('关闭','management-cancel',() => dialog.close());
  const form = el('form',{class:'stack'},
    field('选择表情包图片',files,'可多选静态 PNG、JPEG 或 WebP，每张最大 12 MiB。'),
    enabled.label,rows,feedback,el('div',{class:'toolbar'},submit,close));
  const dialog = el('dialog',{class:'modal','aria-labelledby':'sticker-batch-title','data-testid':'management-dialog'},
    el('div',{class:'stack'},el('h2',{id:'sticker-batch-title'},'添加表情包'),form));
  const views = new Map();
  const batch = createStickerBatch({request,isCurrent,onChange:paint,onPreview:preview,onCatalog});

  function rowFor(item,index) {
    const canvas = el('canvas',{class:'management-thumbnail',width:48,height:48,hidden:true,'aria-hidden':'true'});
    const placeholder = el('span',{class:'management-thumbnail-fallback','aria-hidden':'true'},'无图');
    const state = el('span',{class:'muted','data-testid':'sticker-upload-status'});
    const error = el('p',{class:'muted',hidden:true});
    const retry = control('重试','sticker-upload-retry',() => batch.retry(item),{'aria-label':`重试 ${item.name}`});
    const cancel = control('移除','sticker-upload-cancel',() => batch.cancel(item));
    const node = el('li',{class:'management-row sticker-upload-row','data-testid':'sticker-batch-item','data-file-index':index},
      el('div',{class:'management-item-summary'},
        el('div',{class:'management-thumbnail-box'},canvas,placeholder),
        el('div',{class:'management-item-text'},el('strong',{class:'sticker-upload-filename'},item.name),state,error)),
      el('div',{class:'management-actions'},retry,cancel));
    rows.append(node);
    const view = {canvas,placeholder,state,error,retry,cancel,node,drawn:false};
    views.set(item,view);
    return view;
  }

  async function preview(item) {
    let bitmap;
    try {
      bitmap = await createImageBitmap(item.file);
      if (!isCurrent() || item.status === 'cancelled') return;
      const view = views.get(item);
      const scale = Math.min(48 / bitmap.width,48 / bitmap.height);
      const width = bitmap.width * scale;
      const height = bitmap.height * scale;
      view.canvas.getContext('2d').drawImage(bitmap,(48 - width) / 2,(48 - height) / 2,width,height);
      view.drawn = true;
    } catch {
      // The upload service checks the source and reports validation failures.
    } finally {
      bitmap?.close();
    }
  }

  function paint() {
    batch.items.forEach((item,index) => {
      const view = views.get(item) ?? rowFor(item,index);
      const copy = views.get(item.duplicateOf);
      if (!view.drawn && copy?.drawn) {
        view.canvas.getContext('2d').drawImage(copy.canvas,0,0);
        view.drawn = true;
      }
      view.canvas.hidden = !view.drawn;
      view.placeholder.hidden = view.drawn;
      view.node.dataset.status = item.status;
      view.state.textContent = item.unconfirmed && item.status === 'failed' ? '待确认保存结果' : stickerStatus[item.status];
      view.error.hidden = !item.error;
      view.error.textContent = item.error ?
        (Object.hasOwn(conflictMessages,item.error.code) ? conflictMessages[item.error.code] : messageFor(item.error)) : '';
      view.retry.hidden = !item.retryable;
      view.retry.disabled = batch.working;
      view.cancel.hidden = item.unconfirmed || ['registering','success','cancelled'].includes(item.status);
      view.cancel.textContent = ['checking','uploading','verifying'].includes(item.status) ? '取消' : '移除';
      view.cancel.setAttribute('aria-label',view.cancel.textContent + ' ' + item.name);
    });
    files.disabled = enabled.input.disabled = batch.working;
    close.disabled = batch.working || batch.unconfirmed;
    submit.disabled = batch.working || !batch.items.some(item => item.status === 'waiting');
    setPendingWrite?.(batch.working || batch.unconfirmed);
    const successes = batch.items.filter(item => item.status === 'success').length;
    if (batch.refreshError) feedbackAt(feedback,'已保留上传结果。目录刷新失败，请关闭后刷新页面。','error');
    else if (batch.unconfirmed) feedbackAt(feedback,'有项目的保存结果待确认，请重试对应项目。','error');
    else if (!batch.working && successes) feedbackAt(feedback,`已添加 ${successes} 项表情包。`,'success');
    else feedback.replaceChildren();
  }

  files.addEventListener('change',() => {
    batch.add(files.files,enabled.input.checked);
    files.value = '';
  });
  enabled.input.addEventListener('change',() => {
    for (const item of batch.items) if (item.status === 'waiting') item.enabled = enabled.input.checked;
  });
  form.addEventListener('submit',event => { event.preventDefault(); void batch.start(); });
  dialog.addEventListener('cancel',event => {
    if (close.disabled) event.preventDefault();
  });
  dialog.addEventListener('close',() => {
    dialog.remove();
    root.querySelector('[data-testid="sticker-add"]')?.focus({preventScroll:true});
  });
  paint();
  root.append(dialog);
  dialog.showModal();
}

function materialDialog(actions, kind, item) {
  const {open,write} = actions;
  const isSticker = kind === 'sticker';
  const material = isSticker ? '表情包' : '心情词';
  const name = el('input',{id:'management-label',type:'text',value:item?.label ?? '',
    'data-testid':'management-label','aria-describedby':'management-label-hint',maxlength:isSticker ? 80 : 512,required:!item});
  const initialName = name.value;
  const enabled = checkbox('启用','management-enabled',item ? Boolean(item.enabled) : true);
  open((item ? '编辑' : '添加') + material,[
    field('名称',name,isSticker ? '最多 80 字。' : '最多 5 个字或表情。'),
    enabled.label,
  ],feedback => {
    const label = isSticker ? name.value.trim() : name.value.trim().normalize('NFC');
    const updateLabel = !item || name.value !== initialName;
    if (updateLabel && (isSticker ? !label || label.length > 80 : !validMood(label))) {
      feedbackAt(feedback,isSticker ? '请输入 1–80 字的名称。' : '请输入 1–5 个字或表情。','error');
      name.focus();
      return;
    }
    if (item) {
      const payload = {kind,action:'update',id:item.id};
      if (updateLabel) payload.label = label;
      if (enabled.input.checked !== Boolean(item.enabled)) payload.enabled = enabled.input.checked;
      if (Object.hasOwn(payload,'label') || Object.hasOwn(payload,'enabled')) write(payload,`已保存${material}。`);
      else feedbackAt(feedback,'没有需要保存的修改。','info');
      return;
    }
    const payload = {kind,action:'create',id:crypto.randomUUID(),label,enabled:enabled.input.checked};
    write(payload,`已添加${material}。`);
  },{button:item ? '保存' : '添加'});
}

function removeMaterial(actions, kind, item) {
  const confirm = el('input',{id:'management-delete-confirm',type:'text',autocomplete:'off',
    spellcheck:'false','data-testid':'management-delete-confirm','aria-describedby':'management-delete-hint',required:true});
  actions.open('删除项目',[
    el('p',{},`确定删除“${item.label}”吗？`),
    field('输入下方确认文字',confirm,deleteWarning),
  ],() => {
    actions.write({kind,action:'delete',id:item.id,confirm:confirm.value},`已删除“${item.label}”。`);
  },{button:'删除',tone:'danger',confirmation:confirm});
}

export async function renderCatalogs(context) {
  return management(context,'/catalogs','PUT',(data,actions) => [
    ['mood','心情词',data.moods],['sticker','表情包',data.stickers],
  ].map(([kind,title,items]) => manageList({
    kind,title,items,addText:'添加' + title,summary:`启用 ${items.filter(item => item.enabled).length} 项 · 共 ${items.length} 项`,
    describe:item => describeMaterial(item,kind),
    add:() => kind === 'sticker' ? stickerBatchDialog(context,actions.replaceData) : materialDialog(actions,kind),
    edit:item => materialDialog(actions,kind,item),
    remove:item => removeMaterial(actions,kind,item),
    move:(index,step) => actions.write({kind,action:'reorder',ids:moveItem(items,index,step)},'已更新顺序。'),
  })));
}

function editQuestion(actions, item) {
  const input = el('textarea',{id:'management-label',maxlength:200,required:!item,rows:3,'data-testid':'management-label',
    'aria-describedby':'management-label-hint'},item?.text ?? '');
  const initialText = input.value;
  const enabled = checkbox('启用','management-enabled',item?.enabled ?? true);
  actions.open(item ? '编辑题目' : '添加题目',[
    field('题目',input,'最多 200 字。'),enabled.label,
  ],feedback => {
    const text = input.value.trim();
    const updateText = !item || input.value !== initialText;
    if (updateText && (!text || text.length > 200)) {
      feedbackAt(feedback,'请输入 1–200 字的题目。','error');
      input.focus();
      return;
    }
    if (!item) {
      actions.write({action:'create',text,enabled:enabled.input.checked},'已添加题目。');
      return;
    }
    const payload = {action:'update',questionId:item.id};
    if (updateText) payload.text = text;
    if (enabled.input.checked !== item.enabled) payload.enabled = enabled.input.checked;
    if (Object.hasOwn(payload,'text') || Object.hasOwn(payload,'enabled')) actions.write(payload,'已保存题目。');
    else feedbackAt(feedback,'没有需要保存的修改。','info');
  },{button:item ? '保存' : '添加'});
}

const questionAppearanceLabels = {appeared:'已出现',unseen:'未出现',unknown:'历史状态待核实'};

function questionAppearanceText(appearance) {
  const status = appearance?.status;
  if (status === 'appeared') return `出现 ${appearance.count} 次 · 最近 ${appearance.lastDate}`;
  if (status === 'unseen') return '出现 0 次';
  if (appearance?.matchingCount) return `历史状态待核实 · 同题面出现 ${appearance.matchingCount} 次 · 最近 ${appearance.lastMatchingDate}`;
  return '历史状态待核实';
}

function importQuestions(context,actions,revision) {
  const file=el('input',{id:'question-import-file',type:'file',accept:'.xlsx,.csv'});
  const threshold=el('input',{id:'question-import-threshold',type:'number',min:0.5,max:1,step:0.01,value:0.8});
  const feedback=el('p',{role:'status',class:'muted'});
  const previewList=el('ol',{class:'management-list'});
  let result, inFlight, checkboxes=[];
  const template=control('下载 CSV 模板','question-import-template',()=>{
    const url=URL.createObjectURL(new Blob(['\ufeff题目,启用\r\n'],{type:'text/csv;charset=utf-8'}));
    el('a',{href:url,download:'心动日记题库模板.csv'}).click();
    setTimeout(()=>URL.revokeObjectURL(url),1000);
  });
  const confirmed = () => checkboxes.filter(item=>item.input.checked).map(item=>item.row);
  function reset() {
    inFlight?.abort();
    inFlight=null;
    result=null;
    checkboxes=[];
    previewList.replaceChildren();
    preview.disabled=false;
    feedback.textContent='';
    updateSubmit?.();
  }
  const preview=control('生成预检','question-import-preview',async()=>{
    reset();
    const input=file.files?.[0], format=input?.name.match(/\.(csv|xlsx)$/i)?.[1].toLowerCase();
    const min=threshold.valueAsNumber;
    if(!format||input.size<1||input.size>1024*1024||!Number.isFinite(min)||min<0.5||min>1){
      feedback.textContent='请选择不超过 1 MiB 的 CSV 或 XLSX，阈值须为 0.50–1.00。';
      return;
    }
    const request=new AbortController();
    inFlight=request;
    preview.disabled=true;
    feedback.textContent='正在校验文件与题库…';
    try {
      const next=await context.request(`/question-catalog/import-preview?format=${format}&threshold=${min}`,
        {method:'POST',binary:input,signal:request.signal});
      if(inFlight!==request||!context.isCurrent())return;
      if(next.revision!==revision){feedback.textContent='题库已更新，请重新打开题库并预检。';return;}
      result=next;
      const {total,ready,exact,similar,error}=result.counts;
      feedback.textContent=`共 ${total} 条 · 可导入 ${ready} · 完全重复 ${exact} · 疑似重复 ${similar} · 错误 ${error} · 重复率 ${(result.duplicateRate*100).toFixed(1)}%`;
      const labels={ready:'可导入',exact:'完全重复，跳过',similar:'疑似重复，默认跳过',error:'字段或题目无效'};
      const source={catalog:'题库',history:'历史题面',file:'本文件'};
      previewList.replaceChildren(...result.items.map(item=>{
        const input=item.status==='similar'?el('input',{type:'checkbox'}):null;
        if(input){checkboxes.push({row:item.row,input});input.addEventListener('change',()=>updateSubmit?.());}
        return el('li',{class:'stack'},el('strong',{},`第 ${item.row} 行 · ${labels[item.status]}`),
          el('span',{},item.text),item.match&&el('small',{class:'muted'},
            `匹配${source[item.match.source]}${item.match.row?`第 ${item.match.row} 行`:''} · ${item.match.text}`),
          input&&el('label',{},input,'仍然导入本题'));
      }));
    }catch(error){if(inFlight===request&&context.isCurrent())feedback.textContent=messageFor(error);}
    finally {
      if(inFlight===request){inFlight=null;preview.disabled=false;updateSubmit?.();}
    }
  });
  const updateSubmit=actions.open('批量导入每日问题',[
    field('题库文件',file),field('相似度阈值',threshold),el('div',{class:'toolbar'},template,preview),feedback,previewList,
  ],()=>{
    if(!result)return;
    actions.write({action:'import',rows:result.raw,threshold:threshold.valueAsNumber,confirmedRows:confirmed()},
      saved=>`已导入 ${saved.imported} 条，跳过 ${saved.skipped} 条。`);
  },{button:'确认导入',canSubmit:()=>!!result&&(result.counts.ready>0||confirmed().length>0)});
  file.addEventListener('change',reset);
  threshold.addEventListener('input',reset);
}

export async function renderQuestionCatalog(context) {
  let selected = 'all';
  return management(context,'/question-catalog','PATCH',({questions,availableNewCount,revision},actions) => {
    const filter = el('select',{id:'question-appearance-filter','data-testid':'question-appearance-filter'},
      el('option',{value:'all'},'全部'),
      Object.entries(questionAppearanceLabels).map(([key,label]) => el('option',{value:key},label)));
    filter.value = selected;
    const list = el('div',{class:'stack'});
    const repaint = () => {
      const visible = questions.filter(item => selected === 'all' || (item.appearance?.status ?? 'unknown') === selected);
      list.replaceChildren(manageList({
        kind:'question',title:'题目列表',items:visible,addText:'添加题目',
        summary:`启用 ${questions.filter(item => item.enabled).length} 道 · 显示 ${visible.length} / ${questions.length} 道`,
        describe:item => el('div',{class:'management-item-text'},
          el('div',{class:'management-item-title'},el('strong',{},item.text),enabledBadge(item.enabled),
            el('span',{class:'badge'},questionAppearanceLabels[item.appearance?.status] ?? questionAppearanceLabels.unknown)),
          el('p',{class:'muted','data-testid':'question-appearance'},questionAppearanceText(item.appearance))),
        add:() => editQuestion(actions),edit:item => editQuestion(actions,item),
        move:(index,step) => {
          const ids = questions.map(item => item.id);
          const from = ids.indexOf(visible[index].id), to = ids.indexOf(visible[index + step].id);
          [ids[from],ids[to]] = [ids[to],ids[from]];
          actions.write({action:'reorder',ids},'已更新顺序。');
        },
      }));
    };
    filter.addEventListener('change',() => {
      selected = filter.value;
      repaint();
    });
    repaint();
    return [el('div',{class:'toolbar'},field('出现状态',filter),
      control('批量导入','question-import-open',()=>importQuestions(context,actions,revision)),
      availableNewCount === 0 ? el('p',{class:'notice info',role:'status','data-testid':'question-pool-exhausted'},'可用新题已用完，请添加新题') :
        Number.isInteger(availableNewCount) ? el('p',{class:'muted'},`可用新题 ${availableNewCount} 道`) : null),list];
  });
}

function relationshipFact(label, value) {
  return el('div',{},el('dt',{class:'muted'},label),el('dd',{},value));
}

export async function renderRelationshipStart(context) {
  return management(context,'/relationship-start','PUT',(data,actions) => {
    const {date,today,daysTogether} = data;
    const edit = control(date ? '修改日期' : '设置日期','relationship-edit',() => {
      const input = el('input',{id:'management-date','data-testid':'management-date',type:'date',
        value:date ?? '',min:'0001-01-01',max:'9999-12-31',required:true});
      actions.open(edit.textContent,field('在一起的日期',input),feedback => {
        if (input.value === date) feedbackAt(feedback,'没有需要保存的修改。','info');
        else actions.write({date:input.value},'已保存在一起的日期。');
      });
    },{class:'button primary'});
    return el('section',{class:'panel management-panel','aria-labelledby':'relationship-heading','data-testid':'relationship-start-panel'},
      el('div',{class:'section-heading'},el('h2',{id:'relationship-heading'},'在一起的日期'),edit),
      el('dl',{class:'management-facts'},
        relationshipFact('起始日期',date ?? '未设置'),
        relationshipFact('在一起天数',daysTogether == null ? '—' : `${daysTogether} 天`),
        relationshipFact('今天（北京时间）',today)));
  });
}
