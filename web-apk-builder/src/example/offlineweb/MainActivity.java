package example.offlineweb;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class MainActivity extends Activity {
    private static final String HOST="offline.invalid";
    private WebView web;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.getSettings().setSupportMultipleWindows(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {return path(req.getUrl())==null;}
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {return path(Uri.parse(url))==null;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                if (!"GET".equals(req.getMethod())) return error(405,"Method not allowed");
                String p=path(req.getUrl());
                if (p==null) return error(403,"Blocked");
                String m=mime(p);
                try {return new WebResourceResponse(m, m.startsWith("text/")||m.contains("javascript")||m.contains("json")?"UTF-8":null,
                      200,"OK",headers(),getAssets().open("site/"+p));}
                catch (IOException ignored) {return error(404,"Not found");}
            }
        });
        setContentView(web);
        web.loadUrl("https://"+HOST+"/index.html");
    }

    private static String path(Uri u) {
        if (!"https".equals(u.getScheme()) || !HOST.equals(u.getEncodedAuthority())) return null;
        String p=u.getPath();
        if (p==null || !p.startsWith("/") || p.length()>1024) return null;
        if (p.endsWith("/")) p += "index.html";
        p=p.substring(1);
        for (String part:p.split("/",-1)) if (!part.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*") || part.length()>128) return null;
        return p;
    }
    private static Map<String,String> headers() {
        Map<String,String> h=new HashMap<>();
        h.put("Cache-Control","no-store");
        h.put("X-Content-Type-Options","nosniff");
        h.put("Content-Security-Policy","default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; worker-src 'none'; object-src 'none'; frame-src 'none'; base-uri 'none'; form-action 'none'");
        return h;
    }
    private static WebResourceResponse error(int status,String reason) {
        return new WebResourceResponse("text/plain","UTF-8",status,reason,headers(),new ByteArrayInputStream(reason.getBytes(StandardCharsets.UTF_8)));
    }
    private static String mime(String p) {
        int dot=p.lastIndexOf('.');
        switch(dot<0?"":p.substring(dot+1).toLowerCase(Locale.ROOT)) {
            case "html": case "htm": return "text/html";
            case "css": return "text/css";
            case "js": case "mjs": return "text/javascript";
            case "json": return "application/json";
            case "png": return "image/png";
            case "jpg": case "jpeg": return "image/jpeg";
            case "gif": return "image/gif";
            case "webp": return "image/webp";
            case "svg": return "image/svg+xml";
            case "woff": return "font/woff";
            case "woff2": return "font/woff2";
            case "txt": return "text/plain";
            default: return "application/octet-stream";
        }
    }
    @Override public void onBackPressed(){if(web.canGoBack())web.goBack();else super.onBackPressed();}
    @Override protected void onDestroy(){if(web!=null)web.destroy();super.onDestroy();}
}
