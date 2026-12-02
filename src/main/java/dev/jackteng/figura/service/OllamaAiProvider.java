package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

@Component
public class OllamaAiProvider implements AiProvider {
    private final AiSettings settings;
    private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final AiCircuitBreaker breaker=new AiCircuitBreaker();
    public OllamaAiProvider(AiSettings settings,ObjectMapper json){this.settings=settings;this.json=json;}
    public boolean circuitOpen(){return breaker.open();}
    private <T> T call(Supplier<T> action){
        breaker.check();
        try{T result=action.get();breaker.success();return result;}
        catch(RuntimeException e){breaker.failure();if(e instanceof AiProvider.InvalidOutput invalid)throw invalid;throw new IllegalStateException("AI unavailable");}
    }
    private JsonNode post(String path,Object body,Duration timeout){
        if(!settings.enabled()||timeout.isZero()||timeout.isNegative())throw new IllegalStateException("AI unavailable");
        CompletableFuture<HttpResponse<byte[]>> future=null;
        try{
            URI uri=URI.create(settings.baseUri().toString().replaceAll("/$","")+path);
            var request=HttpRequest.newBuilder(uri).timeout(timeout).header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
            future=http.sendAsync(request,info->new BoundedBody());
            var response=future.get(timeout.toMillis(),TimeUnit.MILLISECONDS);
            if(response.statusCode()!=200)throw new IllegalStateException();
            return AiModelOutput.parse(json,response.body());
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("AI unavailable");}
        catch(Exception e){throw new IllegalStateException("AI unavailable");}
        finally{if(future!=null&&!future.isDone())future.cancel(true);}
    }
    public List<float[]> embed(List<String> text){return call(()->{
        if(settings.embedModel().isBlank()||text.isEmpty()||text.size()>16)throw new IllegalArgumentException();
        var node=post("/api/embed",Map.of("model",settings.embedModel(),"input",text,"stream",false),Duration.ofSeconds(5)).path("embeddings");
        if(!node.isArray()||node.size()!=text.size())throw new IllegalArgumentException();
        List<float[]> out=new ArrayList<>();int dim=-1;
        for(var row:node){if(!row.isArray()||row.isEmpty()||row.size()>16384||dim!=-1&&dim!=row.size())throw new IllegalArgumentException();dim=row.size();float[] v=new float[dim];for(int i=0;i<dim;i++){if(!row.get(i).isNumber())throw new IllegalArgumentException();v[i]=(float)row.get(i).asDouble();}AiVectors.encode(v);out.add(v);}
        return out;
    });}
    /** think=false: thinking models (qwen3) answer 5–10x faster with about the same accuracy on these JSON tasks; other models ignore it. */
    public JsonNode chatJson(String system,String user,JsonNode schema){return call(()->{
        if(settings.chatModel().isBlank())throw new IllegalArgumentException();
        var response=post("/api/chat",Map.of("model",settings.chatModel(),"stream",false,"think",false,"format",schema,"messages",List.of(Map.of("role","system","content",system),Map.of("role","user","content",user))),settings.chatTimeout());
        var content=response.path("message").path("content");if(!content.isTextual())throw new IllegalArgumentException();
        try {var result=AiModelOutput.parse(json,content.textValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            AiModelOutput.validate(result,schema);return result;
        }catch(IllegalArgumentException e){throw new AiProvider.InvalidOutput();}
    });}
    /** Hard whole-body deadline above; cancel the subscription before allocating over 1 MiB. */
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate=HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;private long count;
        public CompletionStage<byte[]> getBody(){return delegate.getBody();}
        public void onSubscribe(Flow.Subscription s){subscription=s;delegate.onSubscribe(s);}
        public void onNext(List<ByteBuffer> buffers){for(var b:buffers)count+=b.remaining();if(count>1048576){subscription.cancel();delegate.onError(new IllegalArgumentException("AI response too large"));}else delegate.onNext(buffers);}
        public void onError(Throwable t){delegate.onError(t);}
        public void onComplete(){delegate.onComplete();}
    }
}
