// Used only for an isolated container test database; never packaged into the APK.
import {createCipheriv,createHash,randomBytes} from 'node:crypto';
import {readFileSync,writeFileSync} from 'node:fs';
const folder=process.argv[2];const cfg=JSON.parse(readFileSync(folder+'/settings.json','utf8'));
if(typeof cfg.auth?.jwtSecret!=='string'||!cfg.auth.jwtSecret)throw Error('Test config missing encryption key');
const key=createHash('sha256').update('pokedesktop:pokeapi:v1\0'+cfg.auth.jwtSecret).digest();
const iv=randomBytes(12),cipher=createCipheriv('aes-256-gcm',key,iv);
const data=Buffer.concat([cipher.update(JSON.stringify({ownerUserId:'smoke-user',accounts:{'smoke-user':{userId:'smoke-user',apiKey:'nonfunctional-test-fixture',checkedAt:Date.now(),account:{language:'en',groups:[]},models:[]}}}),'utf8'),cipher.final()]);
writeFileSync(folder+'/pokeapi-accounts.json',JSON.stringify({version:1,iv:iv.toString('base64'),tag:cipher.getAuthTag().toString('base64'),data:data.toString('base64')}),{mode:0o600,flag:'wx'});
