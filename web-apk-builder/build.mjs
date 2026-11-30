// No Android SDK, external executables, network or npm dependencies at runtime.
import {X509Certificate,createHash,createPrivateKey,createPublicKey,sign} from 'node:crypto';
import {mkdir,readdir,lstat,open,readFile,writeFile,rename,unlink} from 'node:fs/promises';
import {resolve,join,dirname,relative,sep} from 'node:path';
import {randomUUID} from 'node:crypto';
import {fileURLToPath} from 'node:url';
import {customizeManifest} from './manifest.mjs';
export {ensureSigningIdentity} from './identity.mjs';
const here=dirname(fileURLToPath(import.meta.url));
const MAX_FILE=8*1024*1024,MAX_TOTAL=32*1024*1024,MAX_FILES=512;
const crcTable=Uint32Array.from({length:256},(_,i)=>{let x=i;for(let j=0;j<8;j++) x=(x&1)?0xedb88320^(x>>>1):x>>>1;return x>>>0});
function crc32(data){let c=0xffffffff;for(const b of data)c=crcTable[(c^b)&255]^(c>>>8);return (c^0xffffffff)>>>0;}
const cat=(...parts)=>Buffer.concat(parts);
function u32(x){const b=Buffer.alloc(4);b.writeUInt32LE(x);return b;}
function u64(x){const b=Buffer.alloc(8);b.writeBigUInt64LE(BigInt(x));return b;}
const len=(x)=>cat(u32(x.length),x);
const sha=(...parts)=>{const h=createHash('sha256');for(const p of parts)h.update(p);return h.digest();};

function zip(entries){
 const chunks=[], records=[];let offset=0;
 for (const [name,data] of entries){
  const n=Buffer.from(name,'ascii'),crc=crc32(data);
  // Stored entries are padded before data for four-byte ZIP alignment.
  const need=(4-(offset+30+n.length)%4)%4;
  const extra=Buffer.alloc(need?need+4:0);
  if(need){extra.writeUInt16LE(0xd935,0);extra.writeUInt16LE(need,2);}
  const local=Buffer.alloc(30);local.writeUInt32LE(0x04034b50,0);local.writeUInt16LE(20,4);local.writeUInt16LE(0x21,12);
  local.writeUInt32LE(crc,14);local.writeUInt32LE(data.length,18);local.writeUInt32LE(data.length,22);local.writeUInt16LE(n.length,26);local.writeUInt16LE(extra.length,28);
  chunks.push(local,n,extra,data);
  const central=Buffer.alloc(46);central.writeUInt32LE(0x02014b50,0);central.writeUInt16LE(20,4);central.writeUInt16LE(20,6);central.writeUInt16LE(0x21,14);
  central.writeUInt32LE(crc,16);central.writeUInt32LE(data.length,20);central.writeUInt32LE(data.length,24);central.writeUInt16LE(n.length,28);central.writeUInt32LE(offset,42);
  records.push(central,n);offset+=local.length+n.length+extra.length+data.length;
 }
 const directory=cat(...records),eocd=Buffer.alloc(22);
 eocd.writeUInt32LE(0x06054b50,0);eocd.writeUInt16LE(entries.length,8);eocd.writeUInt16LE(entries.length,10);
 eocd.writeUInt32LE(directory.length,12);eocd.writeUInt32LE(offset,16);
 return {prefix:cat(...chunks),directory,eocd};
}
export function zipTemplate(manifest,dex){const {prefix,directory,eocd}=zip([['AndroidManifest.xml',manifest],['classes.dex',dex]]);return cat(prefix,directory,eocd);}
function v2({prefix,directory,eocd},certificate,privateKey){
 const cert=new X509Certificate(certificate),key=createPrivateKey(privateKey);
 if(key.asymmetricKeyType!=='rsa'||key.asymmetricKeyDetails.modulusLength<2048)throw Error('Expected an RSA private key of at least 2048 bits');
 const publicKey=createPublicKey(key).export({type:'spki',format:'der'});
 if(!publicKey.equals(cert.publicKey.export({type:'spki',format:'der'})))throw Error('Certificate/private key mismatch');
 const hashes=[];
 for(const s of [prefix,directory,eocd])for(let i=0;i<s.length;i+=1048576){const part=s.subarray(i,i+1048576);hashes.push(sha(Buffer.of(0xa5),u32(part.length),part));}
 const digest=sha(Buffer.of(0x5a),u32(hashes.length),...hashes),algorithm=u32(0x0103);
 const signedData=cat(len(len(cat(algorithm,len(digest)))),len(len(cert.raw)),u32(0));
 const signature=sign('RSA-SHA256',signedData,key);
 const signer=cat(len(signedData),len(len(cat(algorithm,len(signature)))),len(publicKey));
 const pair=cat(u32(0x7109871a),len(len(signer)));
 const entry=cat(u64(pair.length),pair);
 const magic=Buffer.from('APK Sig Block 42'),size=u64(entry.length+8+magic.length);
 const block=cat(size,entry,size,magic),signedEOCD=Buffer.from(eocd);
 signedEOCD.writeUInt32LE(prefix.length+block.length,16);
 return cat(prefix,block,directory,signedEOCD);
}
const allowed=/\.(?:html?|css|m?js|json|png|jpe?g|gif|webp|svg|woff2?|txt)$/i;
function partSafe(p){return p.length<=128&&/^[A-Za-z0-9_][A-Za-z0-9_.-]*$/.test(p);}
async function collect(root){
 const entries=[];let total=0,count=0;
 if(!(await lstat(root)).isDirectory())throw Error('Site must be a real directory');
 async function walk(folder,parts){
  if(parts.length>16)throw Error('Site tree is too deep');
  const found=await readdir(folder);
  for(const name of found.sort()){
   if(++count>MAX_FILES)throw Error('Too many entries');
   const p=join(folder,name),names=[...parts,name],r=names.join('/');
   if(!partSafe(name)||r.length>1000)throw Error(`Unsupported path: ${r}`);
   const stat=await lstat(p);
   if(stat.isDirectory()){await walk(p,names);continue;}
   if(!stat.isFile()||!allowed.test(name))throw Error(`Only static regular files are accepted: ${r}`);
   if(stat.size>MAX_FILE||stat.size+total>MAX_TOTAL)throw Error('Site size exceeds limit');
   // O_NOFOLLOW protects the final component; callers must keep the validated source tree immutable during build.
   const f=await open(p,0x20000);
   let data;
   try {const s=await f.stat();if(!s.isFile()||s.size>MAX_FILE||s.size+total>MAX_TOTAL)throw Error('File changed during read');
        data=Buffer.alloc(s.size);let i=0;while(i<data.length){const {bytesRead}=await f.read(data,i,data.length-i,i);if(!bytesRead)throw Error('File changed during read');i+=bytesRead;}
        if((await f.stat()).size!==s.size)throw Error('File changed during read');
   }finally{await f.close();}
   total+=data.length;entries.push([`assets/site/${r}`,data]);
  }
 }
 await walk(root,[]);
 if(!entries.some(([name])=>name==='assets/site/index.html'))throw Error('Site root must contain index.html');
 return entries;
}
export async function buildWebApk({site,out,certificate,key,applicationId,label}){
 const root=resolve(site),output=resolve(out),rel=relative(root,output);
 if(rel===''||(!rel.startsWith('..'+sep)&&rel!=='..'))throw Error('Output must be outside site tree');
 for(const x of [resolve(certificate),resolve(key)])if(output===x)throw Error('Output cannot replace signing material');
 const files=await collect(root);
 const axml=customizeManifest(await readFile(join(here,'template/AndroidManifest.xml')),{applicationId,label});
 const bytes=v2(zip([['AndroidManifest.xml',axml],['classes.dex',await readFile(join(here,'template/classes.dex'))],...files]),await readFile(certificate),await readFile(key));
 await mkdir(dirname(output),{recursive:true});
 const temp=output+'.'+randomUUID()+'.tmp';
 try {await writeFile(temp,bytes,{mode:0o600,flag:'wx'});await rename(temp,output);}catch(e){await unlink(temp).catch(()=>{});throw e;}
 return {apk:output,bytes:bytes.length,staticFiles:files.length,signature:'APK Signature Scheme v2',sha256:sha(bytes).toString('hex')};
}
if(import.meta.main||(!('main' in import.meta)&&process.argv[1]&&resolve(process.argv[1])===fileURLToPath(import.meta.url))){
 const [site,out,certificate,key,applicationId,label]=process.argv.slice(2);
 if(!site||!out||!certificate||!key||process.argv.length>8){console.error('Usage: bun build.mjs SITE_DIR OUTPUT.apk CERT.pem PRIVATE_KEY.pem [APPLICATION_ID [LABEL]]');process.exit(2);}
 console.log(JSON.stringify(await buildWebApk({site,out,certificate,key,applicationId,label})));
}
