package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Firebase Cloud Messaging HTTP v1 sender (free tier) with JDK only: service-account JWT (RS256) →
 * OAuth access token (cached) → messages:send. The service-account file stays on the server (path
 * setting); its contents are never logged or returned.
 */
@Component
public class FcmSender {
    private static final Base64.Encoder B64=Base64.getUrlEncoder().withoutPadding();
    private final Environment env;private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    private String token;private Instant tokenUntil=Instant.MIN;private Account account;
    record Account(String clientEmail,PrivateKey key,String tokenUri,String projectId) {}
    public FcmSender(Environment env,ObjectMapper json){this.env=env;this.json=json;}

    public boolean configured(){return env.getProperty("shop.push.fcm.enabled",Boolean.class,false)&&!env.getProperty("shop.push.fcm.service-account-path","").isBlank();}

    public PushProvider.Outcome send(String deliveryKey,String deviceToken,PushMessage message){
        if(!configured())return PushProvider.Outcome.RETRY;
        try{
            var acct=account();
            String base=env.getProperty("shop.push.fcm.base-url","https://fcm.googleapis.com").replaceAll("/+$","");
            var body=Map.of("message",Map.of("token",deviceToken,
                "notification",Map.of("title",message.title(),"body",message.body()),
                "data",message.asMap(),
                "android",Map.of("collapse_key",message.tag(),"priority","normal","notification",Map.of("tag",message.tag(),"channel_id","figura_default"))));
            for(int attempt=0;attempt<2;attempt++){
                var request=HttpRequest.newBuilder(URI.create(base+"/v1/projects/"+URLEncoder.encode(acct.projectId(),StandardCharsets.UTF_8)+"/messages:send"))
                    .timeout(Duration.ofSeconds(10)).header("Authorization","Bearer "+accessToken(acct)).header("Content-Type","application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
                var response=http.send(request,HttpResponse.BodyHandlers.ofByteArray());
                int status=response.statusCode();
                if(status==200)return PushProvider.Outcome.SENT;
                if(status==401&&attempt==0){synchronized(this){tokenUntil=Instant.MIN;}continue;}// expired/revoked token: refresh once
                String code=errorCode(response.body());
                if(status==404||"UNREGISTERED".equals(code))return PushProvider.Outcome.UNREGISTERED;
                if(status==400&&("INVALID_ARGUMENT".equals(code)))return PushProvider.Outcome.GONE;// malformed/foreign token
                return PushProvider.Outcome.RETRY;// 429, 5xx, 403 (configuration) and anything unexpected
            }
            return PushProvider.Outcome.RETRY;
        }catch(InterruptedException e){Thread.currentThread().interrupt();return PushProvider.Outcome.RETRY;}
        catch(Exception e){return PushProvider.Outcome.RETRY;}
    }

    private String errorCode(byte[] body){
        try{
            JsonNode root=json.readTree(body);
            for(var d:root.path("error").path("details"))if(d.has("errorCode"))return d.path("errorCode").asText();
            return root.path("error").path("status").asText(null);
        }catch(Exception e){return null;}
    }

    synchronized Account account()throws Exception{
        if(account!=null)return account;
        JsonNode sa=json.readTree(Files.readAllBytes(Path.of(env.getProperty("shop.push.fcm.service-account-path"))));
        if(!"service_account".equals(sa.path("type").asText()))throw new IllegalStateException("not a service account");
        String pem=sa.path("private_key").asText().replaceAll("-----(BEGIN|END) PRIVATE KEY-----","").replaceAll("\\s","");
        var key=KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
        String project=env.getProperty("shop.push.fcm.project-id","").isBlank()?sa.path("project_id").asText():env.getProperty("shop.push.fcm.project-id");
        String tokenUri=sa.path("token_uri").asText("https://oauth2.googleapis.com/token");
        URI u=URI.create(tokenUri);
        if(!"https".equals(u.getScheme())&&!List.of("127.0.0.1","localhost").contains(u.getHost()))throw new IllegalStateException("token_uri must be https");
        account=new Account(sa.path("client_email").asText(),key,tokenUri,project);
        return account;
    }

    synchronized String accessToken(Account acct)throws Exception{
        if(token!=null&&Instant.now().isBefore(tokenUntil))return token;
        long now=Instant.now().getEpochSecond();
        String header=B64.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String claims=B64.encodeToString(json.writeValueAsBytes(Map.of("iss",acct.clientEmail(),"scope","https://www.googleapis.com/auth/firebase.messaging","aud",acct.tokenUri(),"iat",now,"exp",now+3600)));
        var sig=Signature.getInstance("SHA256withRSA");sig.initSign(acct.key());sig.update((header+"."+claims).getBytes(StandardCharsets.US_ASCII));
        String assertion=header+"."+claims+"."+B64.encodeToString(sig.sign());
        String form="grant_type="+URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer",StandardCharsets.UTF_8)+"&assertion="+assertion;
        var response=http.send(HttpRequest.newBuilder(URI.create(acct.tokenUri())).timeout(Duration.ofSeconds(10)).header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build(),HttpResponse.BodyHandlers.ofByteArray());
        if(response.statusCode()!=200)throw new IllegalStateException("token "+response.statusCode());
        JsonNode t=json.readTree(response.body());
        token=t.path("access_token").asText();if(token.isEmpty())throw new IllegalStateException("no token");
        tokenUntil=Instant.now().plusSeconds(Math.max(60,t.path("expires_in").asLong(3600))-60);
        return token;
    }
}
