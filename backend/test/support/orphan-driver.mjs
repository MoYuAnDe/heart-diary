import {startLab} from './lab.mjs';
const lab=await startLab({runId:'A02-orphan',faults:true});const state=await(await fetch(lab.baseUrl+'/probe')).json();process.send({pid:state.pid});setInterval(()=>{},1000);
