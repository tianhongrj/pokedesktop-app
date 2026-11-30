"""Smoke the APK's runtime on Linux ARM64; does not call PokeAPI or require credentials."""
import json, os, secrets, signal, socket, sqlite3, subprocess, sys, tempfile, time, urllib.request, urllib.error, zipfile
from pathlib import Path

stage=Path(sys.argv[1]).resolve(); workspace=Path(tempfile.mkdtemp(prefix='poke-smoke-')); runtime=workspace/'runtime'
with zipfile.ZipFile(stage/'assets/runtime.zip') as archive:
    archive.extractall(runtime)
for file in [runtime/'recovered-main.js', *(runtime/'server').rglob('*.js')]:
    b=file.read_bytes(); file.write_bytes(b.replace(b'/__POKE_RUNTIME__',os.fsencode(runtime)))
share_check='--check-apk-download' in sys.argv[2:]
if share_check:
    # Add a fixture-only route to the extracted copy, never to the staged runtime.
    main=runtime/'recovered-main.js'; script=main.read_text(); marker='ea.route("/api/shares",y3t);'; assert script.count(marker)==1
    main.write_text(script.replace(marker,marker+'''ea.get("/api/smoke-apk-download",async(e)=>{const site=patJoin(process.cwd(),"smoke-site");await patMkdir(site,{recursive:true});await Bun.write(patJoin(site,"index.html"),"<h1>Smoke</h1>");const result=await patBuildTool().execute({site,filename:"smoke.apk",applicationId:"com.poke.downloadtest",label:"下载测试"},{cwd:process.cwd(),requestPermission:async()=>({behavior:"allow"})});return e.json(result);});'''))
state=workspace/'state'; state.mkdir(); (workspace/'cache').mkdir(); (state/'workspace').mkdir()
with socket.socket() as s:
    s.bind(('127.0.0.1',0)); port=s.getsockname()[1]
base=f'http://127.0.0.1:{port}'; token=secrets.token_hex(32)
loader,bun=(stage/'lib/arm64-v8a/libpokeloader.so',stage/'lib/arm64-v8a/libbun.so')
env={'PATH':'/usr/bin:/bin','HOME':str(state),'TMPDIR':str(workspace/'cache'),'SHELL':'/bin/sh','NODE_ENV':'production',
     'POKEDESKTOP_HOME':str(state),'BUN_PTY_LIB':str(runtime/'libpty.so'),'HOST':'127.0.0.1','PORT':str(port),
     'POKEDESKTOP_ANDROID':'1','POKEDESKTOP_NATIVE_HOST':'1','POKEDESKTOP_MANAGER_TOKEN':token,
     'POKE_UNPACKED_RUNTIME':str(runtime),'POKE_LOADER':str(loader),'POKE_BUN':str(bun)}
def request(path, key=None, payload=None):
    headers={'Authorization':'Bearer '+key} if key else {}
    data=None
    if payload is not None:
        headers['Content-Type']='application/json'
        data=json.dumps(payload).encode()
    req=urllib.request.Request(base+path,data=data,headers=headers);
    try:
        with urllib.request.urlopen(req, timeout=2) as res: return res.status,res.read()
    except urllib.error.HTTPError as err: return err.code,err.read()

def start():
    log=open(workspace/'smoke.log','ab',buffering=0)
    cmd=[bun,runtime/'recovered-main.js','--serve']
    if loader.is_file(): cmd=[loader,'--library-path',runtime,*cmd]
    else:
        env.pop('POKE_LOADER',None)
        env.update(POKE_ANDROID_NATIVE='1',ANDROID_ROOT='/system',ANDROID_DATA='/data',SHELL='/system/bin/sh',PATH='/system/bin')
        git=stage/'lib/arm64-v8a/libgit.so'
        if git.is_file():
            bindir=runtime/'bin'; bindir.mkdir(exist_ok=True)
            for command in ('git','git-upload-pack','git-receive-pack','git-upload-archive'):
                link=bindir/command
                if not link.is_symlink():link.symlink_to(git)
            env.update(PATH=str(bindir)+':/system/bin',GIT_EXEC_PATH=str(bindir))
            config=state/'.gitconfig'
            if not config.exists(): config.write_text('[user]\n\tname = Poke Android\n\temail = poke-android@localhost\n')
    child=subprocess.Popen(cmd,cwd=state/'workspace',env=env,stdout=log,stderr=log)
    try:
        deadline=time.monotonic()+120
        while time.monotonic()<deadline:
            if child.poll() is not None: raise RuntimeError(f'exit={child.returncode}; {workspace}/smoke.log')
            try:
                status,data=request('/api/system/lifecycle/desktop',token)
                if status==200 and json.loads(data).get('ready'): return child
            except (TimeoutError,urllib.error.URLError): pass
            time.sleep(.35)
        raise RuntimeError(f'not ready; {workspace}/smoke.log')
    except BaseException:
        if child.poll() is None: child.kill(); child.wait()
        raise
    finally: log.close()

def stop(child):
    child.send_signal(signal.SIGTERM)
    try: child.wait(timeout=12)
    except subprocess.TimeoutExpired: child.kill(); child.wait()

p=start()
try:
    code,d=request('/api/health'); health=json.loads(d); assert code==200 and health['commit']=='268adf177' and health['nativeHost'] and not health['selfUpdateSupported']
    assert request('/api/system/lifecycle/desktop')[0]==401
    assert request('/api/system/lifecycle/android-media')[0]==401
    assert json.loads(request('/api/system/lifecycle/android-media',token)[1])=={'pending':[]}
    assert request('/')[0]==200 and b'index-Dwd7h7zz.js' in request('/')[1]
    assert request('/assets/index-Dwd7h7zz.js')[0]==200 and len(request('/assets/index-Dwd7h7zz.js')[1])>100000
    if not loader.is_file():
        assert b'data-poke-android' in request('/')[1]
        css_status,css=request('/assets/index-CzeTKNrM.css'); assert css_status==200 and b'flex-wrap: wrap' in css
    if (stage/'lib/arm64-v8a/libgit.so').is_file():
        assert health['gitAvailable'],health
        gitdir=state/'workspace'/'git-check'; gitdir.mkdir()
        def git(*args): return subprocess.check_output([runtime/'bin/git',*args],cwd=gitdir,env=env,text=True)
        git('init','-b','main'); (gitdir/'demo.txt').write_text('Poke Git\n');git('add','demo.txt');git('-c','user.name=Poke Smoke','-c','user.email=local@invalid','commit','-m','test workspace')
        git('worktree','add','-b','poke-check',str(state/'workspace'/'peer'));assert 'demo.txt' in git('ls-files') and git('status','--porcelain')==''
        print('Original backend detects APK Git; local init, commit, status and worktree verified')
    if share_check:
        code, raw=request('/api/smoke-apk-download'); result=json.loads(raw)
        assert code==200 and not result.get('isError'),result
        link=result['metadata']['downloadUrl']; assert f'[下载 smoke.apk]({link})' in result['output']
        with urllib.request.urlopen(base+link,timeout=5) as response:
            assert response.status==200 and response.headers['Content-Disposition'].startswith('attachment;')
            assert 'smoke.apk' in response.headers['Content-Disposition']
            apk=response.read(); assert int(response.headers['Content-Length'])==len(apk)
        downloaded=workspace/'downloaded.apk'; downloaded.write_bytes(apk)
        subprocess.run(['apksigner','verify',downloaded],check=True)
        print('APK tool built and automatically published a Markdown link and file card metadata; downloaded attachment signature verified',flush=True)
    assert request('/api/auth/status')[0]==200
    assert request('/api/narrators')[0]==401 and request('/api/terminals')[0]==401
    with sqlite3.connect(state/'pokedesktop.db') as db:
        assert db.execute('pragma quick_check').fetchone()==('ok',)
        found={n for n, in db.execute('select name from sqlite_master where type=\'table\'')}
        assert {'narrators','narrator_messages','users','terminals'}<=found
        assert len(found)>=160
    print('Native host credential, original UI, authentication boundaries and SQLite schema verified')
    # Seed only the isolated, freshly migrated test database; production auth code is not modified.
    import hashlib, base64
    fixture='pds_'+secrets.token_urlsafe(32); now=int(time.time())
    digest=base64.urlsafe_b64encode(hashlib.sha256(fixture.encode()).digest()).decode().rstrip('=')
    with sqlite3.connect(state/'pokedesktop.db') as db:
        db.execute('INSERT INTO users(id,username,password_hash,role,created_at) VALUES(?,?,?,?,?)',('smoke-user','smoke-user','invalid-hash','user','2026-01-01T00:00:00Z'))
        db.execute('INSERT INTO auth_sessions(id,user_id,token_hash,session_start,created_at,expires_at) VALUES(?,?,?,?,?,?)',('smoke-session','smoke-user',digest,now,now,now+600))
    stop(p)
    subprocess.run(['node',Path(__file__).with_name('fixture.mjs'),state],check=True)
    p=start()
    mixed=state/'workspace'/'MixedCase'; mixed.mkdir()
    cases=[('/api/narrators',{}),('/api/narrators',{'title':'Android smoke','cwd':str(mixed)}),('/api/narrators/quick-chat',{})]
    created=[]
    for endpoint,body in cases:
        code,data=request(endpoint,fixture,body)
        assert code==201, (endpoint,code,data,workspace/'smoke.log')
        created.append(json.loads(data)['id'])
    assert json.loads(request('/api/narrators/'+created[1],fixture)[1])['cwd']==str(mixed)
    print('Authenticated default, explicit case-sensitive path and quick-chat creation: HTTP 201')
finally: stop(p)
p=start()
try:
    assert json.loads(request('/api/health')[1])['database']['backend']=='sqlite'
    for id in created:
        code,body=request('/api/narrators/'+id,fixture)
        assert code==200 and json.loads(body)['id']==id,(code,body)
    print('Original backend restarts and retrieves all three authenticated conversations')
finally: stop(p)
print('Logs:', workspace/'smoke.log')
