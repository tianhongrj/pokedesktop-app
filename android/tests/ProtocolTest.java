package com.pokedesktop.mobile;
import org.json.*;
import java.io.*;

public final class ProtocolTest {
    private static int assertions;
    private static void ok(boolean condition) { assertions++; if (!condition) throw new AssertionError("assertion #"+assertions); }
    public static void main(String[] args) throws Exception {
        JSONObject img=PokeApi.mediaBody(PokeApi.Kind.IMAGE,"gpt-image-2","cat","{\"n\":9}");
        ok(img.getInt("n")==1); ok(img.getString("response_format").equals("b64_json"));
        JSONObject video=PokeApi.mediaBody(PokeApi.Kind.VIDEO,"seedance-2.0","sea","");
        ok(video.getInt("seconds")==5); ok(video.getString("aspect_ratio").equals("16:9"));
        ok(PokeApi.Kind.VIDEO.path.equals("/v1/videos")); ok(PokeApi.Kind.IMAGE.path.equals("/v1/images/generations"));
        ok(PokeApi.Kind.SFX.path.equals("/v1/music")); ok(PokeApi.Kind.MUSIC.path.equals("/v1/music"));
        ok(PokeApi.mediaBody(PokeApi.Kind.SFX,"elevenlabs-sound-effects-v3","bell","{\"duration\":0.5}").getDouble("duration")==0.5);
        ok(!PokeApi.mediaBody(PokeApi.Kind.SFX,"suno-sfx","bell","").has("duration"));
        try { PokeApi.mediaBody(PokeApi.Kind.SFX,"elevenlabs-sound-effects-v2","bell","{\"duration\":23}"); throw new AssertionError(); } catch (JSONException expected) { ok(true); }
        ok(PokeApi.mediaBody(PokeApi.Kind.MUSIC,"elevenlabs-music","piano","").getInt("duration")==30);
        JSONObject task=new JSONObject("{\"data\":{\"task_id\":\"video_123\",\"status\":\"COMPLETED\"}}");
        ok(PokeApi.taskId(task).equals("video_123")); ok(PokeApi.complete(PokeApi.status(task)));
        ok(PokeApi.taskPath(PokeApi.Kind.VIDEO,"video_123").equals("/v1/videos/video_123"));
        try { PokeApi.taskPath(PokeApi.Kind.MUSIC,"../../x"); throw new AssertionError(); } catch(IOException expected){ok(true);}
        ok(PokeApi.trustedMusicPath("https://www.poke2api.com/v1/music/jobs/content/0").equals("/v1/music/jobs/content/0"));
        ok(PokeApi.trustedMusicPath("https://evil.example/v1/music/jobs/content/0")==null);
        ok(PokeApi.trustedMusicPath("https://www.poke2api.com@evil.example/v1/music/jobs/content/0")==null);
        ok(PokeApi.trustedMusicPath("/v1/music/jobs/../content/0")==null);
        ok(PokeApi.trustedMusicPath("/v1/music/%2E%2E/content/0")==null);
        ok(PokeApi.audioResults(new JSONObject("{\"music_url\":[\"/one\",{\"url\":\"/two\"}]}" )).length==2);
        try { PokeApi.copy(new ByteArrayInputStream(new byte[18]),new ByteArrayOutputStream(),17); throw new AssertionError(); } catch(IOException expected){ok(true);}
        ok(PokeApi.copy(new ByteArrayInputStream(new byte[18]),new ByteArrayOutputStream(),18)==18);
        for (CacheProbe.Mode m:CacheProbe.Mode.values()) {
            JSONObject a=CacheProbe.body(m,"m","run",false,1), b=CacheProbe.body(m,"m","run",false,2), c=CacheProbe.body(m,"m","run",true,3);
            ok(prefix(m,a).equals(prefix(m,b))); ok(!prefix(m,a).equals(prefix(m,c))); ok(!a.toString().equals(b.toString()));
        }
        ok(!CacheProbe.prefixHash("run",false).equals(CacheProbe.prefixHash("new",false)));
        JSONObject ant=CacheProbe.body(CacheProbe.Mode.ANTHROPIC,"m","run",false,1);
        ok(ant.getJSONArray("system").getJSONObject(0).getJSONObject("cache_control").getString("type").equals("ephemeral"));
        CacheProbe.Usage rs=CacheProbe.usage(CacheProbe.Mode.RESPONSES,new JSONObject("{\"usage\":{\"input_tokens\":2000,\"input_tokens_details\":{\"cached_tokens\":1500}}}"));
        ok(rs.hit==1500 && rs.total==2000 && rs.display().contains("75.0%"));
        CacheProbe.Usage chat=CacheProbe.usage(CacheProbe.Mode.CHAT,new JSONObject("{\"usage\":{\"prompt_tokens\":2000,\"prompt_tokens_details\":{\"cached_tokens\":0}}}"));
        ok(chat.hit==0 && chat.display().contains("0.0%"));
        CacheProbe.Usage absent=CacheProbe.usage(CacheProbe.Mode.CHAT,new JSONObject("{\"usage\":{\"prompt_tokens\":2000}}"));
        ok(absent.hit==-1 && absent.display().contains("不可计算"));
        CacheProbe.Usage an=CacheProbe.usage(CacheProbe.Mode.ANTHROPIC,new JSONObject("{\"usage\":{\"input_tokens\":100,\"cache_read_input_tokens\":1400,\"cache_creation_input_tokens\":500}}"));
        ok(an.total==2000 && an.hit==1400 && an.write==500 && an.display().contains("70.0%"));
        System.out.println(assertions+" protocol and cache assertions passed");
    }
    private static String prefix(CacheProbe.Mode mode,JSONObject o) throws JSONException {
        if (mode==CacheProbe.Mode.RESPONSES) return o.getString("instructions");
        if (mode==CacheProbe.Mode.CHAT) return o.getJSONArray("messages").getJSONObject(0).getString("content");
        return o.getJSONArray("system").getJSONObject(0).getString("text");
    }
}
