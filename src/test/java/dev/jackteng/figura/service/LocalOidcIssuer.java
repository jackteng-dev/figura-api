package dev.jackteng.figura.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Test-only local issuer: no external provider, DB or Redis. Authorization codes are single-use + PKCE-bound. */
public final class LocalOidcIssuer implements AutoCloseable {
    private final ObjectMapper json=new ObjectMapper();
    private final HttpServer server;public volatile KeyPair keys;private volatile String kid="local-rsa";
    /** Simulates provider key rotation: new key and kid, the old one is no longer published. */
    public void rotate()throws Exception{var g=KeyPairGenerator.getInstance("RSA");g.initialize(2048);keys=g.generateKeyPair();kid="local-rsa-"+UUID.randomUUID();}
    private final Map<String,Map<String,String>> codes=new ConcurrentHashMap<>();
    public LocalOidcIssuer()throws Exception{
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(2048);keys=generator.generateKeyPair();
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/.well-known/openid-configuration",x->reply(x,200,Map.of("issuer",issuer(),"authorization_endpoint",issuer()+"/authorize","jwks_uri",issuer()+"/jwks","token_endpoint",issuer()+"/token")));
        server.createContext("/jwks",x->reply(x,200,Map.of("keys",List.of(jwk()))));
        server.createContext("/authorize",x->{var query=params(x.getRequestURI().getRawQuery());String code=UUID.randomUUID().toString();codes.put(code,query);reply(x,200,Map.of("code",code,"state",query.get("state")));});
        server.createContext("/token",x->{try{var form=params(new String(x.getRequestBody().readNBytes(16384),StandardCharsets.UTF_8));var code=codes.remove(form.get("code"));
            if(code==null||!OidcTokens.pkce(form.get("code_verifier")).equals(code.get("code_challenge"))||!Objects.equals(form.get("redirect_uri"),code.get("redirect_uri"))||!"local-client".equals(form.get("client_id"))||!"local-secret".equals(form.get("client_secret"))){reply(x,400,Map.of("error","invalid_grant"));return;}
            String mode=code.getOrDefault("mode","");
            String token=JWT.create().withKeyId(kid).withIssuer(mode.equals("issuer")?"https://invalid.example":issuer()).withAudience(mode.equals("audience")?"wrong":"local-client").withSubject(code.get("subject"))
                .withIssuedAt(mode.equals("expired")?Instant.now().minusSeconds(600):Instant.now()).withExpiresAt(mode.equals("expired")?Instant.now().minusSeconds(300):Instant.now().plusSeconds(300)).withClaim("nonce",mode.equals("nonce")?"wrong":code.get("nonce")).withClaim("email",code.get("email")).withClaim("email_verified",!"false".equals(code.get("email_verified")))
                .sign(Algorithm.RSA256((RSAPublicKey)keys.getPublic(),(RSAPrivateKey)keys.getPrivate()));
            if(mode.equals("signature")){String[] parts=token.split("\\.");byte[] sig=Base64.getUrlDecoder().decode(parts[2]);sig[0]^=1;token=parts[0]+"."+parts[1]+"."+Base64.getUrlEncoder().withoutPadding().encodeToString(sig);}
            reply(x,200,Map.of("id_token",token));
        }catch(Exception e){reply(x,400,Map.of("error","invalid_request"));}});
        server.start();
    }
    public String issuer(){return "http://127.0.0.1:"+server.getAddress().getPort();}
    public Map<String,String> jwk(){var rsa=(RSAPublicKey)keys.getPublic();return Map.of("kty","RSA","kid",kid,"alg","RS256","use","sig","n",unsigned(rsa.getModulus()),"e",unsigned(rsa.getPublicExponent()));}
    public static String unsigned(java.math.BigInteger n){byte[] bytes=n.toByteArray();if(bytes.length>1&&bytes[0]==0)bytes=Arrays.copyOfRange(bytes,1,bytes.length);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
    public Map<String,String> authorize(String url,String subject,String email)throws Exception{
        var response=HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url+"&"+OidcTokens.form(Map.of("subject",subject,"email",email)))).GET().build(),HttpResponse.BodyHandlers.ofString());
        if(response.statusCode()!=200)throw new IllegalStateException("Local authorization failed");return json.readValue(response.body(),new com.fasterxml.jackson.core.type.TypeReference<>(){});
    }
    public static Map<String,String> params(String form){var result=new HashMap<String,String>();for(String pair:form.split("&")){String[] v=pair.split("=",2);result.put(URLDecoder.decode(v[0],StandardCharsets.UTF_8),URLDecoder.decode(v.length>1?v[1]:"",StandardCharsets.UTF_8));}return result;}
    private void reply(HttpExchange x,int code,Object body)throws java.io.IOException{byte[] bytes=json.writeValueAsBytes(body);x.getResponseHeaders().set("Content-Type","application/json");x.sendResponseHeaders(code,bytes.length);try(var out=x.getResponseBody()){out.write(bytes);}}
    @Override public void close(){server.stop(0);}
}
