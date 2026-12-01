package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.CatalogPayloads.PublicView;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.*;
import java.sql.ResultSet;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SeoI18nTest {
    final String id="00000000-0000-0000-0000-000000000001",path="/shop/products/"+id;
    CatalogService catalog=mock(CatalogService.class);JdbcTemplate db=mock(JdbcTemplate.class);CatalogTranslationService translations=mock(CatalogTranslationService.class);
    SeoService seo=new SeoService(catalog,db,new ObjectMapper(),"https://example.test",false,translations);
    @BeforeEach void setup() {
        when(translations.enabled()).thenReturn(true);when(translations.publicLocale(any())).thenAnswer(i->CatalogTranslationService.locale(i.getArgument(0)));
        when(catalog.publicDetail(eq(id),anyString())).thenAnswer(i->new PublicView(id,i.getArgument(1).equals("en")?"English <title>":"中文","品牌","分類","Human description & details",List.of(),null,null,null,"REAL","SOLD_OUT",null,null,null,null,null));
        when(translations.hasTitle(id,"en")).thenReturn(true);
    }
    @Test void translatedTitleAloneIsEnoughForIndexingWithReciprocalAlternates() {
        var p=seo.resolve(path+"?lang=en");assertTrue(p.index());assertEquals(path+"?lang=en",p.canonical());assertEquals("en",p.htmlLang());
        var head=seo.head(p);assertTrue(head.contains("<html lang=\"en\">"));assertTrue(head.contains("English &lt;title&gt;"));assertTrue(head.contains("Human description &amp; details"));
        assertTrue(head.contains("hreflang=\"en\""));assertTrue(head.contains("hreflang=\"zh-Hant\""));assertTrue(head.contains("hreflang=\"x-default\""));assertFalse(head.contains("hreflang=\"ja\""));
        assertEquals(p.alternates(),seo.resolve(path).alternates());
    }
    @Test void untranslatedPageUsesChineseCanonicalAndNoindexAndInvalidLangFallsBack() {
        var p=seo.resolve(path+"?lang=ja");assertFalse(p.index());assertEquals(path,p.canonical());assertTrue(seo.head(p).contains("noindex,follow"));assertTrue(seo.head(p).contains("rel=\"canonical\""));
        assertEquals("zh-Hant",seo.resolve(path+"?lang=EN").htmlLang());assertEquals("en",seo.resolve(path+"?lang=ja","en").htmlLang());
    }
    @Test void offHasNoNewMetadataMarkupOrSitemapNamespace()throws Exception {
        when(translations.enabled()).thenReturn(false);when(translations.publicLocale(any())).thenReturn("zh-Hant");
        var p=seo.resolve(path+"?lang=en");assertNull(p.htmlLang());assertNull(p.alternates());assertFalse(seo.head(p).contains("<html"));assertFalse(seo.head(p).contains("hreflang"));assertFalse(seo.sitemap().contains("xmlns:xhtml"));
    }
    @Test void sitemapUsesXhtmlNamespaceAndOnlyTranslatedProductUrls()throws Exception {
        doAnswer(i->{var rs=mock(ResultSet.class);when(rs.getString("id")).thenReturn(id);when(rs.getString("d")).thenReturn("2026-12-01");((RowCallbackHandler)i.getArgument(1)).processRow(rs);return null;}).when(db).query(startsWith("SELECT p.id"),any(RowCallbackHandler.class));
        String sitemap=seo.sitemap();assertTrue(sitemap.contains("xmlns:xhtml=\"http://www.w3.org/1999/xhtml\""));assertTrue(sitemap.contains(path+"?lang=en</loc>"));assertFalse(sitemap.contains(path+"?lang=ja</loc>"));
        var factory=javax.xml.parsers.DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);var doc=factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(sitemap.getBytes(java.nio.charset.StandardCharsets.UTF_8)));assertTrue(doc.getElementsByTagNameNS("http://www.w3.org/1999/xhtml","link").getLength()>0);
    }
}
