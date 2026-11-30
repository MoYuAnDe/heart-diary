import {el} from './dom.mjs';
import {memberRoles, roleName} from './member-names.mjs';

const pollMs = 15_000;
const responseTimeoutMs = 8_000;
const formatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone:'Asia/Shanghai', year:'numeric', month:'2-digit', day:'2-digit',
  hour:'2-digit', minute:'2-digit', second:'2-digit', hour12:false,
});
const states = {
  fresh:['正常更新','positive'],
  stale:['最后已知位置','warning'],
  waiting:['等待首次定位','warning'],
  disabled:['本人已关闭共享',''],
  ungranted:['尚未允许管理员查看',''],
  unavailable:['主设备未设置或已撤销','warning'],
};

function row(term, value) {
  return el('div',{},el('dt',{},term),el('dd',{},value));
}

function time(value) {
  return Number.isFinite(value) && Math.abs(value) <= 8.64e15 ? formatter.format(value) : '—';
}

function ageText(milliseconds) {
  const seconds = Math.max(0,Math.floor(milliseconds / 1000));
  if (seconds < 60) return `${seconds} 秒前`;
  if (seconds < 3600) return `${Math.floor(seconds / 60)} 分钟前`;
  return `${Math.floor(seconds / 3600)} 小时前`;
}

function card(role, data, ages, fallback) {
  const {primaryDeviceName,primaryDeviceLastActiveAt,enabled,adminViewAllowed,pointState,lastCapturedAt} = data ?? {};
  const [label,tone] = pointState === 'unavailable' && primaryDeviceName
    ? ['等待设备重新上传','warning'] : states[pointState] ?? [fallback,''];
  const candidate = data?.point;
  const point = adminViewAllowed === true && enabled === true && ['fresh','stale'].includes(pointState) &&
    candidate?.coordinateSystem === 'WGS84' &&
    [candidate.latitude,candidate.longitude,candidate.accuracy,candidate.capturedAt].every(Number.isFinite) &&
    Math.abs(candidate.latitude) <= 90 && Math.abs(candidate.longitude) <= 180
      ? candidate : null;
  const recentActivity = Number.isFinite(primaryDeviceLastActiveAt) && ages.serverTime - primaryDeviceLastActiveAt < 120_000;
  const capturedAt = point?.capturedAt ?? (adminViewAllowed === true && enabled === true ? lastCapturedAt : null);
  const age = Number.isFinite(capturedAt) ? el('span',{'data-location-age':''}) : null;
  if (age) ages.push({node:age,capturedAt});
  return el('section',{class:'panel dashboard-panel','data-location-role':role},
    el('div',{class:'section-heading'},el('h2',{},roleName(role)),
      el('span',{class:`badge ${tone}`,'data-location-state':pointState},label)),
    el('dl',{class:'facts'},
      row('位置主设备',primaryDeviceName || '—'),
      row('本人共享',enabled === true ? '开启' : enabled === false ? '关闭' : '—'),
      row('设备最后活动',time(primaryDeviceLastActiveAt)),
      row('设备状态',recentActivity ? '近期有活动' : primaryDeviceLastActiveAt ? '近期无活动' : '未知'),
      Number.isFinite(capturedAt) ? row('采集时间',el('span',{},time(capturedAt),' · ',age)) : null,
      point && [
        row('纬度 / 经度',el('span',{'data-location-point':''},`${point.latitude.toFixed(6)}, ${point.longitude.toFixed(6)}`)),
        row('精度',`${point.accuracy.toFixed(1)} 米`),
        row('坐标参考系',point.coordinateSystem),
        row('接收时间',time(point.receivedAt)),
        row('地图',el('a',{href:`https://uri.amap.com/marker?position=${point.longitude.toFixed(6)},${point.latitude.toFixed(6)}&coordinate=wgs84`,
          target:'_blank',rel:'noopener noreferrer'},'在高德地图查看此位置')),
      ]));
}

export function renderLocation({root,request,isCurrent,onDispose}) {
  const status = el('p',{class:'muted',role:'status'});
  const cards = el('div',{class:'dashboard-columns'});
  const refresh = el('button',{type:'button',class:'button'},'刷新位置');
  root.replaceChildren(refresh,status,cards);
  let active = null;
  let timer;
  let clock;
  let inFlight;
  let last;

  function show(data, message, fallback) {
    clearInterval(clock);
    status.textContent = message;
    const ages = [];
    ages.serverTime = data?.serverTime;
    cards.replaceChildren(...memberRoles.map(role =>
      card(role,data?.roles?.find(item => item.role === role),ages,fallback)));
    const serverTime = data?.serverTime;
    if (ages.length && Number.isFinite(serverTime)) {
      const received = performance.now();
      const updateAges = () => {
        const now = serverTime + performance.now() - received;
        for (const {node,capturedAt} of ages) node.textContent = ageText(now - capturedAt);
      };
      updateAges();
      clock = setInterval(updateAges,1000);
    }
  }

  async function poll(viewId) {
    const controller = new AbortController();
    inFlight = controller;
    const timeout = setTimeout(() => controller.abort(),responseTimeoutMs);
    const current = () => active === viewId && isCurrent() && document.visibilityState === 'visible';
    try {
      const data = await request('/location/view',{method:'POST',body:{active:true,viewId},signal:controller.signal});
      if (current()) { last = data; show(data,'位置会自动更新。','等待位置状态'); }
    } catch (error) {
      if (current()) {
        if (error.status && error.status < 500) last = null;
        const previous = last && {...last,roles:last.roles.map(role=>role.point?{...role,pointState:'stale'}:role)};
        show(previous,error.status === 426 ? '当前后端尚未启用实时位置。' : '刷新失败，显示上次获取的位置。','位置不可用');
      }
    } finally {
      clearTimeout(timeout);
      if (inFlight === controller) inFlight = null;
      if (current()) timer = setTimeout(() => poll(viewId),pollMs);
    }
  }

  function stop(message = '页面不可见，已暂停查看。') {
    const viewId = active;
    active = null;
    last = null;
    clearTimeout(timer);
    inFlight?.abort();
    inFlight = null;
    show(null,message,'已暂停查看');
    if (viewId) request('/location/view',{method:'POST',body:{active:false,viewId},keepalive:true}).catch(() => {});
  }

  function updateVisibility() {
    if (!isCurrent() || document.visibilityState !== 'visible') {
      stop();
    } else if (!navigator.onLine) {
      stop('网络已断开，暂时无法确认共享状态。');
    } else if (!active) {
      active = crypto.randomUUID();
      show(null,'正在获取位置状态…','正在获取');
      void poll(active);
    }
  }

  const pageHidden = () => stop();
  refresh.addEventListener('click',()=>{
    if (!active || inFlight) return;
    clearTimeout(timer);
    void poll(active);
  });
  document.addEventListener('visibilitychange',updateVisibility);
  window.addEventListener('pagehide',pageHidden);
  window.addEventListener('pageshow',updateVisibility);
  window.addEventListener('offline',updateVisibility);
  window.addEventListener('online',updateVisibility);
  onDispose(() => {
    document.removeEventListener('visibilitychange',updateVisibility);
    window.removeEventListener('pagehide',pageHidden);
    window.removeEventListener('pageshow',updateVisibility);
    window.removeEventListener('offline',updateVisibility);
    window.removeEventListener('online',updateVisibility);
    stop();
  });
  updateVisibility();
}
