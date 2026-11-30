package dev.jackteng.figura.service;

import dev.jackteng.figura.mapper.FulfillmentMapper;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Commerce V3 Phase 2：會員等級、點數、購物金。
 * <p>
 * 原則：
 * <ul>
 *   <li>餘額只由 ledger（loyalty_entry）異動，與 loyalty_account 同交易；系統自動入帳以 source_key 去重（每筆訂單最多入帳一次、每年一次生日禮）。</li>
 *   <li>點數 1 點＝1 元；正向點數是有到期日的 bucket，扣點依到期日先進先出。購物金不到期、不可提領或轉讓（只作回饋與退款模擬）。</li>
 *   <li>結帳使用的點數／購物金記在 order_tender_line，並計入訂單 discount_twd（非現金折抵），付款金額自然扣除。</li>
 *   <li>上鎖順序：顧客 →（商品／批次／促銷）→ 會員帳戶（POINTS 再 CREDIT）。所有呼叫都在顧客或訂單鎖之後。</li>
 * </ul>
 * 總開關 shop.loyalty.enabled 預設關閉（與促銷相同的分兩步部署理由）。
 */
@Service
public class LoyaltyService {
    private static final ZoneOffset TAIPEI = ZoneOffset.ofHours(8);
    private final JdbcTemplate db;
    private final FulfillmentMapper staff;
    private final boolean enabled;
    private final int pointsDays, restoreDays;
    private final long referrerPoints, refereePoints;
    private final SecureRandom random = new SecureRandom();

    public LoyaltyService(JdbcTemplate db, FulfillmentMapper staff,
                          @Value("${shop.loyalty.enabled:false}") boolean enabled,
                          @Value("${shop.loyalty.points-valid-days:365}") int pointsDays,
                          @Value("${shop.loyalty.restored-points-valid-days:90}") int restoreDays,
                          @Value("${shop.loyalty.referrer-points:100}") long referrerPoints,
                          @Value("${shop.loyalty.referee-points:50}") long refereePoints) {
        this.db = db; this.staff = staff; this.enabled = enabled; this.pointsDays = pointsDays; this.restoreDays = restoreDays;
        this.referrerPoints = referrerPoints; this.refereePoints = refereePoints;
    }
    public boolean enabled() { return enabled; }
    private static ResponseStatusException fail(int status, String message) { return new ResponseStatusException(HttpStatus.valueOf(status), message); }
    private LocalDateTime now() { return db.queryForObject("SELECT CURRENT_TIMESTAMP(6)", LocalDateTime.class); }

    // ======================= Ledger =======================

    /** 一筆帳務：鎖帳戶、去重、更新餘額、寫明細。delta<0 的點數依到期日先進先出扣 bucket。回傳實際異動量（重複則 0）。 */
    long post(String customer, String account, String kind, long delta, String sourceKey, LocalDateTime expiresAt, Integer actorId, String actorName, String note) {
        if (delta == 0) return 0;
        db.update("INSERT IGNORE INTO loyalty_account(customer_id,account) VALUES(?,?)", customer, account);
        long balance = db.queryForObject("SELECT balance FROM loyalty_account WHERE customer_id=? AND account=? FOR UPDATE", Long.class, customer, account);
        if (db.queryForObject("SELECT COUNT(*) FROM loyalty_entry WHERE customer_id=? AND account=? AND source_key=?", Integer.class, customer, account, sourceKey) > 0) return 0;
        if (delta < 0 && account.equals("POINTS")) balance -= expireDue(customer);
        if (balance + delta < 0) throw fail(409, account.equals("POINTS") ? "點數餘額不足" : "購物金餘額不足");
        if (delta < 0 && account.equals("POINTS")) consumeBuckets(customer, -delta);
        long after = balance + delta;
        boolean bucket = delta > 0 && account.equals("POINTS");
        db.update("INSERT INTO loyalty_entry(id,customer_id,account,kind,delta,balance_after,remaining,expires_at,source_key,actor_id,actor_username,note) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), customer, account, kind, delta, after, bucket ? delta : null, bucket ? expiresAt : null, sourceKey, actorId, actorName, note);
        db.update("UPDATE loyalty_account SET balance=?,version=version+1 WHERE customer_id=? AND account=?", after, customer, account);
        return delta;
    }
    private void consumeBuckets(String customer, long amount) {
        long left = amount;
        for (var b : db.queryForList("SELECT id,remaining FROM loyalty_entry WHERE customer_id=? AND account='POINTS' AND remaining>0 ORDER BY expires_at,created_at,id FOR UPDATE", customer)) {
            if (left == 0) break;
            long take = Math.min(left, ((Number) b.get("remaining")).longValue());
            db.update("UPDATE loyalty_entry SET remaining=remaining-? WHERE id=?", take, b.get("id"));
            left -= take;
        }
        if (left > 0) throw new IllegalStateException("點數 bucket 與餘額不一致");
    }
    /** 已鎖帳戶後呼叫：把到期的 bucket 轉成 EXPIRE 明細，回傳扣掉的點數。扣點前一定先做，到期點數不能再用。 */
    long expireDue(String customer) {
        long total = 0;
        for (var b : db.queryForList("SELECT id,remaining FROM loyalty_entry WHERE customer_id=? AND account='POINTS' AND remaining>0 AND expires_at<=CURRENT_TIMESTAMP(6) ORDER BY expires_at,id FOR UPDATE", customer)) {
            long left = ((Number) b.get("remaining")).longValue();
            long bal = db.queryForObject("SELECT balance FROM loyalty_account WHERE customer_id=? AND account='POINTS'", Long.class, customer);
            db.update("UPDATE loyalty_entry SET remaining=0 WHERE id=?", b.get("id"));
            db.update("INSERT INTO loyalty_entry(id,customer_id,account,kind,delta,balance_after,source_key) VALUES(?,?,'POINTS','EXPIRE',?,?,?)",
                    UUID.randomUUID().toString(), customer, -left, bal - left, "EXPIRE:" + b.get("id"));
            db.update("UPDATE loyalty_account SET balance=balance-?,version=version+1 WHERE customer_id=? AND account='POINTS'", left, customer);
            total += left;
        }
        return total;
    }
    /** 可用點數：餘額扣掉已到期但排程尚未處理的部分（只讀）。 */
    long available(String customer) {
        return Math.max(0, balance(customer, "POINTS") - db.queryForObject(
                "SELECT COALESCE(SUM(remaining),0) FROM loyalty_entry WHERE customer_id=? AND account='POINTS' AND remaining>0 AND expires_at<=CURRENT_TIMESTAMP(6)", Long.class, customer));
    }
    long balance(String customer, String account) {
        var r = db.queryForList("SELECT balance FROM loyalty_account WHERE customer_id=? AND account=?", Long.class, customer, account);
        return r.isEmpty() ? 0 : r.get(0);
    }

    // ======================= 結帳 =======================

    /** 結帳可用的點數／購物金（只讀）。關閉時都是 0。 */
    public record Balances(long points, long credit) {}
    @Transactional(readOnly = true)
    public Balances balances(String customer) { return enabled ? new Balances(available(customer), balance(customer, "CREDIT")) : new Balances(0, 0); }

    /**
     * 在子單建立後寫入點數／購物金的使用（同結帳交易）。byGroup：group key → {points, credit}；refs：group key → 子單。
     * 鎖帳戶後重新核對餘額，不足 409（整筆回滾）。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void redeem(String customer, String groupId, Map<String, long[]> byGroup, Map<String, PromotionService.OrderRef> refs) {
        long points = byGroup.values().stream().mapToLong(v -> v[0]).sum(), credit = byGroup.values().stream().mapToLong(v -> v[1]).sum();
        if (points == 0 && credit == 0) return;
        if (!enabled) throw fail(409, "會員點數功能尚未啟用");
        if (points > 0) post(customer, "POINTS", "REDEEM", -points, "CHECKOUT:" + groupId, null, null, null, null);
        if (credit > 0) post(customer, "CREDIT", "REDEEM", -credit, "CHECKOUT:" + groupId, null, null, null, null);
        for (var e : byGroup.entrySet()) {
            var ref = refs.get(e.getKey());
            if (e.getValue()[0] > 0) db.update("INSERT INTO order_tender_line(checkout_group_id,customer_id,order_kind,order_id,account,amount_twd) VALUES(?,?,?,?,'POINTS',?)", groupId, customer, ref.kind(), ref.orderId(), e.getValue()[0]);
            if (e.getValue()[1] > 0) db.update("INSERT INTO order_tender_line(checkout_group_id,customer_id,order_kind,order_id,account,amount_twd) VALUES(?,?,?,?,'CREDIT',?)", groupId, customer, ref.kind(), ref.orderId(), e.getValue()[1]);
        }
        db.update("UPDATE checkout_group SET points_twd=?,credit_twd=? WHERE id=?", points, credit, groupId);
    }

    /** 子單未付款關閉或整筆退款：歸還這張子單使用的點數／購物金（每張子單最多一次）。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreTenders(String kind, String orderId, boolean refund) {
        for (var t : db.queryForList("SELECT * FROM order_tender_line WHERE order_kind=? AND order_id=? AND reversed_at IS NULL ORDER BY account", kind, orderId)) {
            String customer = (String) t.get("customer_id"), account = (String) t.get("account");
            long amount = ((Number) t.get("amount_twd")).longValue();
            post(customer, account, refund ? "RESTORE" : "RELEASE", amount, (refund ? "RESTORE:" : "RELEASE:") + kind + ":" + orderId,
                    account.equals("POINTS") ? now().plusDays(restoreDays) : null, null, null, null);
            db.update("UPDATE order_tender_line SET reversed_at=CURRENT_TIMESTAMP(6) WHERE id=?", t.get("id"));
        }
    }

    /** 訂單使用的點數／購物金（顯示用）。 */
    public record Tender(String account, long amountTwd, boolean reversed) {}
    @Transactional(readOnly = true)
    public List<Tender> tendersOf(String kind, String orderId) {
        return db.query("SELECT account,amount_twd,reversed_at FROM order_tender_line WHERE order_kind=? AND order_id=? ORDER BY account",
                (r, n) -> new Tender(r.getString(1), r.getLong(2), r.getTimestamp(3) != null), kind, orderId);
    }

    // ======================= 付款、退款：回饋與等級 =======================

    /** 一筆付款成功（現貨全額、預購全額／訂金／尾款）：依目前等級的回饋比例給點、重算等級、首購推薦獎勵。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void onPayment(String customer, String kind, String orderId, String stage, long amountTwd) {
        if (!enabled || amountTwd <= 0) return;
        // 呼叫時這筆付款尚未標記 SUCCEEDED（同交易稍後才更新），先把它計入消費再評估等級，再以新等級回饋
        evaluate(customer, false, amountTwd);
        var tier = currentTier(customer);
        int rate = tier == null ? 0 : ((Number) tier.get("point_rate_bp")).intValue();
        long points = amountTwd * rate / 10000;
        if (points > 0) post(customer, "POINTS", "EARN", points, "EARN:" + kind + ":" + orderId + ":" + stage, now().plusDays(pointsDays), null, null, null);
        var ref = db.queryForList("SELECT referred_by FROM customer WHERE id=? AND referred_by IS NOT NULL", String.class, customer);
        if (!ref.isEmpty()) {
            // 推薦獎勵：被推薦者第一次付款成功時入帳（只動已鎖定的本人帳戶）；推薦人的獎勵由排程在獨立交易發放，
            // 避免付款交易在商品鎖之後再鎖另一位顧客（與對方結帳形成反向等待）。
            post(customer, "POINTS", "REFERRAL", refereePoints, "REFERRAL_WELCOME", now().plusDays(pointsDays), null, null, null);
        }
    }

    /** 子單整筆退款：收回這張子單入帳的點數（餘額不足時只收回到 0，差額記在備註）、重算消費額。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void onRefund(String customer, String kind, String orderId) {
        restoreTenders(kind, orderId, true);
        // 收回不受總開關影響：入帳只在開啟時發生，但退款一定要收回，避免關閉期間退款讓點數永久留下
        Long earned = db.queryForObject("SELECT COALESCE(SUM(delta),0) FROM loyalty_entry WHERE customer_id=? AND account='POINTS' AND kind='EARN' AND source_key LIKE ?",
                Long.class, customer, "EARN:" + kind + ":" + orderId + ":%");
        if (earned != null && earned > 0) {
            db.update("INSERT IGNORE INTO loyalty_account(customer_id,account) VALUES(?,'POINTS')", customer);
            long bal = db.queryForObject("SELECT balance FROM loyalty_account WHERE customer_id=? AND account='POINTS' FOR UPDATE", Long.class, customer);
            long take = Math.min(bal - expireDue(customer), earned);
            take = Math.max(0, take);
            String note = take < earned ? "退款收回點數，餘額不足未收回 " + (earned - take) + " 點" : null;
            // 收回結果一律留下紀錄（含完全無法收回的情況），每張子單一次
            if (db.update("INSERT IGNORE INTO loyalty_clawback(order_kind,order_id,customer_id,requested,recovered) VALUES(?,?,?,?,?)", kind, orderId, customer, earned, take) == 1 && take > 0)
                post(customer, "POINTS", "CLAWBACK", -take, "CLAWBACK:" + kind + ":" + orderId, null, null, null, note);
        }
        evaluate(customer, false);
    }

    /** 近 365 天淨消費（成功付款－退款）。 */
    long spend(String customer) {
        return db.queryForObject("""
                SELECT (SELECT COALESCE(SUM(amount_twd),0) FROM mock_payment WHERE customer_id=? AND status='SUCCEEDED' AND settled_at>=CURRENT_TIMESTAMP(6)-INTERVAL 365 DAY)
                     + (SELECT COALESCE(SUM(amount_twd),0) FROM preorder_mock_payment WHERE customer_id=? AND status='SUCCEEDED' AND settled_at>=CURRENT_TIMESTAMP(6)-INTERVAL 365 DAY)
                     - (SELECT COALESCE(SUM(e.amount_twd),0) FROM mock_refund_event e JOIN customer_order o ON o.id=e.order_id WHERE o.customer_id=? AND e.action IN ('ORDER_REFUND','RETURN_REFUND') AND e.created_at>=CURRENT_TIMESTAMP(6)-INTERVAL 365 DAY)
                     - (SELECT COALESCE(SUM(e.amount_twd),0) FROM preorder_refund_event e JOIN preorder_order o ON o.id=e.order_id WHERE o.customer_id=? AND e.action='ORDER_REFUND' AND e.created_at>=CURRENT_TIMESTAMP(6)-INTERVAL 365 DAY)""",
                Long.class, customer, customer, customer, customer);
    }
    private Map<String, Object> currentTier(String customer) {
        var r = db.queryForList("SELECT t.* FROM customer_tier c JOIN member_tier t ON t.id=c.tier_id WHERE c.customer_id=?", customer);
        return r.isEmpty() ? null : r.get(0);
    }
    /**
     * 重算等級：升級立即生效（有效期 365 天）；降級只在有效期過後（allowDowngrade=true，由排程呼叫）。
     */
    void evaluate(String customer, boolean allowDowngrade) { evaluate(customer, allowDowngrade, 0); }
    void evaluate(String customer, boolean allowDowngrade, long pendingTwd) {
        long spend = Math.max(0, spend(customer) + pendingTwd);
        var target = db.queryForList("SELECT id,rank_no FROM member_tier WHERE enabled=TRUE AND threshold_twd<=? ORDER BY rank_no DESC LIMIT 1", spend);
        String targetId = target.isEmpty() ? null : (String) target.get(0).get("id");
        int targetRank = target.isEmpty() ? -1 : ((Number) target.get(0).get("rank_no")).intValue();
        db.update("INSERT IGNORE INTO customer_tier(customer_id,tier_id,spend_twd,valid_until) VALUES(?,NULL,0,NULL)", customer);
        var cur = db.queryForMap("SELECT c.tier_id,c.valid_until,t.rank_no FROM customer_tier c LEFT JOIN member_tier t ON t.id=c.tier_id WHERE c.customer_id=? FOR UPDATE", customer);
        String curId = (String) cur.get("tier_id");
        int curRank = cur.get("rank_no") == null ? -1 : ((Number) cur.get("rank_no")).intValue();
        var validUntil = cur.get("valid_until") == null ? null : time(cur.get("valid_until"));
        var now = now();
        String reason = null; String next = curId; LocalDateTime until = validUntil;
        if (targetRank > curRank) { reason = "UPGRADE"; next = targetId; until = now.plusDays(365); }
        else if (targetRank == curRank && targetId != null && allowDowngrade && validUntil != null && !validUntil.isAfter(now)) { reason = "RENEW"; until = now.plusDays(365); }
        else if (targetRank < curRank && allowDowngrade && (validUntil == null || !validUntil.isAfter(now))) { reason = "DOWNGRADE"; next = targetId; until = targetId == null ? null : now.plusDays(365); }
        db.update("UPDATE customer_tier SET tier_id=?,spend_twd=?,evaluated_at=CURRENT_TIMESTAMP(6),valid_until=?,version=version+1 WHERE customer_id=?", next, spend, until, customer);
        if (reason != null && !(reason.equals("RENEW")))
            db.update("INSERT INTO customer_tier_history(customer_id,from_tier_id,to_tier_id,spend_twd,reason) VALUES(?,?,?,?,?)", customer, curId, next, spend, reason);
    }

    // ======================= 排程（到期、生日、降級） =======================

    public record JobResult(int expired, int birthdays, int evaluated) {}
    /** 每日排程（shop.loyalty.job-enabled）。每位顧客獨立短交易，由 LoyaltyJob 呼叫。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JobResult runFor(String customer) {
        if (!enabled) return new JobResult(0, 0, 0);
        if (db.queryForList("SELECT id FROM customer WHERE id=? FOR UPDATE", customer).isEmpty()) return new JobResult(0, 0, 0);
        int expired = 0, birthdays = 0;
        db.update("INSERT IGNORE INTO loyalty_account(customer_id,account) VALUES(?,'POINTS')", customer);
        db.queryForObject("SELECT balance FROM loyalty_account WHERE customer_id=? AND account='POINTS' FOR UPDATE", Long.class, customer);
        long before = db.queryForObject("SELECT COUNT(*) FROM loyalty_entry WHERE customer_id=? AND kind='EXPIRE'", Long.class, customer);
        expireDue(customer);
        expired = (int) (db.queryForObject("SELECT COUNT(*) FROM loyalty_entry WHERE customer_id=? AND kind='EXPIRE'", Long.class, customer) - before);
        expired += 0;
        // 推薦人獎勵：被推薦人已完成首次付款（已有 REFERRAL_WELCOME）
        for (String referee : db.queryForList("SELECT c.id FROM customer c JOIN loyalty_entry e ON e.customer_id=c.id AND e.account='POINTS' AND e.source_key='REFERRAL_WELCOME' WHERE c.referred_by=?", String.class, customer))
            post(customer, "POINTS", "REFERRAL", referrerPoints, "REFERRAL:" + referee, now().plusDays(pointsDays), null, null, null);
        var birthday = db.queryForList("SELECT birthday FROM customer WHERE id=? AND birthday IS NOT NULL", LocalDate.class, customer);
        var today = now().toLocalDate();
        if (!birthday.isEmpty() && birthday.get(0).getMonthValue() == today.getMonthValue()) {
            var tier = currentTier(customer);
            long pts = tier == null ? 0 : ((Number) tier.get("birthday_points")).longValue();
            if (pts > 0 && post(customer, "POINTS", "BIRTHDAY", pts, "BIRTHDAY:" + today.getYear(), now().plusDays(pointsDays), null, null, "生日禮") > 0) birthdays++;
        }
        evaluate(customer, true);
        return new JobResult(expired, birthdays, 1);
    }
    @Transactional(readOnly = true)
    public List<String> jobCandidates(int limit) {
        return db.queryForList("""
                SELECT DISTINCT customer_id FROM (
                  SELECT customer_id FROM loyalty_entry WHERE account='POINTS' AND remaining>0 AND expires_at<=CURRENT_TIMESTAMP(6)
                  UNION SELECT customer_id FROM customer_tier WHERE valid_until IS NOT NULL AND valid_until<=CURRENT_TIMESTAMP(6)
                  UNION SELECT c.id FROM customer c JOIN customer_tier ct ON ct.customer_id=c.id JOIN member_tier t ON t.id=ct.tier_id AND t.birthday_points>0
                   WHERE c.birthday IS NOT NULL AND MONTH(c.birthday)=MONTH(CURRENT_DATE()) AND c.enabled=TRUE
                     AND NOT EXISTS (SELECT 1 FROM loyalty_entry e WHERE e.customer_id=c.id AND e.account='POINTS' AND e.source_key=CONCAT('BIRTHDAY:',YEAR(CURRENT_DATE())))
                  UNION SELECT c.referred_by FROM customer c JOIN loyalty_entry w ON w.customer_id=c.id AND w.account='POINTS' AND w.source_key='REFERRAL_WELCOME'
                   WHERE c.referred_by IS NOT NULL AND NOT EXISTS (SELECT 1 FROM loyalty_entry e WHERE e.customer_id=c.referred_by AND e.account='POINTS' AND e.source_key=CONCAT('REFERRAL:',c.id))
                ) x ORDER BY customer_id LIMIT ?""", String.class, limit);
    }

    // ======================= 顧客 =======================

    public record Summary(boolean enabled, TierView tier, TierView nextTier, long spendTwd, long nextTierGapTwd, OffsetDateTime tierValidUntil,
                          long pointsBalance, long pointsExpiringSoon, OffsetDateTime nextExpiryAt, long creditBalance, LocalDate birthday, boolean birthdayEditable,
                          String referralCode, boolean referralAvailable) {}
    public record TierView(String id, String code, String name, int rank, long thresholdTwd, int pointRateBp, int birthdayPoints, String benefits, boolean enabled, int version) {}
    public record Entry(String id, String account, String kind, long delta, long balanceAfter, Long remaining, OffsetDateTime expiresAt, String note, OffsetDateTime createdAt) {}

    @Transactional(readOnly = true)
    public Summary summary(String customer) {
        var s = staffSummary(customer);
        if (enabled) return s;
        // 關閉時顧客看到的可用額度與結帳一致（0），員工端仍看得到實際帳務
        return new Summary(false, s.tier(), s.nextTier(), s.spendTwd(), s.nextTierGapTwd(), s.tierValidUntil(), 0, 0, null, 0, s.birthday(), s.birthdayEditable(), null, false);
    }
    @Transactional(readOnly = true)
    public Summary staffSummary(String customer) {
        var c = db.queryForMap("SELECT birthday,referral_code,referred_by,created_at FROM customer WHERE id=?", customer);
        var tier = currentTier(customer);
        long spend = Math.max(0, spend(customer));
        var nextRows = db.queryForList("SELECT * FROM member_tier WHERE enabled=TRUE AND rank_no>? ORDER BY rank_no LIMIT 1", tier == null ? -1 : ((Number) tier.get("rank_no")).intValue());
        var next = nextRows.isEmpty() ? null : tierView(nextRows.get(0));
        var ct = db.queryForList("SELECT valid_until FROM customer_tier WHERE customer_id=?", customer);
        var validUntil = ct.isEmpty() || ct.get(0).get("valid_until") == null ? null : time(ct.get(0).get("valid_until")).atOffset(TAIPEI);
        var soon = db.queryForMap("SELECT COALESCE(SUM(remaining),0) amt, MIN(expires_at) nxt FROM loyalty_entry WHERE customer_id=? AND account='POINTS' AND remaining>0 AND expires_at<=CURRENT_TIMESTAMP(6)+INTERVAL 30 DAY", customer);
        var nxt = db.queryForList("SELECT MIN(expires_at) FROM loyalty_entry WHERE customer_id=? AND account='POINTS' AND remaining>0", Timestamp.class, customer);
        boolean referralAvailable = c.get("referred_by") == null && !hasPaid(customer) && time(c.get("created_at")).isAfter(now().minusDays(30));
        return new Summary(enabled, tier == null ? null : tierView(tier), next, spend, next == null ? 0 : Math.max(0, next.thresholdTwd() - spend), validUntil,
                available(customer), ((Number) soon.get("amt")).longValue(), nxt.isEmpty() || nxt.get(0) == null ? null : nxt.get(0).toLocalDateTime().atOffset(TAIPEI),
                balance(customer, "CREDIT"), c.get("birthday") instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) c.get("birthday"), c.get("birthday") == null, (String) c.get("referral_code"), referralAvailable);
    }
    private boolean hasPaid(String customer) {
        return db.queryForObject("SELECT (SELECT COUNT(*) FROM customer_order WHERE customer_id=? AND paid_at IS NOT NULL)+(SELECT COUNT(*) FROM preorder_order WHERE customer_id=? AND paid_at IS NOT NULL)",
                Integer.class, customer, customer) > 0;
    }
    @Transactional(readOnly = true)
    public List<Entry> entries(String customer, String account, int page, int size) {
        if (!account.matches("POINTS|CREDIT") || page < 1 || page > 10000 || size < 1 || size > 50) throw fail(400, "查詢參數不正確");
        return db.query("SELECT * FROM loyalty_entry WHERE customer_id=? AND account=? ORDER BY created_at DESC,id LIMIT ? OFFSET ?", (r, n) -> entry(r), customer, account, size, (page - 1) * size);
    }
    private Entry entry(java.sql.ResultSet r) throws java.sql.SQLException {
        return new Entry(r.getString("id"), r.getString("account"), r.getString("kind"), r.getLong("delta"), r.getLong("balance_after"), (Long) r.getObject("remaining", Long.class),
                r.getTimestamp("expires_at") == null ? null : r.getTimestamp("expires_at").toLocalDateTime().atOffset(TAIPEI), r.getString("note"),
                r.getTimestamp("created_at").toLocalDateTime().atOffset(TAIPEI));
    }

    /** 顧客設定生日：只能設定一次（之後由員工更正），不可為未來或 13 歲以下以外的不合理日期。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Summary setBirthday(String customer, LocalDate birthday) {
        if (db.queryForList("SELECT id FROM customer WHERE id=? AND enabled=TRUE FOR UPDATE", customer).isEmpty()) throw fail(401, "顧客登入狀態無效");
        validateBirthday(birthday);
        if (db.update("UPDATE customer SET birthday=?,birthday_set_at=CURRENT_TIMESTAMP(6) WHERE id=? AND birthday IS NULL", birthday, customer) != 1)
            throw fail(409, "生日已設定，如需更正請聯絡客服");
        return summary(customer);
    }
    private void validateBirthday(LocalDate b) {
        var today = LocalDate.now(TAIPEI);
        if (b == null || b.isAfter(today) || b.isBefore(today.minusYears(120))) throw fail(400, "生日日期不正確");
    }

    /** 取得（必要時產生）本人推薦碼。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public String referralCode(String customer) {
        if (!enabled) throw fail(409, "會員點數功能尚未啟用");
        if (db.queryForList("SELECT id FROM customer WHERE id=? AND enabled=TRUE FOR UPDATE", customer).isEmpty()) throw fail(401, "顧客登入狀態無效");
        var existing = db.queryForObject("SELECT referral_code FROM customer WHERE id=?", String.class, customer);
        if (existing != null) return existing;
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        for (int attempt = 0; attempt < 10; attempt++) {
            var sb = new StringBuilder("F");
            for (int i = 0; i < 7; i++) sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
            try { db.update("UPDATE customer SET referral_code=? WHERE id=?", sb.toString(), customer); return sb.toString(); }
            catch (org.springframework.dao.DuplicateKeyException ignored) {}
        }
        throw fail(503, "暫時無法產生推薦碼，請稍後再試");
    }
    /** 填寫推薦碼：註冊 30 天內、首次付款前、只能一次、不可推薦自己。獎勵在首次付款成功時發放。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Summary applyReferral(String customer, String code) {
        if (!enabled) throw fail(409, "會員點數功能尚未啟用");
        String normalized = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        if (!normalized.matches("F[A-Z0-9]{7}")) throw fail(400, "推薦碼格式不正確");
        var referrer = db.queryForList("SELECT id FROM customer WHERE referral_code=? AND enabled=TRUE", String.class, normalized);
        if (referrer.isEmpty()) throw fail(404, "推薦碼不存在");
        // 上鎖順序：依 ID 排序鎖兩位顧客
        var ids = new TreeSet<>(List.of(customer, referrer.get(0)));
        for (String id : ids) db.queryForList("SELECT id FROM customer WHERE id=? FOR UPDATE", id);
        if (referrer.get(0).equals(customer)) throw fail(409, "不能使用自己的推薦碼");
        var c = db.queryForMap("SELECT referred_by,created_at FROM customer WHERE id=?", customer);
        if (c.get("referred_by") != null) throw fail(409, "已填寫過推薦碼");
        if (!time(c.get("created_at")).isAfter(now().minusDays(30)) || hasPaid(customer)) throw fail(409, "推薦碼只能在註冊 30 天內、首次購物前填寫");
        db.update("UPDATE customer SET referred_by=?,referred_at=CURRENT_TIMESTAMP(6) WHERE id=?", referrer.get(0), customer);
        return summary(customer);
    }

    // ======================= 員工 =======================

    private String authorize(CustomUserDetails actor, String code) {
        String name = actor == null ? null : staff.lockActor(actor.getId());
        if (name == null || staff.lockPermission(actor.getId(), code).isEmpty()) throw fail(403, "員工或會員管理授權已失效");
        return name;
    }
    private TierView tierView(Map<String, Object> t) {
        return new TierView((String) t.get("id"), (String) t.get("code"), (String) t.get("name"), ((Number) t.get("rank_no")).intValue(), ((Number) t.get("threshold_twd")).longValue(),
                ((Number) t.get("point_rate_bp")).intValue(), ((Number) t.get("birthday_points")).intValue(), (String) t.get("benefits"),
                Boolean.TRUE.equals(t.get("enabled")) || Objects.equals(t.get("enabled"), 1), ((Number) t.get("version")).intValue());
    }
    @Transactional(readOnly = true)
    public List<TierView> tiers() { return db.queryForList("SELECT * FROM member_tier ORDER BY rank_no").stream().map(this::tierView).toList(); }

    public record TierWrite(String code, String name, int rank, long thresholdTwd, int pointRateBp, int birthdayPoints, String benefits, boolean enabled, Integer expectedVersion) {}
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TierView saveTier(String id, TierWrite in, CustomUserDetails actor) {
        authorize(actor, id == null ? "tiers.create" : "tiers.update");
        if (in.code() == null || !in.code().matches("[A-Z][A-Z0-9_]{1,23}") || in.name() == null || in.name().isBlank() || in.name().length() > 40
                || in.rank() < 0 || in.rank() > 100 || in.thresholdTwd() < 0 || in.pointRateBp() < 0 || in.pointRateBp() > 2000 || in.birthdayPoints() < 0 || in.birthdayPoints() > 100000
                || (in.benefits() != null && in.benefits().length() > 500)) throw fail(400, "會員等級欄位不正確");
        try {
            if (id == null) {
                id = UUID.randomUUID().toString();
                db.update("INSERT INTO member_tier(id,code,name,rank_no,threshold_twd,point_rate_bp,birthday_points,benefits,enabled) VALUES(?,?,?,?,?,?,?,?,?)",
                        id, in.code(), in.name().trim(), in.rank(), in.thresholdTwd(), in.pointRateBp(), in.birthdayPoints(), in.benefits(), in.enabled());
            } else {
                if (in.expectedVersion() == null) throw fail(400, "需要 expectedVersion");
                if (db.update("UPDATE member_tier SET code=?,name=?,rank_no=?,threshold_twd=?,point_rate_bp=?,birthday_points=?,benefits=?,enabled=?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=? AND version=?",
                        in.code(), in.name().trim(), in.rank(), in.thresholdTwd(), in.pointRateBp(), in.birthdayPoints(), in.benefits(), in.enabled(), id, in.expectedVersion()) != 1)
                    throw fail(409, "會員等級已被修改，請重新讀取");
            }
        } catch (org.springframework.dao.DuplicateKeyException e) { throw fail(409, "等級代碼或順位重複"); }
        return tierView(db.queryForMap("SELECT * FROM member_tier WHERE id=?", id));
    }

    public record Member(String id, String email, String phone, String displayName, String tierName, long spendTwd, long points, long credit, OffsetDateTime createdAt) {}
    @Transactional(readOnly = true)
    public List<Member> members(String query, String tierId, int page, int size) {
        if (page < 1 || page > 10000 || size < 1 || size > 50) throw fail(400, "分頁參數不正確");
        var args = new ArrayList<Object>();
        var where = new StringBuilder(" WHERE 1=1");
        if (query != null && !query.isBlank()) { where.append(" AND (c.email LIKE ? OR c.phone LIKE ? OR c.display_name LIKE ?)"); String q = "%" + query.trim().replace("%", "") + "%"; args.add(q); args.add(q); args.add(q); }
        if (tierId != null) { where.append(" AND ct.tier_id=?"); args.add(tierId); }
        args.add(size); args.add((page - 1) * size);
        return db.query("""
                SELECT c.id,c.email,c.phone,c.display_name,c.created_at,t.name tier_name,COALESCE(ct.spend_twd,0) spend,
                  COALESCE((SELECT balance FROM loyalty_account a WHERE a.customer_id=c.id AND a.account='POINTS'),0) points,
                  COALESCE((SELECT balance FROM loyalty_account a WHERE a.customer_id=c.id AND a.account='CREDIT'),0) credit
                FROM customer c LEFT JOIN customer_tier ct ON ct.customer_id=c.id LEFT JOIN member_tier t ON t.id=ct.tier_id""" + where + " ORDER BY c.created_at DESC,c.id LIMIT ? OFFSET ?",
                (r, n) -> new Member(r.getString("id"), r.getString("email"), r.getString("phone"), r.getString("display_name"), r.getString("tier_name"), r.getLong("spend"),
                        r.getLong("points"), r.getLong("credit"), r.getTimestamp("created_at").toLocalDateTime().atOffset(TAIPEI)), args.toArray());
    }
    public record MemberDetail(Member member, Summary summary, List<Entry> points, List<Entry> credit, List<Map<String, Object>> tierHistory) {}
    @Transactional(readOnly = true)
    public MemberDetail member(String id) {
        var m = db.query("""
                SELECT c.id,c.email,c.phone,c.display_name,c.created_at,t.name tier_name,COALESCE(ct.spend_twd,0) spend,
                  COALESCE((SELECT balance FROM loyalty_account a WHERE a.customer_id=c.id AND a.account='POINTS'),0) points,
                  COALESCE((SELECT balance FROM loyalty_account a WHERE a.customer_id=c.id AND a.account='CREDIT'),0) credit
                FROM customer c LEFT JOIN customer_tier ct ON ct.customer_id=c.id LEFT JOIN member_tier t ON t.id=ct.tier_id WHERE c.id=?""",
                (r, n) -> new Member(r.getString("id"), r.getString("email"), r.getString("phone"), r.getString("display_name"), r.getString("tier_name"), r.getLong("spend"),
                        r.getLong("points"), r.getLong("credit"), r.getTimestamp("created_at").toLocalDateTime().atOffset(TAIPEI)), id);
        if (m.isEmpty()) throw fail(404, "找不到會員");
        var history = db.queryForList("SELECT h.reason,h.spend_twd,h.note,h.created_at,f.name from_tier,t.name to_tier FROM customer_tier_history h LEFT JOIN member_tier f ON f.id=h.from_tier_id LEFT JOIN member_tier t ON t.id=h.to_tier_id WHERE h.customer_id=? ORDER BY h.created_at DESC,h.id DESC LIMIT 50", id);
        return new MemberDetail(m.get(0), staffSummary(id), entries(id, "POINTS", 1, 50), entries(id, "CREDIT", 1, 50), history);
    }

    /** 人工調整：需原因；requestId 全域去重（同 ID 不同內容 409）；不可使餘額為負。 */
    public record Adjust(String requestId, String account, long delta, String reason) {}
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Entry adjust(String customer, Adjust in, CustomUserDetails actor) {
        String username = authorize(actor, "members.adjust");
        if (in.requestId() == null || !in.requestId().matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}") || in.account() == null || !in.account().matches("POINTS|CREDIT")
                || in.delta() == 0 || Math.abs(in.delta()) > 1_000_000 || in.reason() == null || in.reason().isBlank() || in.reason().length() > 500) throw fail(400, "調整欄位不正確（需原因）");
        if (db.queryForList("SELECT id FROM customer WHERE id=? FOR UPDATE", customer).isEmpty()) throw fail(404, "找不到會員");
        String key = "ADJUST:" + in.requestId();
        // 全域保留操作編號（PK）：同編號不同會員／內容／員工一律 409；並發同編號只有一個能保留
        try {
            db.update("INSERT INTO loyalty_command(request_id,customer_id,account,delta,reason,actor_id) VALUES(?,?,?,?,?,?)", in.requestId(), customer, in.account(), in.delta(), in.reason().trim(), actor.getId());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            var p = db.queryForMap("SELECT * FROM loyalty_command WHERE request_id=?", in.requestId());
            if (!customer.equals(p.get("customer_id")) || !in.account().equals(p.get("account")) || ((Number) p.get("delta")).longValue() != in.delta()
                    || !in.reason().trim().equals(p.get("reason")) || ((Number) p.get("actor_id")).intValue() != actor.getId())
                throw fail(409, "操作編號已用於不同內容");
            return db.query("SELECT * FROM loyalty_entry WHERE customer_id=? AND source_key=?", (r, n) -> entry(r), customer, key).get(0);
        }
        post(customer, in.account(), "ADJUST", in.delta(), key, in.account().equals("POINTS") ? now().plusDays(pointsDays) : null, actor.getId(), username, in.reason().trim());
        return db.query("SELECT * FROM loyalty_entry WHERE customer_id=? AND source_key=?", (r, n) -> entry(r), customer, key).get(0);
    }
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Summary staffBirthday(String customer, LocalDate birthday, CustomUserDetails actor) {
        authorize(actor, "members.birthday");
        validateBirthday(birthday);
        if (db.update("UPDATE customer SET birthday=?,birthday_set_at=CURRENT_TIMESTAMP(6) WHERE id=?", birthday, customer) != 1) throw fail(404, "找不到會員");
        return summary(customer);
    }

    public record Segment(String tierId, String tierName, long members, long spendTwd, long pointsBalance, long creditBalance) {}
    @Transactional(readOnly = true)
    public List<Segment> segments() {
        return db.query("""
                SELECT t.id,COALESCE(t.name,'未分級') name,COUNT(c.id) n,COALESCE(SUM(ct.spend_twd),0) spend,
                  COALESCE(SUM((SELECT balance FROM loyalty_account a WHERE a.customer_id=c.id AND a.account='POINTS')),0) pts,
                  COALESCE(SUM((SELECT balance FROM loyalty_account a WHERE a.customer_id=c.id AND a.account='CREDIT')),0) cr
                FROM customer c LEFT JOIN customer_tier ct ON ct.customer_id=c.id LEFT JOIN member_tier t ON t.id=ct.tier_id
                WHERE c.enabled=TRUE GROUP BY t.id,t.name,t.rank_no ORDER BY t.rank_no IS NULL, t.rank_no DESC""",
                (r, n) -> new Segment(r.getString(1), r.getString(2), r.getLong(3), r.getLong(4), r.getLong(5), r.getLong(6)));
    }

    /** 促銷對象判斷用：顧客目前等級 ID、生日月份。 */
    @Transactional(readOnly = true)
    public String tierId(String customer) { var t = currentTier(customer); return t == null ? null : (String) t.get("id"); }
    @Transactional(readOnly = true)
    public boolean birthdayMonth(String customer) {
        var b = db.queryForList("SELECT birthday FROM customer WHERE id=? AND birthday IS NOT NULL", LocalDate.class, customer);
        return !b.isEmpty() && b.get(0).getMonthValue() == now().toLocalDate().getMonthValue();
    }

    private static LocalDateTime time(Object o) { return o instanceof Timestamp t ? t.toLocalDateTime() : (LocalDateTime) o; }
}
