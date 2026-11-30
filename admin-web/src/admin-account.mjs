import {el} from './dom.mjs';

const passwordErrors = {
  CURRENT_PASSWORD_INVALID: '当前管理员密码不正确。',
  INVALID_SECURITY_REQUEST: '请检查三个密码输入项后重试。',
  INVALID_NEW_PASSWORD: '新密码需为 8–256 个字符。',
  PASSWORD_MISMATCH: '两次输入的新密码不一致。',
  PASSWORD_REUSED: '该密码已在使用，请输入另一个新密码。',
  LOGIN_THROTTLED: '验证尝试过多，请稍后再试。',
};

function passwordField(name, label, autocomplete, minlength) {
  const input = el('input', {id:`admin-password-${name}`, name, type:'password', required:true,
    autocomplete, minlength, maxlength:256});
  return {input, field:el('label', {class:'field', for:input.id}, el('span', {}, label), input)};
}

export function renderAdminAccount({root, request, isCurrent, endSession}) {
  const current = passwordField('currentPassword', '当前管理员密码', 'current-password');
  const next = passwordField('newPassword', '新密码', 'new-password', 8);
  const confirmation = passwordField('confirmPassword', '再次输入新密码', 'new-password', 8);
  const inputs = [current.input, next.input, confirmation.input];
  const submit = el('button', {class:'button primary', type:'submit'}, '保存新密码');
  const feedback = el('div');
  const form = el('form', {id:'admin-password-form', class:'stack', method:'post', 'aria-describedby':'admin-password-help'},
    current.field, next.field, confirmation.field, el('div', {class:'toolbar'}, submit), feedback);
  form.addEventListener('submit', async event => {
    event.preventDefault();
    if (submit.disabled) return;
    const body = Object.fromEntries(inputs.map(input => [input.name, input.value]));
    form.reset();
    for (const input of inputs) input.disabled = true;
    submit.disabled = true;
    submit.textContent = '正在提交…';
    feedback.replaceChildren();
    try {
      await request('/password', {method:'POST', body});
      endSession('管理员密码已修改，请使用新密码登录。');
    } catch (error) {
      if (isCurrent()) {
        const message = Object.hasOwn(passwordErrors, error.code) ? passwordErrors[error.code] : error.message;
        feedback.replaceChildren(el('p', {class:'notice error', role:'alert'}, message));
      }
    } finally {
      for (const input of inputs) input.disabled = false;
      submit.disabled = false;
      submit.textContent = '保存新密码';
      if (isCurrent()) current.input.focus();
    }
  });
  root.replaceChildren(el('section', {class:'panel stack'},
    el('h2', {}, '修改管理员登录密码'),
    el('p', {id:'admin-password-help', class:'muted'}, '新密码需为 8–256 个字符，保留空格和大小写。修改后，所有管理员会话将退出。'),
    form));
}
