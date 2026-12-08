package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.util.*;
import java.util.function.Supplier;

/** Ollama native API (/api/embed, /api/chat). Kept as-is for existing Ollama deployments. */
@Component
public class OllamaAiProvider implements AiProvider {
    private final AiSettings settings;
    private final ObjectMapper json;
    private final AiHttpClient http;
    private final AiCircuitBreaker breaker=new AiCircuitBreaker();
    public OllamaAiProvider(AiSettings settings,ObjectMapper json){this.settings=settings;this.json=json;this.http=new AiHttpClient(json);}
    public boolean circuitOpen(){return breaker.open();}
    private <T> T call(Supplier<T> action){
        breaker.check();
        try{T result=action.get();breaker.success();return result;}
        catch(RuntimeException e){breaker.failure();if(e instanceof AiProvider.InvalidOutput invalid)throw invalid;throw new IllegalStateException("AI unavailable");}
    }
    private JsonNode post(AiSettings.Role role,String path,Object body,Duration timeout){
        if(!settings.enabled())throw new IllegalStateException("AI unavailable");
        return http.post(settings.baseUri(role),path,body,timeout,settings.authHeaders(role));
    }
    public List<float[]> embed(List<String> text){return call(()->{
        if(settings.embedModel().isBlank()||text.isEmpty()||text.size()>16)throw new IllegalArgumentException();
        var node=post(AiSettings.Role.EMBED,"/api/embed",Map.of("model",settings.embedModel(),"input",text,"stream",false),settings.embedTimeout()).path("embeddings");
        if(!node.isArray())throw new IllegalArgumentException();
        var rows=new ArrayList<JsonNode>();node.forEach(rows::add);
        return AiHttpClient.vectors(rows,text.size());
    });}
    /** think=false: thinking models (qwen3) answer 5–10x faster with about the same accuracy on these JSON tasks; other models ignore it. */
    public JsonNode chatJson(String system,String user,JsonNode schema){return call(()->{
        if(settings.chatModel().isBlank())throw new IllegalArgumentException();
        var response=post(AiSettings.Role.CHAT,"/api/chat",Map.of("model",settings.chatModel(),"stream",false,"think",false,"format",schema,"messages",List.of(Map.of("role","system","content",system),Map.of("role","user","content",user))),settings.chatTimeout());
        var content=response.path("message").path("content");if(!content.isTextual())throw new IllegalArgumentException();
        try {var result=AiModelOutput.parse(json,content.textValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            AiModelOutput.validate(result,schema);return result;
        }catch(IllegalArgumentException e){throw new AiProvider.InvalidOutput();}
    });}
}
