import sys, json, re, zipfile
from pathlib import Path
src, root = Path(sys.argv[1]), Path(sys.argv[2]).resolve()
with zipfile.ZipFile(src) as z:
    for row in json.loads(z.read('BUN-INDEX.json')):
        name=row['path']; rel=name.removeprefix('bundle/'); out=root/rel
        if not out.is_relative_to(root): raise ValueError(name)
        out.parent.mkdir(parents=True, exist_ok=True)
        data=z.read(name)
        if rel=='recovered-main.js' or (rel.startswith('server/') and out.suffix=='.js'):
            # Build with a relocation marker; Android expands it to its private data directory.
            marker = '/__POKE_RUNTIME__'
            target = marker if '--relocatable' in sys.argv[3:] else str(root)
            s=data.decode().replace('B:/~BUN/root/',target+'/')
            if rel=='recovered-main.js':
                patches={
                    'var gc=!0,hne=!1,EIe=!1,': 'var gc=!1,hne=!1,EIe=!0,',
                    'A1i({argv:process.argv,platform:"win32",compiled:B0()})': 'A1i({argv:process.argv,platform:process.platform,compiled:B0()})',
                    'zPn(import.meta.dir,"..","dist","frontend","index.html")': 'zPn(import.meta.dir,"dist","frontend","index.html")',
                    'Nyi=import.meta.url.includes("$bunfs/")||import.meta.url.includes("%7EBUN/")': 'Nyi=true',
                    'commit:HEe,platform:"windows",gitAvailable': 'commit:HEe,platform:"linux",gitAvailable',
                    'cPt.host,WPn=cS': '"127.0.0.1",WPn=cS',
                    'openBrowser:Le.server.openBrowser': 'openBrowser:"off"',
                    'D0o=De("'+target+'/task-acvsyed6.txt")': 'D0o=LLc("'+target+'/task-acvsyed6.txt","utf-8")',
                    'pis=De("'+target+'/fork-narrator-xxmxk11w.txt")': 'pis=LLc("'+target+'/fork-narrator-xxmxk11w.txt","utf-8")',
                    'var LWd=!0,NWd=1': 'var LWd=!1,NWd=1',
                    'mTp="/bin/sh"': 'mTp=process.env.SHELL||"/bin/sh"',
                    'function sH(){if(eWt)return eWt;': 'function sH(){if(eWt)return eWt;if(process.platform!=="win32")return eWt={path:process.env.SHELL||"/bin/sh",type:"bash",extraEnv:{},loginWrap:false};',
                    'platform:"win32",selfPid:process.pid': 'platform:process.platform,selfPid:process.pid',
                    'platform:"win32",arch:"x64"},verbose': 'platform:process.platform,arch:process.arch},verbose',
                    'function Vh(e,t,n,r=B0()){if(!r)return[new URL(t,n).href];': 'function Vh(e,t,n,r=B0()){if(!r&&!process.env.POKE_UNPACKED_RUNTIME)return[new URL(t,n).href];',
                    'function s7h(){if(o7h())': 'function s7h(){if(process.env.POKE_UNPACKED_RUNTIME)return process.env.POKE_LOADER?[process.env.POKE_LOADER,"--library-path",process.env.POKE_UNPACKED_RUNTIME,process.env.POKE_BUN,Bun.main,Sat]:[process.env.POKE_BUN,Bun.main,Sat];if(o7h())',
                    'function c4c(){return"win32-x64"}': 'function c4c(){return process.env.POKE_ANDROID_NATIVE?null:"linux-arm64-glibc"}',
                    'var XUr=I(()=>{iGp=rGp();': 'var XUr=I(()=>{if(process.env.POKE_ANDROID_NATIVE)return;iGp=rGp();',
                    'function ZUr(e){let t={};': 'function ZUr(e){if(process.env.POKE_ANDROID_NATIVE){vxe();return pokeAndroidPTY(e)}let t={};',
                    'Yd=Xf(HOe("win32"))': 'Yd=Xf(HOe(process.platform))',
                    'function Zf(e){let t=O3d(YN(e));return t.toLowerCase()}': 'function Zf(e){if(process.platform!=="win32")return j3d(e);let t=O3d(YN(e));return t.toLowerCase()}',
                    'configuredDir:Le.paths.defaultProjectDir,isDirectory:(r)': 'configuredDir:Le.paths.defaultProjectDir||(process.env.POKE_ANDROID_NATIVE?process.cwd():""),isDirectory:(r)',
                    'let m=giu(u),g=[];': 'let m=giu(u).map(M=>Array.isArray(M.content)?{...M,content:M.content.map(B=>B&&typeof B==="object"?{...B}:B)}:{...M}),g=[];',
                    'LU=new Map([["Eval",ais]': 'LU=new Map([["PokeMedia",pamTool()],["Eval",ais]',
                    'Vzp={name:"core",tools(){return[l$r,': 'Vzp={name:"core",tools(){return[patDownloadTool(),patBuildTool(),l$r,',
                    'rpr.set(r.scopeKey,T0o(r.skills))': 'rpr.set(r.scopeKey,await patSkillDocs(r.skills))',
                    'return o.push("</available_skills>"),o.join(`': 'return o.push("</available_skills>"),o.push(patSkillContext(s)),o.join(`',
                    'ea.route("/api/system/lifecycle",Ngi);': 'ea.route("/api/system/lifecycle",Ngi);pamAdmin(ea);',
                    'if(u.pathname==="/api/system/lifecycle/desktop")return ea.fetch(o,{peerIp:l.requestIP(o)?.address});': 'if(u.pathname==="/api/system/lifecycle/desktop"||u.pathname==="/api/system/lifecycle/android-media")return ea.fetch(o,{peerIp:l.requestIP(o)?.address});',
                }
                for old,new in patches.items():
                    if s.count(old)!=1: raise ValueError(old)
                    s=s.replace(old,new,1)
                s='\n'+'\n'.join(Path(__file__).with_name(f).read_text() for f in ('poke_agent_media.js','android_pty.js','android_agent_tools.js'))+'\n'+s
            data=s.encode()
        out.write_bytes(data)
