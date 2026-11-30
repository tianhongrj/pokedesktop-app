package com.pokedesktop.mobile;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.*;
import java.util.zip.*;

/** Android host for the recovered Poke Desktop 0.11.0 client and agent. */
public final class AgentActivity extends Activity {
    private static final ExecutorService EXEC=Executors.newSingleThreadExecutor();
    private static final String MARKER="/__POKE_RUNTIME__";
    private static final String RELEASE="0110a8";
    private static final String CONSENT="/api/system/lifecycle/android-media";
    private final android.os.Handler consentHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final ExecutorService consentWorker=Executors.newSingleThreadExecutor();
    private boolean resumed, consentInFlight;
    private android.app.AlertDialog approvalDialog;
    private final Runnable checkConsent=()->pollConsent();
    private static Process agent;
    private LinearLayout frame;
    private TextView status;
    private Button retry;
    private WebView web;
    private String origin;
    private boolean opening;
    private android.webkit.ValueCallback<Uri[]> fileChooser;
    private static final int ATTACH_FILE=90, SAVE_SHARE=91;
    private static final long MAX_SHARE_BYTES=512L*1024*1024;
    private String pendingShare;
    private boolean preparingShare;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        frame=new LinearLayout(this); frame.setOrientation(LinearLayout.VERTICAL); setContentView(frame);
        LinearLayout bar=new LinearLayout(this); frame.addView(bar);
        addButton(bar,"Agent", v->{ if(web!=null) web.loadUrl(origin+"/"); else launch(); });
        addButton(bar,"媒体和缓存", v->startActivity(new Intent(this,MainActivity.class)));
        status=new TextView(this); status.setPadding(20,16,20,12); frame.addView(status);
        retry=addButton(frame,"重试启动",v->launch());
        launch();
    }

    private Button addButton(LinearLayout parent,String label,View.OnClickListener action) {
        Button button=new Button(this); button.setText(label); button.setOnClickListener(action);
        if(parent.getOrientation()==LinearLayout.HORIZONTAL) {
            button.setMinWidth(0);button.setMinimumWidth(0);button.setMaxLines(2);
            parent.addView(button,new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));
        } else parent.addView(button);
        return button;
    }

    private void launch() {
        if(opening) return;
        opening=true; retry.setVisibility(View.GONE); status.setVisibility(View.VISIBLE); status.setText("正在启动 Poke Desktop Agent…\n首次启动会解包运行时并初始化原版数据库，可能需要一两分钟。");
        Context app=getApplicationContext();
        EXEC.execute(()->{
            try {
                String url=startAgent(app);
                runOnUiThread(()->{ if(isDestroyed()) return; opening=false; showUi(url); });
            } catch(Exception e) {
                String reason=e.getMessage();
                runOnUiThread(()->{ if(isDestroyed()) return; opening=false; status.setText("启动失败："+reason); retry.setVisibility(View.VISIBLE); });
            }
        });
    }

    private static String startAgent(Context context) throws Exception {
        File runtime=new File(context.getFilesDir(),"agent-runtime-"+RELEASE);
        File state=new File(context.getFilesDir(),"agent-data");
        File log=new File(state,"android-agent.log");
        String token=context.getSharedPreferences("host",MODE_PRIVATE).getString("manager",null);
        if(token==null) {
            token=java.util.UUID.randomUUID().toString()+java.util.UUID.randomUUID().toString();
            if(!context.getSharedPreferences("host",MODE_PRIVATE).edit().putString("manager",token).commit()) throw new IOException("无法保存本地管理令牌");
        }
        if (!state.isDirectory() && !state.mkdirs()) throw new IOException("无法创建应用数据目录");
        int port=context.getSharedPreferences("host",MODE_PRIVATE).getInt("port",0);
        if(port==0) {
            try (ServerSocket socket=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))) { port=socket.getLocalPort(); }
            if(!context.getSharedPreferences("host",MODE_PRIVATE).edit().putInt("port",port).commit()) throw new IOException("无法保存本地端口");
        }
        String url="http://127.0.0.1:"+port;
        if(agent==null||!agent.isAlive()) {
            File marker=new File(runtime,".complete");
            if(!marker.isFile()) { unpack(context,runtime); if(!marker.createNewFile()) throw new IOException("无法保存解包状态"); }
            File work=new File(state,"workspace"); if(!work.isDirectory()&&!work.mkdirs()) throw new IOException("无法创建 agent 工作区");
            File lib=new File(context.getApplicationInfo().nativeLibraryDir);
            File bun=new File(lib,"libbun.so");
            if(!bun.isFile()) throw new IOException("未找到 Android ARM64 原生 Bun 运行库");
            File gitConfig=new File(state,".gitconfig");
            try { Files.write(gitConfig.toPath(),("[user]\n\tname = Poke Android\n\temail = poke-android@localhost\n").getBytes(StandardCharsets.UTF_8),java.nio.file.StandardOpenOption.CREATE_NEW); }
            catch(java.nio.file.FileAlreadyExistsException ignored) { /* Preserve existing user's Git identity. */ }
            File git=new File(lib,"libgit.so");
            File bin=new File(runtime,"bin");
            if(!git.isFile())throw new IOException("未找到 APK 内的 Android ARM64 Git");
            if(!bin.isDirectory()&&!bin.mkdirs())throw new IOException("无法创建 Git 入口目录");
            for(String command:new String[]{"git","git-upload-pack","git-receive-pack","git-upload-archive"}) {
                java.nio.file.Path gitLink=new File(bin,command).toPath();
                if(java.nio.file.Files.isSymbolicLink(gitLink)&&!java.nio.file.Files.readSymbolicLink(gitLink).equals(git.toPath())) java.nio.file.Files.delete(gitLink);
                if(!java.nio.file.Files.isSymbolicLink(gitLink))java.nio.file.Files.createSymbolicLink(gitLink,git.toPath());
            }
            ProcessBuilder pb=new ProcessBuilder(bun.getPath(),new File(runtime,"recovered-main.js").getPath(),"--serve");
            pb.directory(work); pb.redirectErrorStream(true); pb.redirectOutput(log);
            pb.environment().clear();
            pb.environment().put("HOME",state.getPath()); pb.environment().put("PATH",bin.getPath()+":/system/bin");
            pb.environment().put("GIT_EXEC_PATH",bin.getPath());
            pb.environment().put("TMPDIR",context.getCacheDir().getPath()); pb.environment().put("SHELL","/system/bin/sh");
            pb.environment().put("NODE_ENV","production"); pb.environment().put("POKEDESKTOP_HOME",state.getPath());
            pb.environment().put("POKE_ANDROID_NATIVE","1");
            pb.environment().put("ANDROID_ROOT","/system");
            pb.environment().put("ANDROID_DATA","/data");
            pb.environment().put("SSL_CERT_FILE",new File(runtime,"ca-certificates.crt").getPath());
            pb.environment().put("NODE_EXTRA_CA_CERTS",new File(runtime,"ca-certificates.crt").getPath());
            pb.environment().put("HOST","127.0.0.1"); pb.environment().put("PORT",Integer.toString(port));
            pb.environment().put("POKEDESKTOP_ANDROID","1"); pb.environment().put("POKEDESKTOP_NATIVE_HOST","1");
            pb.environment().put("POKEDESKTOP_MANAGER_TOKEN",token);
            pb.environment().put("POKE_UNPACKED_RUNTIME",runtime.getPath());
            pb.environment().put("POKE_BUN",bun.getPath());
            agent=pb.start();
        }
        for(int i=0;i<220;i++) {
            if(!agent.isAlive()) {
                int code=agent.exitValue();
                throw new IOException("原版后端已退出 ("+code+")。"+(code==159?" Android 运行时返回 SIGSYS。":"")+lastLine(log));
            }
            if(healthy(url,token)) return url;
            Thread.sleep(500);
        }
        throw new IOException("等待原版后端就绪超时。"+lastLine(log));
    }

    private static boolean healthy(String origin,String token) {
        HttpURLConnection conn=null;
        try {
            conn=(HttpURLConnection)new URL(origin+"/api/system/lifecycle/desktop").openConnection(); conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Authorization","Bearer "+token);
            conn.setConnectTimeout(450); conn.setReadTimeout(450);
            if(conn.getResponseCode()!=200) return false;
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=conn.getInputStream()) { PokeApi.copy(in,out,8192); }
            JSONObject json=new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));
            return json.optBoolean("nativeHost")&&json.optBoolean("ready")&&origin.equals(json.optString("origin"));
        } catch(Exception ex) { return false; } finally { if(conn!=null) conn.disconnect(); }
    }

    private static String lastLine(File file) {
        try(RandomAccessFile in=new RandomAccessFile(file,"r")) {
            int size=(int)Math.min(1200,in.length()); byte[] b=new byte[size]; in.seek(in.length()-size); in.readFully(b);
            String[] lines=new String(b,StandardCharsets.UTF_8).split("\n");
            for(int i=lines.length-1;i>=0;i--) if(lines[i].contains("error")||lines[i].contains("Error")||lines[i].contains("permission")) return "\n"+lines[i].substring(0,Math.min(260,lines[i].length()));
        } catch(Exception ignored) {}
        return "";
    }

    private static void unpack(Context context,File runtime) throws Exception {
        if(!runtime.isDirectory()&&!runtime.mkdirs()) throw new IOException("无法创建运行时目录");
        String root=runtime.getCanonicalPath()+File.separator;
        long remaining=320L*1024*1024;
        try(ZipInputStream z=new ZipInputStream(context.getAssets().open("runtime.zip"))) {
            ZipEntry entry; int count=0;
            while((entry=z.getNextEntry())!=null) {
                if(++count>3000) throw new IOException("运行时文件数量异常");
                String name=entry.getName(); File out=new File(runtime,name);
                if(!out.getCanonicalPath().startsWith(root)) throw new IOException("资源路径无效");
                if(!out.getParentFile().isDirectory()&&!out.getParentFile().mkdirs()) throw new IOException("无法创建资源目录");
                if(entry.isDirectory()) continue;
                if((name.startsWith("server/")&&name.endsWith(".js"))||name.equals("recovered-main.js")) {
                    ByteArrayOutputStream raw=new ByteArrayOutputStream();
                    remaining-=PokeApi.copy(z,raw,Math.min(40L*1024*1024,remaining));
                    String content=new String(raw.toByteArray(),StandardCharsets.UTF_8).replace(MARKER,runtime.getPath());
                    try(OutputStream dst=new FileOutputStream(out)) { dst.write(content.getBytes(StandardCharsets.UTF_8)); }
                } else try(OutputStream dst=new FileOutputStream(out)) { remaining-=PokeApi.copy(z,dst,remaining); }
                z.closeEntry();
            }
        }
        if(!new File(runtime,"recovered-main.js").isFile()||!new File(runtime,"dist/frontend/index.html").isFile()) throw new IOException("原 agent 文件不完整");
    }

    private void showUi(String url) {
        origin=url; status.setVisibility(View.GONE);
        if(web==null) {
            web=new WebView(this);
            if(!RELEASE.equals(getSharedPreferences("host",MODE_PRIVATE).getString("webCacheRelease","")))web.clearCache(true);
            web.getSettings().setJavaScriptEnabled(true); web.getSettings().setDomStorageEnabled(true);
            web.getSettings().setAllowFileAccess(false); web.getSettings().setAllowContentAccess(false);
            web.getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            CookieManager.getInstance().setAcceptCookie(true); CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
            web.setWebViewClient(new WebViewClient(){
                public boolean onRenderProcessGone(WebView view,android.webkit.RenderProcessGoneDetail detail) {
                    if(view==web) {
                        web=null;
                        if(fileChooser!=null){fileChooser.onReceiveValue(null);fileChooser=null;}
                        frame.removeView(view);view.destroy();
                        status.setText(detail.didCrash()?"页面渲染进程异常退出。点「重试启动」重新打开页面。":"页面渲染进程被系统回收。点「重试启动」重新打开页面。");
                        status.setVisibility(View.VISIBLE);retry.setVisibility(View.VISIBLE);
                        return true;
                    }
                    return false;
                }
                @Override public void onPageFinished(WebView view,String pageUrl) {
                    if(!RELEASE.equals(getSharedPreferences("host",MODE_PRIVATE).getString("webCacheRelease",""))) {
                        getSharedPreferences("host",MODE_PRIVATE).edit().putString("webCacheRelease",RELEASE).apply();
                        view.evaluateJavascript("(async()=>{if('serviceWorker' in navigator){for(const r of await navigator.serviceWorker.getRegistrations())await r.unregister();}if('caches' in window){for(const k of await caches.keys())await caches.delete(k);}location.reload();})().catch(console.error)",null);
                    }
                }
                public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request) {
                    if(isLocalShare(request.getUrl())) {
                        if(request.isForMainFrame()&&request.hasGesture()&&"GET".equals(request.getMethod()))prepareShare(request.getUrl());
                        return true;
                    }
                    return navigate(request.getUrl(),request.isForMainFrame());
                }
                @Override public boolean shouldOverrideUrlLoading(WebView view,String url){return navigate(Uri.parse(url),true);}
            });
            web.setDownloadListener((downloadUrl,userAgent,disposition,mime,length)->{
                Uri target=Uri.parse(downloadUrl);
                if(isLocalShare(target)) prepareShare(target);
            });
            web.getSettings().setSupportMultipleWindows(true);
            web.setWebChromeClient(new android.webkit.WebChromeClient(){
                @Override public boolean onShowFileChooser(WebView view,android.webkit.ValueCallback<Uri[]> cb,FileChooserParams params) {
                    if(fileChooser!=null) fileChooser.onReceiveValue(null);
                    fileChooser=cb;
                    try {startActivityForResult(params.createIntent(),ATTACH_FILE);} catch(ActivityNotFoundException e) {fileChooser=null;cb.onReceiveValue(null);}
                    return true;
                }
                @Override public boolean onCreateWindow(WebView view,boolean dialog,boolean gesture,android.os.Message resultMsg) {
                    if(!gesture) return false;
                    WebView popup=new WebView(AgentActivity.this);
                    popup.setWebViewClient(new WebViewClient(){
                        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) { return transfer(req.getUrl()); }
                        @Override public boolean shouldOverrideUrlLoading(WebView v,String url) { return transfer(Uri.parse(url)); }
                        private boolean transfer(Uri u) {
                            if(isLocalShare(u))prepareShare(u);
                            else if(!navigate(u,true)) web.loadUrl(u.toString());
                            popup.post(popup::destroy); return true;
                        }
                    });
                    ((WebView.WebViewTransport)resultMsg.obj).setWebView(popup); resultMsg.sendToTarget(); return true;
                }
            });
            frame.addView(web,new LinearLayout.LayoutParams(-1,0,1));
        }
        web.loadUrl(url+"/");
        scheduleConsent(0);
    }

    private void scheduleConsent(long delay) {
        consentHandler.removeCallbacks(checkConsent);
        if(resumed && origin!=null && !isDestroyed()) consentHandler.postDelayed(checkConsent,delay);
    }
    private void pollConsent() {
        if(!resumed||origin==null||approvalDialog!=null||consentInFlight)return;
        final String endpoint=origin+CONSENT;
        final String token=getSharedPreferences("host",MODE_PRIVATE).getString("manager","");
        if(token.isEmpty())return;
        consentInFlight=true;
        consentWorker.execute(()->{
            JSONObject pending=null;
            try {org.json.JSONArray a=consentCall(endpoint,token,null).optJSONArray("pending");if(a!=null)pending=a.optJSONObject(0);}catch(Exception ignored){}
            JSONObject item=pending;
            runOnUiThread(()->{consentInFlight=false;if(!resumed||isDestroyed())return;if(item!=null)showApproval(endpoint,token,item);else scheduleConsent(1400);});
        });
    }
    private void showApproval(String endpoint,String token,JSONObject item) {
        String id=item.optString("id");
        if(!id.matches("[a-f0-9-]{36}")){scheduleConsent(1400);return;}
        String message="类型："+item.optString("kind")+"\n模型："+item.optString("model")+"\n分组："+item.optInt("groupId")+"\n提示词：\n"+item.optString("prompt")+"\n\n仅批准这一次请求，可能产生费用。";
        approvalDialog=new android.app.AlertDialog.Builder(this).setTitle("Agent 请求生成媒体").setMessage(message)
            .setNegativeButton("拒绝",(d,w)->postDecision(endpoint,token,id,false))
            .setPositiveButton("批准一次",(d,w)->postDecision(endpoint,token,id,true))
            .setOnCancelListener(d->postDecision(endpoint,token,id,false)).create();
        approvalDialog.setOnDismissListener(d->{approvalDialog=null;scheduleConsent(1500);});
        approvalDialog.show();
    }
    private void postDecision(String endpoint,String token,String id,boolean allow) {
        consentWorker.execute(()->{
            try {consentCall(endpoint,token,new JSONObject().put("id",id).put("approve",allow));}
            catch(Exception e){if(allow)runOnUiThread(()->android.widget.Toast.makeText(this,"授权未确认，请查看 Agent 的结果。",android.widget.Toast.LENGTH_SHORT).show());}
        });
    }
    private static JSONObject consentCall(String endpoint,String token,JSONObject decision) throws Exception {
        HttpURLConnection conn=(HttpURLConnection)new URL(endpoint).openConnection(java.net.Proxy.NO_PROXY);
        try{
            conn.setConnectTimeout(900);conn.setReadTimeout(1000);conn.setInstanceFollowRedirects(false);conn.setUseCaches(false);
            conn.setRequestProperty("Authorization","Bearer "+token);
            if(decision!=null){byte[] data=decision.toString().getBytes(StandardCharsets.UTF_8);conn.setRequestMethod("POST");conn.setDoOutput(true);conn.setFixedLengthStreamingMode(data.length);conn.setRequestProperty("Content-Type","application/json");try(OutputStream out=conn.getOutputStream()){out.write(data);}}
            if(conn.getResponseCode()!=200)throw new IOException("Local approval not confirmed");
            try(InputStream in=conn.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){PokeApi.copy(in,out,80000);return new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));}
        }finally{conn.disconnect();}
    }
    @Override protected void onResume(){super.onResume();resumed=true;scheduleConsent(0);}
    @Override protected void onPause(){resumed=false;consentHandler.removeCallbacks(checkConsent);if(approvalDialog!=null)approvalDialog.cancel();super.onPause();}

    private boolean navigate(Uri url,boolean mainFrame) {
        Uri local=Uri.parse(origin);
        if("http".equals(url.getScheme())&&"127.0.0.1".equals(url.getHost())&&local.getPort()==url.getPort()&&url.getUserInfo()==null) return false;
        if(mainFrame&&"https".equals(url.getScheme())&&url.getHost()!=null&&url.getUserInfo()==null) {
            try {startActivity(new Intent(Intent.ACTION_VIEW,url));} catch(ActivityNotFoundException ignored) { }
        }
        return true;
    }
    private boolean isLocalShare(Uri url) {
        if(origin==null||!"http".equals(url.getScheme())||!"127.0.0.1".equals(url.getHost())||url.getUserInfo()!=null||url.getPort()!=Uri.parse(origin).getPort())return false;
        String path=url.getEncodedPath();
        return path!=null&&path.matches("/api/shares/[A-Za-z0-9_-]{1,128}")&&url.getEncodedQuery()==null&&url.getEncodedFragment()==null;
    }
    private HttpURLConnection openShare(String url,String cookie) throws IOException {
        HttpURLConnection conn=(HttpURLConnection)new URL(url).openConnection(java.net.Proxy.NO_PROXY);
        conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(5000);conn.setReadTimeout(30000);conn.setUseCaches(false);
        if(cookie!=null&&!cookie.isEmpty())conn.setRequestProperty("Cookie",cookie);
        return conn;
    }
    private void downloadToast(String text){android.widget.Toast.makeText(this,text,android.widget.Toast.LENGTH_LONG).show();}
    private void prepareShare(Uri target) {
        if(preparingShare||pendingShare!=null)return;
        preparingShare=true;
        String url=target.toString(),cookie=CookieManager.getInstance().getCookie(url);
        EXEC.execute(()->{
            try {
                HttpURLConnection conn=openShare(url,cookie);
                String name,mime;
                try {
                    if(conn.getResponseCode()!=200)throw new IOException("下载链接已失效或不可访问");
                    if(conn.getContentLengthLong()>MAX_SHARE_BYTES)throw new IOException("文件超过 512 MiB");
                    mime=conn.getContentType();
                    name=android.webkit.URLUtil.guessFileName(url,conn.getHeaderField("Content-Disposition"),mime).replaceAll("[\\p{Cntrl}/\\\\]","_");
                }finally{conn.disconnect();}
                runOnUiThread(()->{
                    preparingShare=false;
                    if(isFinishing()||isDestroyed())return;
                    Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime!=null&&mime.matches("[A-Za-z0-9.+_-]+/[A-Za-z0-9.+_-]+")?mime:"application/octet-stream").putExtra(Intent.EXTRA_TITLE,name);
                    pendingShare=url;
                    try{startActivityForResult(intent,SAVE_SHARE);}catch(ActivityNotFoundException error){pendingShare=null;downloadToast("系统没有可用的文件保存工具");}
                });
            }catch(IOException error){runOnUiThread(()->{preparingShare=false;downloadToast("无法下载："+error.getMessage());});}
        });
    }
    private void saveShare(String url,Uri destination) {
        String cookie=CookieManager.getInstance().getCookie(url);
        EXEC.execute(()->{
            try {
                HttpURLConnection conn=openShare(url,cookie);
                try {
                    if(conn.getResponseCode()!=200)throw new IOException("下载链接已失效或不可访问");
                    long expected=conn.getContentLengthLong();
                    if(expected>MAX_SHARE_BYTES)throw new IOException("文件超过 512 MiB");
                    try(InputStream in=conn.getInputStream();OutputStream out=getContentResolver().openOutputStream(destination,"wt")) {
                        if(out==null)throw new IOException("无法打开所选保存位置");
                        long copied=PokeApi.copy(in,out,MAX_SHARE_BYTES);
                        if(expected>=0&&copied!=expected)throw new IOException("文件不完整");
                    }
                }finally{conn.disconnect();}
                runOnUiThread(()->downloadToast("下载已保存"));
            }catch(Exception error){runOnUiThread(()->downloadToast("保存失败："+error.getMessage()));}
        });
    }
    @Override protected void onActivityResult(int request,int code,Intent data) {
        super.onActivityResult(request,code,data);
        if(request==SAVE_SHARE){
            String url=pendingShare;pendingShare=null;
            if(code==RESULT_OK&&url!=null&&data!=null&&data.getData()!=null&&"content".equals(data.getData().getScheme()))saveShare(url,data.getData());
            return;
        }
        if(request==ATTACH_FILE&&fileChooser!=null) {
            android.webkit.ValueCallback<Uri[]> cb=fileChooser; fileChooser=null;
            cb.onReceiveValue(android.webkit.WebChromeClient.FileChooserParams.parseResult(code,data));
        }
    }
    @Override public void onBackPressed() { if(web!=null&&web.canGoBack()) web.goBack(); else super.onBackPressed(); }
    @Override protected void onDestroy() { if(web!=null) {frame.removeView(web);web.destroy();} super.onDestroy(); }
}
