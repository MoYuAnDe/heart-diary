import {el} from './dom.mjs';
import {memberOptions, roleName} from './member-names.mjs';

const types = {
  entry:'日记', entry_comment:'日记留言', small_note:'小纸条', daily_mood:'心情记录',
  question:'每日一问', album_photo:'纪念册照片', album_comment:'照片留言', wish:'共同愿望',
  suggestion:'建议箱', event:'共同事件', monthly_memory:'月度回忆',
};
const states = {active:'当前有效',deleted:'已删除',purged:'已永久删除'};
const labels = {
  text:'正文', content:'正文', title:'标题', description:'说明', why:'缘由', caption:'照片说明',
  question:'题目', answers:'回答', summary:'摘要', reviewSummary:'待复核摘要', processingNote:'处理意见',
  events:'事件', body:'正文', photos:'照片顺序', attachments:'附件', date:'业务日期', time:'时间',
  role:'作者', authorRole:'作者', uploaderRole:'上传者', addedBy:'添加人', completedByRole:'完成人',
  mood:'心情', moodKey:'心情选项', moodOptionId:'心情选项', emoji:'表情', note:'备注', stickerId:'表情包',
  favorite:'收藏', memorial:'纪念', orderRevision:'照片顺序修订', revision:'修订', sequence:'顺序',
  sortOrder:'显示顺序', entryId:'关联日记', entry:'关联日记', photoId:'关联照片', id:'记录编号',
  assetId:'媒体编号', attachmentId:'附件编号', createdAt:'创建时间', updatedAt:'修改时间',
  completedAt:'完成时间', done:'完成日期', dateStart:'开始日期', dateEnd:'结束日期', endDate:'结束日期',
  photoDate:'拍摄日期', originalTakenAt:'原始拍摄时间', datePrecision:'日期精度', originalFilename:'原始文件名',
  hasOriginal:'保存了原件', month:'月份', cutoffDate:'资料截止日期', source:'来源', origin:'来源',
  status:'状态', annual:'每年重复', meeting:'见面',
};
const bodyKeys = ['text','content','title','description','why','caption','question','answers','summary',
  'reviewSummary','processingNote','events','body','photos','attachments'];
const filterFields = ['role','type','from','to','state','filterId'];
const idPattern = /^[A-Za-z0-9_-]{1,80}$/;
const dateTime = new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',
  hour:'2-digit',minute:'2-digit',second:'2-digit',fractionalSecondDigits:3,hourCycle:'h23'});
const errorMessages = {
  FORBIDDEN:'当前会话没有访问此记录的权限。', NOT_FOUND:'没有找到这条记录或版本。',
  INVALID_CURSOR:'分页位置已失效，请返回第一页。', INVALID_QUERY:'筛选条件有误，请检查后重试。',
  ENTRY_PURGED:'日记已永久删除。', ENTRY_NOT_DELETED:'日记已离开回收站，请刷新详情。',
  ENTRY_DELETED:'日记已移入回收站，请刷新详情。', REVISION_CONFLICT:'日记已发生变更，请重新查看恢复预览。',
  RESTORE_PREVIEW_INVALID:'恢复预览已失效，请重新预览。', RESTORE_PREVIEW_EXPIRED:'恢复预览已过期，请重新预览。',
  HISTORY_FORMAT_CONFLICT:'旧版快照可查看和对比。当前日记使用新版附件结构，为保护附件关联，此版本不能恢复。', HISTORY_PARENT_CONFLICT:'找不到可用的恢复版本。',
  HISTORY_RELATION_CONFLICT:'这个版本的关联数据有变动，请重新查看详情。',
  HISTORY_MEDIA_NOT_READY:'所需附件暂不可用。', MEDIA_INTEGRITY_FAILURE:'所需附件未通过完整性检查。',
  IDEMPOTENCY_MISMATCH:'此操作编号已使用，请刷新详情后查看恢复结果。',
  INVALID_RESTORE:'请确认已阅读预览并填写恢复原因。',
};

const typeName = value => Object.hasOwn(types,value) ? types[value] : value;
const stateName = value => Object.hasOwn(states,value) ? states[value] : '未知状态';
const textOrDash = value => value == null || value === '' ? '—' : String(value);
const testId = name => ({'data-testid':name});
function businessTime({recordDate,recordTime}) {
  if(!recordDate)return '时间未记录';
  if(recordTime)return `${recordDate} ${recordTime}`;
  return recordDate.length===10?`${recordDate} · 时刻未记录`:recordDate;
}

function formatTime(value) {
  const millis=typeof value==='number'?value:typeof value==='string'?Date.parse(value):NaN;
  if(!Number.isFinite(millis)||!Number.isFinite(new Date(millis).valueOf()))return '未记录';
  return dateTime.format(millis);
}

function button(label,onClick,{kind='',id}={}) {
  const node=el('button',{type:'button',class:`button${kind?' '+kind:''}`,...(id?testId(id):{})},label);
  node.addEventListener('click',onClick);
  return node;
}

function heading(tag,text) {
  return el(tag,{tabindex:'-1'},text);
}

function notice(text,alert=false) {
  return el('p',{class:alert?'notice error':'muted',role:alert?'alert':'status'},text);
}

function errorMessage(error,action) {
  if(Object.hasOwn(errorMessages,error?.code))return errorMessages[error.code];
  if(error?.status===401)return '管理会话已失效，请重新登录。';
  if(error?.status===403)return errorMessages.FORBIDDEN;
  if(error?.status===404)return errorMessages.NOT_FOUND;
  if(!error?.status)return `${action}时连接中断，请重试。`;
  return `${action}失败，请重试。`;
}

function formSelect(name,entries,value='',prompt) {
  const select=el('select',{name});
  if(prompt)select.append(el('option',{value:''},prompt));
  for(const [key,label] of entries)select.append(el('option',{value:key},label));
  select.value=value;
  return select;
}

function field(label,input) {
  return el('label',{class:'field'},el('span',{},label),input);
}

function table(headers,rows) {
  const header=el('tr',{},...headers.map(text=>el('th',{scope:'col'},text)));
  const body=el('tbody',{},...rows.map(row=>el('tr',{},...row.map(value=>el('td',{},value)))));
  return el('div',{class:'table-wrap'},el('table',{class:'table'},el('thead',{},header),body));
}

function filtersFor(params) {
  return Object.fromEntries(filterFields.flatMap(key=>params.get(key)?[[key,params.get(key)]]:[]));
}

function buildFilters(filters,go) {
  const role=formSelect('role',memberOptions(),filters.role,'全部角色');
  const type=formSelect('type',Object.entries(types),filters.type,'全部业务');
  const state=formSelect('state',Object.entries(states),filters.state,'全部状态');
  const from=el('input',{type:'date',name:'from',value:filters.from??''});
  const to=el('input',{type:'date',name:'to',value:filters.to??''});
  const id=el('input',{type:'search',name:'filterId',maxlength:'200',value:filters.filterId??''});
  const feedback=el('div',{'aria-live':'polite'});
  const form=el('form',{class:'panel stack',...testId('history-filters')},
    el('div',{class:'form-grid'},field('角色',role),field('业务类型',type),field('起始日期',from),
      field('结束日期',to),field('状态',state),field('记录编号',id)),
    feedback,el('div',{class:'toolbar'},el('button',{type:'submit',class:'button primary'},'查询记录'),
      button('清除筛选',()=>go('history'))));
  form.addEventListener('submit',event=>{
    event.preventDefault();
    if(from.value&&to.value&&from.value>to.value){feedback.replaceChildren(notice('起始日期应早于或等于结束日期。',true));to.focus();return;}
    const next=Object.fromEntries([role,type,from,to,state,id].filter(input=>input.value.trim()).map(input=>[input.name,input.value.trim()]));
    go('history',next);
  });
  return form;
}

async function renderList({root,request,go,params,isCurrent}) {
  const filters=filtersFor(params),cursor=params.get('cursor');
  const list=el('section',{class:'panel stack',...testId('history-list')},el('h2',{},'业务记录'),notice('正在读取记录…'));
  root.replaceChildren(buildFilters(filters,go),list);
  const query=new URLSearchParams();
  for(const [key,value] of Object.entries(filters))query.set(key==='filterId'?'id':key,value);
  if(cursor)query.set('cursor',cursor);
  const read=async()=>{
    try {
      const data=await request(`/history${query.size?'?'+query:''}`);
      if(!isCurrent())return;
      let returnToRecord;
      const rows=data.items.map(item=>{
        const open=button('查看详情',()=>go('history',{...filters,...(cursor?{cursor}:{}),recordType:item.type,recordId:item.id}),{id:'history-open'});
        if(item.type===params.get('focusType')&&item.id===params.get('focusId'))returnToRecord=open;
        return [typeName(item.type),roleName(item.owner??item.author),businessTime(item),
          el('span',{class:'badge'},stateName(item.state)),String(item.revision),open];
      });
      const paging=el('div',{class:'toolbar','aria-label':'记录分页'});
      if(cursor)paging.append(button('返回第一页',()=>go('history',filters)));
      if(data.nextCursor)paging.append(button('下一页',()=>go('history',{...filters,cursor:data.nextCursor}),{id:'history-next'}));
      list.replaceChildren(el('h2',{},'业务记录'),el('p',{class:'muted'},'按上海业务时间从新到旧。日期不详的记录排在末尾。'),
        rows.length?table(['业务类型','角色','业务时间','状态','修订','操作'],rows):
        el('p',{class:'empty'},'没有符合条件的记录。'),paging);
      if(returnToRecord){
        returnToRecord.scrollIntoView({block:'nearest'});
        returnToRecord.focus({preventScroll:true});
      }
    }catch(error){
      if(!isCurrent())return;
      const retry=button('重新读取',()=>{retry.disabled=true;void read();});
      list.replaceChildren(el('h2',{},'业务记录'),notice(errorMessage(error,'读取记录'),true),
        error?.code==='INVALID_CURSOR'?button('返回第一页',()=>go('history',filters)):retry);
    }
  };
  await read();
}

function propertyValue(key,value) {
  if(value==null||value==='')return '—';
  if(Array.isArray(value))return value.length?el('ul',{class:'stack'},...value.map(item=>el('li',{},propertyValue('',item)))):'—';
  if(typeof value==='object')return contentFields(value);
  if(typeof value==='boolean')return value?'是':'否';
  if(['role','authorRole','uploaderRole','addedBy','completedByRole'].includes(key))return roleName(value);
  if(['createdAt','updatedAt','completedAt','originalTakenAt'].includes(key)) {
    const formatted=formatTime(value);
    return formatted==='未记录'?String(value):formatted;
  }
  return String(value);
}

function contentFields(content) {
  const rank=key=>bodyKeys.includes(key)?bodyKeys.indexOf(key):bodyKeys.length;
  const entries=Object.entries(content??{}).sort(([a],[b])=>rank(a)-rank(b));
  if(!entries.length)return el('p',{class:'empty'},'没有保留正文。');
  return el('dl',{class:'record-body'},...entries.flatMap(([key,value])=>[
    el('dt',{},Object.hasOwn(labels,key)?labels[key]:key),el('dd',{},propertyValue(key,value)),
  ]));
}

function verifiedMediaUrl(record,versionId,attachment,variant) {
  if(!Object.hasOwn(types,record.type)||typeof attachment?.assetId!=='string'||!idPattern.test(attachment.assetId)||
    typeof versionId!=='string'||!idPattern.test(versionId))return null;
  const query=versionId==='current'?'':`?versionId=${encodeURIComponent(versionId)}`;
  const expected=`/api/admin/v1/history/${record.type}/${encodeURIComponent(record.id)}/media/${attachment.assetId}/${variant}${query}`;
  return attachment.variantUrls?.[variant]===expected?expected:null;
}

function attachmentsFor(record,version) {
  const media=(version.attachments??[]).flatMap((attachment,index)=>{
    const original=verifiedMediaUrl(record,version.versionId,attachment,'original');
    const preview=verifiedMediaUrl(record,version.versionId,attachment,'preview');
    const thumb=verifiedMediaUrl(record,version.versionId,attachment,'thumb');
    const source=preview??thumb;
    if(!source&&!original)return [];
    const description=`${typeName(record.type)}图片 ${index+1}`;
    const image=source?el('img',{src:source,alt:description,loading:'lazy',decoding:'async',width:'160',...testId('history-media-image')}):null;
    const unavailable=el('p',{class:'muted',hidden:''},'图片预览暂不可用。');
    if(image)image.addEventListener('error',()=>{
      if(thumb&&image.getAttribute('src')!==thumb){image.src=thumb;return;}
      image.hidden=true;
      unavailable.hidden=false;
    });
    const link=original?el('a',{href:original,target:'_blank',rel:'noopener noreferrer',
      'aria-label':`${description}，在新标签页打开`,...testId('history-media-open')},
      version.content?.hasOriginal===false?'打开已保存图片':'查看原件'):null;
    return [el('figure',{},image,unavailable,el('figcaption',{},link))];
  });
  return media.length?el('div',{class:'split'},...media):null;
}

function versionCard(title,version,record,id,empty='没有保留正文。') {
  const detail=version?el('div',{class:'stack'},el('p',{class:'muted'},`修订 ${version.revision}`),
    contentFields(version.content),attachmentsFor(record,version)):el('p',{class:'empty'},empty);
  return el('article',{class:'panel stack',...(id?testId(id):{})},heading('h3',title),detail);
}

function comparisonResults(data) {
  const {record,from,to,differences}=data;
  const changes=differences.length?differences.map(change=>el('div',{class:'stack'},
    el('h4',{},Object.hasOwn(labels,change.field)?labels[change.field]:change.field),
    el('div',{class:'split'},el('div',{class:'record-body'},el('strong',{},'对比起点'),propertyValue(change.field,change.before)),
      el('div',{class:'record-body'},el('strong',{},'对比终点'),propertyValue(change.field,change.after))))):
    [el('p',{class:'empty'},'这两个版本的可见内容一致。')];
  return el('div',{class:'stack',...testId('history-comparison')},...changes,
    el('details',{},el('summary',{},'查看两个版本的完整内容'),el('div',{class:'split'},
      versionCard('对比起点',from,record),versionCard('对比终点',to,record))));
}

function comparisonSection({request,isCurrent},path,detail,versions) {
  const from=el('select',{name:'fromVersion'}),to=el('select',{name:'toVersion'});
  const submit=el('button',{type:'submit',class:'button primary'},'对比版本');
  const result=el('div',{class:'stack','aria-live':'polite'});
  const form=el('form',{class:'stack',...testId('history-compare-form')},
    el('div',{class:'form-grid'},field('对比起点',from),field('对比终点',to)),
    el('div',{class:'toolbar'},submit),result);
  const section=el('section',{class:'panel stack'},el('h2',{},'版本对比'),form);
  const update=()=>{
    const values=[...(detail.current?[['current',`当前内容 · 修订 ${detail.current.revision}`]]:[]),
      ...versions.map(version=>[version.versionId,`修订 ${version.revision}${version.deleted?' · 删除状态':''}`])];
    const ids=values.map(([id])=>id),start=from.value,end=to.value;
    for(const select of [from,to])select.replaceChildren(...values.map(([id,label])=>el('option',{value:id},label)));
    from.value=ids.includes(start)?start:ids[1]??ids[0]??'';
    to.value=ids.includes(end)?end:ids[0]??'';
    section.hidden=values.length<2;
  };
  update();
  form.addEventListener('submit',async event=>{
    event.preventDefault();
    if(from.value===to.value){result.replaceChildren(notice('请选择两个不同的版本。',true));return;}
    const query=new URLSearchParams({from:from.value,to:to.value});
    submit.disabled=true;
    result.replaceChildren(notice('正在读取版本差异…'));
    try {
      const data=await request(`${path}/compare?${query}`);
      if(isCurrent())result.replaceChildren(comparisonResults(data));
    }catch(error){if(isCurrent())result.replaceChildren(notice(errorMessage(error,'对比版本'),true));}
    finally{if(isCurrent())submit.disabled=false;}
  });
  return {section,update};
}

function restoration({request,isCurrent,notify},record,refresh) {
  const area=el('section',{class:'panel stack',hidden:'','aria-label':'日记恢复'});
  let generation=0,trigger;
  function close() {
    generation++;
    area.hidden=true;
    area.replaceChildren();
    trigger?.focus();
  }
  async function open(mode,versionId,source) {
    if(source)trigger=source;
    const current=++generation;
    const active=()=>isCurrent()&&current===generation;
    const title=heading('h2','恢复预览');
    area.hidden=false;
    area.replaceChildren(title,notice('正在准备恢复前后的内容…'),button('取消恢复',close));
    title.focus();
    let preview;
    try {
      preview=await request('/restores/preview',{method:'POST',body:{entryId:record.id,mode,...(versionId?{versionId}:{})}});
    }catch(error){
      if(active())area.replaceChildren(title,notice(errorMessage(error,'生成恢复预览'),true),
        el('div',{class:'toolbar'},button('重新预览',()=>open(mode,versionId)),button('取消恢复',close)));
      return;
    }
    if(!active())return;
    const {operationId,proof,expiresAt}=preview;
    const reason=el('textarea',{name:'reason',rows:'3',maxlength:'500',required:'',...testId('restore-reason')});
    const confirmed=el('input',{type:'checkbox',name:'confirm',required:'',...testId('restore-confirm')});
    const submit=el('button',{type:'submit',class:'button danger',disabled:'',...testId('restore-submit')},'确认并恢复');
    const cancel=button('取消恢复',close);
    const feedback=el('div',{class:'stack','aria-live':'polite'});
    const form=el('form',{class:'stack'},field('恢复原因',reason),
      el('label',{class:'toolbar'},confirmed,el('span',{},'我已核对所属角色和恢复前后的内容')),
      feedback,el('div',{class:'toolbar'},submit,cancel));
    let sentBody,pending=false,requiresPreview=false;
    const update=()=>{submit.disabled=pending||requiresPreview||!confirmed.checked||!reason.value.trim();};
    reason.addEventListener('input',update);
    confirmed.addEventListener('change',update);
    form.addEventListener('submit',async event=>{
      event.preventDefault();
      if(pending||requiresPreview||!confirmed.checked||!reason.value.trim())return;
      sentBody??={operationId,proof,confirm:true,reason:reason.value.trim()};
      pending=true;
      cancel.disabled=true;
      reason.readOnly=true;
      update();
      submit.textContent='正在恢复…';
      feedback.replaceChildren();
      try {
        const result=await request('/restores/commit',{method:'POST',body:sentBody});
        if(!active())return;
        notify('日记恢复完成');
        const resultTitle=heading('h2',result.replayed?'已确认此前的恢复结果':'恢复结果');
        area.replaceChildren(el('div',{class:'stack',...testId('restore-result')},resultTitle,
          el('p',{},`${roleName(result.owner)} · 新修订 ${result.revision}`),
          el('p',{class:'muted'},`来源版本 ${result.restoredFrom} · 操作编号 ${operationId}`),
          button('查看恢复后的日记',refresh,{kind:'primary'})));
        resultTitle.focus();
      }catch(error){
        if(!active())return;
        const retryPreview=['RESTORE_PREVIEW_EXPIRED','RESTORE_PREVIEW_INVALID','REVISION_CONFLICT',
          'ENTRY_NOT_DELETED','ENTRY_DELETED','HISTORY_PARENT_CONFLICT','HISTORY_RELATION_CONFLICT'].includes(error?.code);
        const refreshRequired=error?.code==='IDEMPOTENCY_MISMATCH'||error?.code==='ENTRY_PURGED';
        requiresPreview=retryPreview||refreshRequired;
        feedback.replaceChildren(notice(errorMessage(error,'提交恢复'),true));
        if(retryPreview)feedback.append(button('重新预览',()=>open(mode,versionId)));
        if(refreshRequired)feedback.append(button('刷新记录详情',refresh));
        if(error?.code==='INVALID_RESTORE'){
          sentBody=undefined;
          reason.readOnly=false;
          reason.focus();
        }
        submit.textContent='重试提交';
      }finally{
        if(active()){pending=false;cancel.disabled=false;update();}
      }
    });
    area.replaceChildren(el('div',{class:'stack',...testId('restore-preview')},title,
      el('p',{},`${roleName(preview.owner)} · 日记 ${preview.entryId}`),
      el('p',{class:'muted'},`${mode==='trash'?'从回收站恢复':'恢复历史版本'} · 预览有效至 ${formatTime(expiresAt)}`),
      el('div',{class:'split'},versionCard(mode==='trash'?'恢复前 · 已删除':'恢复前 · 当前内容',preview.before,record),
        versionCard('恢复后 · 将写入的内容',preview.after,record)),form));
  }
  return {area,open,close};
}

function detailBody(context,path,detail,refresh) {
  const {request,isCurrent}=context,{record,current}=detail;
  const restorer=restoration(context,record,refresh);
  const metadata=el('section',{class:'panel stack',...testId('history-detail')},el('h2',{},typeName(record.type)),
    el('div',{class:'toolbar'},el('span',{class:'badge'},stateName(record.state)),el('span',{},roleName(record.owner??record.author)),
      el('span',{class:'muted'},`业务时间 ${businessTime(record)}`),el('span',{class:'muted'},`更新于 ${formatTime(record.updatedAt)}`)),
    el('p',{class:'muted'},`记录编号 ${record.id}`));
  if(detail.restoreModes.includes('trash'))metadata.append(button('预览回收站恢复',event=>restorer.open('trash',null,event.currentTarget),{id:'restore-trash'}));
  if(record.type==='entry')metadata.append(el('p',{class:'muted'},
    '可恢复的快照提供预览入口。恢复前会校验当前修订与原始附件，确认后生成一个新修订。'));
  const currentCard=versionCard('当前内容',current,record,'history-current',record.state==='purged'?'正文已永久删除。':'当前记录已删除，可查看已保存的历史版本。');
  const versions=[...detail.versions];
  const comparison=comparisonSection(context,path,detail,versions);
  const versionPane=el('div',{class:'stack','aria-live':'polite'});
  const versionList=el('div',{class:'stack'});
  const versionSection=el('section',{class:'panel stack',...testId('history-versions')},el('h2',{},'历史版本'),versionList,versionPane);
  let next=detail.nextVersionCursor, selected=0;
  const openVersion=async(version,control)=>{
    const ticket=++selected;
    control.disabled=true;
    versionPane.replaceChildren(notice('正在读取版本正文…'));
    try {
      const data=await request(`${path}/versions/${encodeURIComponent(version.versionId)}`);
      if(!isCurrent()||ticket!==selected)return;
      const card=versionCard(`历史修订 ${data.version.revision}`,data.version,record,'history-version');
      card.append(el('p',{class:'muted'},`后续变更人 ${roleName(data.version.actor)} · ${formatTime(data.version.changedAt)}`));
      if(data.version.restorable&&detail.restoreModes.includes('version'))card.append(button('预览恢复此版本',event=>restorer.open('version',data.version.versionId,event.currentTarget),{id:'restore-version'}));
      else if(data.version.restoreBlockedReason==='HISTORY_FORMAT_CONFLICT') {
        card.append(notice(errorMessages.HISTORY_FORMAT_CONFLICT));
      }
      versionPane.replaceChildren(card);
      card.querySelector('h3')?.focus();
    }catch(error){if(isCurrent()&&ticket===selected)versionPane.replaceChildren(notice(errorMessage(error,'读取历史版本'),true));}
    finally{if(isCurrent())control.disabled=false;}
  };
  const showVersions=()=>{
    const rows=versions.map(version=>[String(version.revision),version.deleted?'删除状态快照':'内容快照',
      roleName(version.actor),formatTime(version.changedAt),
      button('查看版本',event=>openVersion(version,event.currentTarget),{id:'history-version-open'})]);
    const paging=el('div',{class:'toolbar'}),status=el('div',{'aria-live':'polite'});
    if(next){
      const more=button('加载更多版本',async()=>{
        more.disabled=true;
        status.replaceChildren(notice('正在读取更多版本…'));
        try {
          const page=await request(`${path}?${new URLSearchParams({versionCursor:next})}`);
          if(!isCurrent())return;
          const visible=new Set(versions.map(version=>version.versionId));
          versions.push(...page.versions.filter(version=>!visible.has(version.versionId)));
          next=page.nextVersionCursor;
          showVersions();
          comparison.update();
        }catch(error){if(isCurrent()){status.replaceChildren(notice(errorMessage(error,'读取更多版本'),true));more.disabled=false;}}
      },{id:'history-versions-next'});
      paging.append(more);
    }
    versionList.replaceChildren(rows.length?table(['修订','保存状态','后续变更人','后续变更时间','操作'],rows):
      el('p',{class:'empty'},detail.historyMessage??'没有可用历史版本'),paging,status);
  };
  showVersions();
  return [metadata,currentCard,versionSection,comparison.section,restorer.area];
}

async function renderDetail(context,type,id) {
  const {root,request,go,params,isCurrent}=context;
  const filters=filtersFor(params),cursor=params.get('cursor');
  const back=button('返回历史记录',()=>go('history',{...filters,...(cursor?{cursor}:{}),focusType:type,focusId:id}));
  const toolbar=el('div',{class:'toolbar'},back);
  const path=`/history/${type}/${encodeURIComponent(id)}`;
  const read=async()=>{
    root.replaceChildren(toolbar,notice('正在读取记录详情…'));
    try {
      const data=await request(path);
      if(isCurrent())root.replaceChildren(toolbar,...detailBody(context,path,data,()=>void read()));
    }catch(error){
      if(!isCurrent())return;
      root.replaceChildren(toolbar,el('section',{class:'panel stack'},notice(errorMessage(error,'读取记录详情'),true),
        button('重新读取',()=>void read())));
    }
  };
  await read();
}

export async function renderHistory({root,request,go,notify,params,isCurrent}) {
  const context={root,request,go,notify,params,isCurrent};
  const type=params.get('recordType')??params.get('type'),id=params.get('recordId')??params.get('id');
  if(id&&Object.hasOwn(types,type))await renderDetail(context,type,id);
  else await renderList(context);
}
