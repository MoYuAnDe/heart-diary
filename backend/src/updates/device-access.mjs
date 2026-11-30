import {createHash, randomBytes} from 'node:crypto';
import {fail} from '../auth/authorize.mjs';

const minute = 60_000;
const ticketFields = ['deviceId','sessionId','sessionGeneration','datasetEpoch','authGeneration'];

export function sameUpdateDevice(left, right) {
  return ticketFields.every(key => left[key] === right[key]);
}

export function androidUpdateAccess(clock, log = record => console.info(JSON.stringify(record))) {
  const tickets = new Map();
  const rates = new Map();

  function audit(action, status, device, reason, version) {
    const deviceRef = device && createHash('sha256').update(device.deviceId).digest('hex').slice(0,16);
    log({event:'android_update',action,status,deviceRef,reason,version,at:new Date(clock()).toISOString()});
  }

  function limit(device, action) {
    const now = clock();
    for (const [id, rate] of rates) if (rate.until <= now) rates.delete(id);
    const rate = rates.get(device.deviceId) ?? {until:now+minute,issue:0,total:0};
    if (rate.total >= 60 || action === 'issue' && rate.issue >= 12 || rates.size >= 512 && !rates.has(device.deviceId)) {
      fail(429,'APK_UPDATE_RATE_LIMIT');
    }
    rate.total++;
    if (action === 'issue') rate.issue++;
    rates.set(device.deviceId,rate);
  }

  function issue(device, version) {
    const now = clock();
    for (const [id, record] of tickets) if (record.expiresAt <= now) tickets.delete(id);
    if (tickets.size >= 512) fail(429,'APK_UPDATE_RATE_LIMIT');
    const ticket = randomBytes(32).toString('hex');
    const expiresAt = now + minute;
    tickets.set(ticket,{device,version,expiresAt});
    return {ticket,expiresAt};
  }

  function consume(ticket, device, version) {
    const record = typeof ticket === 'string' && /^[0-9a-f]{64}$/.test(ticket) && tickets.get(ticket);
    if (!record || record.version !== version || record.expiresAt <= clock() || !sameUpdateDevice(record.device,device)) {
      fail(403,'APK_DOWNLOAD_TICKET_INVALID');
    }
    tickets.delete(ticket);
  }

  return {audit,limit,issue,consume};
}
