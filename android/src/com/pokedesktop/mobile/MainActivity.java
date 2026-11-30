package com.pokedesktop.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private LinearLayout panel;
    private EditText key, group, model, prompt, options, task;
    private TextView result;
    private ImageView preview;
    private Spinner kind, protocol;
    private Button generate, refresh, save, probe;
    private File media;
    private String mime;
    private boolean busy;
    private int lastKind=-1;
    private final String[] taskIds=new String[PokeApi.Kind.values().length];
    private static final int SAVE_MEDIA=10;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        ScrollView scroll=new ScrollView(this);
        panel=new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL); panel.setPadding(dp(18),dp(16),dp(18),dp(32));
        scroll.addView(panel); setContentView(scroll);
        if (state!=null) { for (int i=0;i<taskIds.length;i++) taskIds[i]=state.getString("task"+i); }
        else for (int i=0;i<taskIds.length;i++) taskIds[i]=getPreferences(MODE_PRIVATE).getString("task"+i,"");
        text("Poke 媒体与缓存",28); text("独立 Android 客户端 · www.poke2api.com",14);
        text("API Key 仅在本次开启期间保留；分组和模型权限以 Poke API 账号为准。",15);
        key=input("Poke API Key",false); key.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD); key.setSaveEnabled(false);
        group=input("分组 ID（可选；建议与 Agent 的模型分组一致）",false); group.setInputType(InputType.TYPE_CLASS_NUMBER);
        group.setText(getPreferences(MODE_PRIVATE).getString("group",""));
        text("媒体生成",23);
        kind=spinner(new String[]{"图片","视频","音效（非语音合成）","音乐"});
        model=input("生成模型 ID",false); prompt=input("生成提示词",true);
        options=input("可选 JSON 参数，不填使用默认值",true);
        generate=button("提交生成（可能扣费）",v->confirmMedia());
        task=input("异步任务 ID（可粘贴以前的 ID）",false);
        refresh=button("查询状态 / 取回产物",v->refreshTask());
        preview=new ImageView(this); preview.setAdjustViewBounds(true); preview.setMaxHeight(dp(260)); panel.addView(preview); preview.setVisibility(View.GONE);
        save=button("另存产物到手机",v->saveMedia()); save.setEnabled(false);
        result=text("选择媒体类型，填写 Key 和提示词。视频、音效、音乐提交后，可按任务 ID 查询。",15);
        text("提示词缓存探测",23);
        text("用合成数据发三次请求：冷启动、重复前缀、改变前缀。只读取网关返回的 usage，不把缺字段当作零。",15);
        protocol=spinner(new String[]{"OpenAI Responses","OpenAI Chat","Anthropic Messages"});
        EditText probeModel=input("支持缓存的聊天模型 ID（与接口相匹配）",false);
        TextView cache=text("未运行",15);
        probe=button("运行三次缓存对照（可能扣费）", v-> {
            String name=value(probeModel), api=value(key); if (api.isEmpty()||name.isEmpty()) { cache.setText("请填写 API Key 和聊天模型 ID"); return; }
            CacheProbe.Mode mode=CacheProbe.Mode.values()[protocol.getSelectedItemPosition()];
            String route=validatedGroup(cache); if(route==null)return;
            new AlertDialog.Builder(this).setTitle("确认运行缓存对照").setMessage("分组："+displayGroup(route)+"\n将向 Poke API 发送三次合成文本请求，可能产生费用。不会发送你的对话。")
                .setNegativeButton("取消",null).setPositiveButton("运行",(d,w)->runProbe(mode,api,route,name,cache)).show();
        });
        kind.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> p){}
            public void onItemSelected(AdapterView<?> p, View v, int position, long id) {
                if (lastKind==position) return;
                if (lastKind>=0) taskIds[lastKind]=value(task);
                lastKind=position;
                PokeApi.Kind k=PokeApi.Kind.values()[position];
                model.setText(k.model); options.setText("");
                options.setHint(k==PokeApi.Kind.VIDEO ? "可选 JSON，如 {\"seconds\":5,\"aspect_ratio\":\"16:9\"}" : k==PokeApi.Kind.IMAGE ? "可选 JSON，如 {\"size\":\"1024x1024\"}" : "可选 JSON，如 {\"duration\":"+(k==PokeApi.Kind.SFX?5:30)+"}");
                task.setText(taskIds[position]); setMedia(null,null);
                result.setText(k==PokeApi.Kind.IMAGE ? "图片返回后可预览并保存。" : "生成后保留任务 ID；未完成时可稍后查询。仅在提交时会创建新任务。");
                enable();
            }
        });
    }

    private static String displayGroup(String route) { return route.isEmpty()?"网关默认":route; }
    private String validatedGroup(TextView target) {
        String value=value(group);
        try { PokeApi.groupHeader(value); }
        catch (IOException e) { target.setText(e.getMessage()); return null; }
        getPreferences(MODE_PRIVATE).edit().putString("group",value).apply();
        return value;
    }

    private void confirmMedia() {
        PokeApi.Kind k=selected(); String api=value(key);
        if (api.isEmpty()) { result.setText("请填写 API Key"); return; }
        String route=validatedGroup(result); if(route==null)return;
        JSONObject body;
        try { body=PokeApi.mediaBody(k,value(model),value(prompt),value(options)); }
        catch (Exception e) { result.setText("参数错误："+e.getMessage()); return; }
        new AlertDialog.Builder(this).setTitle("确认生成"+k.label).setMessage("模型："+body.optString("model")+"\n分组："+displayGroup(route)+"\n将提交一次请求，可能产生费用。失败或超时不会自动重试。")
            .setNegativeButton("取消",null).setPositiveButton("提交",(d,w)-> {
                setMedia(null,null); result.setText("正在提交请求…");
                start(result,api,()-> {
                    JSONObject response=PokeApi.json(api,route,k.path,body);
                    if (k==PokeApi.Kind.IMAGE) { image(response); return; }
                    String id=PokeApi.taskId(response);
                    if (id.isEmpty()) throw new IOException("响应缺少可读取的任务 ID；请先检查网关用量，不要直接重复提交");
                    ui(()-> {
                        task.setText(id); taskIds[k.ordinal()]=id;
                        getPreferences(MODE_PRIVATE).edit().putString("task"+k.ordinal(),id).apply();
                        result.setText("任务已提交："+id+"\n状态："+PokeApi.status(response)+"。请稍后查询或取回产物。");
                    });
                });
            }).show();
    }

    private void image(JSONObject response) throws Exception {
        JSONArray items=response.optJSONArray("data"); JSONObject item=items==null?null:items.optJSONObject(0);
        if (item==null) throw new IOException("响应缺少图片结果");
        String encoded=item.optString("b64_json", "");
        if (!encoded.isEmpty()) {
            File file=fresh();
            try (InputStream in=new android.util.Base64InputStream(new ByteArrayInputStream(encoded.getBytes(java.nio.charset.StandardCharsets.US_ASCII)), android.util.Base64.DEFAULT); OutputStream out=new FileOutputStream(file)) {
                if (PokeApi.copy(in,out,22L*1024*1024)==0) throw new IOException("图片为空");
            }
            BitmapFactory.Options info=new BitmapFactory.Options(); info.inJustDecodeBounds=true; BitmapFactory.decodeFile(file.getPath(),info);
            if (info.outMimeType==null||!info.outMimeType.startsWith("image/")) throw new IOException("返回的图片格式无法识别");
            String type=info.outMimeType; ui(()->{ setMedia(file,type); result.setText("图片生成成功，可预览并另存。"); });
        } else {
            String url=item.optString("url", "");
            if (!PokeApi.safeExternal(url)) throw new IOException("响应没有可用的图片内容");
            ui(()-> {
                result.setText("网关返回图片链接。点击此处用浏览器打开（不转发 API Key）。");
                result.setOnClickListener(v-> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))); }
                    catch (Exception ex) { result.setText("无法打开链接：没有可用的浏览器"); }
                });
            });
        }
    }

    private void refreshTask() {
        PokeApi.Kind k=selected(); String id=value(task), api=value(key);
        if (api.isEmpty() || !PokeApi.validId(id)) { result.setText("请填写 API Key 和有效任务 ID"); return; }
        String route=validatedGroup(result); if(route==null)return;
        result.setText("正在查询任务…");
        start(result,api,()->{
            String path=PokeApi.taskPath(k,id); JSONObject response=PokeApi.json(api,route,path,null);
            String status=PokeApi.status(response); String progress=response.optString("progress", "");
            String state="任务："+id+"\n状态："+status+(progress.isEmpty()?"":" · 进度 "+progress);
            if (!PokeApi.complete(status)) {
                JSONObject error=response.optJSONObject("error");
                String detail=error==null? response.optString("error", "") : error.optString("message", "");
                final String message=state+(detail.isEmpty()?"":"\n"+redact(detail,api));
                ui(()->result.setText(message)); return;
            }
            if (k==PokeApi.Kind.VIDEO) { getMedia(api,route,path+"/content",true); return; }
            String[] urls=PokeApi.audioResults(response);
            if (urls.length<2) { getMedia(api,route,urls.length==1?audioPath(urls[0],path,0):path+"/content/0",false); return; }
            ui(()-> {
                result.setText(state+" · "+urls.length+" 个产物");
                String[] labels=new String[urls.length]; for (int i=0;i<labels.length;i++) labels[i]="产物 "+(i+1);
                new AlertDialog.Builder(this).setTitle("选择要取回的产物").setItems(labels,(d,i)-> {
                    result.setText("正在取回产物…"); start(result,api,()->getMedia(api,route,audioPath(urls[i],path,i),false));
                }).show();
            });
        });
    }
    private static String audioPath(String url,String taskPath,int index) {
        String trusted=PokeApi.trustedMusicPath(url);
        return trusted!=null && trusted.startsWith(taskPath+"/content/") ? trusted : taskPath+"/content/"+index;
    }
    private void getMedia(String api, String route, String path, boolean video) throws Exception {
        File file=fresh();
        try {
            String type=PokeApi.download(api,route,path,file,video);
            ui(()->{ setMedia(file,type); result.setText("产物已取回。点击「另存产物到手机」，再用系统应用播放。"); });
        } catch (Exception e) { file.delete(); throw e; }
    }

    private void runProbe(CacheProbe.Mode mode,String api,String route,String modelId,TextView target) {
        target.setText("正在运行对照…");
        String runId=java.util.UUID.randomUUID().toString();
        start(target,api,()-> {
            StringBuilder log=new StringBuilder();
            String[] label={"初次请求", "原前缀，改末尾", "改前缀，改末尾"};
            for (int i=0;i<3;i++) {
                try {
                    boolean changed=i==2;
                    JSONObject response=PokeApi.json(api,route,mode.path,CacheProbe.body(mode,modelId,runId,changed,i+1));
                    CacheProbe.Usage usage=CacheProbe.usage(mode,response);
                    log.append(label[i]).append("（").append(CacheProbe.prefixHash(runId,changed)).append("）\n").append(usage.display()).append("\n\n");
                    String now=log.toString(); ui(()->target.setText(now));
                } catch (Exception e) { throw new IOException(log+"第 "+(i+1)+" 次请求中止："+e.getMessage()); }
            }
            String done=log+"随机测试标记位于前缀开头。若第二次仍为零或缺字段，请对照模型阈值、网关分组、路由和缓存 TTL；不能仅凭一次测试定位原因。";
            ui(()->target.setText(done));
        });
    }

    private void saveMedia() {
        if (media==null||mime==null) return;
        String ext=android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime);
        i.putExtra(Intent.EXTRA_TITLE,"poke-"+System.currentTimeMillis()+"."+(ext==null?"bin":ext));
        try { startActivityForResult(i,SAVE_MEDIA); } catch (Exception e) { result.setText("系统文件选择器不可用"); }
    }
    @Override protected void onActivityResult(int request,int code,Intent data) {
        super.onActivityResult(request,code,data);
        if (request!=SAVE_MEDIA||code!=RESULT_OK||data==null||data.getData()==null||media==null) return;
        File source=media;
        start(result,"",()-> {
            try (InputStream in=new FileInputStream(source); OutputStream out=getContentResolver().openOutputStream(data.getData(),"w")) {
                if(out==null) throw new IOException("无法写入所选文件"); PokeApi.copy(in,out,PokeApi.MAX_MEDIA);
            }
            ui(()->result.setText("已另存到所选位置。"));
        });
    }
    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        if(lastKind>=0) taskIds[lastKind]=value(task);
        for(int i=0;i<taskIds.length;i++) b.putString("task"+i,taskIds[i]);
    }
    @Override protected void onDestroy() { executor.shutdownNow(); super.onDestroy(); }

    private File fresh() throws IOException {
        File[] files=getCacheDir().listFiles((dir,name)->name.startsWith("poke-media-"));
        if (files!=null) for (File file:files) if (!file.equals(media)) file.delete();
        return File.createTempFile("poke-media-",".tmp",getCacheDir());
    }
    private void setMedia(File file,String type) {
        if (media!=null&&!media.equals(file)) media.delete();
        media=file; mime=type; preview.setImageDrawable(null); preview.setVisibility(View.GONE);
        if (file!=null && type!=null && type.startsWith("image/")) {
            BitmapFactory.Options info=new BitmapFactory.Options(); info.inJustDecodeBounds=true; BitmapFactory.decodeFile(file.getPath(),info);
            int sample=1; while (Math.max(info.outWidth,info.outHeight)/sample>1024) sample*=2;
            BitmapFactory.Options read=new BitmapFactory.Options(); read.inSampleSize=sample;
            preview.setImageBitmap(BitmapFactory.decodeFile(file.getPath(),read)); preview.setVisibility(View.VISIBLE);
        }
        result.setOnClickListener(null); result.setClickable(false); enable();
    }
    private void start(TextView target,String secret,Work work) {
        if (busy) return; busy=true; enable();
        executor.execute(()-> {
            try { work.run(); }
            catch(Exception e) { String message=redact(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage(),secret); ui(()->target.setText("未完成："+message)); }
            finally { ui(()-> {busy=false; enable();}); }
        });
    }
    private static String redact(String text,String key) { return key.isEmpty()?text:text.replace(key,"[已隐藏]"); }
    private interface Work { void run() throws Exception; }
    private void ui(Runnable action) { runOnUiThread(()-> {if (!isFinishing()&&!isDestroyed()) action.run();}); }
    private PokeApi.Kind selected(){return PokeApi.Kind.values()[kind.getSelectedItemPosition()];}
    private void enable() { boolean async=selected()!=PokeApi.Kind.IMAGE; kind.setEnabled(!busy); key.setEnabled(!busy); model.setEnabled(!busy); prompt.setEnabled(!busy); options.setEnabled(!busy); task.setEnabled(!busy); generate.setEnabled(!busy); probe.setEnabled(!busy); refresh.setEnabled(!busy&&async); task.setVisibility(async?View.VISIBLE:View.GONE); refresh.setVisibility(async?View.VISIBLE:View.GONE); save.setEnabled(!busy&&media!=null); }
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private String value(EditText e){return e.getText().toString().trim();}
    private EditText input(String hint,boolean multi){ EditText e=new EditText(this); e.setHint(hint); e.setSingleLine(!multi); if(multi){e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE); e.setMinLines(2);e.setMaxLines(6);} panel.addView(e);return e; }
    private TextView text(String s,int size){TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setPadding(0,dp(9),0,dp(6));panel.addView(v);return v;}
    private Button button(String s,View.OnClickListener listener){Button v=new Button(this);v.setText(s);v.setOnClickListener(listener);panel.addView(v);return v;}
    private Spinner spinner(String[] values){Spinner v=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,values);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);v.setAdapter(a);panel.addView(v);return v;}
}
