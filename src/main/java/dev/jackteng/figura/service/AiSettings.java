package dev.jackteng.figura.service;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

/** Explicit opt-ins; no model, credentials or model weights in the repository. */
@Component
public class AiSettings {
    /** Chat and embedding can be served by different local services. */
    public enum Role { CHAT, EMBED;
        String key(){return name().toLowerCase(java.util.Locale.ROOT);}
    }
    public static final String OLLAMA="ollama",OPENAI_COMPATIBLE="openai-compatible";
    private final Environment env;
    public AiSettings(Environment env) { this.env=env; }
    private String value(String key,String fallback) { return env.getProperty("shop.ai."+key,fallback); }
    private String roleValue(Role role,String key,String fallback){
        String specific=env.getProperty("shop.ai."+role.key()+"-"+key);
        return specific==null||specific.isBlank()?value(key,fallback):specific;
    }
    public boolean enabled(){return Boolean.parseBoolean(value("enabled","false"));}
    public boolean supportEnabled(){return Boolean.parseBoolean(value("support-enabled","false"));}
    public boolean imageSearchEnabled(){return Boolean.parseBoolean(value("image-search-enabled","false"));}
    public boolean indexWorkerEnabled(){return Boolean.parseBoolean(value("index-worker-enabled","false"));}
    public String embedModel(){return value("embed-model","").trim();}
    public String chatModel(){return value("chat-model","").trim();}
    /**
     * Key that index rows are stored under. Defaults to the embedding model name; set a new value
     * whenever the same name is served by a different backend/quantization so every vector is rebuilt.
     */
    public String embedIndexKey(){
        String key=value("embed-index-key","").trim();
        String result=key.isEmpty()?embedModel():key;
        if(result.length()>120)throw new IllegalArgumentException("Invalid AI index key");
        return result;
    }
    /** TCP connect timeout for every AI endpoint (remote GPU via egress: 1s), read once at start-up. */
    public Duration connectTimeout(){return org.springframework.boot.convert.DurationStyle.detectAndParse(value("connect-timeout","2s"));}
    /** Upper bound on generated tokens per chat request (max_tokens / num_predict). */
    public int chatMaxTokens(){int v=Integer.parseInt(value("chat-max-tokens","1024").trim());if(v<16||v>32768)throw new IllegalArgumentException("Invalid max tokens");return v;}
    /** Product drafts and ops questions per staff account per minute. */
    public int staffGenerationsPerMinute(){int v=Integer.parseInt(value("staff-generations-per-minute","6").trim());if(v<1||v>1000)throw new IllegalArgumentException("Invalid staff limit");return v;}
    public Duration chatTimeout(){return org.springframework.boot.convert.DurationStyle.detectAndParse(value("chat-timeout","25s"));}
    public Duration embedTimeout(){return org.springframework.boot.convert.DurationStyle.detectAndParse(value("embed-timeout","5s"));}
    public double semanticMinScore(){return Double.parseDouble(value("semantic-min-score","0.35"));}
    /** Semantic search only answers once this share of published products is indexed under the current key. */
    public double semanticMinCoverage(){double v=Double.parseDouble(value("semantic-min-coverage","0.9"));if(!(v>=0&&v<=1))throw new IllegalArgumentException("Invalid coverage");return v;}

    /** "ollama" (native /api/*) or "openai-compatible" (/chat/completions, /embeddings: llama.cpp server, vLLM, LM Studio...). */
    public String provider(Role role){
        String p=roleValue(role,"provider",OLLAMA).trim().toLowerCase(java.util.Locale.ROOT);
        if(!Set.of(OLLAMA,OPENAI_COMPATIBLE).contains(p))throw new IllegalArgumentException("Unknown AI provider");
        return p;
    }
    public URI baseUri(){return baseUri(Role.CHAT);}
    public URI baseUri(Role role){
        URI uri=URI.create(roleValue(role,"base-url","http://127.0.0.1:11434"));
        if(!Set.of("http","https").contains(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null)
            throw new IllegalArgumentException("Invalid AI endpoint");
        return uri;
    }
    /** Optional private bearer token for a protected local gateway. Never logged or returned by status. */
    public Map<String,String> authHeaders(Role role){
        String key=roleValue(role,"api-key","").trim();
        if(key.isEmpty())return Map.of();
        if(key.chars().anyMatch(c->c<0x21||c>0x7e))throw new IllegalArgumentException("Invalid AI credential");
        return Map.of("Authorization","Bearer "+key);
    }
    public boolean hasCredential(Role role){return !roleValue(role,"api-key","").isBlank();}
    /** OpenAI-compatible structured output: json_schema (llama.cpp, vLLM, LM Studio), json_object, or none (schema only in prompt). */
    public String openAiResponseFormat(){
        String v=value("openai.response-format","json_schema").trim().toLowerCase(java.util.Locale.ROOT);
        if(!Set.of("json_schema","json_object","none").contains(v))throw new IllegalArgumentException("Invalid response format");
        return v;
    }
    /** How to keep Qwen3 in non-thinking mode: chat_template_kwargs, the /no_think soft switch, both, or none. */
    public String openAiNoThink(){
        String v=value("openai.no-think","both").trim().toLowerCase(java.util.Locale.ROOT);
        if(!Set.of("template-kwargs","prompt","both","none").contains(v))throw new IllegalArgumentException("Invalid no-think mode");
        return v;
    }
    public boolean loopback(){
        try{for(Role r:Role.values())if(!Set.of("127.0.0.1","localhost","[::1]","::1").contains(baseUri(r).getHost()))return false;return true;}
        catch(RuntimeException e){return false;}
    }
}
