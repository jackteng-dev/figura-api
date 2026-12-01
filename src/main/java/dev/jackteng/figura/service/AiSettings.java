package dev.jackteng.figura.service;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.time.Duration;

/** Explicit opt-ins; no model, credentials or model weights in the repository. */
@Component
public class AiSettings {
    private final Environment env;
    public AiSettings(Environment env) { this.env=env; }
    private String value(String key,String fallback) { return env.getProperty("shop.ai."+key,fallback); }
    public boolean enabled(){return Boolean.parseBoolean(value("enabled","false"));}
    public boolean supportEnabled(){return Boolean.parseBoolean(value("support-enabled","false"));}
    public boolean imageSearchEnabled(){return Boolean.parseBoolean(value("image-search-enabled","false"));}
    public boolean indexWorkerEnabled(){return Boolean.parseBoolean(value("index-worker-enabled","false"));}
    public String embedModel(){return value("embed-model","").trim();}
    public String chatModel(){return value("chat-model","").trim();}
    public Duration chatTimeout(){return org.springframework.boot.convert.DurationStyle.detectAndParse(value("chat-timeout","25s"));}
    public double semanticMinScore(){return Double.parseDouble(value("semantic-min-score","0.35"));}
    public URI baseUri(){
        URI uri=URI.create(value("base-url","http://127.0.0.1:11434"));
        if(!java.util.Set.of("http","https").contains(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null)
            throw new IllegalArgumentException("Invalid AI endpoint");
        return uri;
    }
    public boolean loopback(){try{return java.util.Set.of("127.0.0.1","localhost","[::1]","::1").contains(baseUri().getHost());}catch(RuntimeException e){return false;}}
}
