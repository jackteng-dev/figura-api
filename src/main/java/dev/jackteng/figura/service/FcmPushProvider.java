package dev.jackteng.figura.service;

/** Future FCM HTTP v1 adapter. Intentionally no implementation or Spring bean. */
public interface FcmPushProvider extends PushProvider {
    // Reserved configuration contract. Setting these keys does not activate an HTTP sender.
    String ENABLED="shop.push.fcm.enabled", PROJECT_ID="shop.push.fcm.project-id", SERVICE_ACCOUNT_PATH="shop.push.fcm.service-account-path";
}
