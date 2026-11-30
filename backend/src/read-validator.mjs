import {createHash} from 'node:crypto';

// Called only after the route has authenticated and produced the authorized representation.
export function sendReadableJson(req,res,body){
 sendReadableJsonBytes(req,res,JSON.stringify(body));
}
export function sendReadableJsonBytes(req,res,bytes){
 const etag='"'+createHash('sha256').update(bytes).digest('hex')+'"';
 const headers={'content-type':'application/json','cache-control':'private, no-store',etag};
 if(req.headers['if-none-match']===etag){res.writeHead(304,headers);res.end();return}
 res.writeHead(200,headers);res.end(bytes);
}
