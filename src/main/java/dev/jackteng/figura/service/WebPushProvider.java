package dev.jackteng.figura.service;

/** Future VAPID/Web Push encryption adapter. Intentionally no implementation or Spring bean. */
public interface WebPushProvider extends PushProvider {
    String ENABLED="shop.push.web.enabled", PUBLIC_KEY="shop.push.web.public-key", PRIVATE_KEY="shop.push.web.private-key", SUBJECT="shop.push.web.subject";
}
