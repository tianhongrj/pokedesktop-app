import {mkdir as patMkdir,open as patOpen,unlink as patUnlink,readFile as patRead,realpath as patRealpath} from 'node:fs/promises';
import {resolve as patResolve,join as patJoin} from 'node:path';
import {createHash as patHash} from 'node:crypto';

async function patSkillDocs(skills) {
  const result=[];
  for(const skill of skills.filter(s=>!s.disabled).sort((a,b)=>a.name.localeCompare(b.name))) {
    try {
      const content=await patRead(skill.location,'utf8');
      result.push({...skill,androidUsage:content});
    } catch(error) {Q.warn('Cannot auto-load skill instructions',{name:skill.name,error:String(error)});result.push(skill);}
  }
  return result;
}
function patSkillContext(skills) {
  return '\n<loaded_plugin_instructions>\n'+skills.map(s=>s.androidUsage?`<plugin name="${qft(s.name)}" source="${qft(s.location)}">\n${qft(s.androidUsage)}\n</plugin>`:'').join('\n')+'\n</loaded_plugin_instructions>\n';
}
async function patWorkspace(context) {
  const root=await patRealpath(context.cwd||process.cwd());
  return root;
}
function patDownloadTool(){return {
  name:'DownloadFile',
  description:'Download a public HTTP/HTTPS URL into this conversation workspace. Streams binary files without converting them to text. Returns the local path, size and SHA256. Use ShareFile to give the user a download link for a finished file.',
  parameters:we({url:W().url().max(8000),filename:W().min(1).max(180)}),
  async execute(input,context){
    let output,handle;
    try {
      if(input.filename!==input.filename.replace(/[\\/]/g,'')||input.filename==='.'||input.filename==='..'||input.filename.includes('\0'))throw Error('filename must be a plain filename');
      const root=await patWorkspace(context),folder=patJoin(root,'downloads');await patMkdir(folder,{recursive:true});
      if(await patRealpath(folder)!==folder)throw Error('Download directory must not be a symlink');
      output=patJoin(folder,input.filename);
      const decision=await context.requestPermission('DownloadFile',{url:input.url,path:output},context.currentToolUseId??'DownloadFile');
      if(decision.behavior!=='allow')return {output:'Download permission was declined',isError:true};
      let url=input.url,response;
      for(let hop=0;hop<=5;hop++) {
        const parsed=new URL(url);s2p(parsed);await l2p(parsed.hostname);
        response=await fetch(url,{redirect:'manual',signal:AbortSignal.timeout(120000)});
        if(response.status<300||response.status>=400)break;
        const location=response.headers.get('location');await response.body?.cancel();
        if(!location||hop===5)throw Error('Invalid redirect or too many redirects');url=new URL(location,url).href;
      }
      if(!response.ok)throw Error('Download HTTP '+response.status);
      const limit=256*1024*1024;
      if(Number(response.headers.get('content-length'))>limit){await response.body?.cancel();throw Error('Download exceeds 256 MiB');}
      handle=await patOpen(output,'wx',0o600);
      const digest=patHash('sha256');let size=0;
      try {
        for await(const block of response.body){size+=block.length;if(size>limit)throw Error('Download exceeds 256 MiB');digest.update(block);await handle.writeFile(block);}
      }catch(error){await handle.close();handle=null;await patUnlink(output);throw error;}
      await handle.close();handle=null;
      return {output:JSON.stringify({path:output,bytes:size,sha256:digest.digest('hex')}),metadata:{tool:'DownloadFile',path:output,bytes:size}};
    }catch(error){return {output:String(error),isError:true};}finally{if(handle)await handle.close();}
  }
};}
function patBuildTool(){return {
  name:'AndroidBuildApk',
  description:'Build and sign an Android APK offline from a static HTML/CSS/JS site directory containing index.html. Uses the bundled WebView template and an app-private persistent signing key. This builder handles static web apps. For arbitrary Java/Kotlin/Gradle projects a separate Android SDK/JDK build environment is required. Output can be delivered with ShareFile.',
  parameters:we({site:W().min(1).max(4096),filename:W().min(5).max(180),applicationId:W().min(3).max(160),label:W().min(1).max(80)}),
  async execute(input,context){try {
    if(!/^[A-Za-z0-9_.-]+\.apk$/.test(input.filename))throw Error('filename must end in .apk and contain plain ASCII filename characters');
    const root=await patWorkspace(context),site=await patRealpath(patResolve(root,input.site));
    if(site!==root&&!site.startsWith(root+'/'))throw Error('Site must be inside the conversation workspace');
    const folder=patJoin(root,'build');await patMkdir(folder,{recursive:true});
    if(await patRealpath(folder)!==folder)throw Error('Build directory must not be a symlink');
    const out=patJoin(folder,input.filename);
    const decision=await context.requestPermission('AndroidBuildApk',{site,path:out},context.currentToolUseId??'AndroidBuildApk');
    if(decision.behavior!=='allow')return {output:'Build permission was declined',isError:true};
    const builder=await import('./web-apk-builder/build.mjs');
    const identity=await builder.ensureSigningIdentity(Ya('android-apk-signing'));
    const result=await builder.buildWebApk({site,out,certificate:identity.certificate,key:identity.key,applicationId:input.applicationId,label:input.label});
    const payload={tool:'AndroidBuildApk',path:out};
    try {
      const shared=await DQs.execute({path:out},context);
      if(!shared.isError&&shared.metadata?.downloadUrl){
        const url=shared.metadata.downloadUrl;
        return {output:`APK built successfully. In your final reply include this clickable Markdown link: [下载 ${input.filename}](${url})\n${JSON.stringify(result)}`,title:input.filename,metadata:{...shared.metadata,...payload}};
      }
      return {output:`APK built successfully, but the download link could not be created: ${shared.output}\n${JSON.stringify(result)}`,metadata:payload};
    }catch(error){return {output:`APK built successfully, but the download link could not be created: ${String(error)}\n${JSON.stringify(result)}`,metadata:payload};}
  }catch(error){return {output:String(error),isError:true};}}
};}
