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
    @Test void storefrontDepartmentsHaveStableLocalizedMetadata() {
        for (String suffix : List.of("category/pvc", "category/gk", "category/action-figures", "category/prize", "products/in-stock")) {
            String url = "/shop/" + suffix;
            var page = seo.resolve(url + "?q=hidden&page=2");
            assertTrue(page.found());
            assertFalse(page.index());
            assertEquals(url, page.canonical());
            assertFalse(page.title().contains("hidden"));
        }
        assertEquals("靜態公仔｜Figura", seo.resolve("/shop/category/pvc").title());
        assertEquals("Action figures｜Figura", seo.resolve("/shop/category/action-figures?lang=en").title());
        assertFalse(seo.resolve("/shop/category/not-real").found());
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
        doAnswer(i->{var rs=mock(ResultSet.class);when(rs.getString("id")).thenReturn(id);when(rs.getString("d")).thenReturn("2026-12-01");when(rs.getString("en_title")).thenReturn("English");return List.of(((RowMapper<?>)i.getArgument(1)).mapRow(rs,0));}).when(db).query(startsWith("SELECT p.id"),any(RowMapper.class));
        String sitemap=seo.sitemap();assertTrue(sitemap.contains("xmlns:xhtml=\"http://www.w3.org/1999/xhtml\""));assertTrue(sitemap.contains(path+"?lang=en</loc>"));assertFalse(sitemap.contains(path+"?lang=ja</loc>"));
        var factory=javax.xml.parsers.DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);var doc=factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(sitemap.getBytes(java.nio.charset.StandardCharsets.UTF_8)));assertTrue(doc.getElementsByTagNameNS("http://www.w3.org/1999/xhtml","link").getLength()>0);
        verify(db).query(contains("LEFT JOIN product_translation en"),any(RowMapper.class));
        verify(db).query(endsWith("ORDER BY p.id"),any(RowMapper.class));
        verify(db,times(2)).query(anyString(),any(RowMapper.class));
        verify(translations,never()).hasTitle(anyString(),anyString());
    }

    private List<String> locations(String xml,String element)throws Exception {
        var reader=javax.xml.stream.XMLInputFactory.newFactory().createXMLStreamReader(new java.io.StringReader(xml));
        var result=new ArrayList<String>();boolean entry=false;
        try {while(reader.hasNext()) {
            int event=reader.next();
            if(event==javax.xml.stream.XMLStreamConstants.START_ELEMENT) {
                if(reader.getLocalName().equals(element))entry=true;
                else if(entry&&reader.getLocalName().equals("loc")){result.add(reader.getElementText());entry=false;}
            }
        }} finally {reader.close();}return result;
    }
    private void products(int count,boolean translated) {
        var products=new ArrayList<SeoService.SitemapProduct>();
        for(int i=1;i<=count;i++)products.add(new SeoService.SitemapProduct("00000000-0000-0000-0000-%012d".formatted(i),"2026-12-01",translated?"English":null,translated?"日本語":null));
        doReturn(products).when(db).query(startsWith("SELECT p.id"),any(RowMapper.class));
    }
    @Test void exactLimitStaysSingleAndOneExtraUrlCreatesIndexIncludingStaticAndPolicyUrls()throws Exception {
        int fixed=4+GuideCatalog.ALL.size();
        doAnswer(i->{var rs=mock(ResultSet.class);when(rs.getString("slug")).thenReturn("terms&privacy");return List.of(((RowMapper<?>)i.getArgument(1)).mapRow(rs,0));}).when(db).query(startsWith("SELECT slug"),any(RowMapper.class));
        products(45_000-fixed-1,false);
        assertEquals(45_000,locations(seo.sitemap(),"url").size());
        products(45_000-fixed,false);
        assertEquals(List.of("https://example.test/api/seo/sitemap-1.xml","https://example.test/api/seo/sitemap-2.xml"),locations(seo.sitemap(),"sitemap"));
        assertEquals(45_000,locations(seo.sitemap(1),"url").size());assertEquals(1,locations(seo.sitemap(2),"url").size());
        assertTrue(seo.sitemap(1).contains("terms&amp;privacy"));
        for(int page:List.of(0,3,Integer.MAX_VALUE))assertEquals(404,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->seo.sitemap(page)).getStatusCode().value());
    }
    @Test void allProductsSurviveBothFlagsAndTranslatedUrlsPaginateWithoutLossOrDuplication()throws Exception {
        for(boolean localized:List.of(false,true)) {
            when(translations.enabled()).thenReturn(localized);products(45_001,false);
            var all=new ArrayList<>(locations(seo.sitemap(1),"url"));all.addAll(locations(seo.sitemap(2),"url"));
            assertEquals(45_001+4+GuideCatalog.ALL.size(),all.size());assertEquals(all.size(),new HashSet<>(all).size());
            assertTrue(all.get(all.size()-1).endsWith("000000045001"));
        }
        products(15_001,true);
        var all=new ArrayList<>(locations(seo.sitemap(1),"url"));all.addAll(locations(seo.sitemap(2),"url"));
        assertEquals(45_003+4+GuideCatalog.ALL.size(),all.size());assertEquals(all.size(),new HashSet<>(all).size());
        assertTrue(all.get(all.size()-1).endsWith("000000015001?lang=ja"));
        var xml=seo.sitemap(2);assertTrue(xml.contains("hreflang=\"en\""));assertTrue(xml.contains("hreflang=\"ja\""));assertTrue(xml.contains("hreflang=\"x-default\""));
        verify(translations,never()).hasTitle(anyString(),anyString());
    }
}
