package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Real Web Push sender with JDK crypto only: VAPID (RFC 8292, ES256) and aes128gcm payload encryption
 * (RFC 8291). Endpoints come from browsers, so only well-known push-service hosts are contacted
 * (configurable), redirects are not followed and every call has a hard timeout.
 */
@Component
public class WebPushSender {
    static final List<String> DEFAULT_HOSTS=List.of("fcm.googleapis.com","updates.push.services.mozilla.com","*.notify.windows.com","web.push.apple.com","*.push.apple.com");
    private static final Base64.Encoder B64=Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder D64=Base64.getUrlDecoder();
    private final Environment env;private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    public WebPushSender(Environment env,ObjectMapper json){this.env=env;this.json=json;}

    public boolean configured(){
        return env.getProperty("shop.push.web.enabled",Boolean.class,false)&&!env.getProperty("shop.push.web.public-key","").isBlank()
            &&!env.getProperty("shop.push.web.private-key","").isBlank()&&!env.getProperty("shop.push.web.subject","").isBlank();
    }

    public PushProvider.Outcome send(String deliveryKey,Map<String,String> subscription,PushMessage message){
        if(!configured())return PushProvider.Outcome.RETRY;
        try{
            URI endpoint=URI.create(subscription.get("endpoint"));
            if(!"https".equals(endpoint.getScheme())||!hostAllowed(endpoint.getHost()))return PushProvider.Outcome.UNREGISTERED;
            byte[] uaPublic=D64.decode(subscription.get("p256dh")),auth=D64.decode(subscription.get("auth"));
            var kpg=KeyPairGenerator.getInstance("EC");kpg.initialize(new ECGenParameterSpec("secp256r1"));
            byte[] salt=new byte[16];new SecureRandom().nextBytes(salt);
            byte[] body=encrypt(json.writeValueAsBytes(message.asMap()),uaPublic,auth,kpg.generateKeyPair(),salt);
            String audience=endpoint.getScheme()+"://"+endpoint.getHost()+(endpoint.getPort()>0?":"+endpoint.getPort():"");
            String vapid=vapidJwt(audience,env.getProperty("shop.push.web.subject"),Instant.now().plusSeconds(12*3600),privateKey(),publicKeyBytes());
            var request=HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10))
                .header("Content-Encoding","aes128gcm").header("Content-Type","application/octet-stream")
                .header("TTL",env.getProperty("shop.push.web.ttl-seconds","86400")).header("Urgency","normal")
                .header("Topic",B64.encodeToString(MessageDigest.getInstance("SHA-256").digest(deliveryKey.getBytes(StandardCharsets.UTF_8))).substring(0,32))
                .header("Authorization","vapid t="+vapid+", k="+env.getProperty("shop.push.web.public-key").trim())
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            int status=http.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
            if(status>=200&&status<300)return PushProvider.Outcome.SENT;
            if(status==404||status==410)return PushProvider.Outcome.GONE;
            return PushProvider.Outcome.RETRY;
        }catch(InterruptedException e){Thread.currentThread().interrupt();return PushProvider.Outcome.RETRY;}
        catch(Exception e){return PushProvider.Outcome.RETRY;}
    }

    boolean hostAllowed(String host){
        if(host==null)return false;
        String h=host.toLowerCase(Locale.ROOT);
        var list=env.getProperty("shop.push.web.allowed-hosts");
        for(String p:list==null||list.isBlank()?DEFAULT_HOSTS:Arrays.asList(list.split(","))){
            String pattern=p.trim().toLowerCase(Locale.ROOT);if(pattern.isEmpty())continue;
            if(pattern.startsWith("*.")?h.endsWith(pattern.substring(1))&&h.length()>pattern.length()-1:h.equals(pattern))return true;
        }
        return false;
    }

    private byte[] publicKeyBytes(){return D64.decode(env.getProperty("shop.push.web.public-key").trim());}
    private ECPrivateKey privateKey()throws GeneralSecurityException{
        byte[] d=D64.decode(env.getProperty("shop.push.web.private-key").trim());
        var params=AlgorithmParameters.getInstance("EC");params.init(new ECGenParameterSpec("secp256r1"));
        return (ECPrivateKey)KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(new BigInteger(1,d),params.getParameterSpec(ECParameterSpec.class)));
    }

    /** RFC 8292 JWT; ES256 signature in JOSE (r||s) form. */
    static String vapidJwt(String audience,String subject,Instant expires,PrivateKey key,byte[] publicKey)throws Exception{
        String header=B64.encodeToString("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
        String claims=B64.encodeToString(new ObjectMapper().writeValueAsBytes(Map.of("aud",audience,"exp",expires.getEpochSecond(),"sub",subject)));
        var sig=Signature.getInstance("SHA256withECDSAinP1363Format");sig.initSign(key);sig.update((header+"."+claims).getBytes(StandardCharsets.US_ASCII));
        return header+"."+claims+"."+B64.encodeToString(sig.sign());
    }

    /** RFC 8291 §3–4: single aes128gcm record, record size 4096, no padding. */
    static byte[] encrypt(byte[] plaintext,byte[] uaPublic,byte[] authSecret,KeyPair asKeys,byte[] salt)throws Exception{
        if(uaPublic.length!=65||uaPublic[0]!=4||authSecret.length!=16||salt.length!=16)throw new IllegalArgumentException("bad subscription keys");
        if(plaintext.length>3993)throw new IllegalArgumentException("payload too large");
        byte[] asPublic=uncompressed((ECPublicKey)asKeys.getPublic());
        var ka=KeyAgreement.getInstance("ECDH");ka.init(asKeys.getPrivate());ka.doPhase(decodePoint(uaPublic,((ECPublicKey)asKeys.getPublic()).getParams()),true);
        byte[] ecdh=ka.generateSecret();
        byte[] prkKey=hmac(authSecret,ecdh);
        byte[] ikm=hmac(prkKey,concat("WebPush: info\0".getBytes(StandardCharsets.US_ASCII),uaPublic,asPublic,new byte[]{1}));
        byte[] prk=hmac(salt,ikm);
        byte[] cek=Arrays.copyOf(hmac(prk,concat("Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII),new byte[]{1})),16);
        byte[] nonce=Arrays.copyOf(hmac(prk,concat("Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII),new byte[]{1})),12);
        var aes=Cipher.getInstance("AES/GCM/NoPadding");aes.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(cek,"AES"),new GCMParameterSpec(128,nonce));
        byte[] record=aes.doFinal(concat(plaintext,new byte[]{2}));
        return concat(salt,ByteBuffer.allocate(4).putInt(4096).array(),new byte[]{65},asPublic,record);
    }
    static byte[] hmac(byte[] key,byte[] data)throws Exception{var m=Mac.getInstance("HmacSHA256");m.init(new SecretKeySpec(key,"HmacSHA256"));return m.doFinal(data);}
    static byte[] concat(byte[]... parts){var out=new ByteArrayOutputStream();for(var p:parts)out.writeBytes(p);return out.toByteArray();}
    static byte[] uncompressed(ECPublicKey key){
        byte[] x=unsigned(key.getW().getAffineX()),y=unsigned(key.getW().getAffineY());
        return concat(new byte[]{4},x,y);
    }
    private static byte[] unsigned(BigInteger v){byte[] b=v.toByteArray(),out=new byte[32];int n=Math.min(32,b.length);System.arraycopy(b,b.length-n,out,32-n,n);return out;}
    static PublicKey decodePoint(byte[] point,ECParameterSpec params)throws GeneralSecurityException{
        var w=new ECPoint(new BigInteger(1,Arrays.copyOfRange(point,1,33)),new BigInteger(1,Arrays.copyOfRange(point,33,65)));
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(w,params));
    }
}
