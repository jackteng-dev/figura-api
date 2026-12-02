package dev.jackteng.figura.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import java.security.*;
import java.security.interfaces.*;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OidcTokensTest {
    static LocalOidcIssuer issuer;static Algorithm signer;static Algorithm verifier;
    private final ObjectMapper json=new ObjectMapper();
    @BeforeAll static void setup()throws Exception{issuer=new LocalOidcIssuer();signer=Algorithm.RSA256((RSAPublicKey)issuer.keys.getPublic(),(RSAPrivateKey)issuer.keys.getPrivate());verifier=Algorithm.RSA256((RSAPublicKey)issuer.keys.getPublic(),null);}
    @AfterAll static void stop(){issuer.close();}
    private String token(String iss,String aud,String nonce,Instant issued,Instant expires,Algorithm algorithm){return JWT.create().withKeyId("local-rsa").withIssuer(iss).withAudience(aud).withSubject("local-subject").withIssuedAt(issued).withExpiresAt(expires).withClaim("nonce",nonce).sign(algorithm);}
    private String valid(){return token(issuer.issuer(),"local-client","nonce",Instant.now(),Instant.now().plusSeconds(300),signer);}
    private void validate(String token){OidcTokens.validate(token,verifier,issuer.issuer(),"local-client","nonce",Instant.now());}
    @Test void rsaJwkRoundTripsUnsignedModulus()throws Exception{assertEquals(issuer.keys.getPublic(),OidcTokens.jwkToPublicKey(json.valueToTree(issuer.jwk())));validate(valid());}
    @Test void ecP256JwkRoundTripsAndVerifiesEs256()throws Exception{
        var gen=KeyPairGenerator.getInstance("EC");gen.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));var pair=gen.generateKeyPair();var ec=(ECPublicKey)pair.getPublic();
        String x=Base64.getUrlEncoder().withoutPadding().encodeToString(padded(ec.getW().getAffineX())),y=Base64.getUrlEncoder().withoutPadding().encodeToString(padded(ec.getW().getAffineY()));
        assertEquals(ec,OidcTokens.jwkToPublicKey(json.valueToTree(Map.of("kty","EC","crv","P-256","x",x,"y",y))));
        String token=token(issuer.issuer(),"local-client","nonce",Instant.now(),Instant.now().plusSeconds(300),Algorithm.ECDSA256(ec,(ECPrivateKey)pair.getPrivate()));
        assertNotNull(OidcTokens.validate(token,Algorithm.ECDSA256(ec,null),issuer.issuer(),"local-client","nonce",Instant.now()));
        assertThrows(Exception.class,()->OidcTokens.jwkToPublicKey(json.valueToTree(Map.of("kty","EC","crv","P-256","x",Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]),"y",Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32])))));
    }
    private static byte[] padded(java.math.BigInteger n){byte[] a=n.toByteArray(),out=new byte[32];int size=Math.min(32,a.length);System.arraycopy(a,a.length-size,out,32-size,size);return out;}
    @Test void rejectsWeakOrUnsupportedJwk(){for(var key:List.of(Map.of("kty","oct","k","abc"),Map.of("kty","RSA","n","AQAB","e","Aw"),Map.of("kty","EC","crv","P-384")))assertThrows(Exception.class,()->OidcTokens.jwkToPublicKey(json.valueToTree(key)));}
    @Test void rejectsBadSignature()throws Exception{var gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);var pair=gen.generateKeyPair();assertThrows(Exception.class,()->validate(token(issuer.issuer(),"local-client","nonce",Instant.now(),Instant.now().plusSeconds(300),Algorithm.RSA256((RSAPublicKey)pair.getPublic(),(RSAPrivateKey)pair.getPrivate()))));}
    @Test void rejectsWrongAudience(){assertThrows(Exception.class,()->validate(token(issuer.issuer(),"other","nonce",Instant.now(),Instant.now().plusSeconds(300),signer)));}
    @Test void rejectsWrongIssuer(){assertThrows(Exception.class,()->validate(token("https://evil.invalid","local-client","nonce",Instant.now(),Instant.now().plusSeconds(300),signer)));}
    @Test void rejectsExpiredAndMissingRequiredTimes(){assertThrows(Exception.class,()->validate(token(issuer.issuer(),"local-client","nonce",Instant.now().minusSeconds(600),Instant.now().minusSeconds(300),signer)));assertThrows(Exception.class,()->validate(JWT.create().withIssuer(issuer.issuer()).withAudience("local-client").withSubject("s").withClaim("nonce","nonce").sign(signer)));}
    @Test void rejectsFutureAndStaleIssuedAt(){for(long offset:List.of(-180L,180L))assertThrows(Exception.class,()->validate(token(issuer.issuer(),"local-client","nonce",Instant.now().plusSeconds(offset),Instant.now().plusSeconds(600),signer)));}
    @Test void rejectsNonceMismatch(){assertThrows(Exception.class,()->validate(token(issuer.issuer(),"local-client","different",Instant.now(),Instant.now().plusSeconds(300),signer)));}
    @Test void rejectsAlgorithmConfusionAndMultiAudienceWithoutAzp(){assertThrows(Exception.class,()->validate(token(issuer.issuer(),"local-client","nonce",Instant.now(),Instant.now().plusSeconds(300),Algorithm.HMAC256("not-the-rsa-key"))));String t=JWT.create().withIssuer(issuer.issuer()).withAudience("local-client","another").withSubject("s").withIssuedAt(Instant.now()).withExpiresAt(Instant.now().plusSeconds(300)).withClaim("nonce","nonce").sign(signer);assertThrows(Exception.class,()->validate(t));}
    @Test void pkceMatchesRfc7636Vector(){assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",OidcTokens.pkce("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"));assertThrows(Exception.class,()->OidcTokens.pkce("short"));}
    @Test void returnToAcceptsOnlyUnambiguousSameSiteRelativePaths(){for(String p:List.of("/shop","/shop/orders?a=1#detail"))assertEquals(p,OidcTokens.returnTo(p));assertEquals("/shop",OidcTokens.returnTo(null));for(String p:List.of("https://evil.test","//evil.test","/\\evil","/%2f%2fevil","/a/../b","/\nevil","javascript:alert(1)","/a%0db"))assertThrows(Exception.class,()->OidcTokens.returnTo(p),p);}
    @Test void localDiscoveryJwksExchangeAndCacheVerifyWithoutExternalNetwork()throws Exception{
        var env=env();var tokens=new OidcTokens(new OidcSettings(env),json);String verifier="v".repeat(43);
        String url=issuer.issuer()+"/authorize?"+OidcTokens.form(Map.of("state","s","nonce","nonce","code_challenge",OidcTokens.pkce(verifier),"redirect_uri",issuer.issuer()+"/callback"));
        var code=issuer.authorize(url,"subject","test@example.test");String token=tokens.exchange("google",code.get("code"),verifier,false);
        assertEquals("subject",tokens.verify("google",token,"nonce").getSubject());assertThrows(Exception.class,()->tokens.verify("google",token,"wrong"));assertThrows(Exception.class,()->tokens.exchange("google",code.get("code"),verifier,false));
    }
    static MockEnvironment env(){return new MockEnvironment().withProperty("shop.oidc.enabled","true").withProperty("shop.oidc.allow-loopback-http","true").withProperty("shop.oidc.google.issuer",issuer.issuer()).withProperty("shop.oidc.google.client-id","local-client").withProperty("shop.oidc.google.client-secret","local-secret").withProperty("shop.oidc.google.redirect-uri",issuer.issuer()+"/callback");}
    @Test void lineHs256OnlyUsesChannelSecret()throws Exception{var env=env().withProperty("shop.oidc.line.issuer",issuer.issuer()).withProperty("shop.oidc.line.client-id","local-client").withProperty("shop.oidc.line.client-secret","line-secret");var tokens=new OidcTokens(new OidcSettings(env),json);String good=token(issuer.issuer(),"local-client","nonce",Instant.now(),Instant.now().plusSeconds(300),Algorithm.HMAC256("line-secret"));assertNotNull(tokens.verify("line",good,"nonce"));assertThrows(Exception.class,()->tokens.verify("google",good,"nonce"));}
    @Test void incompleteProvidersAndInsecureEndpointsHidden(){var s=new OidcSettings(env());assertTrue(s.configured("google",false));assertFalse(s.configured("google",true));assertFalse(s.configured("line",false));assertFalse(s.configured("apple",false));assertFalse(new OidcSettings(env().withProperty("shop.oidc.google.client-secret","")).configured("google",false));assertThrows(Exception.class,()->s.httpUri("http://example.com"));assertThrows(Exception.class,()->s.httpUri("https://user:pass@example.com"));}
}
