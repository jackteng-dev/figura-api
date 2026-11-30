package dev.jackteng.figura.service;

/** Provider acceptance must deduplicate deliveryKey across retries and process restarts. No real adapter exists yet. */
public interface PushProvider {
    enum Outcome { SENT, RETRY, GONE, UNREGISTERED }
    Outcome send(String deliveryKey,String subscriptionJson,String safePayload);
}
