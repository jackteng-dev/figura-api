package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class PushSendersTest {
    private static final Base64.Decoder D=Base64.getUrlDecoder();
    private static final Base64.Encoder E=Base64.getUrlEncoder().withoutPadding();
    private final ObjectMapper json=new ObjectMapper();

    private static ECParameterSpec p256()throws Exception{var p=AlgorithmParameters.getInstance("EC");p.init(new ECGenParameterSpec("secp256r1"));return p.getParameterSpec(ECParameterSpec.class);}
    private static KeyPair pair(String priv,String pub)throws Exception{
        var spec=p256();var kf=KeyFactory.getInstance("EC");
        return new KeyPair(WebPushSender.decodePoint(D.decode(pub),spec),kf.generatePrivate(new ECPrivateKeySpec(new BigInteger(1,D.decode(priv)),spec)));
    }

    /** RFC 8291 Appendix A test vector. */
    @Test void rfc8291TestVector()throws Exception{
        var as=pair("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw","BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8");
        byte[] out=WebPushSender.encrypt("When I grow up, I want to be a watermelon".getBytes(StandardCharsets.UTF_8),
            D.decode("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"),D.decode("BTBZMqHH6r4Tts7J_aSIgg"),as,D.decode("DGv6ra1nlYgDCS1FRnbzlw"));
        assertEquals("DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",E.encodeToString(out));
    }

    /** Independent receiver-side decryption of a random message (what the browser does). */
    @Test void browserCanDecryptRandomMessage()throws Exception{
        var kpg=KeyPairGenerator.getInstance("EC");kpg.initialize(new ECGenParameterSpec("secp256r1"));
        var ua=kpg.generateKeyPair();byte[] uaPub=WebPushSender.uncompressed((ECPublicKey)ua.getPublic()),auth=new byte[16];new SecureRandom().nextBytes(auth);
        byte[] salt=new byte[16];new SecureRandom().nextBytes(salt);
        byte[] body=WebPushSender.encrypt("{\"title\":\"測試\"}".getBytes(StandardCharsets.UTF_8),uaPub,auth,kpg.generateKeyPair(),salt);
        byte[] asPub=Arrays.copyOfRange(body,21,86);assertEquals(65,body[20]);
        var ka=KeyAgreement.getInstance("ECDH");ka.init(ua.getPrivate());ka.doPhase(WebPushSender.decodePoint(asPub,p256()),true);
        byte[] ikm=WebPushSender.hmac(WebPushSender.hmac(auth,ka.generateSecret()),WebPushSender.concat("WebPush: info\0".getBytes(StandardCharsets.US_ASCII),uaPub,asPub,new byte[]{1}));
        byte[] prk=WebPushSender.hmac(Arrays.copyOf(body,16),ikm);
        var aes=Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.DECRYPT_MODE,new SecretKeySpec(Arrays.copyOf(WebPushSender.hmac(prk,WebPushSender.concat("Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII),new byte[]{1})),16),"AES"),
            new GCMParameterSpec(128,Arrays.copyOf(WebPushSender.hmac(prk,WebPushSender.concat("Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII),new byte[]{1})),12)));
        byte[] plain=aes.doFinal(Arrays.copyOfRange(body,86,body.length));
        assertEquals(2,plain[plain.length-1]);assertEquals("{\"title\":\"測試\"}",new String(plain,0,plain.length-1,StandardCharsets.UTF_8));
    }

    @Test void vapidJwtVerifiesWithPublicKey()throws Exception{
        var kpg=KeyPairGenerator.getInstance("EC");kpg.initialize(new ECGenParameterSpec("secp256r1"));var k=kpg.generateKeyPair();
        String jwt=WebPushSender.vapidJwt("https://fcm.googleapis.com","mailto:ops@example.test",java.time.Instant.now().plusSeconds(3600),k.getPrivate(),WebPushSender.uncompressed((ECPublicKey)k.getPublic()));
        var parts=jwt.split("\\.");var v=Signature.getInstance("SHA256withECDSAinP1363Format");v.initVerify(k.getPublic());v.update((parts[0]+"."+parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertTrue(v.verify(D.decode(parts[2])));JsonNode claims=json.readTree(D.decode(parts[1]));assertEquals("https://fcm.googleapis.com",claims.path("aud").asText());assertEquals("mailto:ops@example.test",claims.path("sub").asText());
    }

    @Test void webPushOnlyContactsKnownPushServices(){
        var s=new WebPushSender(new MockEnvironment(),json);
        assertTrue(s.hostAllowed("fcm.googleapis.com"));assertTrue(s.hostAllowed("wns2-par02p.notify.windows.com"));assertTrue(s.hostAllowed("web.push.apple.com"));
        assertFalse(s.hostAllowed("notify.windows.com.evil.test"));assertFalse(s.hostAllowed("169.254.169.254"));assertFalse(s.hostAllowed("internal.local"));assertFalse(s.hostAllowed(".notify.windows.com"));
        var custom=new WebPushSender(new MockEnvironment().withProperty("shop.push.web.allowed-hosts","push.example.test"),json);
        assertTrue(custom.hostAllowed("push.example.test"));assertFalse(custom.hostAllowed("fcm.googleapis.com"));
    }

    @Test void webPushNotConfiguredNeverSendsAndUnknownHostIsUnregistered()throws Exception{
        var off=new WebPushSender(new MockEnvironment(),json);
        assertEquals(PushProvider.Outcome.RETRY,off.send("d",Map.of("endpoint","https://fcm.googleapis.com/x","p256dh","x","auth","y"),PushMessage.of("ORDER_PAID","ORDER","o",null,null,"d")));
        var kpg=KeyPairGenerator.getInstance("EC");kpg.initialize(new ECGenParameterSpec("secp256r1"));var k=kpg.generateKeyPair();
        var env=new MockEnvironment().withProperty("shop.push.web.enabled","true").withProperty("shop.push.web.subject","mailto:ops@example.test")
            .withProperty("shop.push.web.public-key",E.encodeToString(WebPushSender.uncompressed((ECPublicKey)k.getPublic())))
            .withProperty("shop.push.web.private-key",E.encodeToString(((java.security.interfaces.ECPrivateKey)k.getPrivate()).getS().toByteArray()));
        var on=new WebPushSender(env,json);
        assertEquals(PushProvider.Outcome.UNREGISTERED,on.send("d",Map.of("endpoint","https://10.0.0.1/steal","p256dh","x","auth","y"),PushMessage.of("ORDER_PAID","ORDER","o",null,null,"d")));
    }

    @Test void pushMessageCarriesNoPersonalDataAndStableTag(){
        var m=PushMessage.of("ORDER_SHIPPED","ORDER","11111111-1111-1111-1111-111111111111",null,null,"delivery-1");
        assertEquals("/shop/orders?focus=11111111-1111-1111-1111-111111111111",m.url());assertEquals(m.tag(),PushMessage.of("X","ORDER","o",null,null,"delivery-1").tag());
        assertEquals("/shop/account/security",PushMessage.of("SECURITY_LOGIN","SECURITY",null,null,null,"d").url());
        assertEquals("/shop/products/p",PushMessage.of("PRODUCT_RESTOCK","PRODUCT_ALERT",null,null,"p","d").url());
    }

    @Nested class Fcm {
        HttpServer server;final List<JsonNode> sends=new CopyOnWriteArrayList<>();final AtomicInteger tokens=new AtomicInteger();final AtomicInteger status=new AtomicInteger(200);volatile String errorBody="{}";
        java.nio.file.Path saFile;
        @BeforeEach void start()throws Exception{
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/token",x->{tokens.incrementAndGet();String form=new String(x.getRequestBody().readAllBytes());byte[] b=(form.contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer")&&form.contains("assertion=")?"{\"access_token\":\"t"+tokens.get()+"\",\"expires_in\":3600}":"{}").getBytes();x.sendResponseHeaders(200,b.length);x.getResponseBody().write(b);x.close();});
            server.createContext("/v1/projects/",x->{sends.add(json.readTree(x.getRequestBody()));byte[] b=(status.get()==200?"{\"name\":\"projects/p/messages/1\"}":errorBody).getBytes();x.sendResponseHeaders(status.get(),b.length);x.getResponseBody().write(b);x.close();});
            server.start();
            var rsa=KeyPairGenerator.getInstance("RSA");rsa.initialize(2048);var key=rsa.generateKeyPair();
            String pem="-----BEGIN PRIVATE KEY-----\n"+Base64.getMimeEncoder().encodeToString(key.getPrivate().getEncoded())+"\n-----END PRIVATE KEY-----\n";
            saFile=Files.createTempFile("sa",".json");
            Files.writeString(saFile,json.writeValueAsString(Map.of("type","service_account","project_id","figura-test","client_email","push@figura-test.iam.gserviceaccount.com","private_key",pem,"token_uri","http://127.0.0.1:"+server.getAddress().getPort()+"/token")));
        }
        @AfterEach void stop()throws Exception{server.stop(0);Files.deleteIfExists(saFile);}
        FcmSender sender(){return new FcmSender(new MockEnvironment().withProperty("shop.push.fcm.enabled","true").withProperty("shop.push.fcm.service-account-path",saFile.toString()).withProperty("shop.push.fcm.base-url","http://127.0.0.1:"+server.getAddress().getPort()),json);}
        @Test void sendsV1MessageAndCachesToken(){
            var s=sender();var m=PushMessage.of("ORDER_PAID","ORDER","o1",null,null,"d1");
            assertEquals(PushProvider.Outcome.SENT,s.send("d1","device-token",m));assertEquals(PushProvider.Outcome.SENT,s.send("d2","device-token",m));
            assertEquals(1,tokens.get(),"token reused");var msg=sends.get(0).path("message");
            assertEquals("device-token",msg.path("token").asText());assertEquals("/shop/orders?focus=o1",msg.path("data").path("url").asText());assertEquals(m.tag(),msg.path("android").path("collapse_key").asText());
        }
        @Test void mapsErrors(){
            var s=sender();var m=PushMessage.of("ORDER_PAID","ORDER","o1",null,null,"d1");
            status.set(404);errorBody="{\"error\":{\"status\":\"NOT_FOUND\",\"details\":[{\"errorCode\":\"UNREGISTERED\"}]}}";assertEquals(PushProvider.Outcome.UNREGISTERED,s.send("d","t",m));
            status.set(400);errorBody="{\"error\":{\"status\":\"INVALID_ARGUMENT\"}}";assertEquals(PushProvider.Outcome.GONE,s.send("d","t",m));
            status.set(503);errorBody="{}";assertEquals(PushProvider.Outcome.RETRY,s.send("d","t",m));
            status.set(401);int before=tokens.get();assertEquals(PushProvider.Outcome.RETRY,s.send("d","t",m));assertEquals(before+1,tokens.get(),"401 refreshes the token once");
        }
        @Test void disabledDoesNothing(){assertEquals(PushProvider.Outcome.RETRY,new FcmSender(new MockEnvironment(),json).send("d","t",PushMessage.of("X","ORDER",null,null,null,"d")));assertTrue(sends.isEmpty());assertEquals(0,tokens.get());}
    }
}
