package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.CustomerPayloads;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class CustomerLoginLockoutService {
    private static final DefaultRedisScript<Long> FAIL=new DefaultRedisScript<>(
        "if redis.call('EXISTS',KEYS[2])==1 then return 0 end; local n=redis.call('INCR',KEYS[1]); if n==1 then redis.call('EXPIRE',KEYS[1],900) end; if n>=10 then redis.call('SET',KEYS[2],'1','EX',900); redis.call('DEL',KEYS[1]); return 1 end; return 0",Long.class);
    private static final DefaultRedisScript<Long> IP=new DefaultRedisScript<>("local n=redis.call('INCR',KEYS[1]); if n==1 then redis.call('EXPIRE',KEYS[1],900) end; return n",Long.class);
    private final StringRedisTemplate redis;private final Environment env;private final byte[] key;
    public CustomerLoginLockoutService(StringRedisTemplate redis,Environment env,@Value("${auth.jwt-secret}") String secret){this.redis=redis;this.env=env;this.key=PushDeviceCipher.digest("customer-login-lockout-v1|"+secret);}
    public static final class Locked extends ResponseStatusException {
        public Locked(){super(HttpStatus.TOO_MANY_REQUESTS,"嘗試次數過多，請 15 分鐘後再試");}
    }
    /**
     * Same resolution as the login lookup (strip, then Email if it has '@', else Taiwan phone), so every
     * spelling that reaches the same account shares one counter. Anything else is canonicalized by removing
     * all Unicode whitespace and phone punctuation, so format variants cannot mint new counters.
     */
    static String normalize(String raw){
        String v=Objects.toString(raw,"").strip();
        if(v.contains("@")){String email=CustomerPayloads.normalizeEmail(v);if(email!=null)return email;}
        else{String phone=CustomerPayloads.normalizePhone(v);if(phone!=null)return phone;}
        String canonical=v.replaceAll("(?U)[\\s\\-()\\u00A0\\u2000-\\u200B\\u3000]","").toLowerCase(Locale.ROOT);
        String phone=CustomerPayloads.normalizePhone(canonical);return phone!=null?phone:canonical;
    }
    String identifierKey(String raw){return "shop:customer:login:"+hmac(normalize(raw));}
    private String hmac(String value){try{var m=Mac.getInstance("HmacSHA256");m.init(new SecretKeySpec(key,"HmacSHA256"));return HexFormat.of().formatHex(m.doFinal(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException("Login key unavailable");}}
    private boolean enabled(){return env.getProperty("shop.security.login-lockout.enabled",Boolean.class,true);}
    public void before(String raw){
        if(enabled()&&Boolean.TRUE.equals(redis.hasKey(identifierKey(raw)+":locked")))throw new Locked();
        if(env.getProperty("shop.security.login-ip-limit.enabled",Boolean.class,false)){
            var r=CustomerSecurityMetadata.request();String ip=r==null?"Unknown":dev.jackteng.figura.utils.ClientIp.of(r);
            Long n=redis.execute(IP,List.of("shop:customer:login-ip:"+hmac(ip)));
            if(n==null||n>100)throw new Locked();
        }
    }
    /** True only for the request that established a new lock (so only one event is written). */
    public boolean failed(String raw){if(!enabled())return false;String k=identifierKey(raw);return Long.valueOf(1).equals(redis.execute(FAIL,List.of(k+":fails",k+":locked")));}
    public void success(String raw){if(enabled()){String k=identifierKey(raw);redis.delete(List.of(k+":fails",k+":locked"));}}
}
