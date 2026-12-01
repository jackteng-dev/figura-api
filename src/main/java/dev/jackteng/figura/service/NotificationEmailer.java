package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 通知轉為 SENT 時，依顧客偏好決定是否同時寄 Email。
 * 條件：顧客啟用、Email 已驗證、偏好 email_enabled，且該類別（訂單／商品提醒）開啟。站內通知匣不受偏好影響。
 */
@Service
public class NotificationEmailer {
    private final JdbcTemplate db; private final EmailSender sender; private final ObjectMapper json;
    private PrivacyService privacy;
    /** P11 marketing consent gate for PROMOTION (enforced only while shop.privacy.enabled). */
    @org.springframework.beans.factory.annotation.Autowired(required=false) void privacy(@org.springframework.context.annotation.Lazy PrivacyService privacy){this.privacy=privacy;}
    public NotificationEmailer(JdbcTemplate db, EmailSender sender, ObjectMapper json) { this.db = db; this.sender = sender; this.json = json; }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean onSent(String recipient, String kind, String payload, String productId) {
        if (!sender.active()) return false;
        boolean product = productId != null;
        String category=kind.startsWith("SECURITY_")?"SECURITY":kind.startsWith("PREORDER_")?"PREORDER":kind.startsWith("PROMOTION_")?"PROMOTION":kind.startsWith("LOYALTY_")?"LOYALTY":product?"PRODUCT_ALERT":"ORDER";
        if (category.equals("PROMOTION") && privacy != null && !privacy.marketingAllowed(recipient, "EMAIL")) return false;
        var rows = db.queryForList("SELECT c.email FROM customer c LEFT JOIN customer_notification_preference n ON n.customer_id=c.id WHERE c.id=? AND c.enabled=TRUE AND c.email IS NOT NULL AND c.email_verified_at IS NOT NULL AND COALESCE((SELECT ch.enabled FROM customer_notification_channel ch WHERE ch.customer_id=c.id AND ch.category=? AND ch.channel='EMAIL'), (?='SECURITY' OR (?<>'PROMOTION' AND n.email_enabled=TRUE AND "
                + (product ? "n.product_alerts=TRUE" : "n.order_updates=TRUE")+")))=TRUE", String.class, recipient,category,category,category);
        if (rows.isEmpty()) return false;
        com.fasterxml.jackson.databind.JsonNode p;
        try { p = json.readTree(payload); } catch (Exception e) { p = json.createObjectNode(); }
        String[] text = NoticeText.of(kind, p);
        String link = category.equals("SECURITY")?"/shop/account/security":product ? "/shop/products/" + productId : "/shop/my-orders";
        sender.send(recipient, rows.get(0), "Figura｜" + text[0], link);
        return true;
    }
}
