// Embedded by patch_bundle.py into the original agent module (not a separate chatbot).
const pamSpecs={image:['/v1/images/generations','gpt-image-2'],video:['/v1/videos','seedance-2.0'],sfx:['/v1/music','elevenlabs-sound-effects-v3'],music:['/v1/music','elevenlabs-music']};
const pamPending=new Map();
async function pamConsent(input,signal){
 if(!qE()||!uW()||pamPending.size>=4||signal?.aborted)return false;
 const id=crypto.randomUUID();
 return new Promise(resolve=>{
  const end=allow=>{if(!pamPending.delete(id))return;clearTimeout(timer);signal?.removeEventListener('abort',abort);resolve(allow===true)};
  const abort=()=>end(false),timer=setTimeout(abort,60000);
  pamPending.set(id,{input,end});signal?.addEventListener('abort',abort,{once:true});if(signal?.aborted)abort();
 });
}
function pamAdmin(app){
 const path='/api/system/lifecycle/android-media';
 const valid=e=>qE()&&O3e({peerIp:e.env?.peerIp,authorization:e.req.header('Authorization'),expectedToken:uW()});
 app.get(path,e=>{e.header('Cache-Control','no-store');if(!valid(e))return e.json({error:'Unauthorized'},401);return e.json({pending:[...pamPending].map(([id,x])=>({id,...x.input}))});});
 app.post(path,async e=>{e.header('Cache-Control','no-store');if(!valid(e))return e.json({error:'Unauthorized'},401);
  let d;try{d=await e.req.json()}catch{return e.json({error:'Invalid decision'},400)};
  if(typeof d?.id!=='string'||typeof d.approve!=='boolean')return e.json({error:'Invalid decision'},400);
  const row=pamPending.get(d.id);if(!row)return e.json({error:'Expired'},409);row.end(d.approve);return e.json({ok:true});
 });
}
async function pamRequest(path,key,group,body,signal){
 const r=await fetch('https://www.poke2api.com'+path,{redirect:'error',method:body?'POST':'GET',headers:{Authorization:'Bearer '+key,'X-Sub2API-Group-ID':String(group),Accept:'application/json',...(body?{'Content-Type':'application/json'}:{})},body:body?JSON.stringify(body):undefined,signal:AbortSignal.any([AbortSignal.timeout(body?180000:30000),...(signal?[signal]:[])])});
 if(!r.ok){await r.body?.cancel();throw Error('Poke API HTTP '+r.status)}
 if(!r.headers.get('content-type')?.includes('json')){await r.body?.cancel();throw Error('Unexpected Poke API content type')}
 return JSON.parse(await nue(r,24*1024*1024));
}
function pamTool(){
 const p=we({kind:bt(['image','video','sfx','music']),action:bt(['generate','status']),prompt:W().trim().min(1).max(4000).optional(),model:W().trim().min(1).max(128).optional(),groupId:xt().int().positive(),taskId:W().regex(/^[A-Za-z0-9][A-Za-z0-9._~-]{0,159}$/).optional()}).strict();
 return {name:'PokeMedia',description:'Use the signed-in Poke API account to generate images, video, sound effects or music, or query a previously submitted task. Requires an authorized numeric Poke API group ID (ask the user if unknown). Generation may cost money and always requires a separate confirmation in the Android host. Do not retry generation after timeouts. Use the app media panel to download completed video/audio tasks using the task ID and the same account/group.',parameters:p,async execute(raw,ctx){
  const fail=output=>({output,isError:true,title:'Poke Media'}), v=p.safeParse(raw);
  if(!v.success)return fail('Invalid media input. Specify kind, action, and numeric groupId.');
  const x=v.data, session=ctx?.userId?Pg(ctx.userId):DB();
  if(!session?.apiKey||!session?.account?.groups?.some(g=>g.id===x.groupId))return fail('Sign in and select a group available to your Poke API account.');
  const [path,fallback]=pamSpecs[x.kind], model=x.model||fallback, signal=ctx?.signal;
  try {
   if(x.action==='status'){
    if(x.kind==='image'||!x.taskId)return fail('Status requires a video/audio task ID.');
    const result=await pamRequest(path+'/'+x.taskId,session.apiKey,x.groupId,null,signal);
    const status=String(result.status??result.data?.status??'unknown').toLowerCase();
    return {title:'Poke Media status',output:JSON.stringify({taskId:x.taskId,status:/^[a-z_]{1,32}$/.test(status)?status:'unknown',progress:Number.isFinite(+result.progress)?+result.progress:undefined})};
   }
   if(!x.prompt)return fail('Generation requires a prompt.');
   if(!await pamConsent({kind:x.kind,model,groupId:x.groupId,prompt:x.prompt},signal))return fail('Generation declined or confirmation expired. No request was sent.');
   const current=ctx?.userId?Pg(ctx.userId):DB();
   if(signal?.aborted||!current||current.apiKey!==session.apiKey||!current.account?.groups?.some(g=>g.id===x.groupId))return fail('The account changed or the operation was cancelled. No request was sent.');
   const body={model,prompt:x.prompt,...(x.kind==='image'?{n:1,size:'1024x1024',response_format:'b64_json'}:x.kind==='video'?{seconds:5,resolution:'720p',aspect_ratio:'16:9'}:x.kind==='sfx'&&/^elevenlabs-sound-effects-v[23]$/.test(model)?{duration:5}:x.kind==='music'&&model==='elevenlabs-music'?{duration:30}:{})};
   const result=await pamRequest(path,session.apiKey,x.groupId,body,signal);
   if(x.kind!=='image'){
    const id=result.id??result.request_id??result.task_id??result.data?.id;
    if(typeof id!=='string'||!/^[A-Za-z0-9][A-Za-z0-9._~-]{0,159}$/.test(id))return fail('No task ID returned. Check the Poke account before resubmitting.');
    return {title:'Poke Media submitted',output:JSON.stringify({taskId:id,kind:x.kind,groupId:x.groupId})};
   }
   const b64=result.data?.[0]?.b64_json;
   if(typeof b64!=='string'||b64.length>22*1024*1024)return fail('No inline image was returned. Check the Poke account before retrying.');
   const bytes=Buffer.from(b64,'base64');
   const type=bytes[0]===137&&bytes.subarray(1,4).toString()==='PNG'?'png':bytes[0]===255&&bytes[1]===216?'jpg':bytes.subarray(0,4).toString()==='RIFF'&&bytes.subarray(8,12).toString()==='WEBP'?'webp':null;
   if(!type)return fail('Unknown image format.');
   const folder=Ya('android-media'), file=folder+'/poke-'+crypto.randomUUID()+'.'+type;
   const fs=await import('node:fs/promises');await fs.mkdir(folder,{recursive:true,mode:0o700});await fs.writeFile(file,bytes,{flag:'wx',mode:0o600});
   return {title:'Poke image saved',output:JSON.stringify({file,kind:x.kind,groupId:x.groupId})};
  }catch(error){return fail((/^Poke API HTTP [0-9]+$/.test(error?.message)?error.message:'Poke API request or result handling failed.')+(x.action==='generate'?' Check account usage before resubmitting.':''));}
 }};
}
