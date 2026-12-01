package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import java.util.*;

/** Small fixed JSON-schema subset used by the three server-owned schemas below. Fail closed. */
public final class AiModelOutput {
    private AiModelOutput(){}
    public static JsonNode parse(ObjectMapper json,byte[] bytes){
        if(bytes.length>1048576)throw new IllegalArgumentException("Invalid AI response");
        try(var parser=json.getFactory().createParser(bytes)){
            parser.enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            JsonNode node=json.readTree(parser);if(node==null||parser.nextToken()!=null)throw new IllegalArgumentException();return node;
        }catch(Exception e){throw new IllegalArgumentException("Invalid AI response");}
    }
    private static JsonNode schema(String text){try{return new ObjectMapper().readTree(text);}catch(Exception e){throw new ExceptionInInitializerError(e);}}
    public static final JsonNode RAG=schema("""
        {"type":"object","additionalProperties":false,"required":["answer","usedChunkIds"],"properties":{
          "answer":{"type":"string","minLength":1,"maxLength":1200},
          "usedChunkIds":{"type":"array","minItems":1,"maxItems":4,"items":{"type":"string","maxLength":36}}}}
        """);
    public static final JsonNode DRAFT=schema("""
        {"type":"object","additionalProperties":false,"required":["title","subtitle","description","specs","tags","missingFacts"],"properties":{
          "title":{"type":"string","maxLength":120},"subtitle":{"type":"string","maxLength":120},"description":{"type":"string","maxLength":4000},
          "specs":{"type":"array","maxItems":20,"items":{"type":"object","additionalProperties":false,"required":["name","value"],"properties":{"name":{"type":"string","maxLength":60},"value":{"type":"string","maxLength":200}}}},
          "tags":{"type":"array","maxItems":12,"items":{"type":"string","maxLength":30}},
          "missingFacts":{"type":"array","maxItems":20,"items":{"type":"string","maxLength":4000}}}}
        """);
    public static final JsonNode TOOL=schema("""
        {"type":"object","additionalProperties":false,"required":["tool","params"],"properties":{
          "tool":{"type":"string","maxLength":60},"params":{"type":"object","additionalProperties":false,"properties":{
          "from":{"type":"string","maxLength":10},"to":{"type":"string","maxLength":10},"threshold":{"type":"integer","minimum":0,"maximum":100}}}}}
        """);
    public static final JsonNode SUMMARY=schema("""
        {"type":"object","additionalProperties":false,"required":["summary"],"properties":{"summary":{"type":"string","minLength":1,"maxLength":1500}}}
        """);
    public static void validate(JsonNode node,JsonNode schema){
        switch(schema.path("type").asText()){
            case "object" -> {
                if(!node.isObject())throw invalid();
                for(var required:schema.path("required"))if(!node.has(required.asText()))throw invalid();
                var fields=node.fields();while(fields.hasNext()){var f=fields.next();var property=schema.path("properties").get(f.getKey());if(property==null)throw invalid();validate(f.getValue(),property);}
            }
            case "array" -> {if(!node.isArray()||node.size()<schema.path("minItems").asInt(0)||node.size()>schema.path("maxItems").asInt(Integer.MAX_VALUE))throw invalid();for(var item:node)validate(item,schema.path("items"));}
            case "string" -> {if(!node.isTextual())throw invalid();String s=node.textValue();int length=s.codePointCount(0,s.length());if(length<schema.path("minLength").asInt(0)||length>schema.path("maxLength").asInt(Integer.MAX_VALUE))throw invalid();}
            case "integer" -> {if(!node.isIntegralNumber()||!node.canConvertToInt()||node.asInt()<schema.path("minimum").asInt(Integer.MIN_VALUE)||node.asInt()>schema.path("maximum").asInt(Integer.MAX_VALUE))throw invalid();}
            default -> throw invalid();
        }
    }
    public static List<String> usedChunks(JsonNode output,Set<String> offered){
        validate(output,RAG);var ids=new LinkedHashSet<String>();for(var id:output.path("usedChunkIds")){if(!offered.contains(id.asText()))throw invalid();ids.add(id.asText());}return List.copyOf(ids);
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid AI response");}
}
