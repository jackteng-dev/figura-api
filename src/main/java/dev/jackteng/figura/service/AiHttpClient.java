package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

/**
 * Shared bounded JSON POST for local model servers: whole-request deadline, 1 MiB body cap,
 * no redirects, and failure messages that never carry model input, output, URL or credentials.
 */
final class AiHttpClient {
    private final ObjectMapper json;
    private final HttpClient http;
    AiHttpClient(ObjectMapper json){this(json,Duration.ofSeconds(2));}
    AiHttpClient(ObjectMapper json,Duration connect){
        this.json=json;
        if(connect.isZero()||connect.isNegative()||connect.compareTo(Duration.ofSeconds(30))>0)throw new IllegalArgumentException("Invalid AI connect timeout");
        this.http=HttpClient.newBuilder().connectTimeout(connect).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    JsonNode post(URI base,String path,Object body,Duration timeout,Map<String,String> headers){
        if(timeout.isZero()||timeout.isNegative())throw new IllegalStateException("AI unavailable");
        CompletableFuture<HttpResponse<byte[]>> future=null;
        try{
            URI uri=URI.create(base.toString().replaceAll("/+$","")+path);
            var request=HttpRequest.newBuilder(uri).timeout(timeout).header("Content-Type","application/json");
            headers.forEach(request::header);
            request.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
            future=http.sendAsync(request.build(),info->new BoundedBody());
            var response=future.get(timeout.toMillis(),TimeUnit.MILLISECONDS);
            if(response.statusCode()!=200)throw new IllegalStateException();
            return AiModelOutput.parse(json,response.body());
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("AI unavailable");}
        catch(Exception e){throw new IllegalStateException("AI unavailable");}
        finally{if(future!=null&&!future.isDone())future.cancel(true);}
    }

    /** Rows of numbers into normalized-checked float vectors; all rows must share one dimension. */
    static List<float[]> vectors(List<JsonNode> rows,int expected){
        if(rows.size()!=expected)throw new IllegalArgumentException();
        var out=new java.util.ArrayList<float[]>();int dim=-1;
        for(var row:rows){
            if(row==null||!row.isArray()||row.isEmpty()||row.size()>16384||dim!=-1&&dim!=row.size())throw new IllegalArgumentException();
            dim=row.size();float[] v=new float[dim];
            for(int i=0;i<dim;i++){if(!row.get(i).isNumber())throw new IllegalArgumentException();v[i]=(float)row.get(i).asDouble();}
            AiVectors.encode(v);out.add(v);
        }
        return out;
    }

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
