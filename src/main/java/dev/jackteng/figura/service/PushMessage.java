package dev.jackteng.figura.service;

import java.util.Map;

/**
 * What a device shows. Built only from server-generated fields (event kind and IDs): no order amounts,
 * addresses, names or staff notes ever leave in a push payload; the app/page loads details after login.
 */
public record PushMessage(String title,String body,String url,String tag) {
    static PushMessage of(String eventKind,String category,String orderId,String preorderOrderId,String productId,String deliveryKey){
        String title=switch(category){
            case "ORDER" -> "Figura 訂單通知";
            case "PREORDER" -> "Figura 預購通知";
            case "PRODUCT_ALERT" -> "Figura 商品通知";
            case "PROMOTION" -> "Figura 優惠通知";
            case "LOYALTY" -> "Figura 會員通知";
            case "SECURITY" -> "Figura 帳號安全通知";
            default -> "Figura 通知";
        };
        String body=switch(category){
            case "SECURITY" -> "你的帳號有新的安全事件，請確認是否為本人操作。";
            case "PRODUCT_ALERT" -> "你關注的商品有新消息。";
            case "PROMOTION" -> "有新的優惠活動。";
            default -> "有新的狀態更新，點擊查看。";
        };
        String url;
        if(orderId!=null)url="/shop/orders?focus="+orderId;
        else if(preorderOrderId!=null)url="/shop/preorder-orders?focus="+preorderOrderId;
        else if(productId!=null)url="/shop/products/"+productId;
        else if("SECURITY".equals(category))url="/shop/account/security";
        else url="/shop/notifications";
        // Same tag for retries of one delivery: the device replaces instead of stacking duplicates.
        return new PushMessage(title,body,url,"figura-"+PushDeviceCipher.hash(deliveryKey).substring(0,20));
    }
    Map<String,String> asMap(){return Map.of("title",title,"body",body,"url",url,"tag",tag);}
}
