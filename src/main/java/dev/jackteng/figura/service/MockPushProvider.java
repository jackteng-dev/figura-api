package dev.jackteng.figura.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** Local durable mock acceptance only; never performs network I/O or stores subscription credentials. */
@Service
public class MockPushProvider implements PushProvider {
    private final JdbcTemplate db;
    public MockPushProvider(JdbcTemplate db){this.db=db;}
    @Override @Transactional(propagation=Propagation.REQUIRES_NEW)
    public Outcome send(String deliveryKey,String subscriptionJson,String safePayload){
        String fp=PushDeviceCipher.hash(safePayload);
        db.update("INSERT INTO mock_push_receipt(delivery_key,fingerprint) VALUES(?,?) ON DUPLICATE KEY UPDATE delivery_key=delivery_key",deliveryKey,fp);
        if(!fp.equals(db.queryForObject("SELECT fingerprint FROM mock_push_receipt WHERE delivery_key=?",String.class,deliveryKey)))throw new IllegalStateException("Mock push payload mismatch");
        return Outcome.SENT;
    }
}
