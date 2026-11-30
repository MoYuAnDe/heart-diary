import {el} from './dom.mjs';
import {memberOptions, roleName} from './member-names.mjs';

const pageSize = 25;
const deviceStates = {pending: '待绑定', bound: '已绑定', unbound: '已解绑', revoked: '已撤销'};
const sessionStates = {active: '有效', expired: '已过期', revoked: '已撤销'};
const deletionStates = {deleted: '已删除', purged: '已永久删除', restored: '已恢复', historical: '仅有历史记录'};
const deletionTypes = {entry:'日记',entry_comment:'日记留言',album_photo:'纪念册照片',album_comment:'照片留言',
  small_note:'小纸条',daily_mood:'每日心情',wish:'共同愿望',event:'纪念日与见面日',question:'每日一问',
  monthly_memory:'月度回忆',monthly_memory_event:'月度回忆事件'};
const deletionSources = {audit: '服务端审计', tombstone: '回收站记录', purge_marker: '永久删除标记',
  comment_marker: '留言删除标记', album_marker: '照片删除标记', album_comment_marker: '照片留言删除标记'};
const eventNames = {
  ADMIN_LOGIN: '管理员登录', ADMIN_LOGOUT: '管理员退出', ADMIN_SESSION_CREATED: '管理会话创建',
  ADMIN_SESSION_REVOKED: '管理会话撤销', ADMIN_PASSWORD_CHANGED: '管理员修改密码',
  CATALOG_UPDATED: '更新词库与表情包', QUESTION_CATALOG_UPDATED: '更新每日一问题库',
  RELATIONSHIP_START_UPDATED: '修改相恋起点',
  APP_LOGIN: 'App 账号登录', APP_SESSION_CREATED: 'App 会话创建',
  APP_SESSION_REVOKED: 'App 会话撤销', APP_DEVICE_REVOKED: 'App 设备授权撤销',
  APP_PASSWORD_CHANGED:'修改密码',APP_PASSWORD_RESET:'重设密码',
  DEVICE_REGISTERED: '设备登记', DEVICE_AUTHENTICATED: '设备认证', DEVICE_LOGIN: '设备登录',
  DEVICE_SESSION_CREATED: '设备会话创建', DEVICE_SESSION_REVOKED: '设备会话撤销', DEVICE_BOUND: '设备绑定',
  DEVICE_REBOUND: '设备改绑', DEVICE_UNBOUND: '设备解绑', DEVICE_REVOKED: '设备授权撤销',
  DEVICE_LOCK_RESET_GRANTED: '授权重设应用锁', DEVICE_LOCK_RESET_CONSUMED: '使用应用锁重设授权',
  LOCATION_PRIMARY_CHANGED: '设置位置主设备',
  LOCATION_CURRENT_VIEWED: '查看实时位置',
  'restore.preview': '预览恢复', 'restore.commit': '执行恢复', admin_entry_restored: '管理员恢复日记',
  entry_deleted: '日记删除', entry_purged: '日记永久删除', entry_restored: '日记恢复',
  comment_deleted: '留言删除', album_deleted: '照片删除', album_comment_deleted: '照片留言删除',
  small_note_deleted:'删除小纸条',daily_mood_deleted:'删除每日心情',wish_deleted:'删除共同愿望',
  event_deleted:'删除纪念日或见面日',question_answers_deleted:'清除每日一问回答',
  monthly_memory_deleted:'删除月度回忆',monthly_memory_event_deleted:'删除月度回忆事件',
  'history.detail':'查看完整记录','history.version':'查看历史版本','history.media':'查看历史附件',
  'history.photo_comment_deletion':'查看照片留言删除正文',
};
const dateTime = new Intl.DateTimeFormat('zh-CN', {timeZone: 'Asia/Shanghai',
  year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit',
  fractionalSecondDigits:3,hourCycle: 'h23'});
const recorded = value => value ?? '未记录';
export const eventName = type => Object.hasOwn(eventNames, type) ? eventNames[type] : type;
function timeLabel(value) {
  if (value == null) return '未记录';
  const date = new Date(value);
  return Number.isFinite(date.getTime()) ? dateTime.format(date) : '未记录';
}

function button(label, onClick, {variant = '', test, disabled = false} = {}) {
  const control = el('button', {type: 'button', class: `button ${variant}`.trim()}, label);
  if (test) control.setAttribute('data-testid', test);
  control.disabled = disabled;
  control.addEventListener('click', onClick);
  return control;
}

function badge(label, tone = 'neutral') {
  return el('span', {class: `badge ${tone}`}, label);
}

function deviceBadge(state) {
  return badge(deviceStates[state] ?? state, {bound: 'success', pending: 'warning', revoked: 'danger'}[state]);
}

function locationConsent(location) {
  if (location.disabled) return '本人已关闭';
  return location.enabled && location.consented ? '本人已授权' : '等待本人开启';
}

function locationBadge(device) {
  const location = device.location;
  if (!location || device.state !== 'bound') return '—';
  if (!location.supported) return '等待支持位置共享的 App 联机';
  if (!location.primary) return '可设为位置主设备';
  return el('div', {}, badge('位置主设备', 'success'), el('div', {class: 'muted'}, locationConsent(location)));
}

function heading(title, ...actions) {
  return el('div', {class: 'toolbar'}, el('h2', {}, title), ...actions);
}

function table(headers, rows, label) {
  return el('div', {class: 'table-wrap', role: 'region', tabindex: '0', 'aria-label': label},
    el('table', {class: 'table'}, el('thead', {}, el('tr', {}, ...headers.map(text => el('th', {scope: 'col'}, text)))),
      el('tbody', {}, ...rows)));
}

function row(cells, attrs = {}) {
  return el('tr', attrs, ...cells.map(value => el('td', {}, value)));
}

function description(items) {
  return el('dl', {class: 'facts'}, ...items.map(([label, value]) =>
    el('div', {}, el('dt', {class: 'muted'}, label), el('dd', {}, value))));
}

function details(label, items) {
  return el('details', {}, el('summary', {}, label), description(items));
}

function empty(message) {
  return el('p', {class: 'empty', role: 'status'}, message);
}

function loading() {
  return el('p', {class: 'muted', role: 'status'}, '正在加载…');
}

function errorText(error) {
  const messages = {
    DEVICE_PAIRING_INVALID: '配对码有误，请核对手机当前显示的八位数字。',
    DEVICE_PAIRING_EXPIRED: '配对码已失效，请在手机上刷新后重试。',
    DEVICE_PAIRING_THROTTLED: '尝试次数已达上限，请在手机上刷新配对码。',
    BINDING_CHANGED: '设备状态已变化，请刷新设备信息后重试。',
    INSTALLATION_ALREADY_BOUND: '设备已绑定，请刷新设备信息。',
    INSTALLATION_ALREADY_REVOKED: '设备授权已撤销，请刷新设备信息。',
    INSTALLATION_NOT_BOUND: '设备当前未绑定，请刷新设备信息。',
    INSTALLATION_ROLE_UNCHANGED: '请选择另一个绑定角色。',
    INSTALLATION_NOT_FOUND: '设备记录已不可用。',
    DEVICE_SESSION_NOT_FOUND: '该会话已不可用，请刷新设备信息。',
    LOCATION_DEVICE_INELIGIBLE: '该设备无法设为此角色的位置主设备，请核对设备和 App 版本。',
    LOCATION_REVISION_CHANGED: '位置共享设置已变化，请刷新设备信息后重试。',
    ADMIN_CSRF_INVALID: '会话校验已失效，请重新登录。',
    INVALID_QUERY: '筛选条件无效，请检查日期范围或筛选值。',
    INVALID_CURSOR: '分页位置已失效，请返回第一页。',
  };
  if (messages[error?.code]) return messages[error.code];
  if (error?.status === 401) return '管理员会话已过期，请重新登录。';
  if (error?.status === 403) return '当前会话没有执行此操作的权限。';
  if (!error?.status || error.status >= 500) return '暂时无法连接服务，请稍后重试。';
  return '操作未完成，请核对当前状态后重试。';
}

function failed(error, retry) {
  return el('div', {class: 'notice error', role: 'alert'}, el('p', {}, errorText(error)), button('重试', retry));
}

function present(context, element) {
  return context.isCurrent() && context.root.contains(element);
}

function selectField(name, choices, value, test) {
  const input = el('select', {name});
  if (test) input.setAttribute('data-testid', test);
  for (const [key, label] of choices) input.append(el('option', {value: key}, label));
  input.value = value;
  return input;
}

function field(label, input) {
  return el('label', {class: 'field'}, el('span', {}, label), input);
}

function filterForm(context, view, fields, test) {
  const form = el('form', {class: 'stack', 'data-testid': test},
    el('div', {class: 'form-grid'}, ...fields.map(([label, input]) => field(label, input))),
    el('div', {class: 'toolbar'}, el('button', {type: 'submit', class: 'button primary'}, '筛选'),
      button('清除筛选', () => context.go(view))));
  form.addEventListener('submit', event => {
    event.preventDefault();
    const values = {};
    for (const [key, value] of new FormData(form)) if (value.trim()) values[key] = value.trim();
    if (values.from && values.to && values.from > values.to) {
      context.notify('开始日期应早于或等于结束日期。', 'error');
      return;
    }
    context.go(view, values);
  });
  return form;
}

function pageOffset(params, key = 'offset') {
  const value = params.get(key);
  return /^(0|[1-9][0-9]{0,6})$/.test(value ?? '') && Number(value) <= 1_000_000 ? Number(value) : 0;
}

function query(params, keys, offset) {
  const result = new URLSearchParams({limit: String(pageSize), offset: String(offset)});
  for (const key of keys) if (params.get(key)) result.set(key, params.get(key));
  return result.toString();
}

function paginate(context, view, offset, hasMore, key = 'offset') {
  const go = next => context.go(view, {...Object.fromEntries(context.params), [key]: String(next)});
  return el('nav', {class: 'toolbar', 'aria-label': '分页'},
    button('上一页', () => go(Math.max(0, offset - pageSize)), {disabled: offset === 0}),
    el('span', {class: 'muted', role: 'status'}, `第 ${Math.floor(offset / pageSize) + 1} 页`),
    button('下一页', () => go(offset + pageSize), {disabled: !hasMore}));
}

function pairingLabel(device) {
  if (device.state === 'bound') return '已完成配对';
  if (device.pairingValid) return `有效至 ${timeLabel(device.pairingExpiresAt)}`;
  return device.pairingExpiresAt ? '配对码已失效' : '等待手机获取配对码';
}

async function showDevices(context) {
  const {root, request, params, go} = context;
  const section = el('section', {class: 'panel stack', 'data-testid': 'devices-list'});
  const area = el('div', {class: 'stack'}, loading());
  const keys = ['state', 'role'];
  const offset = pageOffset(params);
  section.append(heading('设备列表', button('刷新', () => go('devices', Object.fromEntries(params)), {test: 'devices-refresh'})),
    filterForm(context, 'devices', [
      ['授权状态', selectField('state', [['', '全部状态'], ...Object.entries(deviceStates)], params.get('state') ?? '')],
      ['绑定角色', selectField('role', [['', '全部角色'], ...memberOptions()], params.get('role') ?? '')],
    ], 'device-filters'), area);
  root.replaceChildren(section);
  try {
    const {devices, hasMore} = await request(`/devices?${query(params, keys, offset)}`);
    if (!present(context, area)) return;
    const showLocation = devices.some(device => device.location);
    const rows = devices.map(device => row([
      el('div', {}, el('strong', {}, device.deviceName ?? device.deviceModel ?? '未命名设备'),
        el('div', {class: 'muted'}, device.registrationNumber)),
      deviceBadge(device.state), device.role ? roleName(device.role) : '未绑定',
      ...(showLocation ? [locationBadge(device)] : []),
      pairingLabel(device), timeLabel(device.lastActiveAt),
      button('查看设备', () => go('devices', {...Object.fromEntries(params), id: device.installationId}), {test: 'device-open'}),
    ], {'data-installation-id': device.installationId}));
    area.replaceChildren(rows.length ? table(['设备与注册编号', '授权状态', '角色', ...(showLocation ? ['位置共享'] : []), '配对码状态', '最近活动', '操作'], rows, '设备列表')
      : empty('没有符合条件的设备。'), paginate(context, 'devices', offset, hasMore));
  } catch (error) {
    if (present(context, area)) area.replaceChildren(failed(error, () => showDevices(context)));
  }
}

const actions = {
  bind: {title: '绑定设备', confirm: '确认绑定', message: '请核对注册编号，并输入这台手机当前显示的配对码。', success: '设备已绑定。'},
  rebind: {title: '改绑角色', confirm: '确认改绑', message: '改绑会撤销旧角色的会话。设备将重新验证身份。', success: '设备已改绑。'},
  revoke: {title: '撤销设备授权', confirm: '确认撤销授权', message: '撤销后，设备的现有会话立即失效。', success: '设备授权已撤销。', danger: true},
  'reset-lock': {title: '授权重设应用锁', confirm: '确认授权', message: '手机仍需验证设备身份，才能使用这次重设授权。', success: '已授权重设应用锁。'},
  'revoke-session': {title: '撤销设备会话', confirm: '确认撤销会话', message: '该会话立即失效。绑定有效的设备可以重新验证身份。', success: '设备会话已撤销。', danger: true},
  'location-primary': {title: '设为位置主设备', confirm: '确认设为位置主设备', message: '这会切换当前角色的位置来源。手机需有本人的共享授权才能上传。', success: '位置主设备已设置。'},
};

function deviceAction(context, device, action, session) {
  const {root, request, notify} = context;
  const config = actions[action];
  const assignsRole = action === 'bind' || action === 'rebind';
  const choices = [['', '请选择角色'], ...memberOptions().filter(([role]) =>
    action !== 'rebind' || role !== device.role)];
  const target = assignsRole ? selectField('targetRole', choices, '', 'device-target-role') : null;
  if (target) target.required = true;
  const code = action === 'bind' ? el('input', {name: 'pairingCode', type: 'text', inputmode: 'numeric',
    pattern: '[0-9]{8}', maxlength: '8', autocomplete: 'off', required: 'required', 'data-testid': 'device-pairing-code'}) : null;
  const dialog = el('dialog', {class: 'modal', 'aria-labelledby': 'device-action-title', 'data-testid': 'device-action-dialog'});
  const message = el('p', {class: 'notice error', role: 'alert'});
  message.hidden = true;
  const submit = el('button', {type: 'submit', class: `button ${config.danger ? 'danger' : 'primary'}`, 'data-testid': 'device-confirm'}, config.confirm);
  const cancel = button('取消', () => dialog.close());
  const identity = [['设备', device.deviceName ?? device.deviceModel ?? '未命名设备'], ['注册编号', device.registrationNumber],
    ['当前角色', device.role ? roleName(device.role) : '未绑定']];
  if (session) identity.push(['会话', session.sessionId]);
  const form = el('form', {class: 'stack'}, el('h2', {id: 'device-action-title'}, config.title),
    description(identity), el('p', {}, config.message), ...(target ? [field('目标角色', target)] : []),
    ...(code ? [field('八位配对码', code)] : []), message, el('div', {class: 'toolbar'}, cancel, submit));
  dialog.addEventListener('close', () => dialog.remove(), {once: true});
  dialog.addEventListener('cancel', event => { if (submit.disabled) event.preventDefault(); });
  form.addEventListener('submit', async event => {
    event.preventDefault();
    if (submit.disabled || !present(context, dialog)) return;
    submit.disabled = true;
    cancel.disabled = true;
    message.hidden = true;
    const base = `/devices/${encodeURIComponent(device.installationId)}`;
    const path = session ? `${base}/sessions/${encodeURIComponent(session.sessionId)}/revoke` : `${base}/${action}`;
    const body = {expectedBindingGeneration: device.bindingGeneration};
    if (target) body.targetRole = target.value;
    if (code) body.pairingCode = code.value;
    else if (action === 'location-primary') Object.assign(body, {role: device.role, expectedRevision: device.location.revision});
    else body.confirmed = true;
    try {
      await request(path, {method: 'POST', body});
      if (!present(context, dialog)) return;
      dialog.close();
      notify(config.success);
      await renderDevices(context);
    } catch (error) {
      if (!present(context, dialog)) return;
      message.textContent = errorText(error);
      message.hidden = false;
      submit.disabled = false;
      cancel.disabled = false;
    }
  });
  dialog.append(form);
  root.append(dialog);
  dialog.showModal();
}

function eventDetails(event) {
  const transition = summary => summary ? [summary.role ? roleName(summary.role) : null,
    deviceStates[summary.state] ?? null, summary.bindingGeneration != null ? `第 ${summary.bindingGeneration} 代` : null]
    .filter(Boolean).join(' · ') : '';
  const items = [['事件 ID', event.eventId], ['设备 ID', recorded(event.deviceId)], ['请求 ID', recorded(event.requestId)],
    ['来源 IP', recorded(event.sourceIp)], ['User-Agent', recorded(event.userAgent)],
    ['原因代码', recorded(event.reasonCode)]];
  if (event.reason) items.push(['操作原因', event.reason]);
  if (event.operationId) items.push(['操作 ID', event.operationId]);
  const before = transition(event.before);
  const after = transition(event.after);
  if (before) items.push(['变更前', before]);
  if (after) items.push(['变更后', after]);
  if (event.eventType === 'LOCATION_PRIMARY_CHANGED') {
    items.push(['原位置主设备', event.before?.deviceId ?? '未指定'], ['新位置主设备', recorded(event.after?.deviceId)]);
  }
  if (event.after?.revokedSessionCount != null) items.push(['撤销会话数', String(event.after.revokedSessionCount)]);
  return details('查看详情', items);
}

function eventResult(result) {
  return result === 'success' ? badge('成功', 'success') : badge('失败', 'danger');
}

async function showDeviceActivity(context, section, device, kind) {
  const {params, request} = context;
  const sessions = kind === 'sessions';
  const key = sessions ? 'sessionOffset' : 'historyOffset';
  const offset = pageOffset(params, key);
  try {
    const result = await request(`/devices/${encodeURIComponent(device.installationId)}/${kind}?${query(params, [], offset)}`);
    if (!present(context, section)) return;
    const rows = sessions ? result.sessions.map(session => row([
      session.sessionId, roleName(session.role), badge(sessionStates[session.status], session.status === 'active' ? 'success' : 'neutral'),
      timeLabel(session.createdAt), timeLabel(session.expiresAt), timeLabel(session.revokedAt),
      session.status === 'active' ? button('撤销会话', () => deviceAction(context, device, 'revoke-session', session),
        {variant: 'danger', test: 'device-session-revoke'}) : '—',
    ])) : result.events.map(event => row([
      timeLabel(event.serverTimestamp), eventName(event.eventType), roleName(event.actor),
      roleName(event.owner), eventResult(event.result), eventDetails(event),
    ]));
    const headers = sessions ? ['会话 ID', '角色', '状态', '创建时间', '到期时间', '撤销时间', '操作']
      : ['时间', '操作', '操作者', '涉及角色', '结果', '详情'];
    section.replaceChildren(rows.length ? table(headers, rows, sessions ? '设备会话' : '绑定历史')
      : empty(sessions ? '没有可查看的设备会话。' : '没有可查看的绑定历史。'),
    paginate(context, 'devices', offset, result.hasMore, key));
  } catch (error) {
    if (present(context, section)) section.replaceChildren(failed(error, () => {
      section.replaceChildren(loading());
      showDeviceActivity(context, section, device, kind);
    }));
  }
}

async function showDevice(context, id) {
  const {root, request, params, go} = context;
  const main = el('section', {class: 'panel stack', 'data-testid': 'device-detail'});
  const content = el('div', {class: 'stack'}, loading());
  const back = () => {
    const list = new URLSearchParams(params);
    for (const key of ['id', 'sessionOffset', 'historyOffset']) list.delete(key);
    go('devices', Object.fromEntries(list));
  };
  main.append(heading('设备详情', button('返回设备列表', back),
    button('刷新设备信息', () => go('devices', Object.fromEntries(params)), {test: 'device-refresh'})), content);
  root.replaceChildren(main);
  try {
    const {device} = await request(`/devices/${encodeURIComponent(id)}`);
    if (!present(context, content)) return;
    const actionButton = (label, action, disabled = false) => button(label, () => deviceAction(context, device, action),
      {variant: actions[action].danger ? 'danger' : 'primary', test: `device-${action}`, disabled});
    const controls = device.state === 'bound' ? [actionButton('改绑角色', 'rebind'), actionButton('授权重设应用锁', 'reset-lock')]
      : [actionButton(device.state === 'revoked' ? '重新授权并绑定' : '绑定设备', 'bind', !device.pairingValid)];
    if (device.state === 'bound' && device.location?.supported && !device.location.primary) {
      controls.push(actionButton('设为位置主设备', 'location-primary'));
    }
    if (device.state !== 'revoked') controls.push(actionButton('撤销设备授权', 'revoke'));
    content.replaceChildren(el('div', {class: 'toolbar'}, el('h3', {}, device.deviceName ?? device.deviceModel ?? '未命名设备'), deviceBadge(device.state)),
      description([['注册编号', device.registrationNumber], ['当前角色', device.role ? roleName(device.role) : '未绑定'],
        ['设备型号', recorded(device.deviceModel)], ['Android 版本', recorded(device.androidVersion)], ['App 版本', recorded(device.appVersion)],
        ['首次登记', timeLabel(device.registeredAt)], ['最近活动', timeLabel(device.lastActiveAt)], ['最近绑定', timeLabel(device.boundAt)],
        ['配对码状态', pairingLabel(device)], ['公钥指纹', device.publicKeySha256], ['安装 ID', device.installationId],
        ['设备 ID', recorded(device.deviceId)], ['绑定代次', String(device.bindingGeneration)],
        ...(device.location ? [['位置主设备', locationBadge(device)],
          ['最后定位更新时间', timeLabel(device.location.lastUpdatedAt)]] : [])]),
      ...(device.state !== 'bound' && !device.pairingValid ? [el('p', {class: 'muted'}, '请让手机获取新配对码，再刷新设备信息。')] : []),
      el('div', {class: 'toolbar'}, ...controls));
    const sessions = el('div', {class: 'stack', 'data-testid': 'device-sessions'}, loading());
    const history = el('div', {class: 'stack', 'data-testid': 'device-binding-history'}, loading());
    root.append(el('section', {class: 'panel stack'}, heading('设备会话'), sessions),
      el('section', {class: 'panel stack'}, heading('绑定历史'), history));
    await Promise.all([showDeviceActivity(context, sessions, device, 'sessions'), showDeviceActivity(context, history, device, 'history')]);
  } catch (error) {
    if (present(context, content)) content.replaceChildren(failed(error, () => showDevice(context, id)));
  }
}

export async function renderDevices(context) {
  const id = context.params.get('id');
  if (id) await showDevice(context, id);
  else await showDevices(context);
}

function dateFields(params) {
  return [['开始日期', el('input', {type: 'date', name: 'from', value: params.get('from') ?? ''})],
    ['结束日期', el('input', {type: 'date', name: 'to', value: params.get('to') ?? ''})]];
}

function auditRole(params, includeAdmin = false) {
  const roles = [['', '全部角色'], ...memberOptions()];
  if (includeAdmin) roles.push(['admin', '管理员']);
  return selectField('role', roles, params.get('role') ?? '');
}

export async function renderSecurity(context) {
  const {root, request, params, go} = context;
  const keys = ['role', 'deviceId', 'from', 'to', 'eventType', 'result'];
  const offset = pageOffset(params);
  const events = el('div', {class: 'stack', 'data-testid': 'security-events'}, loading());
  const eventType = params.get('eventType') ?? '';
  const types = Object.entries(eventNames);
  if (eventType && !Object.hasOwn(eventNames, eventType)) types.push([eventType, eventType]);
  const filters = filterForm(context, 'security', [
    ['角色', auditRole(params, true)], ['设备 ID', el('input', {name: 'deviceId', value: params.get('deviceId') ?? '', maxlength: '80'})],
    ...dateFields(params), ['事件类型', selectField('eventType', [['', '全部事件'], ...types], eventType)],
    ['结果', selectField('result', [['', '全部结果'], ['success', '成功'], ['failure', '失败']], params.get('result') ?? '')],
  ], 'security-filters');
  root.replaceChildren(el('section', {class: 'panel stack'}, heading('安全事件'), filters, events));
  try {
    const result = await request(`/security-events?${query(params, keys, offset)}`);
    if (!present(context, events)) return;
    const rows = result.events.map(event => row([
      timeLabel(event.serverTimestamp), eventName(event.eventType), roleName(event.actor), roleName(event.owner),
      eventResult(event.result),
      event.installationId ? button('查看设备', () => go('devices', {id: event.installationId})) : recorded(event.deviceId),
      eventDetails(event),
    ], {'data-event-id': event.eventId}));
    events.replaceChildren(rows.length ? table(['时间', '事件', '操作者', '涉及角色', '结果', '设备', '详情'], rows, '安全日志')
      : empty('没有符合条件的安全事件。'), paginate(context, 'security', offset, result.hasMore));
  } catch (error) {
    if (present(context, events)) events.replaceChildren(failed(error, () => renderSecurity(context)));
  }
}

function deletionLabel(event) {
  if (event.state === 'deleted' && event.targetType === 'entry') return '在回收站';
  return deletionStates[event.state] ?? event.state;
}

function photoDeletionContents(data,eventId){
  const {event,snapshot,parentPhoto}=data;
  const previewUrl=`/api/admin/v1/deletions/photo-comments/${encodeURIComponent(eventId)}/photo-preview`;
  const unavailable=el('p',{class:'muted'},'照片预览不可用。');
  let preview=null;
  if(parentPhoto?.previewUrl===previewUrl){
    preview=el('img',{src:previewUrl,alt:'所属纪念册照片',width:160,'data-testid':'deleted-photo-preview'});
    unavailable.hidden=true;
    preview.addEventListener('error',()=>{preview.hidden=true;unavailable.hidden=false;},{once:true});
  }
  return [
    description([
      ['留言作者',roleName(event.owner)],['删除操作者',roleName(event.actor)],
      ['原留言时间',timeLabel(data.originalCreatedAt)],['删除时间',timeLabel(event.serverTimestamp)],
      ['删除类型',eventName(event.eventType)],['删除原因',recorded(data.reason??data.reasonCode)],
      ['留言 ID',event.targetId],['照片 ID',recorded(parentPhoto?.id)],
      ['审计事件 ID',event.eventId],['操作 ID',recorded(event.operationId)],
      ['删除前修订',recorded(snapshot?.revision)],['历史版本 ID',recorded(snapshot?.versionId)],
    ]),
    el('h3',{},'删除前留言'),
    snapshot?el('p',{class:'record-body','data-testid':'photo-comment-deleted-body'},snapshot.content):
      el('p',{class:'notice','data-testid':'photo-comment-missing-body'},'该历史删除记录未保留正文。'),
    preview,unavailable,
  ];
}

function openPhotoDeletion(context,event,control){
  const body=el('div',{class:'stack','aria-live':'polite'},loading());
  const dialog=el('dialog',{class:'modal','aria-labelledby':'photo-deletion-title','data-testid':'photo-comment-deletion-dialog'},
    el('section',{class:'stack'},el('h2',{id:'photo-deletion-title'},'照片留言删除详情'),body,
      button('关闭',()=>dialog.close())));
  dialog.addEventListener('close',()=>{
    dialog.remove();
    if(present(context,control))control.focus({preventScroll:true});
  },{once:true});
  context.root.append(dialog);
  dialog.showModal();
  const read=async()=>{
    body.replaceChildren(loading());
    try{
      const data=await context.request(`/deletions/photo-comments/${encodeURIComponent(event.eventId)}`);
      if(present(context,dialog)&&dialog.open)body.replaceChildren(...photoDeletionContents(data,event.eventId));
    }catch(error){
      if(present(context,dialog)&&dialog.open)body.replaceChildren(failed(error,read));
    }
  };
  void read();
}

export async function renderDeletions(context) {
  const {root, request, params, go} = context;
  const keys = ['role', 'from', 'to', 'type', 'state'];
  const current=Object.fromEntries(keys.flatMap(key=>params.get(key)?[[key,params.get(key)]]:[]));
  const cursor=params.get('cursor'),search=new URLSearchParams({...current,limit:String(pageSize)});
  if(cursor)search.set('cursor',cursor);
  const events = el('div', {class: 'stack', 'data-testid': 'deletion-events'}, loading());
  const filters = filterForm(context, 'deletions', [
    ['所属角色', auditRole(params)], ...dateFields(params),
    ['业务类型', selectField('type', [['', '全部类型'], ...Object.entries(deletionTypes)], params.get('type') ?? '')],
    ['删除状态', selectField('state', [['', '全部状态'], ...Object.entries(deletionStates)], params.get('state') ?? '')],
  ], 'deletion-filters');
  root.replaceChildren(el('section', {class: 'panel stack'}, heading('删除记录'), filters, events));
  try {
    const result = await request(`/deletions?${search}`);
    if (!present(context, events)) return;
    const rows = result.events.map(event => row([
      timeLabel(event.serverTimestamp),
      el('div', {}, el('strong', {}, deletionTypes[event.targetType] ?? event.targetType),
        el('div', {class: 'muted'}, event.summary??event.targetId)),
      roleName(event.owner), roleName(event.actor),
      badge(deletionLabel(event), {deleted: 'warning', purged: 'danger', restored: 'success'}[event.state]),
      event.recoverable ? '可恢复' : '—', deletionSources[event.source] ?? event.source,
      el('div', {class: 'stack'},
        event.targetType==='album_comment'?
          button('查看删除前留言',click=>openPhotoDeletion(context,event,click.currentTarget),{test:'deletion-open-photo-comment'}):
        event.targetType==='monthly_memory_event' ? null :
          button('查看记录', () => go('history', {recordType: event.targetType, recordId: event.targetId}), {test: 'deletion-open-record'}),
        details('审计详情', [['事件 ID', event.eventId], ['记录 ID', event.targetId], ['操作 ID', recorded(event.operationId)],
          ['恢复时间', timeLabel(event.restoredAt)], ['恢复操作者', roleName(event.restoredBy)]])),
    ], {'data-event-id': event.eventId}));
    const paging=el('nav',{class:'toolbar','aria-label':'删除记录分页'},
      cursor?button('返回第一页',()=>go('deletions',current)):null,
      result.nextCursor?button('下一页',()=>go('deletions',{...current,cursor:result.nextCursor})):null);
    events.replaceChildren(...(result.historyGap ? [el('p', {class: 'notice'}, '旧版审计存在缺口。可核实的信息来自已保存的回收站记录或删除标记。')] : []),
      rows.length ? table(['删除或恢复时间', '记录', '原作者', '操作者', '状态', '恢复', '证据来源', '详情'], rows, '删除审计')
        : empty('没有符合条件的删除记录。'),paging);
  } catch (error) {
    if (present(context, events)) events.replaceChildren(error?.code==='INVALID_CURSOR'?
      el('div',{class:'notice error'},errorText(error),button('返回第一页',()=>go('deletions',current))):
      failed(error, () => renderDeletions(context)));
  }
}
