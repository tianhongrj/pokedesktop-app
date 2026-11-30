// Hooked at the original local PTY adapter; the original permission and session layers stay in place.
function pokeAndroidPTY(spec){
 const {cmd,cwd,cols,rows,onData}=spec;
 const env=Object.fromEntries(Object.entries(spec.env).filter(([,value])=>value!==undefined));
 const decoder=new TextDecoder();
 let terminal,closed=false,stopping=false;
 const close=()=>{if(closed)return;closed=true;try{const tail=decoder.decode();if(tail)onData(tail)}finally{terminal?.close()}};
 const child=Bun.spawn(cmd,{cwd,env,terminal:{cols,rows,name:'xterm-256color',data(_terminal,bytes){if(!closed){const text=decoder.decode(bytes,{stream:true});if(text)onData(text)}}}});
 terminal=child.terminal;
 const exited=child.exited.finally(close);
 return {pid:child.pid,exited,write(data){if(!closed&&!stopping)terminal.write(data)},resize(c,r){if(!closed&&!stopping)terminal.resize(c,r)},close(){},kill(){if(closed||stopping)return;stopping=true;child.kill();const timer=setTimeout(()=>{if(child.exitCode===null&&child.signalCode===null)child.kill('SIGKILL')},3000);timer.unref();exited.then(()=>clearTimeout(timer),()=>clearTimeout(timer))}};
}
