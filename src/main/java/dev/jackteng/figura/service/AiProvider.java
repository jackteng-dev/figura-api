package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

public interface AiProvider {
    /** Distinguishes unusable model JSON from transport/unavailable failures without retaining raw output. */
    final class InvalidOutput extends IllegalStateException {
        public InvalidOutput(){super("Invalid AI response");}
    }
    List<float[]> embed(List<String> text);
    JsonNode chatJson(String system,String user,JsonNode schema);
    boolean circuitOpen();
    /** Breaker state of one role (chat may be a remote GPU host while embedding stays local). */
    default boolean circuitOpen(AiSettings.Role role){return circuitOpen();}
}
