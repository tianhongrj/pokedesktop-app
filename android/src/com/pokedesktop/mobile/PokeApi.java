package com.pokedesktop.mobile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.*;
import java.net.URL;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class PokeApi {
    static final String ORIGIN = "https://www.poke2api.com";
    static final long MAX_MEDIA = 128L * 1024 * 1024;
    static final long MAX_JSON = 28L * 1024 * 1024;

    enum Kind {
        IMAGE("图片", "gpt-image-2", "/v1/images/generations"),
        VIDEO("视频", "seedance-2.0", "/v1/videos"),
        SFX("音效", "elevenlabs-sound-effects-v3", "/v1/music"),
        MUSIC("音乐", "elevenlabs-music", "/v1/music");
        final String label, model, path;
        Kind(String label, String model, String path) {
            this.label = label; this.model = model; this.path = path;
        }
    }

    static JSONObject mediaBody(Kind kind, String model, String prompt, String options) throws JSONException {
        if (model.trim().isEmpty() || prompt.trim().isEmpty()) throw new JSONException("模型和提示词不能为空");
        JSONObject body = options.trim().isEmpty() ? new JSONObject() : new JSONObject(options);
        body.put("model", model.trim()).put("prompt", prompt.trim());
        if (kind == Kind.IMAGE) {
            body.put("n", 1).put("response_format", "b64_json");
            if (!body.has("size")) body.put("size", "1024x1024");
        } else if (kind == Kind.VIDEO) {
            if (!body.has("seconds")) body.put("seconds", 5);
            if (!body.has("resolution")) body.put("resolution", "720p");
            if (!body.has("aspect_ratio")) body.put("aspect_ratio", "16:9");
        } else if (!body.has("duration")) {
            if (kind == Kind.SFX && model.trim().matches("elevenlabs-sound-effects-v[23]")) body.put("duration", 5);
            else if (model.trim().equals("elevenlabs-music")) body.put("duration", 30);
        }
        if (kind == Kind.SFX && model.trim().matches("elevenlabs-sound-effects-v[23]")) {
            double seconds = body.optDouble("duration", Double.NaN);
            int max = model.trim().endsWith("v2") ? 22 : 30;
            if (!(seconds == 0.5 || (seconds >= 1 && seconds <= max && seconds == Math.rint(seconds))))
                throw new JSONException("音效时长须为 0.5 秒或 1–"+max+" 秒的整数");
        }
        return body;
    }

    static String taskId(JSONObject o) {
        JSONObject nested = o.optJSONObject("data");
        for (JSONObject candidate : new JSONObject[]{o, nested}) {
            if (candidate == null) continue;
            for (String field : new String[]{"id", "request_id", "task_id"}) {
                String id = candidate.optString(field, "");
                if (validId(id)) return id;
            }
        }
        return "";
    }

    static boolean validId(String s) { return s.matches("[a-zA-Z0-9][a-zA-Z0-9._~-]{0,159}"); }

    static String taskPath(Kind kind, String id) throws IOException {
        if (kind == Kind.IMAGE || !validId(id)) throw new IOException("任务 ID 无效");
        return kind.path + "/" + id;
    }

    static String status(JSONObject o) {
        JSONObject nested = o.optJSONObject("data");
        return o.optString("status", nested == null ? "unknown" : nested.optString("status", "unknown")).toLowerCase(Locale.ROOT);
    }

    static boolean complete(String status) {
        return status.matches("succeeded|success|successful|completed|complete|finished|done");
    }

    static String[] audioResults(JSONObject o) {
        Object value = o.opt("music_url");
        if (value == null && o.optJSONObject("data") != null) value = o.optJSONObject("data").opt("music_url");
        if (value instanceof String && !((String)value).trim().isEmpty()) return new String[]{((String)value).trim()};
        if (!(value instanceof JSONArray)) return new String[0];
        JSONArray entries = (JSONArray)value;
        java.util.ArrayList<String> result = new java.util.ArrayList<>();
        for (int i=0; i<entries.length() && i<20; i++) {
            Object item = entries.opt(i);
            String url = item instanceof JSONObject ? ((JSONObject)item).optString("url", "") : item instanceof String ? (String)item : "";
            if (!url.trim().isEmpty()) result.add(url.trim());
        }
        return result.toArray(new String[0]);
    }

    static String trustedMusicPath(String raw) {
        try {
            java.net.URI uri = new java.net.URI(raw);
            if (uri.getRawAuthority() == null ? !raw.startsWith("/v1/music/") :
                    !"https".equalsIgnoreCase(uri.getScheme()) || !"www.poke2api.com".equalsIgnoreCase(uri.getHost()) ||
                    (uri.getPort() != -1 && uri.getPort() != 443) || uri.getRawUserInfo() != null) return null;
            String path = uri.getRawPath();
            if (path == null || !path.matches("/v1/music/[a-zA-Z0-9._~/-]+") || path.contains("..") || path.contains("//") || uri.getRawFragment() != null) return null;
            return path + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        } catch (Exception e) { return null; }
    }

    static boolean safeExternal(String raw) {
        try {
            java.net.URI u = new java.net.URI(raw);
            return "https".equalsIgnoreCase(u.getScheme()) && u.getHost() != null && u.getRawUserInfo() == null;
        } catch (Exception e) { return false; }
    }

    static String groupHeader(String group) throws IOException {
        if (group.isEmpty()) return null;
        if (!group.matches("[1-9][0-9]{0,15}") || Long.parseLong(group)>9007199254740991L) throw new IOException("Poke API 分组 ID 必须是正整数");
        return group;
    }

    static JSONObject json(String key, String group, String path, JSONObject body) throws IOException, JSONException {
        HttpURLConnection conn = connect(key, group, path, body);
        try {
            check(conn);
            String type = mime(conn);
            if (!type.contains("json")) throw new IOException("服务未返回 JSON（" + type + "）");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) { copy(in, out, MAX_JSON); }
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } finally { conn.disconnect(); }
    }

    static String download(String key, String group, String path, File file, boolean video) throws IOException {
        HttpURLConnection conn = connect(key, group, path, null);
        try {
            check(conn);
            String type = mime(conn);
            if (!(type.startsWith(video ? "video/" : "audio/") || type.equals("application/octet-stream"))) throw new IOException("服务未返回媒体文件（" + type + "）");
            try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(file)) {
                if (copy(in, out, MAX_MEDIA) == 0) throw new IOException("媒体文件为空");
            }
            return type.equals("application/octet-stream") ? (video ? "video/mp4" : "audio/mpeg") : type;
        } finally { conn.disconnect(); }
    }

    static long copy(InputStream in, OutputStream out, long max) throws IOException {
        long total=0; byte[] buf=new byte[32768]; int n;
        while ((n=in.read(buf)) != -1) {
            total+=n;
            if (total>max) throw new IOException("响应大于应用安全上限");
            out.write(buf,0,n);
        }
        return total;
    }

    private static HttpURLConnection connect(String key, String group, String path, JSONObject body) throws IOException {
        String groupId=groupHeader(group);
        if (!path.startsWith("/v1/") || path.contains("\r") || path.contains("\n") || path.contains("#")) throw new IOException("无效的接口路径");
        if (!key.matches("[!-~]{8,512}")) throw new IOException("请在应用中输入有效的 API Key");
        HttpURLConnection conn = (HttpURLConnection)new URL(ORIGIN + path).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        conn.setConnectTimeout(18000);
        conn.setReadTimeout(body == null ? 60000 : 180000);
        conn.setRequestProperty("Authorization", "Bearer " + key);
        if (groupId != null) conn.setRequestProperty("X-Sub2API-Group-ID", groupId);
        if (path.equals("/v1/messages")) conn.setRequestProperty("anthropic-version", "2023-06-01");
        if (body != null) {
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setRequestMethod("POST"); conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(bytes.length);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = conn.getOutputStream()) { out.write(bytes); }
            catch (IOException ex) { conn.disconnect(); throw ex; }
        }
        return conn;
    }

    private static String mime(HttpURLConnection conn) {
        String value = conn.getContentType();
        return value == null ? "unknown" : value.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
    }

    private static void check(HttpURLConnection conn) throws IOException {
        int status = conn.getResponseCode();
        if (status >= 200 && status < 300) return;
        String msg = "HTTP " + status;
        if (status == 401 || status == 403) msg += "：检查密钥、分组和模型权限";
        if (status == 429) msg += "：限流或额度不足";
        if (status >= 300 && status < 400) msg += "：拒绝自动重定向，避免转发密钥";
        try (InputStream err = conn.getErrorStream()) {
            if (err != null) {
                byte[] buf = new byte[3000]; int n = err.read(buf);
                if (n > 0 && mime(conn).contains("json")) {
                    JSONObject e = new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
                    JSONObject nested = e.optJSONObject("error");
                    String text = nested == null ? e.optString("message", "") : nested.optString("message", "");
                    if (!text.isEmpty()) msg += "\n" + text.substring(0, Math.min(500, text.length()));
                }
            }
        } catch (Exception ignored) { }
        throw new IOException(msg);
    }
}
