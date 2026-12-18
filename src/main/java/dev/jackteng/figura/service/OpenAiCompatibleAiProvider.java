package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;

/**
 * Local OpenAI-compatible server (llama.cpp llama-server, vLLM, LM Studio...): base URL ends with /v1,
 * calls {base}/chat/completions and {base}/embeddings. Never a paid hosted API: the operator points it
 * at an existing self-hosted service. Output is still validated against the server-owned schema.
 */
@Component
public class OpenAiCompatibleAiProvider implements AiProvider {
    private final AiSettings settings;
    private final ObjectMapper json;
    private final AiHttpClient http;
    /** One breaker per role: chat and embedding may be different services even with the same provider type. */
    private final java.util.Map<AiSettings.Role,AiCircuitBreaker> breakers=new java.util.EnumMap<>(java.util.Map.of(AiSettings.Role.CHAT,new AiCircuitBreaker(),AiSettings.Role.EMBED,new AiCircuitBreaker()));
    public OpenAiCompatibleAiProvider(AiSettings settings,ObjectMapper json){this.settings=settings;this.json=json;this.http=new AiHttpClient(json,settings.connectTimeout());}
    public boolean circuitOpen(){return breakers.values().stream().anyMatch(AiCircuitBreaker::open);}
    public boolean circuitOpen(AiSettings.Role role){return breakers.get(role).open();}
    private <T> T call(AiSettings.Role role,Supplier<T> action){
        var breaker=breakers.get(role);long admitted=breaker.check();
        try{T result=action.get();breaker.success(admitted);return result;}
        catch(RuntimeException e){breaker.failure(admitted);if(e instanceof AiProvider.InvalidOutput invalid)throw invalid;throw new IllegalStateException("AI unavailable");}
    }
    public List<float[]> embed(List<String> text){return call(AiSettings.Role.EMBED,()->{
        if(!settings.enabled())throw new IllegalStateException();
        if(settings.embedModel().isBlank()||text.isEmpty()||text.size()>16)throw new IllegalArgumentException();
        var body=Map.of("model",settings.embedModel(),"input",text,"encoding_format","float");
        var data=http.post(settings.baseUri(AiSettings.Role.EMBED),"/embeddings",body,settings.embedTimeout(),settings.authHeaders(AiSettings.Role.EMBED)).path("data");
        if(!data.isArray()||data.size()!=text.size())throw new IllegalArgumentException();
        // Servers may return rows out of order; "index" is authoritative and must cover 0..n-1 exactly once.
        JsonNode[] rows=new JsonNode[text.size()];
        for(var item:data){var index=item.path("index");if(!index.isIntegralNumber()||!index.canConvertToInt()||index.asInt()<0||index.asInt()>=rows.length||rows[index.asInt()]!=null)throw new IllegalArgumentException();rows[index.asInt()]=item.path("embedding");}
        return AiHttpClient.vectors(Arrays.asList(rows),text.size());
    });}

    public JsonNode chatJson(String system,String user,JsonNode schema){return call(AiSettings.Role.CHAT,()->{
        if(!settings.enabled())throw new IllegalStateException();
        if(settings.chatModel().isBlank())throw new IllegalArgumentException();
        String format=settings.openAiResponseFormat(),noThink=settings.openAiNoThink();
        String systemText=system;
        // Without server-side schema enforcement the model still needs the exact shape; validation below stays authoritative.
        if(!format.equals("json_schema"))systemText+="\n只輸出一個符合此 JSON Schema 的 JSON 物件，不要其他文字：\n"+schema;
        String userText=noThink.equals("prompt")||noThink.equals("both")?user+"\n/no_think":user;
        var body=new LinkedHashMap<String,Object>();
        body.put("model",settings.chatModel());body.put("stream",false);body.put("max_tokens",settings.chatMaxTokens());
        body.put("messages",List.of(Map.of("role","system","content",systemText),Map.of("role","user","content",userText)));
        switch(format){
            case "json_schema" -> body.put("response_format",Map.of("type","json_schema","json_schema",Map.of("name","figura_output","strict",true,"schema",schema)));
            case "json_object" -> body.put("response_format",Map.of("type","json_object"));
            default -> {}
        }
        if(noThink.equals("template-kwargs")||noThink.equals("both"))body.put("chat_template_kwargs",Map.of("enable_thinking",false));
        var response=http.post(settings.baseUri(AiSettings.Role.CHAT),"/chat/completions",body,settings.chatTimeout(),settings.authHeaders(AiSettings.Role.CHAT));
        var choices=response.path("choices");
        if(!choices.isArray()||choices.isEmpty())throw new IllegalArgumentException();
        var content=choices.get(0).path("message").path("content");
        if(!content.isTextual())throw new AiProvider.InvalidOutput();
        try{
            var result=AiModelOutput.parse(json,clean(content.textValue()).getBytes(StandardCharsets.UTF_8));
            AiModelOutput.validate(result,schema);return result;
        }catch(IllegalArgumentException e){throw new AiProvider.InvalidOutput();}
    });}

    /**
     * Drops one leading Qwen3 think block and one surrounding Markdown fence with linear string scans
     * (no backtracking regex on model output); anything else must be the JSON itself.
     */
    static String clean(String content){
        String s=content.strip();
        if(s.startsWith("<think>")){int end=s.indexOf("</think>");if(end<0)return s;s=s.substring(end+"</think>".length()).strip();}
        if(s.startsWith("```")&&s.length()>=6&&s.endsWith("```")){
            int firstLine=s.indexOf('\n');if(firstLine<0||firstLine>=s.length()-3)return s;
            String tag=s.substring(3,firstLine).strip();if(!tag.isEmpty()&&!tag.equalsIgnoreCase("json"))return s;
            return s.substring(firstLine+1,s.length()-3).strip();
        }
        return s;
    }
}
