package dev.jackteng.figura.service;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import java.util.List;

@Component
public class AiRateLimiter {
    private final StringRedisTemplate redis;
    private static final DefaultRedisScript<Long> LIMIT=new DefaultRedisScript<>("local n=redis.call('INCR',KEYS[1]); if n==1 then redis.call('EXPIRE',KEYS[1],60) end; return n",Long.class);
    public AiRateLimiter(StringRedisTemplate redis){this.redis=redis;}
    public void check(String kind,String ip,String customer) {
        int max=kind.equals("semantic")?30:10;
        take(kind+":ip:"+PushDeviceCipher.hash(ip),max);
        if(kind.equals("support")&&customer!=null)take(kind+":customer:"+customer,max);
    }
    /** Semantic search degrades to keyword search instead of failing, so a shared proxy address cannot break site search. */
    public boolean tryTake(String kind,String ip){try{take(kind+":ip:"+PushDeviceCipher.hash(ip),kind.equals("semantic")?30:10);return true;}catch(org.springframework.web.server.ResponseStatusException e){return false;}}
    /** Staff text generation (product drafts, ops questions): per account per minute, independent of IP. */
    public void staffGeneration(int actorId,int max){take("staff-generation:actor:"+actorId,max);}
    private void take(String key,int max){Long count;try{count=redis.execute(LIMIT,List.of("shop:ai:rl:"+key));}catch(RuntimeException e){throw ReviewService.fail(503,"服務暫時無法使用");}if(count==null)throw ReviewService.fail(503,"服務暫時無法使用");if(count>max)throw ReviewService.fail(429,"請稍後再試");}
}
