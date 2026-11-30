import {createApi} from './api.mjs';
import {el} from './dom.mjs';
import {eventName, renderDevices, renderSecurity, renderDeletions} from './devices.mjs';
import {renderHistory} from './history.mjs';
import {renderCatalogs, renderQuestionCatalog, renderRelationshipStart} from './management.mjs';
import {renderAdminAccount} from './admin-account.mjs';
import {renderLocation} from './location.mjs';
import {renderBackup} from './backup.mjs';
import {renderApkVersions} from './apk-versions.mjs';
import {setMemberProfiles, roleName} from './member-names.mjs';

const app = document.getElementById('admin-app');
const pages = {
  dashboard: {label:'管理首页', render:renderDashboard},
  devices: {label:'设备管理', render:renderDevices},
  location: {label:'实时位置', render:renderLocation, automatic:true},
  security: {label:'安全日志', render:renderSecurity},
  deletions: {label:'删除审计', render:renderDeletions},
  history: {label:'历史数据', render:renderHistory},
  catalogs: {label:'词库与表情包', render:renderCatalogs},
  'question-catalog': {label:'每日一问题库', render:renderQuestionCatalog},
  'relationship-start': {label:'相恋起点', render:renderRelationshipStart},
  account: {label:'管理员账号', render:renderAdminAccount},
  backup: {label:'备份与导入', render:renderBackup, automatic:true},
  'apk-versions': {label:'App 版本管理', render:renderApkVersions},
  system: {label:'系统状态', render:renderSystem},
};
const formatter = new Intl.DateTimeFormat('zh-CN', {dateStyle:'short', timeStyle:'short', timeZone:'Asia/Shanghai'});
let session = null;
let pageRevision = 0;
let shell = null;
let pendingWrite = null;
let disposePage = null;
const {request, setSession} = createApi(() => leaveSession('管理员会话已过期，请重新登录。'));

function button(label, action, attrs = {}) {
  const node = el('button', {type:'button',class:'button',...attrs}, label);
  node.addEventListener('click', action);
  return node;
}

function routeUrl(view, params = {}) {
  const search = new URLSearchParams(params).toString();
  return '#' + view + (search ? '?' + search : '');
}

function activeRoute() {
  const [view, ...query] = location.hash.slice(1).split('?');
  return {view:Object.hasOwn(pages,view) ? view : 'dashboard',params:new URLSearchParams(query.join('?'))};
}

function go(view, params) {
  if (!Object.hasOwn(pages,view) || !session) return;
  const hash = routeUrl(view,params);
  if (location.hash === hash) renderPage(true);
  else location.hash = hash;
}

function notice(message, tone) {
  return el('p', {class:`notice ${tone}`,role:tone === 'error' ? 'alert' : 'status'}, message);
}

function notify(message, tone = 'success') {
  if (!shell) return;
  const style = ['success','error','warning','info'].includes(tone) ? tone : 'info';
  shell.notice.replaceChildren(notice(message,style));
}

function warnBeforeLeaving(event) {
  event.preventDefault();
  event.returnValue = true;
}

function holdWritePage(value) {
  pendingWrite = value;
  for (const link of shell?.nav.querySelectorAll('a') ?? []) {
    if (value) link.setAttribute('aria-disabled', 'true');
    else link.removeAttribute('aria-disabled');
  }
  if (value) window.addEventListener('beforeunload', warnBeforeLeaving);
  else window.removeEventListener('beforeunload', warnBeforeLeaving);
}

function closePage() {
  disposePage?.();
  disposePage = null;
}

function leaveSession(message) {
  if (!session) return;
  closePage();
  holdWritePage(null);
  session = null;
  setMemberProfiles([]);
  setSession(null);
  shell = null;
  pageRevision++;
  history.replaceState(null,'',location.pathname);
  showLogin(message);
}

function openSession(data) {
  session = data;
  setSession(data);
  mountShell();
  renderPage();
}

function showLogin(message = '') {
  const feedback = el('div',{id:'admin-login-feedback'});
  if (message) feedback.append(notice(message,'info'));
  const password = el('input', {id:'admin-password',name:'password',type:'password',
    required:true,autocomplete:'current-password',maxlength:256});
  const submit = el('button', {id:'admin-login-submit',class:'button primary',type:'submit'}, '登录管理后台');
  const form = el('form', {id:'admin-login',class:'stack'},
    el('label',{class:'field',for:'admin-password'},el('span',{},'管理员密码'),password),submit,feedback);
  form.addEventListener('submit', async event => {
    event.preventDefault();
    if (submit.disabled) return;
    const body = {password:password.value};
    password.value = '';
    submit.disabled = true;
    submit.textContent = '正在登录…';
    feedback.replaceChildren();
    try {
      openSession(await request('/login',{method:'POST',body}));
    } catch (error) {
      feedback.replaceChildren(notice(error.message,'error'));
      password.focus();
    } finally {
      submit.disabled = false;
      submit.textContent = '登录管理后台';
    }
  });
  const panel = el('section',{class:'login-card'},
    el('div',{class:'login-heading'},el('p',{class:'brand-name'},'心动日记'),el('h1',{},'管理控制台')),form);
  app.replaceChildren(el('main',{class:'standalone'},panel));
  app.removeAttribute('aria-busy');
  document.title = '管理员登录 · 心动日记';
  password.focus();
}

async function signOut(control) {
  control.disabled = true;
  control.textContent = '正在退出…';
  try {
    await request('/logout',{method:'POST'});
    leaveSession('已安全退出。');
  } catch (error) {
    if (session) notify(error.message,'error');
  } finally {
    control.disabled = false;
    control.textContent = '退出登录';
  }
}

function mountShell() {
  const nav = el('nav',{class:'sidebar-nav','aria-label':'管理功能'});
  nav.addEventListener('click', event => {
    if (pendingWrite && event.target.closest?.('a')) event.preventDefault();
  });
  for (const [view,{label}] of Object.entries(pages)) {
    const link = el('a',{href:routeUrl(view),'data-view':view},label);
    nav.append(link);
  }
  const logout = button('退出登录',() => signOut(logout),{id:'admin-logout',class:'button quiet'});
  const sidebar = el('aside',{class:'sidebar'},
    el('div',{class:'brand'},el('span',{class:'brand-name'},'心动日记'),el('span',{class:'brand-caption'},'管理控制台')),nav);
  const header = el('header',{class:'topbar'},el('div',{class:'identity'},
    el('span',{class:'identity-dot','aria-hidden':'true'}),el('span',{},'管理员')),logout);
  const main = el('main',{id:'admin-main',class:'workspace-main',tabindex:'-1'});
  const messages = el('div',{id:'admin-notice',class:'workspace-notice'});
  const skip = el('a',{class:'skip-link',href:'#admin-main'},'跳至主要内容');
  skip.addEventListener('click',event => {
    event.preventDefault();
    main.focus();
  });
  app.replaceChildren(skip,el('div',{class:'shell'},sidebar,el('div',{class:'workspace'},header,messages,main)));
  app.removeAttribute('aria-busy');
  shell = {nav,main,notice:messages};
}

async function renderPage(focus = false) {
  if (!session || !shell) return;
  if (pendingWrite) {
    if (location.hash !== pendingWrite.hash) history.replaceState(null, '', pendingWrite.hash);
    return;
  }
  closePage();
  const revision = ++pageRevision;
  const hash = location.hash;
  const pageSession = session;
  const isCurrent = () => pageRevision === revision && session === pageSession &&
    (location.hash === hash || pendingWrite?.revision === revision);
  const {view,params} = activeRoute();
  const {label,render,automatic} = pages[view];
  document.title = label + ' · 心动日记';
  for (const link of shell.nav.querySelectorAll('a')) {
    if (link.dataset.view === view) link.setAttribute('aria-current','page');
    else link.removeAttribute('aria-current');
  }
  const root = el('div',{class:'page-content','data-admin-page':view,'aria-busy':'true'},
    el('p',{class:'panel empty',role:'status'},'正在加载…'));
  const refresh = button('刷新',() => renderPage(true),{class:'button quiet','data-admin-refresh':view});
  shell.notice.replaceChildren();
  shell.main.replaceChildren(el('div',{class:'page-heading'},el('h1',{},label),automatic ? null : refresh),root);
  if (focus) {
    window.scrollTo(0,0);
    shell.main.focus({preventScroll:true});
  }
  try {
    let profiles;
    try {
      ({profiles} = await request('/relationship-start'));
    } catch (error) {
      if (!isCurrent()) return;
      notify('暂时无法读取成员资料，姓名显示为成员一和成员二。','warning');
    }
    if (!isCurrent()) return;
    setMemberProfiles(profiles);
    await render({root,request,go,params,isCurrent,onDispose: cleanup => {
      if (isCurrent()) disposePage = cleanup;
      else cleanup();
    },setPendingWrite: value => {
      if (!isCurrent()) return;
      if (!value && pendingWrite && location.hash !== hash) history.replaceState(null, '', hash);
      holdWritePage(value ? {revision,hash} : null);
      refresh.disabled = value;
    },
      endSession: message => { if (session === pageSession) leaveSession(message); },notify:(...args) => {
      if (isCurrent()) notify(...args);
    }});
  } catch (error) {
    if (isCurrent()) root.replaceChildren(el('section',{class:'panel empty'},
      notice(error.message,'error'),button('重试',() => renderPage(true),{class:'button primary'})));
  } finally {
    root.removeAttribute('aria-busy');
  }
}

function showDate(value) {
  if (value === null || value === undefined) return '时间未记录';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? '时间未记录' : formatter.format(date);
}

function metric(label, value, to, params) {
  const content = [el('span',{class:'metric-label'},label),el('strong',{class:'metric-value'},value)];
  return to
    ? el('a',{class:'panel metric metric-link',href:routeUrl(to,params)},content)
    : el('div',{class:'panel metric'},content);
}

function dashboardPanel(title, link, ...children) {
  return el('section',{class:'panel dashboard-panel'},
    el('div',{class:'section-heading'},el('h2',{},title),link),children);
}

function activityList(events, emptyLabel) {
  if (!events.length) return el('p',{class:'empty muted'},emptyLabel);
  return el('ul',{class:'activity-list'},events.map(event => {
    const result = event.result === 'failure' ? ['失败','danger'] : event.result === 'success' ? ['成功','positive'] : [];
    const subject = roleName(event.owner,null) ?? roleName(event.actor,null);
    const name = eventName(event.eventType);
    return el('li',{},
      el('div',{class:'activity-text'},el('strong',{},name),
        el('span',{class:'muted'},[subject,showDate(event.serverTimestamp)].filter(Boolean).join(' · '))),
      result.length ? el('span',{class:'badge ' + result[1]},result[0]) : null);
  }));
}

async function renderDashboard({root,request,isCurrent}) {
  const data = await request('/dashboard');
  if (!isCurrent()) return;
  const link = (view,text) => el('a',{href:routeUrl(view),class:'section-link'},text);
  const {accounts,devices,backend} = data;
  root.replaceChildren(
    el('div',{class:'metric-grid'},
      metric('待绑定设备',devices.pending,'devices',{state:'pending'}),
      metric('已绑定设备',devices.bound,'devices',{state:'bound'}),
      metric('服务状态',backend.status === 'ready' ? '运行正常' : '状态未知','system')),
    dashboardPanel('成员账号',null,
      el('div',{class:'account-grid'},accounts.map(account => el('div',{class:'account'},
        el('div',{class:'account-title'},el('strong',{},roleName(account.role,account.role)),
          el('span',{class:account.configured?'badge positive':'badge'},account.configured?'已配置':'未配置')),
        el('span',{class:'muted'},`已绑定 ${account.boundDevices} 台设备`))))),
    el('div',{class:'dashboard-columns'},
      dashboardPanel('最近登录',link('security','查看安全日志'),activityList(data.recentLogins,'暂无登录记录')),
      dashboardPanel('最近删除与恢复',link('deletions','查看删除审计'),activityList(data.recentDeletions,'暂无删除或恢复记录'))),
    dashboardPanel('最近管理员操作',link('security','查看操作日志'),activityList(data.recentAdminEvents,'暂无管理员操作')));
}

function facts(entries) {
  return el('dl',{class:'facts'},entries.map(([term,value]) =>
    el('div',{},el('dt',{},term),el('dd',{},value))));
}

async function renderSystem({root,request,isCurrent}) {
  const {backend,devices,stableAndroid,backup} = await request('/dashboard');
  if (!isCurrent()) return;
  root.replaceChildren(
    el('div',{class:'dashboard-columns'},
      dashboardPanel('Backend',null,facts([
        ['运行状态',el('span',{class:backend.status==='ready'?'badge positive':'badge'},
          backend.status==='ready'?'运行正常':'状态未知')],
        ['数据库 Schema',backend.schemaVersion],
        ...(backend.instanceId ? [['数据实例',backend.instanceId]] : []),
      ])),
      dashboardPanel('设备授权',null,facts([
        ['待绑定',devices.pending],['已绑定',devices.bound],['未绑定',devices.unbound],['已撤销',devices.revoked],
      ]))),
    el('div',{class:'dashboard-columns'},
      dashboardPanel('Android 稳定版',el('a',{class:'section-link',href:routeUrl('apk-versions')},'管理 App 版本'),stableAndroid
        ? facts([['版本名称',stableAndroid.versionName],['版本号',stableAndroid.versionCode]])
        : el('p',{class:'empty muted'},'当前没有可读取的稳定版信息。')),
      dashboardPanel('备份状态',null,el('p',{class:'empty muted'},
        backup?.status ?? '当前没有可验证的备份状态。'))));
}

async function start() {
  app.setAttribute('aria-busy','true');
  app.replaceChildren(el('main',{class:'standalone'},
    el('p',{class:'muted',role:'status'},'正在检查管理员会话…')));
  try {
    openSession(await request('/session'));
  } catch (error) {
    if (error.status === 401) showLogin();
    else {
      app.removeAttribute('aria-busy');
      app.replaceChildren(el('main',{class:'standalone'},
        el('section',{class:'login-card stack'},el('h1',{},'心动日记管理控制台'),
          notice(error.message,'error'),button('重试连接',start,{class:'button primary'}))));
    }
  }
}

window.addEventListener('hashchange',() => renderPage(true));
start();
