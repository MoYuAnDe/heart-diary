import {el} from './dom.mjs';
import {roleName} from './member-names.mjs';

const base = '/backup-jobs';
const labels = {queued:'等待执行',snapshotting:'正在生成业务快照',packaging:'正在加密归档',
  complete:'服务器已生成并校验', 'awaiting-upload':'等待上传',uploading:'正在上传',
  validating:'正在校验',rehearsing:'正在隔离恢复',review:'隔离恢复通过，等待确认',
  applying:'正在切换',applied:'恢复完成',failed:'失败','sites-importing':'正在准备并合并',
  'sites-review':'预检完成，等待确认','sites-complete':'导入完成',discarded:'已丢弃本任务上传文件'};
const messages = {
  BACKUP_NOT_CONFIGURED:'此实例尚未配置备份权限。',
  BACKUP_RECIPIENT_REQUIRED:'需要先配置独立的备份加密公钥。',
  BACKUP_RECOVERY_KEY_REQUIRED:'需要由运维临时挂载匹配的恢复密钥。',
  BACKUP_DECRYPT_FAILED:'无法解密：请核对恢复密钥和文件。',
  ARCHIVE_INVALID:'归档无效、损坏或包含不支持的文件。',
  ARCHIVE_TOO_LARGE:'文件超过此入口支持的容量。',
  BACKUP_SPACE_REQUIRED:'服务器剩余空间不足。',
  BACKUP_BUSY:'服务器正在处理另一项备份或导入任务。',
  BACKUP_JOB_STATE:'任务状态已变化，请刷新任务状态后继续。',
  BACKUP_UPLOAD_INTERRUPTED:'服务器没有收到完整文件。请重新选择原文件并补传。',
  BACKUP_SCHEMA_MISMATCH:'备份源 Schema 高于此实例，请核对实例版本后重试。',
  BACKUP_JOB_FAILED:'服务未能完成这个任务，请刷新任务状态后按提示重试。',
  BUNDLE_INTEGRITY_FAILURE:'备份完整性校验失败。请核对原文件的 SHA-256 后重试。',
  BACKUP_TARGET_CHANGED:'目标数据已经变化，请重新预检。',
  CURRENT_PASSWORD_INVALID:'管理员密码不正确。',
  SOURCE_MEDIA_MISSING:'有业务引用的媒体缺失，未生成完整备份。',
  SOURCE_MEDIA_INTEGRITY_FAILURE:'有业务引用的媒体未通过校验，未生成完整备份。',
  BACKUP_WORKER_INTERRUPTED:'作业中断。请查看状态后重新发起。',
  COORDINATED_RESTORE_REQUIRED:'此实例只允许隔离演练，实际切换须启用恢复管理器。',
  RESTORE_REHEARSAL_FAILED:'隔离演练未通过一致性校验。请核对源备份并重新演练。',
  RESTORE_FAILED:'实际恢复未完成。请核对任务状态、目标实例和保护记录后重新演练。',
  RESTORE_RESULT_REQUIRES_REVIEW:'切换结果需要运维核对。请保全当前数据和保护点，勿再次执行恢复。',
  SITES_PART_MISSING:'有分卷缺失。请补传原文件后重新预检。',
  SITES_MANIFEST_REQUIRED:'缺少 manifest.json。请补传原清单和分卷后重新预检。',
  SITES_SOURCE_CHANGED:'上传文件已变化，请重新预检后再确认。',
  SITES_ARCHIVE_INVALID:'Sites 归档结构不符合支持的版本。',
  SITES_FORMAT_UNSUPPORTED:'目前支持完整的 Sites 格式 1 / Schema 14。',
  SITES_FILE_INTEGRITY_FAILURE:'Sites 分卷有文件未通过字节或哈希校验。',
  SITES_NO_NEW_RECORDS:'预检中没有需要新增或替换的记录，本次无需写入。',
  SITES_POLICY_INVALID:'请选择受支持的冲突处理策略后重新预检。',
  SITES_POLICY_CHANGED:'提交策略与预检策略不一致，请重新预检。',
  SITES_REVIEW_BLOCKED:'预检存在阻断项，不能提交整批导入。请先核对冲突或不支持的记录。',
  SITES_WARNINGS_UNCONFIRMED:'请先核对预检警告并勾选确认。',
  SITES_STICKER_IMAGE_CHANGED:'同一来源的贴纸原图已改变，覆盖会改写旧日记或评论的历史，因此阻断导入。',
  SITES_SNAPSHOT_INVALID:'备份快照时间无效，请使用原始完整备份重新预检。',
  SITES_MODULE_UNSUPPORTED:'备份包含尚未支持的业务模块，整批导入已阻断。',
  SITES_COUNT_UNSUPPORTED:'源清单包含尚未支持的业务计数，需核对备份版本。',
  SITES_COUNT_MISMATCH:'源清单的业务计数与数据文件不一致，整批导入已阻断。',
  SITES_DUPLICATE_NATURAL_KEY:'源数据中有不同记录占用同一角色、日期或其他唯一位置，需核对。',
  INVALID_IMAGE_CONTENT:'有源图片无法通过解码校验，未写入日记。',
  BACKUP_TOO_MANY_OPEN_JOBS:'待处理上传过多，请先完成或丢弃不需要的任务。',
};
const policies={'prefer-backup':'以本次备份为准',preserve:'保留现有记录，仅新增'};
const moduleNames={entry:'日记',comment:'日记评论',profile:'个人资料',relationship:'相处信息',event:'纪念日',wish:'心愿',
  'small-note':'小纸条','daily-mood':'每日心情',suggestion:'建议','album-photo':'相册照片',
  'question-catalog':'问题题库','question-cycle':'问题周期','question-assignment':'每日问题',
  'question-answer':'问题回答','question-batch':'问题批次',questions:'问答',notification:'通知',
  'read-receipt':'已读回执',mood:'日记心情选项',sticker:'贴纸',source:'源数据核对','entry-photo':'日记附件',
  monthlyMemories:'月度回忆',monthlyMemoryEvents:'月度回忆事件',monthlyMemorySources:'月度回忆来源',
  monthlyMemorySuggestions:'月度回忆建议',monthlyMemorySuppressions:'月度回忆隐藏记录'};
const actionNames={add:'新增',replace:'替换',skip:'跳过',conflict:'冲突',tombstone:'墓碑阻止',unsupported:'不支持'};
const reasons={NEW:'新记录',BACKUP_PREFERRED:'以本次备份替换',ALREADY_IMPORTED:'已导入且内容一致',
  PREVIOUS_MIGRATION:'与此前迁移一致',SOURCE_DELETED:'源记录已删除',TARGET_DELETED:'目标记录已删除',
  TARGET_OR_SOURCE_CHANGED:'来源或目标内容发生变化',ID_ALREADY_PRESENT:'目标标识已存在，无法确认同源',
  TARGET_HAS_OTHER_SOURCE:'目标记录属于其他来源',SOURCE_IDENTITY_CHANGED:'来源身份不一致',
  MAPPED_TARGET_MISSING:'此前导入的目标记录已缺失',ALBUM_HISTORY_IMMUTABLE_CHANGE:'相册原件或历史字段发生变化',
  SITES_HISTORICAL_MISSING_ENTRY:'历史通知引用的日记不在本次备份中；保留通知并标记原内容缺失。',
  PARENT_NOT_IMPORTED:'关联的父记录不在可导入范围内',
  SITES_STICKER_IMAGE_CHANGED:messages.SITES_STICKER_IMAGE_CHANGED};
const policyName=value=>policies[value]??'未记录，请重新预检';
const reasonName=value=>reasons[value]??messages[value]??value??'未说明';
const changes=preview=>(preview?.counts.add??0)+(preview?.counts.replace??0);
const blocked=preview=>preview?.blocked===true||(preview?.counts.conflict??0)>0||(preview?.counts.unsupported??0)>0||(preview?.counts.tombstone??0)>0;
const stages=['等待上传','正在上传','上传完成','服务器接收文件','正在解压和校验','正在生成预检报告',
  '预检完成','等待用户确认','正在执行导入','导入完成或失败'];
const phaseLabels={receiving:[1,'服务器正在接收文件'],received:[3,'服务器已接收文件'],
  unpacking:[4,'正在解压和校验'],reporting:[5,'正在生成预检报告'],protecting:[8,'正在执行导入 · 生成保护备份'],
  staging:[8,'正在执行导入 · 复核预检与准备媒体'],committing:[8,'正在执行导入 · 写入记录'],
  restoring:[8,'正在执行导入 · 恢复与切换实例'],'upload-failed':[1,'上传中断'],
  'preview-failed':[4,'预检失败'],'import-failed':[9,'导入失败'],'import-complete':[9,'导入完成']};
const date = new Intl.DateTimeFormat('zh-CN',{dateStyle:'medium',timeStyle:'medium',timeZone:'Asia/Shanghai'});
const button=(text,fn)=>{
  const b=el('button',{class:'button',type:'button'},text);
  b.addEventListener('click',fn);
  return b;
};
const p=(value,cls)=>el('p',{class:cls??''},value);
function field(label,attrs) {
  const input=el('input',attrs);
  return [el('label',{class:'field'},el('span',{},label),input),input];
}
function passwordForm(action,run,{files,extra,onError}={}) {
  const [label,password]=field('重新输入管理员密码',{type:'password',autocomplete:'current-password',required:true,maxlength:256});
  const submit=el('button',{class:'button primary',type:'submit'},action);
  const form=el('form',{class:'stack'},files,label,extra,submit);
  form.addEventListener('submit',async event=>{
    event.preventDefault();
    if(submit.disabled) return;
    submit.disabled=true;
    const value=password.value;
    password.value='';
    try{await run(value);}
    catch(error){onError?.(error);}
    finally{submit.disabled=false;}
  });
  return form;
}

const byteCount=bytes=>bytes.toLocaleString('zh-CN');
const fileList=files=>el('ul',{class:'backup-files'},...files.map(file=>
  el('li',{},el('span',{},file.name),el('span',{},byteCount(file.size??file.bytes)+' 字节'))));

function uploadSelection(label,attrs,selectFiles=files=>({files,ignored:0})) {
  const [fieldLabel,input]=field(label,{type:'file',...attrs});
  const chosen=el('div',{class:'stack'}), status=p('等待上传'), count=p('');
  status.setAttribute('role','status');
  const progress=el('progress',{'aria-label':label+'上传进度'});
  const transfer=el('div',{class:'stack',hidden:true},progress,count);
  const controls=el('div',{class:'backup-upload stack'},fieldLabel,chosen,status,transfer);
  function readFiles(){
    transfer.hidden=true;
    status.textContent='等待上传';
    try{
      const {files,ignored}=selectFiles([...input.files]);
      chosen.replaceChildren(files.length?fileList(files):p('尚未选择备份文件'));
      if(ignored)chosen.append(p('已忽略 '+ignored+' 个说明或其他文件。','notice info'));
      return files;
    }catch(error){
      chosen.replaceChildren(p(error.message,'notice error'));
      throw error;
    }
  }
  input.addEventListener('change',()=>{try{readFiles();}catch{}});
  readFiles();
  return {controls,readFiles,
    sending(loaded,total){
      transfer.hidden=false;
      const message=loaded>=total?'上传完成，等待服务器确认接收':'正在上传';
      if(status.textContent!==message)status.textContent=message;
      progress.max=total;
      progress.value=loaded;
      count.textContent=byteCount(loaded)+' / '+byteCount(total)+' 字节（'+Math.floor(loaded*100/total)+'%）';
    },
    setStatus(message){status.textContent=message;},
    setDisabled(disabled){input.disabled=disabled;},
    clearFile(){input.value='';}};
}

function importStatus(job,{canBackup,canRestore,canSites}) {
  if(job.state==='discarded')return {label:labels.discarded};
  if(job.state==='review')return {step:canRestore?7:6,label:canRestore?'预检完成，等待用户确认':'隔离恢复通过，预检完成'};
  if(job.state==='sites-review'&&!job.code){
    const review=job.review;
    const confirm=canBackup&&canSites&&review?.preview&&!blocked(review.preview)&&changes(review.preview)>0&&
      Object.hasOwn(policies,review.conflictPolicy);
    return {step:confirm?7:6,label:confirm?'预检完成，等待用户确认':'预检完成'};
  }
  if(job.kind==='restore'&&job.phase==='reporting')return {step:5,label:'正在生成预检报告 · 隔离恢复演练'};
  const [step,label]=phaseLabels[job.phase]??({
    'awaiting-upload':job.uploaded?[3,'服务器已接收文件']:[0,'等待上传'],uploading:phaseLabels.receiving,
    validating:phaseLabels.unpacking,rehearsing:phaseLabels.reporting,applying:phaseLabels.restoring,
    'sites-importing':[8,'正在执行导入'],applied:[9,'恢复完成'],'sites-complete':phaseLabels['import-complete'],
    'sites-review':[6,'预检完成'],failed:job.overview?phaseLabels['import-failed']:phaseLabels['preview-failed'],
  })[job.state]??[0,labels[job.state]??job.state];
  return {step,label};
}

function taskProgress(job,capabilities){
  const {step,label}=importStatus(job,capabilities);
  return el('div',{class:'backup-job-heading stack'},
    el('h3',{role:'status'},label+' · '+job.id.slice(0,8)),
    step===undefined?null:el('ol',{class:'backup-steps','aria-label':'导入阶段'},...stages.map((name,index)=>
      el('li',{class:index<step?'done':index===step?(job.code?'current error':'current'):'',
        'aria-current':index===step?'step':null},name))),
    job.uploadFiles?.length?el('details',{},el('summary',{},'服务器已接收 '+job.uploadFiles.length+' 个文件'),
      fileList(job.uploadFiles)):null);
}

export async function renderBackup({root,request,isCurrent,onDispose,notify,endSession}) {
  let state,timer,refreshVersion=0,busy=false,disposed=false,sitesConflictPolicy='prefer-backup';
  let backupRequest=crypto.randomUUID(),restoreRequest=crypto.randomUUID(),sitesRequest=crypto.randomUUID();
  const current=()=>!disposed&&isCurrent();
  const active=new Set(['queued','snapshotting','packaging','uploading','validating','rehearsing','applying','sites-importing']);
  const notice=el('div',{role:'status'});
  const pollingNotice=el('div',{role:'status'});
  const showError=(error,guidance='')=>{
    if(!current())return;
    const message=error.code==='NETWORK_ERROR'?'网络连接中断。请检查网络，刷新任务状态后重试。':
      messages[error.code]??error.message;
    notice.replaceChildren(p(message+guidance,'notice error'));
    notice.scrollIntoView?.({block:'nearest'});
  };
  const panel=(title,...nodes)=>el('section',{class:'panel stack'},el('h2',{},title),...nodes);
  const time=value=>!value?'未记录':Number.isFinite(Date.parse(value))?date.format(new Date(value)):'时间无效，请重新预检';
  const create=(kind,password,requestId)=>request(base,{method:'POST',body:{kind,password,requestId}});
  const discard=job=>['awaiting-upload','review','sites-review','failed'].includes(job.state)?
    el('details',{},el('summary',{},'丢弃本任务上传文件'),passwordForm('确认丢弃上传文件',async password=>{
      await runImport(async()=>{
        acceptJob(await request(base+'/'+job.id+'/discard',{method:'POST',body:{password}}),job.kind);
        await refresh();
      });
    },{onError:showError})):null;
  async function refresh() {
    const version=++refreshVersion;
    try {
      const next=await request(base);
      if(!current()||version!==refreshVersion)return;
      state=next;
      pollingNotice.replaceChildren();
      drawJobs();
    }catch(error){
      if(current()&&version===refreshVersion)pollingNotice.replaceChildren(p(
        '暂时无法更新任务状态。'+(error.code==='NETWORK_ERROR'?'请检查网络。':error.message)+
        '页面会自动重试，也可点击“刷新任务状态”。','notice warning'));
    }finally{
      if(current()&&version===refreshVersion) {
        clearTimeout(timer);
        timer=setTimeout(refresh,state?.jobs.some(j=>active.has(j.state))?1000:4000);
      }
    }
  }
  function acceptJob(job,kind) {
    if(!current()||!job?.id||job.kind!==kind)return;
    const previous=state.jobs.find(item=>item.id===job.id);
    if(previous?.updatedAt&&job.updatedAt&&job.updatedAt<previous.updatedAt)return;
    ++refreshVersion;
    state={...state,jobs:previous?state.jobs.map(item=>item.id===job.id?job:item):[job,...state.jobs]};
    drawJobs();
  }
  async function runImport(run,guidance=''){
    if(busy){showError(Error('已有导入操作正在进行。请等待任务更新。'));return;}
    busy=true;
    notice.replaceChildren();
    try{await run();}
    catch(error){void refresh();showError(error,guidance);}
    finally{busy=false;}
  }
  const report = job => {
    const o=job.overview;
    return el('div',{class:'stack'},job.kind==='restore'?taskProgress(job,state):el('h3',{},(labels[job.state]??job.state)+' · '+job.id.slice(0,8)),
      p('发起时间 '+time(job.createdAt)+'（北京时间） · 目标 '+job.target),
      job.code?p(messages[job.code]??job.code,'notice error'):null,
      job.kind==='restore'&&job.state==='failed'&&job.phase!=='import-failed'?
        p('请检查源文件、恢复密钥及错误原因，再发起新的演练。'):null,
      o?el('section',{class:'backup-review stack'},el('h4',{},job.kind==='restore'?'恢复预检报告':'备份内容'),
      o?p('源快照 '+time(o.snapshotAt)+' · 格式 '+o.format+' · Schema '+o.schema+' · 媒体 '+o.media+' 项'):null,
      o?.modules?p('范围：'+o.modules.join('、')+'。可重建衍生图：'+o.rebuild+' 项。'):null,
      o?.counts?el('details',{},el('summary',{},'查看业务计数'),
        el('ul',{},...Object.entries(o.counts).map(([key,value])=>el('li',{},key+'：'+value)))):null,
      o?.rehearsedSchema?p('独立恢复 Schema '+o.rehearsedSchema+'，校验 '+o.originals+' 个原件。'):null):null);
  };
  const sitesDetails=(title,items)=>items?.length?el('details',{},el('summary',{},title+'（'+items.length+'）'),
    el('ul',{},...items.map(value=>el('li',{},value)))):null;
  const sitesModules=modules=>Object.keys(modules??{}).length?el('div',{class:'stack'},el('h4',{},'业务模块预检'),
    el('div',{class:'table-wrap'},el('table',{class:'table'},
      el('thead',{},el('tr',{},el('th',{scope:'col'},'模块'),...Object.values(actionNames).map(label=>el('th',{scope:'col'},label)))),
      el('tbody',{},...Object.entries(modules).map(([kind,counts])=>el('tr',{},el('th',{scope:'row'},moduleNames[kind]??kind),
        ...Object.keys(actionNames).map(key=>el('td',{},counts[key]??0)))))))):null;
  const sitesProfiles=profiles=>profiles?.length?el('div',{class:'stack'},el('h4',{},'双人资料与头像核对'),
    el('div',{class:'split'},...profiles.map(profile=>el('section',{class:'panel stack'},
      el('h4',{},roleName(profile.role,profile.role)+' · '+profile.role),
      p('源姓名：'+profile.name),
      p(profile.avatarKey?(/^[a-f0-9]{64}$/.test(profile.avatarSha256??'')?'头像已通过文件校验':'头像校验信息不完整'):'源资料未设置头像'),
      profile.avatarKey?el('dl',{class:'facts'},el('div',{},el('dt',{},'头像文件'),el('dd',{},profile.avatarKey)),
        el('div',{},el('dt',{},'SHA-256'),el('dd',{},profile.avatarSha256??'未提供'))):null)))):null;
  const sitesWarnings=warnings=>warnings?.length?el('div',{class:'notice warning'},
    el('strong',{},'需要核对的警告（'+warnings.length+'）'),el('ul',{},...warnings.map(warning=>el('li',{},
      typeof warning==='string'?reasonName(warning):reasonName(warning.code)+
        (warning.id?' · 记录 '+warning.id:'')+(warning.sourceId?' · 来源 '+warning.sourceId:''))))):null;
  async function downloadSitesReport(job) {
    try {
      const full=await request(base+'/'+job.id);
      if(!current())return;
      if(!full.review?.preview)throw Error('预检报告尚未生成，请重新预检。');
      const body={jobId:job.id,target:full.target,review:full.review,result:full.result??null};
      const url=URL.createObjectURL(new Blob([JSON.stringify(body,null,2)],{type:'application/json'}));
      const link=el('a',{href:url,download:'Sites-完整预检-'+job.id.slice(0,8)+'.json'});
      document.body.append(link);
      try{link.click();}finally{link.remove();setTimeout(()=>URL.revokeObjectURL(url),1000);}
    }catch(error){showError(error);}
  }
  function sitesReport(job) {
    const review=job.review, preview=review?.preview, inventory=review?.inventory;
    const items=preview?.items??[];
    const describe=item=>(moduleNames[item.kind]??item.kind)+' '+item.id+' · '+reasonName(item.reason);
    return el('div',{class:'stack'},
      taskProgress(job,state),
      p('已上传 '+(job.uploaded??0)+' 个文件 · 目标实例 '+job.target),
      job.code?p(messages[job.code]??job.code,'notice error'):null,
      sitesDetails('缺少分卷',job.details?.missingParts),sitesDetails('缺少媒体',job.details?.missingMedia),
      preview?el('section',{class:'backup-review stack'},el('h4',{},'Sites 预检报告'),
      inventory?p('来源 '+(preview?.source??'Sites')+' · 快照 '+time(inventory.snapshotAt)+' · 格式 '+inventory.format+
        ' / Schema '+inventory.schema+' · '+inventory.volumes+' 卷 · '+inventory.files+' 个媒体通过校验'):null,
      inventory?p('源清单 SHA-256：'+inventory.fingerprint,'notice info'):null,
      preview?p('本任务预检策略：'+policyName(review.conflictPolicy),'notice info'):null,
      preview?.authors?p('作者映射：0 → '+roleName('peng')+'（'+preview.authors.peng+' 篇），1 → '+roleName('ping')+'（'+preview.authors.ping+' 篇）。'):null,
      preview?p(Object.entries(actionNames).map(([key,name])=>name+' '+(preview.counts[key]??0)).join(' · ')):null,
      blocked(preview)?p('阻断项 '+((preview.counts.conflict??0)+(preview.counts.tombstone??0)+(preview.counts.unsupported??0))+
        ' 项。存在冲突、墓碑或不支持的记录，本次不能提交。请核对下方明细后重新预检。','notice error'):null,
      preview&&!blocked(preview)&&changes(preview)===0?p((preview.counts.skip>0&&preview.counts.tombstone===0?
        '记录均已导入且没有需要新增或替换的内容，':'没有需要新增或替换的记录，')+'本次无需写入。','notice info'):null,
      preview&&!Object.hasOwn(policies,review.conflictPolicy)?p('该预检缺少有效的冲突处理策略，请重新预检后确认。','notice warning'):null,
      sitesModules(preview?.modules),sitesProfiles(preview?.profiles),sitesWarnings(preview?.warnings)??p('警告 0 项'),
      Object.keys(preview?.archived??{}).length?el('div',{class:'notice info'},el('strong',{},'停用模块归档'),
        p('以下历史数据仅保留在本任务上传的原备份中，不导入活动模块，月度回忆入口不会恢复。丢弃任务会删除服务器上的上传副本，请继续保存原始备份。'),
        el('ul',{},...Object.entries(preview.archived).map(([key,value])=>el('li',{},(moduleNames[key]??key)+'：'+value)))):null,
      preview?p('关联媒体 '+(preview.verifiedAssets??0)+' · 已移除附件 '+(preview.removedPhotos??0)+
        ' · 当前未引用心情 '+(preview.unusedMoods??0)+' · 当前未引用贴纸 '+(preview.unusedStickers??0)):null,
      sitesDetails('待新增',items.filter(i=>i.action==='add').map(describe)),
      sitesDetails('待替换',items.filter(i=>i.action==='replace').map(describe)),
      sitesDetails('跳过',items.filter(i=>i.action==='skip').map(describe)),
      sitesDetails('冲突、墓碑和不支持',items.filter(i=>!['add','replace','skip'].includes(i.action)).map(describe)),
      preview&&Object.values(preview.counts).reduce((n,v)=>n+v,0)>items.length?
        p('页面展示前 '+items.length+' 条明细；请下载完整预检报告核对全部记录。'):null,
      preview?button('下载完整预检报告',()=>downloadSitesReport(job)):null,
      sitesDetails('缺少媒体',preview?.missingMedia),sitesDetails('缺少可重建衍生图',preview?.missingDerivatives),
      sitesDetails('源包只有展示图',preview?.displayOnly),
      sitesDetails('未纳入导入的源模块',Object.entries(preview?.other??{}).map(([k,v])=>(moduleNames[k]??k)+'：'+v))):null,
      job.result?p('结果：实际新增 '+(job.result.added??0)+'，替换 '+(job.result.replaced??0)+'，跳过 '+(job.result.skipped??0)+
        '，冲突 '+(job.result.conflicts??0)+'，墓碑阻止 '+(job.result.tombstones??0)+'，未适配 '+(job.result.notImported??0)+
        '，核对媒体 '+(job.result.media??0)+'。'):null,
      job.protectionId?p('保护备份：'+job.protectionId.slice(0,8)):null);
  }
  const lists={};
  const uploadingRows=new Set();
  function drawJobs() {
    for(const [kind,{container,render,rows}] of Object.entries(lists)){
      const jobs=state.jobs.filter(job=>job.kind===kind);
      const ids=new Set(jobs.map(job=>job.id));
      for(const [id,row] of rows){
        if(ids.has(id))continue;
        row.node.remove();rows.delete(id);
      }
      jobs.forEach((job,index)=>{
        const key=JSON.stringify([job,state.canBackup,state.canRestore,state.canRehearse,state.canSites]);
        let row=rows.get(job.id);
        if(row?.key!==key&&!uploadingRows.has(job.id)){
          const node=render(job);
          row?.node.replaceWith(node);
          row={node,key};rows.set(job.id,row);
        }
        if(container.children[index]!==row.node)container.insertBefore(row.node,container.children[index]??null);
      });
    }
  }
  function jobList(kind,render) {
    const container=el('div',{class:'stack'});
    lists[kind]={container,render,rows:new Map()};
    return container;
  }
  const confirmation=(title,form)=>el('section',{class:'backup-confirmation stack'},el('h4',{},title),form);
  const retryUploadHint='可重新选择原文件并补传到该任务。';
  const retryConfirmHint='请先核对任务状态。若任务仍等待确认，再核对预检报告并提交。';
  const siteFiles=selected=>{
    const files=[],names=new Set();
    let ignored=0;
    for(const file of selected){
      if(!/^(?:manifest\.json|heart-diary-(?:data|files-(?!0000)\d{4})\.zip)$/.test(file.name)){ignored++;continue;}
      if(names.has(file.name))throw Error('选择了同名文件 '+file.name+'，请仅保留本次完整备份中的一份。');
      names.add(file.name);files.push(file);
    }
    files.sort((a,b)=>a.name==='manifest.json'?-1:b.name==='manifest.json'?1:a.name.localeCompare(b.name));
    return {files,ignored};
  };
  async function sendFiles(job,selection,files,route) {
    if(!files.length)return;
    if(files.some(file=>file.size===0))throw Error('有备份文件为空，请重新选择原文件。');
    const total=files.reduce((sum,file)=>sum+file.size,0);
    let sent=0;
    selection.sending(0,total);
    try{
      for(const file of files){
        const accepted=await request(base+'/'+job.id+'/'+route+'?name='+encodeURIComponent(file.name),{
          method:'PUT',binary:file,onUploadProgress:loaded=>selection.sending(sent+Math.min(file.size,loaded),total)});
        sent+=file.size;
        selection.sending(sent,total);
        acceptJob(accepted,job.kind);
      }
    }catch(error){
      selection.setStatus('上传未确认，请刷新任务状态后重试。');
      throw error;
    }
    selection.setStatus('服务器已接收文件');
  }
  async function uploadSites(job,selection,files,conflictPolicy){
    await sendFiles(job,selection,files,'sites-file');
    const result=await request(base+'/'+job.id+'/sites-preview',{method:'POST',body:{conflictPolicy}});
    acceptJob(result,'sites');
  }
  async function resumeUpload(job,selection,run){
    await runImport(async()=>{
      uploadingRows.add(job.id);
      selection.setDisabled(true);
      try{await run();}
      finally{
        uploadingRows.delete(job.id);
        selection.setDisabled(false);
        if(current())drawJobs();
      }
      await refresh();
    },retryUploadHint);
  }
  function startUpload(kind,selection){
    return async password=>{
      const files=selection.readFiles();
      if(kind==='sites'&&!files.some(file=>file.name==='manifest.json'))
        throw Error('请选择原 manifest.json 和全部 ZIP 分卷。');
      if(!files.length)throw Error('请选择备份文件。');
      const conflictPolicy=sitesConflictPolicy;
      await runImport(async()=>{
        selection.setDisabled(true);
        try{
          const job=await create(kind,password,kind==='restore'?restoreRequest:sitesRequest);
          acceptJob(job,kind);
          if(job.state==='awaiting-upload'){
            const targetJob={...job,kind};
            if(kind==='restore')await sendFiles(targetJob,selection,files,'upload');
            else await uploadSites(targetJob,selection,files,conflictPolicy);
          }else {
            selection.setStatus('此任务已存在，请查看下方任务状态。');
          }
          selection.clearFile();
          if(kind==='restore')restoreRequest=crypto.randomUUID();else sitesRequest=crypto.randomUUID();
          await refresh();
        }finally{selection.setDisabled(false);}
      },retryUploadHint);
    };
  }
  function backupJob(job){
    return el('div',{class:'backup-job stack'},report(job),
      job.archive?p(job.archive.name+' · '+byteCount(job.archive.bytes)+' 字节'):null,
      job.archive?p('SHA-256：'+job.archive.sha256):null,
      job.state==='complete'?passwordForm('下载原归档',async password=>{
        await request(base+'/'+job.id+'/download-ticket',{method:'POST',body:{password}});
        if(!current())return;
        const a=el('a',{href:'/api/admin/v1'+base+'/'+job.id+'/download',download:job.archive.name,rel:'noreferrer'});
        document.body.append(a);a.click();a.remove();
        notify('已向浏览器发起下载。下载后请用 SHA-256 核对本地文件。','info');
      },{onError:showError}):null);
  }
  function restoreJob(job){
    let retry=null;
    if(job.state==='awaiting-upload'&&state.canRehearse){
      const selection=uploadSelection('重新选择本任务的加密备份',{accept:'.age'});
      retry=el('div',{class:'stack'},selection.controls,button('补传并开始演练',()=>resumeUpload(job,selection,async()=>{
        const files=selection.readFiles();
        if(!files.length)throw Error('请重新选择原加密备份。');
        await sendFiles(job,selection,files,'upload');
      })));
    }
    const warning='我已核对源快照、目标和设备重新配对影响';
    const apply=job.state==='review'&&state.canRestore?confirmation('最终确认恢复',passwordForm('确认恢复目标实例',
      password=>runImport(async()=>{
        await request(base+'/'+job.id+'/apply',{method:'POST',body:{password,confirm:true,target:job.target,fingerprint:job.overview.fingerprint}});
        if(current())endSession('恢复已受理。请等待服务切换，再用受控恢复凭据登录查看结果。');
      },retryConfirmHint),{extra:el('label',{},el('input',{type:'checkbox',required:true}),warning),onError:showError})):null;
    return el('div',{class:'backup-job stack'},report(job),
      job.impact?p('当前实例日记（含回收站）：'+job.impact.liveEntriesIncludingTrash+'。确认后先保护当前数据，再切换。'):null,
      job.state==='review'&&job.overview?.fingerprint?p('待恢复文件 SHA-256：'+job.overview.fingerprint):null,
      retry,apply,job.state==='review'&&!state.canRestore?p(messages.COORDINATED_RESTORE_REQUIRED):null,
      job.state==='applied'?p('恢复前保护备份：'+(job.protectionId??'请查看运行记录')+'。旧会话已失效。'):null,discard(job));
  }
  function sitesJob(job){
    let retry=null;
    if(job.state==='awaiting-upload'&&state.canSites){
      const selection=uploadSelection('补传本任务的缺少分卷',{multiple:true,accept:'.json,.zip'},siteFiles);
      retry=el('div',{class:'stack'},selection.controls,button('补传或重新预检',()=>resumeUpload(job,selection,async()=>{
        const files=selection.readFiles();
        if(!files.length&&!job.uploaded)throw Error('请选择本任务待补传的备份清单和分卷。');
        await uploadSites(job,selection,files,sitesConflictPolicy);
      })));
    }
    const review=job.review,preview=review?.preview;
    const canApply=job.state==='sites-review'&&state.canSites&&state.canBackup&&preview&&!blocked(preview)&&
      Object.hasOwn(policies,review.conflictPolicy)&&changes(preview)>0;
    const apply=canApply?confirmation('最终确认导入',passwordForm('确认导入完整备份',password=>runImport(async()=>{
      const result=await request(base+'/'+job.id+'/sites-apply',{method:'POST',body:{password,confirm:true,target:job.target,
        fingerprint:review.inventory.fingerprint,stateHash:review.stateHash,
        conflictPolicy:review.conflictPolicy,acknowledgeWarnings:true}});
      acceptJob(result,'sites');await refresh();
    },retryConfirmHint),{extra:el('label',{},el('input',{type:'checkbox',required:true}),
      '我已核对源包、目标、策略“'+policyName(review.conflictPolicy)+'”、双人资料、替换明细及全部警告'),onError:showError})):null;
    return el('div',{class:'backup-job stack'},sitesReport(job),retry,
      job.state==='sites-review'&&state.canSites?button('按当前选择的策略重新预检',()=>runImport(async()=>{
        const result=await request(base+'/'+job.id+'/sites-preview',{method:'POST',body:{conflictPolicy:sitesConflictPolicy}});
        acceptJob(result,'sites');await refresh();
      })):null,apply,job.state==='sites-review'&&!state.canBackup&&changes(preview)>0?
        p('请先配置备份加密公钥，导入前须生成保护备份。'):null,discard(job));
  }
  function paint() {
    const {canBackup,canRehearse,canSites,target}=state;
    const backup=panel('创建并下载完整备份',
      p('业务库和引用的媒体会打包加密。未同步到服务器的手机草稿、原件，以及会话、设备绑定、定位和更新 APK 不在归档中。'),
      canBackup?passwordForm('立即备份',async password=>{
        await create('backup',password,backupRequest);backupRequest=crypto.randomUUID();await refresh();
      },{onError:showError}):p('此实例尚未配置加密公钥。','notice warning'),jobList('backup',backupJob));
    const archive=uploadSelection('选择本项目加密备份',{accept:'.age',required:true});
    const restore=panel('导入本项目备份并恢复',
      p('先上传并在独立目录恢复演练。实际恢复会将业务回到源快照、使当前会话失效，设备需重新配对。'),
      canRehearse?passwordForm('上传、校验并隔离演练',startUpload('restore',archive),{files:archive.controls,onError:showError}):
        p('此实例未挂载恢复密钥。','notice warning'),jobList('restore',restoreJob));
    const selection=uploadSelection('同时选择 manifest.json 和全部原 ZIP 分卷',
      {multiple:true,accept:'.json,.zip',required:true},siteFiles);
    const policy=el('select',{'aria-describedby':'sites-policy-help'},
      ...Object.entries(policies).map(([value,label])=>el('option',{value,selected:value===sitesConflictPolicy},label)));
    policy.addEventListener('change',()=>{
      sitesConflictPolicy=policy.value;
      try{sessionStorage.setItem('heart-diary-sites-policy:'+target,sitesConflictPolicy);}catch{}
    });
    const sites=panel('导入 Sites 完整备份',
      p('选择原始 Schema 14 的 manifest.json、heart-diary-data.zip 和全部 heart-diary-files-0001.zip 等分卷。恢复说明.txt、其他 JSON 和其他 ZIP 会自动忽略。'),
      p('“以本次备份为准”会替换可确认同源或固定身份的记录，保留目标独有记录。无法确认来源、身份或会破坏历史的冲突会阻断整批。'+
        '此操作不会清空整库，也不会按创建日期自动判断新旧。','notice info'),
      canSites?el('label',{class:'field'},el('span',{},'冲突处理策略'),policy):null,
      p('所选策略用于下一次预检；已有任务按各自预检报告中的策略确认。选择“保留现有记录，仅新增”时，变化的已有记录仍需核对冲突。'),
      el('p',{id:'sites-policy-help'},'策略会在本标签页刷新后保留。确认导入前会生成保护备份。'),
      canSites?passwordForm('上传并预检 Sites 分卷',startUpload('sites',selection),{files:selection.controls,onError:showError}):
        p('当前 Schema 尚未启用 Sites 导入。'),jobList('sites',sitesJob));
    root.replaceChildren(el('div',{class:'toolbar'},p('当前数据实例：'+target),button('刷新任务状态',refresh)),notice,pollingNotice,backup,restore,sites);
    drawJobs();
  }
  onDispose(()=>{disposed=true;clearTimeout(timer);});
  const initial=await request(base);
  if(!current())return;
  state=initial;
  try{
    const saved=sessionStorage.getItem('heart-diary-sites-policy:'+state.target);
    if(Object.hasOwn(policies,saved))sitesConflictPolicy=saved;
  }catch{}
  paint();
  timer=setTimeout(refresh,1000);
}
