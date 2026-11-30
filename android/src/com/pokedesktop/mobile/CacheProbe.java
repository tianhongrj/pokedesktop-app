package com.pokedesktop.mobile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class CacheProbe {
    enum Mode {
        RESPONSES("OpenAI Responses", "/v1/responses"), CHAT("OpenAI Chat", "/v1/chat/completions"),
        ANTHROPIC("Anthropic Messages", "/v1/messages");
        final String label, path;
        Mode(String label, String path) { this.label = label; this.path = path; }
    }

    static String fixture() {
        String[] words = {"river", "sky", "mountain", "dawn", "wave", "orchard", "forest", "sunlight", "ocean", "field", "stone", "horizon", "moon", "valley", "season", "leaf", "petal"};
        java.util.Random random = new java.util.Random(39211);
        StringBuilder b = new StringBuilder("Use this synthetic catalog only as context. Reply with just OK.\n");
        for (int line=0; line<112; line++) {
            b.append(line).append(": ");
            for (int j=0; j<20; j++) b.append(words[random.nextInt(words.length)]).append(' ');
            b.append('\n');
        }
        return b.toString();
    }

    private static String prefix(String runId, boolean changed) {
        return "Isolated cache test " + runId + (changed ? " B\n" : " A\n") + fixture();
    }

    static JSONObject body(Mode mode, String model, String runId, boolean prefixChanged, int call) throws JSONException {
        String prefix = prefix(runId, prefixChanged);
        String tail = "Test pass " + call + ". Reply only OK.";
        JSONObject body = new JSONObject().put("model", model);
        if (mode == Mode.RESPONSES) return body.put("instructions", prefix).put("input", tail).put("max_output_tokens", 32).put("store", false);
        JSONArray messages = new JSONArray().put(new JSONObject().put("role", "user").put("content", tail));
        if (mode == Mode.CHAT) {
            messages = new JSONArray().put(new JSONObject().put("role", "system").put("content", prefix)).put(messages.getJSONObject(0));
            return body.put("messages", messages).put("max_completion_tokens", 32);
        }
        JSONArray system = new JSONArray().put(new JSONObject().put("type", "text").put("text", prefix)
                .put("cache_control", new JSONObject().put("type", "ephemeral")));
        return body.put("messages", messages).put("system", system).put("max_tokens", 32);
    }

    static final class Usage {
        final long total, hit, write;
        Usage(long total, long hit, long write) { this.total=total; this.hit=hit; this.write=write; }
        String display() {
            String ratio = total > 0 && hit >= 0 && hit <= total ? String.format(Locale.ROOT,"%.1f%%",100.0*hit/total) : "不可计算";
            return "输入 " + value(total) + " · 命中 " + value(hit) + " · 写入 " + value(write) + " · 命中率 " + ratio;
        }
        private static String value(long n) { return n < 0 ? "未返回" : Long.toString(n); }
    }

    static Usage usage(Mode mode, JSONObject response) {
        JSONObject usage = response.optJSONObject("usage");
        if (usage == null) return new Usage(-1, -1, -1);
        if (mode == Mode.ANTHROPIC) {
            long fresh = nonnegative(usage, "input_tokens");
            long read = nonnegative(usage, "cache_read_input_tokens");
            long write = nonnegative(usage, "cache_creation_input_tokens");
            long total = fresh < 0 || read < 0 || write < 0 ? -1 : fresh + read + write;
            return new Usage(total, read, write);
        }
        boolean chat = mode == Mode.CHAT;
        JSONObject details = usage.optJSONObject(chat ? "prompt_tokens_details" : "input_tokens_details");
        long hit = nonnegative(details, "cached_tokens");
        if (hit < 0) hit = nonnegative(usage, "cached_tokens");
        return new Usage(nonnegative(usage, chat ? "prompt_tokens" : "input_tokens"), hit, -1);
    }

    private static long nonnegative(JSONObject o, String k) {
        return o == null ? -1 : Math.max(-1, o.optLong(k, -1));
    }

    static String prefixHash(String runId, boolean changed) {
        try {
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(prefix(runId, changed).getBytes(StandardCharsets.UTF_8));
            StringBuilder b=new StringBuilder(); for (int i=0;i<6;i++) b.append(String.format(Locale.ROOT,"%02x",hash[i]&255));
            return b.toString();
        } catch (Exception ex) { throw new IllegalStateException(ex); }
    }
}
