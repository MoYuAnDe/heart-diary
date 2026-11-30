import {makeSnapshot} from './snapshot.mjs';
export async function runScheduledBackup(config,hooks){if(config.scheduleMs!==60000)throw Error('EXPERIMENT_TIMER_REQUIRED');const started=Date.now();await new Promise(resolve=>setTimeout(resolve,60000));return {...await makeSnapshot(config,hooks),trigger:'timer',scheduledDelayMs:Date.now()-started}}
