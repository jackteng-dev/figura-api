package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import java.util.List;

/** Picks the configured backend per role at call time; an unknown provider fails closed like an outage. */
@Primary
@Component
public class RoutingAiProvider implements AiProvider {
    private final AiSettings settings;private final OllamaAiProvider ollama;private final OpenAiCompatibleAiProvider openAi;private final AiChatGate gate;
    public RoutingAiProvider(AiSettings settings,OllamaAiProvider ollama,OpenAiCompatibleAiProvider openAi,AiChatGate gate){this.settings=settings;this.ollama=ollama;this.openAi=openAi;this.gate=gate;}
    AiProvider forRole(AiSettings.Role role){
        String p;
        try{p=settings.provider(role);}catch(RuntimeException e){throw new IllegalStateException("AI unavailable");}
        return AiSettings.OPENAI_COMPATIBLE.equals(p)?openAi:ollama;
    }
    public List<float[]> embed(List<String> text){return forRole(AiSettings.Role.EMBED).embed(text);}
    /**
     * Open chat breaker: fails at once, before taking a concurrency slot (no request, no waiting).
     * Otherwise bounded by {@link AiChatGate}: a full queue is {@link AiChatGate.Busy} (429).
     */
    public JsonNode chatJson(String system,String user,JsonNode schema){
        var provider=forRole(AiSettings.Role.CHAT);
        if(circuitOpen(AiSettings.Role.CHAT))throw new IllegalStateException("AI unavailable");
        return gate.run(()->provider.chatJson(system,user,schema));
    }
    private boolean open(AiSettings.Role role){var p=forRole(role);return p==openAi?openAi.circuitOpen(role):ollama.circuitOpen(role);}
    @Override public boolean circuitOpen(AiSettings.Role role){try{return open(role);}catch(RuntimeException e){return true;}}
    public boolean circuitOpen(){
        try{return open(AiSettings.Role.CHAT)||open(AiSettings.Role.EMBED);}
        catch(RuntimeException e){return true;}
    }
}
