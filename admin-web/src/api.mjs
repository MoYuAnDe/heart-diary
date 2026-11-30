const base = '/api/admin/v1';

const errorMessages = {
  ADMIN_UNAUTHENTICATED: '管理员会话已过期，请重新登录。',
  INVALID_ADMIN_LOGIN: '管理员密码不正确。',
  ADMIN_LOGIN_THROTTLED: '登录尝试过多，请稍后再试。',
  ADMIN_ORIGIN_FORBIDDEN: '此页面的来源无法通过验证。',
  ADMIN_CSRF_INVALID: '会话验证已失效，请刷新页面后重试。',
  FORBIDDEN: '当前会话没有权限执行此操作。',
  NOT_FOUND: '找不到所请求的记录。',
  MAINTENANCE: '服务暂处于维护状态，请稍后重试。',
  SCHEMA_UPGRADE_REQUIRED: '当前服务版本尚未启用管理功能。',
  INVALID_QUERY: '查询条件有误，请检查后重试。',
  INVALID_CURSOR: '分页已失效，请从第一页重新查询。',
  BINDING_CHANGED: '设备绑定状态已经变化，请刷新后重试。',
  DEVICE_PAIRING_EXPIRED: '配对码已过期，请在手机上刷新。',
  DEVICE_PAIRING_INVALID: '配对码不正确，请核对手机上显示的配对码。',
  DEVICE_PAIRING_THROTTLED: '配对尝试过多，请在手机上刷新配对码。',
  REVISION_CONFLICT: '记录已更新，请重新读取后再保存。',
  RESTORE_PREVIEW_EXPIRED: '恢复预览已过期，请重新预览。',
  RESTORE_PREVIEW_INVALID: '恢复预览无法验证，请重新预览。',
  IDEMPOTENCY_MISMATCH: '此操作与已提交的请求不一致，请重新核对。',
  NETWORK_ERROR: '无法连接服务，请检查网络后重试。',
  INVALID_RESPONSE: '服务返回了无法读取的响应，请稍后重试。',
  APK_MANAGEMENT_DISABLED: '当前环境未启用 APK 管理。',
  APK_MANAGEMENT_UNAVAILABLE: 'APK 存储暂不可用，请检查配置。',
  APK_VERIFIER_UNAVAILABLE: '服务端 APK 校验工具暂不可用。',
  APK_SIGNATURE_INVALID: 'APK 签名无效。',
  APK_SIGNER_MISMATCH: 'APK 未使用正式应用签名。',
  APK_METADATA_INVALID: 'APK 包名、版本或安装包格式不符合要求。',
  APK_REVISION_CONFLICT: '版本记录已经变化，请刷新后重新确认。',
  APK_VERSION_CONFLICT: '版本号已存在或未高于已发布版本。',
  APK_BACKEND_UPDATE_REQUIRED: '此版本需要后端配套更新。',
  APK_STATUS_CONFLICT: '当前版本状态不支持此操作。',
  APK_NOT_FOUND: '找不到所选 APK 版本。',
  INVALID_APK_SETTINGS: '请检查更新说明和最低支持版本。',
  REQUEST_TOO_LARGE: '上传文件超过大小限制。',
};

export class AdminApiError extends Error {
  constructor(status, code) {
    super(Object.hasOwn(errorMessages, code) ? errorMessages[code] : '操作未能完成，请稍后重试。');
    this.status = status;
    this.code = code;
  }
}

function apiUrl(path) {
  if (typeof path !== 'string' || !path.startsWith('/') || path.startsWith('//') || path.includes('#')) {
    throw new TypeError('Expected an admin API path');
  }
  const url = new URL(base + path, location.origin);
  if (url.origin !== location.origin || !url.pathname.startsWith(base + '/')) {
    throw new TypeError('Expected a same-origin admin API path');
  }
  return url;
}

function uploadRequest(url,method,headers,binary,signal,onUploadProgress) {
  return new Promise((resolve,reject)=>{
    const xhr=new XMLHttpRequest();
    const fail=()=>reject(new AdminApiError(0,'NETWORK_ERROR'));
    if(signal?.aborted){fail();return;}
    const abort=()=>xhr.abort();
    xhr.upload.addEventListener('progress',event=>onUploadProgress(event.loaded));
    xhr.addEventListener('load',()=>{
      if(xhr.responseURL!==url.href){fail();return;}
      resolve({status:xhr.status,ok:xhr.status>=200&&xhr.status<300,payload:xhr.response});
    });
    for(const event of ['error','abort','timeout'])xhr.addEventListener(event,fail);
    xhr.addEventListener('loadend',()=>signal?.removeEventListener('abort',abort),{once:true});
    xhr.open(method,url.href);
    xhr.responseType='json';
    headers.forEach((value,name)=>xhr.setRequestHeader(name,value));
    xhr.send(binary);
    signal?.addEventListener('abort',abort,{once:true});
  });
}

export function createApi(onSessionExpired) {
  let sessionVersion = 0;
  let csrfToken = null;

  function setSession(session) {
    csrfToken = session?.csrfToken ?? null;
    sessionVersion++;
  }

  async function request(path, {method = 'GET', body, binary, signal, keepalive = false, onUploadProgress} = {}) {
    const url = apiUrl(path);
    const version = sessionVersion;
    const methodName = method.toUpperCase();
    const headers = new Headers({accept: 'application/json'});
    if (body !== undefined && binary !== undefined) throw new TypeError('Choose JSON or binary data');
    if (body !== undefined) headers.set('content-type', 'application/json');
    if (binary !== undefined) headers.set('content-type', 'application/octet-stream');
    if (csrfToken && !['GET', 'HEAD'].includes(methodName) && path !== '/login') {
      headers.set('x-admin-csrf', csrfToken);
    }
    let response,payload;
    try {
      if(binary!==undefined&&onUploadProgress){
        response=await uploadRequest(url,methodName,headers,binary,signal,onUploadProgress);
        payload=response.payload;
      }else{
        response=await fetch(url, {
          method: methodName, headers, body: body === undefined ? binary : JSON.stringify(body),
          credentials: 'same-origin', cache: 'no-store', redirect: 'error', signal, keepalive,
        });
        payload=await response.json().catch(()=>null);
      }
    } catch {
      throw new AdminApiError(0, 'NETWORK_ERROR');
    }
    if (!response.ok) {
      const code = payload?.code ?? 'INVALID_RESPONSE';
      if (response.status === 401 && csrfToken && sessionVersion === version && path !== '/login') {
        onSessionExpired();
      }
      const error = new AdminApiError(response.status, code);
      if (path === '/question-catalog' && code === 'QUESTION_DUPLICATE') error.question = payload?.question;
      throw error;
    }
    if (payload === null || typeof payload !== 'object') throw new AdminApiError(response.status, 'INVALID_RESPONSE');
    return payload;
  }

  return {request, setSession};
}
