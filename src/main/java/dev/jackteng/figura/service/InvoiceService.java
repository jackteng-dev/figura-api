package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.FinancePayloads.*;
import dev.jackteng.figura.dto.CheckoutPayloads.InvoiceChoice;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.*;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;

/** Customer -> preorder batch -> order -> profile/invoice. Hooks participate in payment/refund transactions. */
@Service
public class InvoiceService {
    private final FinanceSupport ops;private final JdbcTemplate db;private final InvoiceProvider provider;private final boolean enabled,auto;
    public InvoiceService(FinanceSupport ops,InvoiceProvider provider,@Value("${shop.finance.enabled:false}") boolean enabled,
            @Value("${shop.invoices.auto-issue:false}") boolean auto) {this.ops=ops;db=ops.db;this.provider=provider;this.enabled=enabled;this.auto=auto;}
    // A public sandbox can demonstrate preferences independently of payment/accounting.
    // An explicitly disabled finance switch still takes precedence.
    @Value("${shop.finance.enabled:${SHOP_SANDBOX_MODE:false}}")
    private boolean sandboxProfiles;
    static final String BUYER = "_checkoutBuyer";
    private boolean profilesEnabled() { return enabled || sandboxProfiles; }
    private void enabled() {if(!enabled)throw fail(404,"模擬財務未啟用");}
    private static String table(String kind) {return switch(kind){case "STOCK"->"customer_order";case "PREORDER"->"preorder_order";default->throw fail(400,"訂單類型不正確");};}
    /** No lock escalation after an invoice lock; all staff operations follow the same order as refunds. */
    private Map<String,Object> lockOrder(String kind,String id) {
        String table=table(kind);var rows=db.queryForList("SELECT customer_id FROM "+table+" WHERE id=?",id);
        if(rows.isEmpty())throw fail(404,"找不到訂單");ops.customer((String)rows.get(0).get("customer_id"));
        if(kind.equals("PREORDER"))db.queryForList("SELECT id FROM preorder_batch WHERE id=(SELECT batch_id FROM preorder_order WHERE id=?) FOR UPDATE",id);
        return db.queryForMap("SELECT * FROM "+table+" WHERE id=? FOR UPDATE",id);
    }
    @Transactional(readOnly=true) public Map<String,Object> profile(String customer) {
        var rows=db.queryForList("SELECT * FROM customer_invoice_profile WHERE customer_id=?",customer);
        if(rows.isEmpty()) {var p=new LinkedHashMap<String,Object>();p.put("type","PERSONAL");p.put("carrierType","NONE");p.put("version",0);p.put("writable",profilesEnabled());return mock(p);}
        var r=rows.get(0);var p=new LinkedHashMap<String,Object>();
        p.put("type",r.get("type"));p.put("carrierType",r.get("carrier_type"));p.put("carrierId",r.get("carrier_id"));p.put("taxId",r.get("tax_id"));p.put("companyName",r.get("company_name"));p.put("donationCode",r.get("donation_code"));p.put("version",r.get("version"));p.put("writable",profilesEnabled());return mock(p);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Map<String,Object> profile(String customer,Profile in) {
        if (!profilesEnabled()) enabled();
        var p=InvoiceRules.profile(in,customer);ops.customer(customer);
        var rows=db.queryForList("SELECT version FROM customer_invoice_profile WHERE customer_id=? FOR UPDATE",customer);
        int v=rows.isEmpty()?0:(int)num(rows.get(0).get("version"));if(v!=in.expectedVersion())throw fail(409,"發票設定已變更，請重新核對");
        if(v==0)db.update("INSERT INTO customer_invoice_profile(customer_id,type,carrier_type,carrier_id,tax_id,company_name,donation_code) VALUES(?,?,?,?,?,?,?)",customer,p.get("type"),p.get("carrierType"),p.get("carrierId"),p.get("taxId"),p.get("companyName"),p.get("donationCode"));
        else db.update("UPDATE customer_invoice_profile SET type=?,carrier_type=?,carrier_id=?,tax_id=?,company_name=?,donation_code=?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE customer_id=?",p.get("type"),p.get("carrierType"),p.get("carrierId"),p.get("taxId"),p.get("companyName"),p.get("donationCode"),customer);
        return profile(customer);
    }
    @Transactional(readOnly=true) public Map<String,Object> detail(String id) {
        var out=mock(ops.row("invoice",id,false));out.put("label","模擬發票，非政府核發電子發票");
        out.put("buyerSnapshot",ops.decode((String)out.get("buyerSnapshot")));
        out.put("allowances",db.queryForList("SELECT id,invoice_id,amount_twd,note,created_at,provider,mock FROM invoice_allowance WHERE invoice_id=? ORDER BY created_at,id",id).stream().map(FinanceSupport::mock).toList());return out;
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> customerInvoices(String customer) {
        return db.queryForList("SELECT id FROM invoice WHERE customer_id=? ORDER BY issued_at DESC,id LIMIT 500",String.class,customer).stream().map(id->{var r=detail(id);r.remove("customerId");r.remove("voidReason");r.remove("refundProcessed");
            r.put("allowances",db.queryForList("SELECT id,amount_twd,created_at,provider,mock FROM invoice_allowance WHERE invoice_id=? ORDER BY created_at,id",id).stream().map(FinanceSupport::mock).toList());return r;}).toList();
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> list(String status,OffsetDateTime from,OffsetDateTime to,String q) {
        if(status!=null&&!Set.of("ISSUED","VOIDED").contains(status))throw fail(400,"發票狀態不正確");
        if((from==null)!=(to==null))throw fail(400,"請同時提供起迄時間");if(from!=null)period(from,to);
        if(q!=null&&q.length()>120)throw fail(400,"查詢文字過長");
        return db.queryForList("SELECT id FROM invoice WHERE (? IS NULL OR status=?) AND (? IS NULL OR issued_at>=?) AND (? IS NULL OR issued_at<?) AND (? IS NULL OR LOCATE(?,number)>0 OR LOCATE(?,order_id)>0 OR LOCATE(?,CAST(buyer_snapshot AS CHAR))>0) ORDER BY issued_at DESC,id LIMIT 500",
                String.class,status,status,from==null?null:local(from),from==null?null:local(from),to==null?null:local(to),to==null?null:local(to),q,q,q,q).stream().map(this::detail).toList();
    }
    private String existing(String kind,String id) {var rows=db.queryForList("SELECT id FROM invoice WHERE order_kind=? AND order_id=?",String.class,kind,id);return rows.isEmpty()?null:rows.get(0);}
    String choiceKey(InvoiceChoice choice) { return ops.encode(choice); }

    private Map<String,Object> currentBuyer(String customer) {
        var buyer=profile(customer);
        buyer.remove("mock");
        buyer.remove("label");
        buyer.remove("writable");
        return buyer;
    }

    // The checkout already holds the customer lock. Called only after replay detection.
    @Transactional(propagation=Propagation.MANDATORY)
    public Map<String,Object> atCheckout(String customer, InvoiceChoice choice) {
        if (!profilesEnabled()) {
            if (choice!=null) enabled(); // reject rather than persist billing when disabled
            return null;
        }
        if (choice==null) return currentBuyer(customer);
        // A one-off choice never writes the profile, so only an opt-in write checks its version.
        var buyer=InvoiceRules.profile(choice.profile(),customer);
        if (choice.saveDefault()) profile(customer,choice.profile());
        return buyer;
    }

    private Map<String,Object> orderBuyer(String kind,String id,String customer) {
        String column=kind.equals("STOCK") ? "stock_order_id" : "preorder_order_id";
        // shipment_item moves during merges. checkout_group_order and the original
        // group_id remain fixed, including when several orders share one shipment.
        var rows=db.queryForList("SELECT CAST(JSON_EXTRACT(s.destination,'$."+BUYER+"') AS CHAR CHARACTER SET utf8mb4) "
                +"FROM checkout_group_order o JOIN shipment s ON s.group_id=o.group_id "
                +"WHERE o."+column+"=? AND s.customer_id=? LIMIT 1",String.class,id,customer);
        if (rows.isEmpty() || rows.get(0)==null) return currentBuyer(customer); // pre-feature / standalone
        if (!(ops.decode(rows.get(0)) instanceof Map<?,?> data)) throw new IllegalStateException("Invalid checkout buyer");
        var buyer=new LinkedHashMap<String,Object>();
        data.forEach((key,value)->buyer.put((String)key,value));
        return buyer;
    }

    private String issueOrder(String kind,String id,Map<String,Object> order) {
        String existing=existing(kind,id);if(existing!=null)return existing;
        if(!"PAID".equals(order.get("status"))||(kind.equals("PREORDER")&&"DEPOSIT".equals(order.get("payment_mode"))&&!"PAID".equals(order.get("balance_status"))))throw fail(409,"訂單尚未全額付款，不能開立模擬發票");
        long total=num(order.get("subtotal_twd"))+num(order.get("shipping_twd"))-num(order.get("discount_twd"));
        String customer=(String)order.get("customer_id");Map<String,Object> buyer=orderBuyer(kind,id,customer);
        String invoice=UUID.randomUUID().toString();long tax=InvoiceRules.tax(total);var issued=provider.issue(invoice,total,tax,buyer);
        if(!issued.mock()||!issued.provider().equals("MOCK")||!issued.number().matches("MK[0-9]{8}"))throw new IllegalStateException("Only mock invoice provider allowed");
        db.update("INSERT INTO invoice(id,order_kind,order_id,customer_id,buyer_snapshot,amount_twd,tax_twd,number) VALUES(?,?,?,?,?,?,?,?)",invoice,kind,id,customer,ops.encode(buyer),total,tax,issued.number());return invoice;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied issue(Issue in,CustomUserDetails actor) {
        enabled();String name=ops.authorize(actor,"finance.invoices.issue"),fp=ops.hash(in.orderKind(),in.orderId());
        String old=ops.replay("invoice",in.requestId(),actor.getId(),"ISSUE",fp);if(old!=null)return new Applied(detail(old),true);
        var order=lockOrder(in.orderKind(),in.orderId());String id=issueOrder(in.orderKind(),in.orderId(),order);
        ops.audit("invoice",in.requestId(),id,actor.getId(),name,"ISSUE",fp,null,(int)num(ops.row("invoice",id,false).get("version")),"補開模擬發票");return new Applied(detail(id),false);
    }
    @Transactional(propagation=Propagation.MANDATORY) public void onPaid(String kind,String orderId) {
        if(!enabled||!auto)return;
        var order=db.queryForMap("SELECT * FROM "+table(kind)+" WHERE id=?",orderId);
        if(kind.equals("PREORDER")&&"DEPOSIT".equals(order.get("payment_mode"))&&!"PAID".equals(order.get("balance_status")))return;
        if(existing(kind,orderId)!=null)return;
        String id=issueOrder(kind,orderId,order);
        ops.audit("invoice",derived("PAID",kind,orderId),id,null,"SYSTEM","AUTO_ISSUE",ops.hash(kind,orderId),null,1,"付款成功自動開立模擬發票");
    }
    private Map<String,Object> lockInvoice(String id) {var known=ops.row("invoice",id,false);lockOrder((String)known.get("order_kind"),(String)known.get("order_id"));return ops.row("invoice",id,true);}
    private static String derived(String... values) {return UUID.nameUUIDFromBytes(String.join("|",values).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();}
    private void voidIt(Map<String,Object> r,String request,String note) {
        if(!"ISSUED".equals(r.get("status"))||num(r.get("allowance_twd"))!=0)throw fail(409,"發票已作廢或已有折讓");
        provider.voidInvoice(request,(String)r.get("number"),note);
        db.update("UPDATE invoice SET status='VOIDED',void_reason=?,voided_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=?",note,r.get("id"));
    }
    private void allowanceIt(Map<String,Object> r,String request,long amount,String note,Integer actor) {
        if(!"ISSUED".equals(r.get("status"))||amount<=0||amount>num(r.get("amount_twd"))-num(r.get("allowance_twd")))throw fail(409,"折讓總額不可超過發票金額，已作廢發票不可折讓");
        provider.allowance(request,(String)r.get("number"),amount,note);
        db.update("INSERT INTO invoice_allowance(id,invoice_id,amount_twd,note,actor_id) VALUES(?,?,?,?,?)",request,r.get("id"),amount,note,actor);
        db.update("UPDATE invoice SET allowance_twd=allowance_twd+?,version=version+1 WHERE id=?",amount,r.get("id"));
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied voidInvoice(String id,ReasonCommand in,CustomUserDetails actor) {
        enabled();String name=ops.authorize(actor,"finance.invoices.void"),note=in.note().trim(),fp=ops.hash(id,in.expectedVersion(),note);
        String old=ops.replay("invoice",in.requestId(),actor.getId(),"VOID",fp);if(old!=null)return new Applied(detail(old),true);
        var r=lockInvoice(id);version(r,in.expectedVersion());voidIt(r,in.requestId(),note);
        ops.audit("invoice",in.requestId(),id,actor.getId(),name,"VOID",fp,in.expectedVersion(),in.expectedVersion()+1,note);return new Applied(detail(id),false);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied allowance(String id,Allowance in,CustomUserDetails actor) {
        enabled();String name=ops.authorize(actor,"finance.invoices.allowance"),note=in.note().trim(),fp=ops.hash(id,in.expectedVersion(),in.amountTwd(),note);
        String old=ops.replay("invoice",in.requestId(),actor.getId(),"ALLOWANCE",fp);if(old!=null)return new Applied(detail(old),true);
        var r=lockInvoice(id);version(r,in.expectedVersion());allowanceIt(r,in.requestId(),in.amountTwd(),note,actor.getId());
        ops.audit("invoice",in.requestId(),id,actor.getId(),name,"ALLOWANCE",fp,in.expectedVersion(),in.expectedVersion()+1,note);return new Applied(detail(id),false);
    }
    @Transactional(propagation=Propagation.MANDATORY) public void onRefunded(String kind,String orderId) {
        if(!enabled)return;String id=existing(kind,orderId);if(id==null)return;
        var r=ops.row("invoice",id,true);if(num(r.get("refund_processed"))!=0)return;
        int before=(int)num(r.get("version"));String request=derived("REFUND",kind,orderId),note="整筆模擬退款";
        var now=db.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class);
        if("ISSUED".equals(r.get("status"))) {
            if(YearMonth.from(local(r.get("issued_at"))).equals(YearMonth.from(now))&&num(r.get("allowance_twd"))==0)voidIt(r,request,note);
            else {long remaining=num(r.get("amount_twd"))-num(r.get("allowance_twd"));if(remaining>0)allowanceIt(r,request,remaining,note,null);}
        }
        db.update("UPDATE invoice SET refund_processed=TRUE WHERE id=?",id);
        ops.audit("invoice",request,id,null,"SYSTEM","REFUND",ops.hash(kind,orderId),before,(int)num(ops.row("invoice",id,false).get("version")),note);
    }
}
