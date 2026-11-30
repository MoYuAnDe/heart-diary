// Display names never replace the stable role identifiers sent to the API.
export const memberRoles = Object.freeze(['peng', 'ping']);
const fallbackNames = Object.freeze({peng:'成员一', ping:'成员二', admin:'管理员'});
let names = {...fallbackNames};

export function setMemberProfiles(profiles) {
  const next = {...fallbackNames};
  for (const profile of Array.isArray(profiles) ? profiles : []) {
    if (!memberRoles.includes(profile?.role) || typeof profile.name !== 'string') continue;
    const name = profile.name.trim();
    if (name) next[profile.role] = name;
  }
  names = next;
}

export function roleName(role, fallback = '未记录') {
  return Object.hasOwn(names, role) ? names[role] : fallback;
}

export function memberOptions() {
  return memberRoles.map(role => [role, roleName(role)]);
}
