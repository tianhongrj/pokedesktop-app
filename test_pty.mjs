import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import vm from 'node:vm';
const create=vm.runInThisContext(readFileSync(new URL('android_pty.js',import.meta.url),'utf8')+'\npokeAndroidPTY');
let output='';
const child=create({cmd:['/system/bin/sh','-c','stty -echo; printf "READY:"; IFS= read -r line; stty size; printf "RESULT:%s" "$line"; exit 7'],cwd:'/tmp',env:{PATH:'/system/bin',TERM:'xterm-256color'},cols:80,rows:24,onData:s=>output+=s});
const guard=setTimeout(()=>{child.kill();console.error('PTY timed out:',output);process.exit(1)},6000);
try {
 while(!output.includes('READY:'))await Bun.sleep(15);
 child.resize(101,29);child.write('Android 你好\n');
 assert.equal(await child.exited,7);assert.match(output,/29 101/);assert.match(output,/RESULT:Android 你好/);
}finally{clearTimeout(guard);child.kill()}
console.log('Android Bun PTY: stdin, UTF-8 stdout, resize and exit status verified');
