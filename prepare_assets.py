"""Build relocatable original-agent assets from the separately recovered Windows bundle.
Usage: python3 prepare_assets.py RECOVERED_ZIP BUN_TGZ WS_TGZ BUN_PTY_TGZ OUT_STAGE
Run on Ubuntu ARM64 with the matching glibc and compiler runtime packages installed.
"""
import base64, hashlib, shutil, subprocess, sys, tarfile, tempfile, zipfile
from pathlib import Path
archive,bun,ws,pty,stage=map(lambda p: Path(p).resolve(),sys.argv[1:6])
native=stage/'lib/arm64-v8a'; native.mkdir(parents=True,exist_ok=True)
(stage/'assets').mkdir(parents=True,exist_ok=True)
libs=Path('/lib/aarch64-linux-gnu')
with tempfile.TemporaryDirectory(prefix='poke-stage-') as tmp:
    root=Path(tmp)
    subprocess.run([sys.executable, str(Path(__file__).with_name('patch_bundle.py')), str(archive),str(root),'--relocatable'],check=True)
    is_zip = zipfile.is_zipfile(bun)
    android = is_zip or '--android-npm' in sys.argv[6:]
    if android and (native/'libpokeloader.so').exists(): raise ValueError('Use a fresh stage for Android native runtime')
    if is_zip:
        with bun.open('rb') as f:
            if hashlib.file_digest(f,'sha256').hexdigest()!='e8848b6c67769ef1dcf932c1aabafbeaefdea0dd98f715e9455424998242deda': raise ValueError('Unexpected Android Bun SHA256')
        with zipfile.ZipFile(bun) as z:
            runtimes=[n for n in z.namelist() if n.rsplit('/',1)[-1]=='bun' and not n.endswith('/')]
            if len(runtimes)!=1: raise ValueError('Unexpected Android Bun archive')
            with z.open(runtimes[0]) as src,(native/'libbun.so').open('wb') as dst: shutil.copyfileobj(src,dst)
    else:
        if android:
            with bun.open('rb') as f:
                integrity=base64.b64encode(hashlib.file_digest(f,'sha512').digest()).decode()
            if integrity!='KCsYD+HHawd6xht4BOffTnLZXNf+xzq8l52MsIF2yRtIfUvGTCumdnJPXxuo969iXukb7cWtz+WMkpYlKMG+sg==': raise ValueError('Unexpected Android Bun npm integrity')
        with tarfile.open(bun) as tar:
            with tar.extractfile('package/bin/bun') as src,(native/'libbun.so').open('wb') as dst: shutil.copyfileobj(src,dst)
    (native/'libbun.so').chmod(0o755)
    with tarfile.open(ws) as tar:
        for member in tar.getmembers():
            if not member.isfile() or not member.name.startswith('package/'): continue
            output=root/'node_modules/ws'/member.name.removeprefix('package/')
            if not output.resolve().is_relative_to(root/'node_modules/ws'): raise ValueError(member.name)
            output.parent.mkdir(parents=True,exist_ok=True)
            with tar.extractfile(member) as src,output.open('wb') as dst: shutil.copyfileobj(src,dst)
    if not android:
        with tarfile.open(pty) as tar:
            with tar.extractfile('package/rust-pty/target/release/librust_pty_arm64.so') as src,(root/'libpty.so').open('wb') as dst: shutil.copyfileobj(src,dst)
            with tar.extractfile('package/LICENSE') as src,(root/'bun-pty-LICENSE').open('wb') as dst: shutil.copyfileobj(src,dst)
        shutil.copyfile(libs/'ld-linux-aarch64.so.1', native/'libpokeloader.so')
        for name in ('ld-linux-aarch64.so.1','libc.so.6','libm.so.6','libpthread.so.0','libdl.so.2','libutil.so.1','libgcc_s.so.1','libstdc++.so.6','libresolv.so.2'):
            shutil.copyfile(libs/name,root/name)
    if android:
        git_input=next((Path(a.split('=',1)[1]).resolve() for a in sys.argv[6:] if a.startswith('--git-bin=')),None)
        if git_input:
            if not git_input.is_file(): raise ValueError('Missing Android Git binary')
            shutil.copyfile(git_input,native/'libgit.so')
            (native/'libgit.so').chmod(0o755)
        front=root/'dist/frontend'
        index=front/'index.html'
        text=index.read_text()
        if text.lower().count('</head>')!=1: raise ValueError('Unexpected original frontend HTML')
        import re
        text=re.sub(r'<html\b', '<html data-poke-android', text, count=1, flags=re.I)
        if not 'assets/index-CzeTKNrM.css' in text: raise ValueError('Unexpected frontend stylesheet')
        text=text.replace('<script id="vite-plugin-pwa:register-sw" src="./registerSW.js"></script>','')
        text=text.replace('assets/index-CzeTKNrM.css','assets/index-CzeTKNrM.css?pokeAndroid=6')
        index.write_text(text)
        builder=Path(__file__).with_name('web-apk-builder')
        for rel in ('build.mjs','identity.mjs','manifest.mjs','template/AndroidManifest.xml','template/classes.dex'):
            dest=root/'web-apk-builder'/rel;dest.parent.mkdir(parents=True,exist_ok=True)
            shutil.copyfile(builder/rel,dest)
        css=front/'assets/index-CzeTKNrM.css'
        css.write_bytes(css.read_bytes()+b'\n'+Path(__file__).with_name('android-responsive.css').read_bytes())
        panels=list((front/'assets').glob('NarratorPanel-*.js'))
        if len(panels)!=1: raise ValueError('Unexpected narrator panel bundle')
        text=panels[0].read_text()
        old='(0,Q.jsx)(T,{style:{minWidth:0,width:`100%`},...a?{}:{hiddenFrom:`sm`}'
        if text.count(old)!=1: raise ValueError('Unexpected mobile tool row')
        panels[0].write_text(text.replace(old,old+',"data-poke-mobile-tool-row":!0'))
        for display in (front/'assets').glob('tool-display-*.js'):
            text=display.read_text()
            text,n=re.subn(r'new Set\(\[`ShareFile`\]\)', 'new Set([`ShareFile`,`AndroidBuildApk`])',text)
            if n: display.write_text(text)
        if not any(b'`ShareFile`,`AndroidBuildApk`' in f.read_bytes() for f in (front/'assets').glob('tool-display-*.js')):
            raise ValueError('Unexpected share tool registration')
    shutil.copyfile('/etc/ssl/certs/ca-certificates.crt',root/'ca-certificates.crt')
    notices=root/'license-notices'; notices.mkdir()
    git_source=next((Path(a.split('=',1)[1]).resolve() for a in sys.argv[6:] if a.startswith('--git-source=')),None)
    if git_source:
        with zipfile.ZipFile(git_source) as z:
            for n in ('COPYING.git','LGPL-2.1.git','NOTICE.ndk','BUILD-NOTES.md'):
                (notices/('git-'+n)).write_bytes(z.read(n))
    (notices/'runtime-sources.txt').write_text('Bun 1.4.3: https://github.com/oven-sh/bun/tree/bun-v1.4.3\n'
        'ws 8.20.0: https://github.com/websockets/ws/tree/8.20.0\n'
        'bun-pty 0.4.11: https://www.npmjs.com/package/bun-pty/v/0.4.11\n'
        'Ubuntu glibc 2.39-0ubuntu8.5: https://launchpad.net/ubuntu/+source/glibc/2.39-0ubuntu8.5\n'
        'Ubuntu gcc-14 14.2.0-4ubuntu2~24.04.1: https://launchpad.net/ubuntu/+source/gcc-14/14.2.0-4ubuntu2~24.04.1\n')
    for pkg in ('libc6','libgcc-s1','libstdc++6'):
        shutil.copyfile('/usr/share/doc/'+pkg+'/copyright',notices/(pkg+'-copyright.txt'))
    with zipfile.ZipFile(archive) as original:
        for name in original.namelist():
            if name.startswith('original-notices/') and not name.endswith('/'):
                target=notices/Path(name).relative_to('original-notices')
                target.parent.mkdir(parents=True,exist_ok=True)
                target.write_bytes(original.read(name))
    # Exclude the Windows-only FFI payload and the watcher binaries of other architectures.
    with zipfile.ZipFile(stage/'assets/runtime.zip','w',zipfile.ZIP_DEFLATED,compresslevel=4) as z:
        for f in sorted(root.rglob('*')):
            if not f.is_file(): continue
            rel=f.relative_to(root).as_posix()
            if rel.endswith('.dll') or (rel.endswith('.node') and not rel.endswith('watcher-linux-arm64-glibc.node')): continue
            z.write(f,rel)
    with zipfile.ZipFile(stage/'assets/runtime.zip') as z:
        assert z.testzip() is None
        print(f'Packaged {len(z.namelist())} runtime resources')
