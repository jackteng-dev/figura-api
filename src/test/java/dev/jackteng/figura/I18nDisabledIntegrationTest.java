package dev.jackteng.figura;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.i18n.enabled=false","shop.fx.enabled=false"})
class I18nDisabledIntegrationTest extends FinanceIntegrationSupport {
    @Test void offIgnoresStoredTranslationsAndPreservesPublicAndSeoOutput()throws Exception {
        var a=admin();var f=fixture(a,0);String title="Hidden"+uuid().replace("-","");
        ok(a,"PUT","/admin/products/"+f.product()+"/translations/en",Map.of("requestId",uuid(),"expectedVersion",0,"title",title),200);
        String url="/catalog/products/"+f.product();var original=data(ok(null,"GET",url,null,200));assertEquals(original,data(ok(null,"GET",url+"?locale=en",null,200)));assertFalse(original.has("translatedFields"));assertFalse(original.has("contentLocale"));
        assertEquals(0,data(ok(null,"GET","/catalog/products?q="+title+"&locale=en",null,200)).path("total").asLong());
        assertEquals(data(ok(null,"GET","/catalog/facets",null,200)),data(ok(null,"GET","/mobile/catalog/facets?locale=en",null,200)));
        String route="/shop/products/"+f.product(),head=text(ok(null,"GET","/seo/head?path="+route,null,200));assertEquals(head,text(ok(null,"GET","/seo/head?path="+route+"&lang=en",null,200)));assertFalse(head.contains("hreflang"));assertFalse(head.contains("<html"));assertFalse(text(ok(null,"GET","/seo/sitemap.xml",null,200)).contains("xmlns:xhtml"));
        assertEquals(0,data(ok(null,"GET","/catalog/exchange-rates",null,200)).path("rates").size());assertEquals(0,data(ok(null,"GET","/mobile/catalog/exchange-rates",null,200)).path("rates").size());
    }
}
