// Only supported for the exact template produced by prepare.sh (UTF-16 AXML, no styles).
export function customizeManifest(manifest,{applicationId='example.offlineweb',label='Offline Web'}={}){
 if(typeof applicationId!=='string'||applicationId.length>128||!/^([A-Za-z][A-Za-z0-9_]*\.)+[A-Za-z][A-Za-z0-9_]*$/.test(applicationId))throw Error('Invalid applicationId');
 if(typeof label!=='string'||label.length<1||label.length>80||/[\x00-\x1f\x7f]/.test(label))throw Error('Invalid label');
 const m=Buffer.from(manifest),start=8;
 if(m.readUInt16LE(0)!==3||m.readUInt16LE(2)!==8||m.readUInt32LE(4)!==m.length||m.readUInt16LE(start)!==1)throw Error('Invalid template AXML');
 const header=m.readUInt16LE(start+2),size=m.readUInt32LE(start+4),count=m.readUInt32LE(start+8),data=m.readUInt32LE(start+20);
 if(header!==28||m.readUInt32LE(start+12)||m.readUInt32LE(start+16)||m.readUInt32LE(start+24)||data!==header+count*4||start+size>m.length||count>1024)throw Error('Unsupported template string pool');
 const strings=[],offsets=Buffer.alloc(count*4);let offset=0,appFound=0,labelFound=0,activityFound=0;
 for(let i=0;i<count;i++){
  const p=start+data+m.readUInt32LE(start+header+4*i),n=m.readUInt16LE(p);
  if(n>0x7fff||p+4+n*2>start+size||m.readUInt16LE(p+2+n*2)!==0)throw Error('Invalid string in template');
  let text=m.toString('utf16le',p+2,p+2+n*2);
  if(text==='example.offlineweb'){text=applicationId;appFound++;}
  else if(text==='Offline Web'){text=label;labelFound++;}
  else if(text==='example.offlineweb.MainActivity')activityFound++;
  const bytes=Buffer.from(text,'utf16le'),entry=Buffer.alloc(bytes.length+4);
  entry.writeUInt16LE(bytes.length/2);bytes.copy(entry,2);offsets.writeUInt32LE(offset,4*i);strings.push(entry);offset+=entry.length;
 }
 if(appFound!==1||labelFound!==1||activityFound!==1)throw Error('Unexpected template application strings');
 const padding=Buffer.alloc((4-(data+offset)%4)%4),poolSize=data+offset+padding.length;
 const head=Buffer.from(m.subarray(0,start+header));head.writeUInt32LE(poolSize,start+4);head.writeUInt32LE(m.length-size+poolSize,4);
 return Buffer.concat([head,offsets,...strings,padding,m.subarray(start+size)]);
}
