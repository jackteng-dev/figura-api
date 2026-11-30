package dev.jackteng.figura.service;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.util.*;

/** All values come from private server configuration. No discovery/network requests while listing providers. */
@Component
public class OidcSettings {
    public static final List<String> PROVIDERS=List.of("google","line","apple");
    private final Environment env;
    public OidcSettings(Environment env){this.env=env;}
    public boolean enabled(){return env.getProperty("shop.oidc.enabled",Boolean.class,false);}
    public String value(String provider,String key){return env.getProperty("shop.oidc."+provider+"."+key,"").trim();}
    public boolean configured(String provider,boolean mobile){
        if(!enabled()||!PROVIDERS.contains(provider))return false;
        if(value(provider,"issuer").isBlank()||value(provider,"client-id").isBlank()||value(provider,mobile?"mobile-redirect-uri":"redirect-uri").isBlank())return false;
        if(provider.equals("apple")){if(value(provider,"private-key").isBlank()||value(provider,"team-id").isBlank()||value(provider,"key-id").isBlank())return false;}
        else if(value(provider,"client-secret").isBlank())return false;
        try{httpUri(value(provider,"issuer"));redirect(provider,mobile);return true;}catch(RuntimeException e){return false;}
    }
    public URI httpUri(String raw){
        URI u=URI.create(raw);boolean test=env.getProperty("shop.oidc.allow-loopback-http",Boolean.class,false)&&"http".equals(u.getScheme())&&"127.0.0.1".equals(u.getHost());
        if((!"https".equals(u.getScheme())&&!test)||u.getHost()==null||u.getUserInfo()!=null||u.getFragment()!=null)throw new IllegalArgumentException("Invalid OIDC endpoint configuration");return u;
    }
    public String redirect(String provider,boolean mobile){
        String value=value(provider,mobile?"mobile-redirect-uri":"redirect-uri");URI uri=URI.create(value);
        // The only redirect URI ever sent to a provider is this exact private-configured whitelist entry.
        if(mobile&&uri.isAbsolute()&&!Set.of("http","https").contains(uri.getScheme())&&uri.getUserInfo()==null&&uri.getFragment()==null)return value;
        httpUri(value);return value;
    }
}
