import {readFile,mkdtemp,mkdir,writeFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';import {join} from 'node:path';import vm from 'node:vm';import assert from 'node:assert/strict';
const dir=await mkdtemp(join(tmpdir(),'poke-tools-'));
let source=await readFile(new URL('./android_agent_tools.js',import.meta.url),'utf8');
source=source.replace(/^import .*;\n/gm,'');
const {realpath,open,unlink}=await import('node:fs/promises');
const crypto=await import('node:crypto');const path=await import('node:path');
const schema=new Proxy(()=>{}, {get(){return ()=>schema},apply(){return schema}});
const context={patRead:readFile,patMkdir:mkdir,patRealpath:realpath,patOpen:open,patUnlink:unlink,patJoin:join,patResolve:path.resolve,patHash:crypto.createHash,we:x=>x,W:()=>schema,Q:{warn:()=>{}},qft:x=>x,AbortSignal,fetch:async()=>new Response(Uint8Array.of(0,1,2,255)),s2p:()=>{},l2p:async()=>{},URL,process};
vm.createContext(context);vm.runInContext(source,context);
const docs=[];for(let i=0;i<3;i++){const location=join(dir,`plugin-${i}.md`);await writeFile(location,`Usage for plugin ${i}`);docs.push({name:`plugin-${i}`,location,disabled:i===2});}
const loaded=await context.patSkillDocs(docs);const prompt=context.patSkillContext(loaded);assert(prompt.includes('Usage for plugin 0'));assert(prompt.includes('Usage for plugin 1'));assert(!prompt.includes('Usage for plugin 2'));
const tool=context.patDownloadTool(),ctx={cwd:dir,requestPermission:async()=>({behavior:'allow'})};
const result=await tool.execute({url:'https://example.com/file',filename:'file.bin'},ctx);assert(!result.isError,result.output);assert.deepEqual(await readFile(join(dir,'downloads/file.bin')),Buffer.from([0,1,2,255]));
assert((await tool.execute({url:'https://example.com/file',filename:'file.bin'},ctx)).isError);
assert((await tool.execute({url:'https://example.com/file',filename:'../file'},ctx)).isError);
console.log('All enabled plugin docs loaded, disabled skipped; binary download, no-clobber and traversal regression passed');
