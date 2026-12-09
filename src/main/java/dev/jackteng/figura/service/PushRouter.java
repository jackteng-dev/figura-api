package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.util.Map;

/**
 * shop.push.provider=mock (default): local durable mock acceptance, no network.
 * shop.push.provider=real: WEB_PUSH devices through {@link WebPushSender}, FCM devices through {@link FcmSender}.
 * Each environment (sandbox, production) has its own database of subscriptions and its own VAPID keys /
 * Firebase project, so one environment can never address the other's devices.
 */
@Component
public class PushRouter {
    private final Environment env;private final MockPushProvider mock;private final WebPushSender web;private final FcmSender fcm;private final ObjectMapper json;
    public PushRouter(Environment env,MockPushProvider mock,WebPushSender web,FcmSender fcm,ObjectMapper json){this.env=env;this.mock=mock;this.web=web;this.fcm=fcm;this.json=json;}
    public String mode(){return "real".equalsIgnoreCase(env.getProperty("shop.push.provider","mock").trim())?"real":"mock";}
    public PushProvider.Outcome send(String kind,String deliveryKey,String subscriptionJson,String outboxPayload,PushMessage message){
        if(mode().equals("mock"))return mock.send(deliveryKey,subscriptionJson,outboxPayload);
        Map<String,String> sub;
        try{sub=json.readValue(subscriptionJson,new com.fasterxml.jackson.core.type.TypeReference<Map<String,String>>(){});}catch(Exception e){return PushProvider.Outcome.UNREGISTERED;}
        return switch(kind){
            case "WEB_PUSH" -> web.send(deliveryKey,sub,message);
            case "FCM" -> fcm.send(deliveryKey,sub.get("endpoint"),message);
            default -> PushProvider.Outcome.UNREGISTERED;
        };
    }
}
