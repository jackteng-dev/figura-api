package dev.jackteng.figura.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Service;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.math.BigInteger;
import java.security.*;
import java.security.interfaces.*;
import java.security.spec.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Bounded HTTP, no redirects, fixed configured issuers, bounded JWKS cache. Never logs tokens or response bodies. */
@Service
public class OidcTokens {
    private final OidcSettings settings;private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
    private record Cached(JsonNode value,Instant until){}
    private final Map<String,Cached> cache=new ConcurrentHashMap<>();
    public OidcTokens(OidcSettings settings,ObjectMapper json){this.settings=settings;this.json=json;}
    private JsonNode request(HttpRequest request)throws Exception{
        // Whole exchange including the body has a hard deadline; on timeout the exchange is cancelled.
        var future=http.sendAsync(request,info->new BoundedBody());HttpResponse<byte[]> response;
        try{response=future.get(6,java.util.concurrent.TimeUnit.SECONDS);}
        catch(java.util.concurrent.TimeoutException e){future.cancel(true);throw new IllegalArgumentException("OIDC response timeout");}
        catch(java.util.concurrent.ExecutionException e){throw new IllegalArgumentException("OIDC HTTP failure");}
        if(response.statusCode()!=200)throw new IllegalArgumentException("OIDC HTTP failure");return json.readTree(response.body());
    }
    /** Whole-body timeout remains active; cancel immediately above 128 KiB. */
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate=HttpResponse.BodySubscribers.ofByteArray();
        private java.util.concurrent.Flow.Subscription subscription;private long count;
        public java.util.concurrent.CompletionStage<byte[]> getBody(){return delegate.getBody();}
        public void onSubscribe(java.util.concurrent.Flow.Subscription s){subscription=s;delegate.onSubscribe(s);}
        public void onNext(List<java.nio.ByteBuffer> buffers){for(var b:buffers)count+=b.remaining();if(count>131072){subscription.cancel();delegate.onError(new IllegalArgumentException("OIDC response too large"));}else delegate.onNext(buffers);}
        public void onError(Throwable t){delegate.onError(t);}
        public void onComplete(){delegate.onComplete();}
    }
    private final Map<String,Instant> forced=new ConcurrentHashMap<>();
    /** Unknown kid: refetch the JWKS at most once per 60 s per URL (provider key rotation). */
    private boolean refresh(String url){
        var last=forced.get(url);if(last!=null&&last.isAfter(Instant.now().minusSeconds(60)))return false;
        if(forced.size()>=12)forced.clear();forced.put(url,Instant.now());cache.remove(url);return true;
    }
    private JsonNode cached(String url)throws Exception{
        var old=cache.get(url);if(old!=null&&old.until().isAfter(Instant.now()))return old.value();
        synchronized(cache){old=cache.get(url);if(old!=null&&old.until().isAfter(Instant.now()))return old.value();
            var value=request(HttpRequest.newBuilder(settings.httpUri(url)).timeout(Duration.ofSeconds(5)).GET().build());
            if(cache.size()>=12)cache.clear();cache.put(url,new Cached(value,Instant.now().plusSeconds(300)));return value;}
    }
    public JsonNode discovery(String provider)throws Exception{
        String issuer=settings.value(provider,"issuer");var doc=cached(issuer.replaceAll("/$","")+"/.well-known/openid-configuration");
        if(!issuer.equals(doc.path("issuer").asText()))throw new IllegalArgumentException("Discovery issuer mismatch");
        settings.httpUri(doc.path("authorization_endpoint").asText());settings.httpUri(doc.path("token_endpoint").asText());settings.httpUri(doc.path("jwks_uri").asText());return doc;
    }
    public String exchange(String provider,String code,String verifier,boolean mobile)throws Exception{
        String secret=settings.value(provider,"client-secret");
        if(provider.equals("apple"))secret=appleSecret();
        String body=form(Map.of("grant_type","authorization_code","code",code,"redirect_uri",settings.redirect(provider,mobile),"client_id",settings.value(provider,"client-id"),"client_secret",secret,"code_verifier",verifier));
        return request(HttpRequest.newBuilder(settings.httpUri(discovery(provider).path("token_endpoint").asText())).timeout(Duration.ofSeconds(5)).header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)).build()).path("id_token").asText();
    }
    private String appleSecret()throws Exception{
        String pem=settings.value("apple","private-key").replace("\\n","\n").replace("-----BEGIN PRIVATE KEY-----","").replace("-----END PRIVATE KEY-----","").replaceAll("\\s","");
        var key=(ECPrivateKey)KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
        return JWT.create().withKeyId(settings.value("apple","key-id")).withIssuer(settings.value("apple","team-id")).withSubject(settings.value("apple","client-id")).withAudience(settings.value("apple","issuer")).withIssuedAt(Instant.now()).withExpiresAt(Instant.now().plusSeconds(300)).sign(Algorithm.ECDSA256(null,key));
    }
    public DecodedJWT verify(String provider,String token,String nonce)throws Exception{
        if(token==null||token.length()>32768)throw new IllegalArgumentException("Invalid ID token");var decoded=JWT.decode(token);
        Algorithm algorithm;
        if(provider.equals("line")&&decoded.getAlgorithm().equals("HS256"))algorithm=Algorithm.HMAC256(settings.value(provider,"client-secret"));
        else {
            if(!Set.of("RS256","ES256").contains(decoded.getAlgorithm())||decoded.getKeyId()==null)throw new IllegalArgumentException("Unsupported signature");
            String jwks=discovery(provider).path("jwks_uri").asText();JsonNode found=find(cached(jwks).path("keys"),decoded);
            if(found==null&&refresh(jwks))found=find(cached(jwks).path("keys"),decoded);
            if(found==null)throw new IllegalArgumentException("Unknown signing key");PublicKey key=jwkToPublicKey(found);
            if(decoded.getAlgorithm().equals("RS256")&&key instanceof RSAPublicKey rsa)algorithm=Algorithm.RSA256(rsa,null);
            else if(decoded.getAlgorithm().equals("ES256")&&key instanceof ECPublicKey ec)algorithm=Algorithm.ECDSA256(ec,null);
            else throw new IllegalArgumentException("Signing key mismatch");
        }
        return validate(token,algorithm,settings.value(provider,"issuer"),settings.value(provider,"client-id"),nonce,Instant.now());
    }
    private static JsonNode find(JsonNode keys,DecodedJWT decoded){
        JsonNode found=null;
        for(var jwk:keys)if(decoded.getKeyId().equals(jwk.path("kid").asText())&&(!jwk.has("alg")||decoded.getAlgorithm().equals(jwk.path("alg").asText()))&&(!jwk.has("use")||"sig".equals(jwk.path("use").asText()))){if(found!=null)throw new IllegalArgumentException("Ambiguous signing key");found=jwk;}
        return found;
    }
    public static DecodedJWT validate(String token,Algorithm algorithm,String issuer,String audience,String nonce,Instant now){
        // Verify the selected algorithm/signature before trusting any claim. Explicit timestamps use one clock.
        DecodedJWT jwt=JWT.decode(token);algorithm.verify(jwt);
        if(!algorithm.getName().equals(jwt.getAlgorithm())||!issuer.equals(jwt.getIssuer())||jwt.getAudience()==null||!jwt.getAudience().contains(audience))throw new IllegalArgumentException("ID token issuer/audience mismatch");
        if(jwt.getAudience().size()>1&&!audience.equals(jwt.getClaim("azp").asString()))throw new IllegalArgumentException("ID token authorized party mismatch");
        if(jwt.getExpiresAtAsInstant()==null||jwt.getIssuedAtAsInstant()==null||!jwt.getExpiresAtAsInstant().isAfter(now.minusSeconds(120))||jwt.getIssuedAtAsInstant().isAfter(now.plusSeconds(120))||jwt.getIssuedAtAsInstant().isBefore(now.minusSeconds(120))||jwt.getIssuedAtAsInstant().isAfter(jwt.getExpiresAtAsInstant()))throw new IllegalArgumentException("ID token time invalid");
        if(jwt.getNotBeforeAsInstant()!=null&&jwt.getNotBeforeAsInstant().isAfter(now.plusSeconds(120)))throw new IllegalArgumentException("ID token not yet valid");
        if(nonce==null||!MessageDigest.isEqual(nonce.getBytes(StandardCharsets.UTF_8),Objects.toString(jwt.getClaim("nonce").asString(),"").getBytes(StandardCharsets.UTF_8)))throw new IllegalArgumentException("ID token nonce mismatch");
        if(jwt.getSubject()==null||jwt.getSubject().isBlank()||jwt.getSubject().length()>255)throw new IllegalArgumentException("ID token subject invalid");return jwt;
    }
    public static PublicKey jwkToPublicKey(JsonNode key)throws Exception{
        if("RSA".equals(key.path("kty").asText())){
            BigInteger n=integer(key,"n"),e=integer(key,"e");if(n.bitLength()<2048||n.bitLength()>8192||e.compareTo(BigInteger.valueOf(3))<0||!e.testBit(0))throw new IllegalArgumentException("Unsafe RSA key");
            return KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n,e));
        }
        if("EC".equals(key.path("kty").asText())&&"P-256".equals(key.path("crv").asText())){
            byte[] x=Base64.getUrlDecoder().decode(key.path("x").asText()),y=Base64.getUrlDecoder().decode(key.path("y").asText());if(x.length!=32||y.length!=32)throw new IllegalArgumentException("Invalid EC coordinates");
            var params=AlgorithmParameters.getInstance("EC");params.init(new ECGenParameterSpec("secp256r1"));var spec=params.getParameterSpec(ECParameterSpec.class);
            var px=new BigInteger(1,x);var py=new BigInteger(1,y);var p=((ECFieldFp)spec.getCurve().getField()).getP();
            if(px.compareTo(p)>=0||py.compareTo(p)>=0||!py.pow(2).mod(p).equals(px.pow(3).add(spec.getCurve().getA().multiply(px)).add(spec.getCurve().getB()).mod(p)))throw new IllegalArgumentException("EC point not on curve");
            return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(px,py),spec));
        }
        throw new IllegalArgumentException("Unsupported JWK");
    }
    private static BigInteger integer(JsonNode key,String field){String value=key.path(field).asText();if(value.length()>1400)throw new IllegalArgumentException("JWK too large");return new BigInteger(1,Base64.getUrlDecoder().decode(value));}
    public static String form(Map<String,String> values){return values.entrySet().stream().map(e->java.net.URLEncoder.encode(e.getKey(),StandardCharsets.UTF_8)+"="+java.net.URLEncoder.encode(e.getValue(),StandardCharsets.UTF_8)).collect(java.util.stream.Collectors.joining("&"));}
    public static String pkce(String verifier){if(verifier==null||!verifier.matches("[A-Za-z0-9._~-]{43,128}"))throw new IllegalArgumentException("Invalid PKCE verifier");return Base64.getUrlEncoder().withoutPadding().encodeToString(PushDeviceCipher.digest(verifier));}
    public static String returnTo(String path){
        if(path==null)return "/shop";
        // Reject encoded separators, control chars and dot segments rather than letting different URL parsers disagree.
        if(path.length()>1024||!path.startsWith("/")||path.startsWith("//")||path.indexOf('\\')>=0||path.matches("(?s).*[%\\p{Cntrl}].*"))throw new IllegalArgumentException("Invalid returnTo");
        URI uri=URI.create(path);if(uri.isAbsolute()||uri.getRawAuthority()!=null||!uri.normalize().getRawPath().equals(uri.getRawPath()))throw new IllegalArgumentException("Invalid returnTo");return path;
    }
}
