import {createPublicKey,createPrivateKey,generateKeyPairSync,sign,X509Certificate} from 'node:crypto';
import {randomBytes} from 'node:crypto';
import {mkdir,readFile,writeFile,rename,unlink,lstat} from 'node:fs/promises';
import {resolve,join} from 'node:path';
const tag=(id,...parts)=>{const b=Buffer.concat(parts);let length=b.length,tail=[];while(length>0){tail.unshift(length&255);length>>>=8;}const size=b.length<128?Buffer.of(b.length):Buffer.of(0x80|tail.length,...tail);return Buffer.concat([Buffer.of(id),size,b]);};
const alg=Buffer.from('300d06092a864886f70d01010b0500','hex'); // sha256WithRSAEncryption
const name=tag(0x30,tag(0x31,tag(0x30,Buffer.from('0603550403','hex'),tag(0x0c,Buffer.from('Offline Web APK')))));
const utc=d=>tag(0x18,Buffer.from(d.toISOString().slice(0,19).replace(/[-:T]/g,'')+'Z'));
function cert(key){
 const spki=createPublicKey(key).export({format:'der',type:'spki'});
 const serial=randomBytes(16);serial[0]=(serial[0]&63)|64;
 const now=Date.now();
 const tbs=tag(0x30,tag(0xa0,Buffer.of(2,1,2)),tag(2,serial),alg,name,tag(0x30,utc(new Date(now-86400000)),utc(new Date(now+86400000*3650))),name,spki);
 const der=tag(0x30,tbs,alg,tag(3,Buffer.of(0),sign('RSA-SHA256',tbs,key)));
 return '-----BEGIN CERTIFICATE-----\n'+der.toString('base64').match(/.{1,64}/g).join('\n')+'\n-----END CERTIFICATE-----\n';
}
async function createOnce(path,contents){
 const temp=path+'.'+randomBytes(12).toString('hex')+'.tmp';
 try{await writeFile(temp,contents,{mode:0o600,flag:'wx'});await rename(temp,path)}
 finally{await unlink(temp).catch(()=>{});}
}
async function readPrivate(path){
 const s=await lstat(path);
 if(!s.isFile()||(s.mode&0o077)!==0||s.size>16384)throw Error('Signing file is not a private regular file');
 return readFile(path);
}
const pendingIdentities=new Map();
export async function ensureSigningIdentity(folder){
 const dir=resolve(folder);
 const pending=pendingIdentities.get(dir);
 if(pending)return pending;
 const operation=loadSigningIdentity(dir);
 pendingIdentities.set(dir,operation);
 try{return await operation}finally{pendingIdentities.delete(dir);}
}
async function loadSigningIdentity(folder){
 const dir=resolve(folder);await mkdir(dir,{recursive:true,mode:0o700});
 const stat=await lstat(dir);if(!stat.isDirectory()||(stat.mode&0o077)!==0)throw Error('Signing directory must be private (0700)');
 const key=join(dir,'private.pem'),certificate=join(dir,'cert.pem');
 let data;try{data=await readPrivate(key)}catch(e){if(e.code!=='ENOENT')throw e;try{await lstat(certificate);throw Error('Signing key is missing; will not replace the existing identity')}catch(c){if(c.code!=='ENOENT')throw c};
 const pair=generateKeyPairSync('rsa',{modulusLength:2048,publicExponent:65537});await createOnce(key,pair.privateKey.export({format:'pem',type:'pkcs8'}));data=await readPrivate(key);}
 const secret=createPrivateKey(data);let pem;try{pem=await readPrivate(certificate)}catch(e){if(e.code!=='ENOENT')throw e;await createOnce(certificate,cert(secret));pem=await readPrivate(certificate);}
 const x=new X509Certificate(pem);if(!x.verify(createPublicKey(secret)))throw Error('Stored certificate and private key do not match');
 return {certificate,key};
}
