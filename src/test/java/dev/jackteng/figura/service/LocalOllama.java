package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

/** Test-only loopback server; captured prompts stay in test memory. No model downloads. */
public final class LocalOllama implements AutoCloseable {
    private final ObjectMapper json=new ObjectMapper();private final HttpServer server;private final ExecutorService executor=Executors.newCachedThreadPool();
    public final List<JsonNode> chats=new CopyOnWriteArrayList<>(),embeds=new CopyOnWriteArrayList<>();
    public volatile Function<JsonNode,String> chat;
    public volatile Function<String,float[]> embedding=LocalOllama::hashVector;
    public volatile Runnable beforeEmbed=()->{};
    public volatile long delayMs;public volatile int status=200;public volatile boolean oversized,slowBody,reverseEmbeddings;
    /** OpenAI-compatible replies: text prepended to content (e.g. an empty Qwen3 think block). */
    public volatile String chatPrefix="";
    public final List<String> authorizations=new CopyOnWriteArrayList<>();
    public LocalOllama() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.setExecutor(executor);
        reset();server.createContext("/api/",exchange->{
            try {
                JsonNode request=json.readTree(exchange.getRequestBody());Object response;
                if(exchange.getRequestURI().getPath().equals("/api/embed")) {
                    embeds.add(request);beforeEmbed.run();var vectors=new ArrayList<float[]>();for(var text:request.path("input"))vectors.add(embedding.apply(text.asText()));response=Map.of("embeddings",vectors);
                }else {chats.add(request);response=Map.of("message",Map.of("content",chat.apply(request)));}
                if(delayMs>0)Thread.sleep(delayMs);
                byte[] bytes=oversized?new byte[1048577]:json.writeValueAsBytes(response);
                exchange.sendResponseHeaders(status,bytes.length);
                if(slowBody){exchange.getResponseBody().write(bytes,0,1);exchange.getResponseBody().flush();Thread.sleep(2000);exchange.getResponseBody().write(bytes,1,bytes.length-1);}else exchange.getResponseBody().write(bytes);
            }catch(Exception ignored){ /* Client cancellation is expected in timeout tests. */ }finally{exchange.close();}
        });server.createContext("/v1/",exchange->{
            try {
                JsonNode request=json.readTree(exchange.getRequestBody());Object response;
                authorizations.add(Objects.toString(exchange.getRequestHeaders().getFirst("Authorization"),""));
                if(exchange.getRequestURI().getPath().equals("/v1/embeddings")) {
                    embeds.add(request);beforeEmbed.run();var rows=new ArrayList<Map<String,Object>>();int i=0;
                    for(var text:request.path("input"))rows.add(Map.of("object","embedding","index",i++,"embedding",embedding.apply(text.asText())));
                    if(reverseEmbeddings)Collections.reverse(rows);
                    response=Map.of("object","list","data",rows);
                }else {
                    chats.add(request);
                    // Present the request to the shared chat function in Ollama shape (format + raw user JSON).
                    var adapted=json.createObjectNode();var schema=request.path("response_format").path("json_schema").path("schema");
                    adapted.set("format",schema.isMissingNode()?json.createObjectNode().set("properties",json.createObjectNode()):schema);
                    var messages=json.createArrayNode();for(var m:request.path("messages")){var copy=m.deepCopy();if(copy.isObject())((com.fasterxml.jackson.databind.node.ObjectNode)copy).put("content",m.path("content").asText().replaceFirst("\\n/no_think$",""));messages.add(copy);}
                    adapted.set("messages",messages);
                    response=Map.of("choices",List.of(Map.of("index",0,"message",Map.of("role","assistant","content",chatPrefix+chat.apply(adapted)))));
                }
                if(delayMs>0)Thread.sleep(delayMs);
                byte[] bytes=oversized?new byte[1048577]:json.writeValueAsBytes(response);
                exchange.sendResponseHeaders(status,bytes.length);exchange.getResponseBody().write(bytes);
            }catch(Exception ignored){ /* Client cancellation is expected in timeout tests. */ }finally{exchange.close();}
        });server.start();
    }
    public String url(){return "http://127.0.0.1:"+server.getAddress().getPort();}
    public void reset(){chats.clear();embeds.clear();authorizations.clear();chatPrefix="";reverseEmbeddings=false;delayMs=0;status=200;oversized=false;slowBody=false;embedding=LocalOllama::hashVector;beforeEmbed=()->{};chat=r->{
        var properties=r.path("format").path("properties");
        if(properties.has("summary"))return "{\"summary\":\"合成摘要，數字以報表為準\"}";
        if(properties.has("tool"))return "{\"tool\":\"sales\",\"params\":{\"from\":\"2026-01-01\",\"to\":\"2026-02-01\"}}";
        if(properties.has("title"))return "{\"title\":\"合成標題\",\"subtitle\":\"\",\"description\":\"員工提供的事實\",\"specs\":[],\"tags\":[],\"missingFacts\":[\"尺寸未提供\"]}";
        try {var prompt=json.readTree(r.path("messages").get(1).path("content").asText());return json.writeValueAsString(Map.of("answer","依發布政策內容整理","usedChunkIds",List.of(prompt.path("chunks").get(0).path("id").asText())));}catch(Exception e){return "{}";}
    };}
    /** Bag of Unicode code points, stable SHA buckets; identical text always yields identical float32 values. */
    public static float[] hashVector(String text) {
        float[] out=new float[64];text.codePoints().filter(c->!Character.isWhitespace(c)).forEach(c->{try{byte[] hash=MessageDigest.getInstance("SHA-256").digest(new String(Character.toChars(c)).getBytes(StandardCharsets.UTF_8));out[(hash[0]&255)%64]++;}catch(Exception e){throw new IllegalStateException(e);}});if(text.isBlank())out[0]=1;return out;
    }
    public void close(){server.stop(0);executor.shutdownNow();}
}
