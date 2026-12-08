package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import java.util.List;

/** Picks the configured backend per role at call time; an unknown provider fails closed like an outage. */
@Primary
@Component
public class RoutingAiProvider implements AiProvider {
    private final AiSettings settings;private final OllamaAiProvider ollama;private final OpenAiCompatibleAiProvider openAi;
    public RoutingAiProvider(AiSettings settings,OllamaAiProvider ollama,OpenAiCompatibleAiProvider openAi){this.settings=settings;this.ollama=ollama;this.openAi=openAi;}
    AiProvider forRole(AiSettings.Role role){
        String p;
        try{p=settings.provider(role);}catch(RuntimeException e){throw new IllegalStateException("AI unavailable");}
        return AiSettings.OPENAI_COMPATIBLE.equals(p)?openAi:ollama;
    }
    public List<float[]> embed(List<String> text){return forRole(AiSettings.Role.EMBED).embed(text);}
    public JsonNode chatJson(String system,String user,JsonNode schema){return forRole(AiSettings.Role.CHAT).chatJson(system,user,schema);}
    private boolean open(AiSettings.Role role){var p=forRole(role);return p==openAi?openAi.circuitOpen(role):ollama.circuitOpen(role);}
    public boolean circuitOpen(){
        try{return open(AiSettings.Role.CHAT)||open(AiSettings.Role.EMBED);}
        catch(RuntimeException e){return true;}
    }
}
