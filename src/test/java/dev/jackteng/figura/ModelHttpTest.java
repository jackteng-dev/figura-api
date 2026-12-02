package dev.jackteng.figura;

import dev.jackteng.figura.config.WebConfig;
import dev.jackteng.figura.config.MultipartRequestLimitFilter;
import dev.jackteng.figura.controller.ProductModelController;
import dev.jackteng.figura.dto.ModelPayloads.*;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.*;
import dev.jackteng.figura.utils.*;
import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.test.context.*;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real MVC/security chain, no Boot startup, DB, Redis, or S3. */
@ExtendWith(SpringExtension.class) @WebAppConfiguration @ActiveProfiles("model-http-test")
@ContextConfiguration(classes=ModelHttpTest.Config.class)
@TestPropertySource(properties="auth.cookie-secure=false")
class ModelHttpTest {
    @TestConfiguration @EnableWebMvc @EnableWebSecurity
    @Import({SecurityConfig.class,JwtAuthenticationFilter.class,WebConfig.class,ProductModelController.class,CsrfProbe.class})
    static class Config {
        @Bean AdminSessionService sessions(){return mock(AdminSessionService.class);}
        @Bean CustomerSessionService customers(){return mock(CustomerSessionService.class);}
        @Bean ProductModelService models(){return mock(ProductModelService.class);}
    }
    @RestController @Profile("model-http-test") static class CsrfProbe {
        @GetMapping("/auth/csrf") Map<String,String> csrf(CsrfToken token){return Map.of("token",token.getToken());}
    }
    @Autowired WebApplicationContext context;
    @Autowired ProductModelService models;
    @Autowired AdminSessionService sessions;
    @Autowired CustomerSessionService customers;
    MockMvc mvc;byte[] bytes;ProductModelStore.Asset asset;String path="/api/catalog/products/p/model/m",etag;
    @BeforeEach void setup()throws Exception{
        reset(models,sessions,customers);mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(new MultipartRequestLimitFilter(),context.getBean("springSecurityFilterChain",Filter.class)).build();bytes=GlbFixtures.minimal();
        asset=new ProductModelStore.Asset(new View("m","p",1,3,"ACTIVE",bytes.length,1,3,1,Source.SELF_MADE,null,null,null,false,true,true,1,null,"private",1,null,null),"private-key",ImageDecoder.sha(bytes));etag='"'+asset.sha256()+'"';when(models.published("p","m")).thenReturn(asset);doAnswer(i->{long start=i.getArgument(1),end=i.getArgument(2);((java.io.OutputStream)i.getArgument(3)).write(bytes,(int)start,(int)(end-start+1));return null;}).when(models).content(eq(asset),anyLong(),anyLong(),any());
    }
    @Test void fullContentAndMobileAliasHaveRequiredHeadersAndNoSessionLookup()throws Exception{
        for(String p:List.of(path,path.replace("/api/","/api/mobile/")))mvc.perform(get(p).servletPath(p)).andExpect(status().isOk()).andExpect(content().bytes(bytes)).andExpect(content().contentType("model/gltf-binary")).andExpect(header().string("X-Content-Type-Options","nosniff")).andExpect(header().string("Content-Disposition","inline")).andExpect(header().string("Cache-Control","public, max-age=86400")).andExpect(header().string("Accept-Ranges","bytes")).andExpect(header().string("ETag",etag));verifyNoInteractions(sessions,customers);
    }
    @Test void publicModelAllowsCredentialFreeCrossOriginReadButAdminRoutesDoNot()throws Exception{
        String origin="http://127.0.0.1:54321";
        mvc.perform(get(path).servletPath(path).header("Origin",origin).header("Range","bytes=0-3")).andExpect(status().isPartialContent()).andExpect(header().string("Access-Control-Allow-Origin","*")).andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
        mvc.perform(options(path).servletPath(path).header("Origin",origin).header("Access-Control-Request-Method","GET").header("Access-Control-Request-Headers","range")).andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin","*"));
        String admin="/api/admin/products/p/models";
        mvc.perform(options(admin).servletPath(admin).header("Origin",origin).header("Access-Control-Request-Method","POST")).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
    @Test void rangesSuffixInvalidAndIfRangeAreHandled()throws Exception{
        mvc.perform(get(path).servletPath(path).header("Range","bytes=0-3")).andExpect(status().isPartialContent()).andExpect(header().string("Content-Range","bytes 0-3/"+bytes.length)).andExpect(content().bytes(Arrays.copyOf(bytes,4)));
        mvc.perform(get(path).servletPath(path).header("Range","bytes=-4")).andExpect(status().isPartialContent()).andExpect(content().bytes(Arrays.copyOfRange(bytes,bytes.length-4,bytes.length)));
        mvc.perform(get(path).servletPath(path).header("Range","bytes=4-")).andExpect(status().isPartialContent()).andExpect(content().bytes(Arrays.copyOfRange(bytes,4,bytes.length)));
        for(String range:List.of("bytes=999999-","bytes=5-1","bytes=0-1,3-4","garbage","bytes=-0"))mvc.perform(get(path).servletPath(path).header("Range",range)).andExpect(status().isRequestedRangeNotSatisfiable()).andExpect(header().string("Content-Range","bytes */"+bytes.length));
        mvc.perform(get(path).servletPath(path).header("Range","bytes=0-3").header("If-Range","\"old\"")).andExpect(status().isOk()).andExpect(content().bytes(bytes));
        mvc.perform(get(path).servletPath(path).header("Range","bytes=0-3").header("If-Range",etag)).andExpect(status().isPartialContent());
    }
    @Test void conditionalReadsCheckPublicationBeforeReturning304()throws Exception{
        for(String match:List.of(etag,"W/"+etag,"*","\"old\", "+etag))mvc.perform(get(path).servletPath(path).header("If-None-Match",match)).andExpect(status().isNotModified()).andExpect(content().bytes(new byte[0]));verify(models,never()).content(any(),anyLong(),anyLong(),any());
        when(models.published("p","m")).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));mvc.perform(get(path).servletPath(path).header("If-None-Match",etag)).andExpect(status().isNotFound());
    }
    @Test void tinyRangeReadsOnlyRequestedBytesAndHeadAnd416NeverOpenStorage()throws Exception {
        mvc.perform(get(path).servletPath(path).header("Range","bytes=0-0")).andExpect(status().isPartialContent()).andExpect(content().bytes(new byte[]{bytes[0]}));
        verify(models).content(eq(asset),eq(0L),eq(0L),any());clearInvocations(models);
        mvc.perform(head(path).servletPath(path)).andExpect(status().isOk()).andExpect(header().longValue("Content-Length",bytes.length)).andExpect(content().bytes(new byte[0]));
        mvc.perform(head(path).servletPath(path).header("Range","bytes=0-0")).andExpect(status().isPartialContent()).andExpect(header().longValue("Content-Length",1));
        mvc.perform(get(path).servletPath(path).header("Range","bytes=999999-")).andExpect(status().isRequestedRangeNotSatisfiable());
        verify(models,never()).content(any(),anyLong(),anyLong(),any());
    }
    @Test void fifthConcurrentDownloadIsBusyAndSlotsAreReleasedAfterFailure()throws Exception {
        var entered=new java.util.concurrent.CountDownLatch(4);var release=new java.util.concurrent.CountDownLatch(1);
        var pool=java.util.concurrent.Executors.newFixedThreadPool(4);var futures=new ArrayList<java.util.concurrent.Future<?>>();
        doAnswer(i->{entered.countDown();assertTrue(release.await(10,java.util.concurrent.TimeUnit.SECONDS));throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);}).when(models).content(any(),anyLong(),anyLong(),any());
        try{
            for(int i=0;i<4;i++)futures.add(pool.submit(()->{mvc.perform(get(path).servletPath(path)).andExpect(status().isServiceUnavailable());return null;}));
            assertTrue(entered.await(10,java.util.concurrent.TimeUnit.SECONDS));
            mvc.perform(get(path.replace("/api/","/api/mobile/")).servletPath(path.replace("/api/","/api/mobile/")).header("Range","bytes=0-0")).andExpect(status().isServiceUnavailable()).andExpect(header().string("Retry-After","1")).andExpect(content().string("服務忙碌，請稍後再試"));
        }finally{release.countDown();try{for(var f:futures)f.get(10,java.util.concurrent.TimeUnit.SECONDS);}finally{pool.shutdownNow();}}
        doAnswer(i->{((java.io.OutputStream)i.getArgument(3)).write(bytes);return null;}).when(models).content(any(),anyLong(),anyLong(),any());
        mvc.perform(get(path).servletPath(path)).andExpect(status().isOk()).andExpect(content().bytes(bytes));
    }
    @Test void multipartSizeFilterRejectsPublicSearchBeforeSecurityOrController()throws Exception {
        String search="/api/catalog/image-search";
        mvc.perform(post(search).servletPath(search).contentType("multipart/form-data; boundary=test").header("Content-Length",7*1048576)).andExpect(status().isPayloadTooLarge());
        mvc.perform(post(search).servletPath(search).contentType("multipart/form-data; boundary=test")).andExpect(status().isLengthRequired());
        verifyNoInteractions(sessions,customers);verify(models,never()).upload(any(),any(),any(),any());
    }
    @Test void staffReadPermissionDoesNotAllowWritesAndCsrfStillApplies()throws Exception{
        var permission=new Permission();permission.setName("models.read");permission.setUrl("/api/admin/products/*/models");permission.setMethod("GET");var user=new User();user.setId(2);user.setUsername("staff");user.setPermissions(List.of(permission));when(sessions.authenticate("staff-token")).thenReturn(user);
        String list="/api/admin/products/p/models";mvc.perform(get(list).servletPath(list).cookie(new Cookie("accessToken","staff-token"))).andExpect(status().isOk());verify(models).list(eq("p"),argThat(a->a.getId()==2));
        mvc.perform(post(list).servletPath(list).cookie(new Cookie("accessToken","staff-token"))).andExpect(status().isForbidden());
        var csrf=mvc.perform(get("/api/auth/csrf").servletPath("/api/auth/csrf")).andReturn().getResponse().getCookie("XSRF-TOKEN");
        mvc.perform(post(list).servletPath(list).cookie(csrf,new Cookie("accessToken","staff-token")).header("X-XSRF-TOKEN",csrf.getValue())).andExpect(status().isForbidden());
        for(String verb:List.of("PATCH","DELETE"))mvc.perform(request(org.springframework.http.HttpMethod.valueOf(verb),list+"/m").servletPath(list+"/m").cookie(csrf,new Cookie("accessToken","staff-token")).header("X-XSRF-TOKEN",csrf.getValue()).contentType("application/json").content("{}")).andExpect(status().isForbidden());
        for(String action:List.of("activate","retire"))mvc.perform(post(list+"/m/"+action).servletPath(list+"/m/"+action).cookie(csrf,new Cookie("accessToken","staff-token")).header("X-XSRF-TOKEN",csrf.getValue()).contentType("application/json").content("{}")).andExpect(status().isForbidden());
        verify(models,never()).upload(any(),any(),any(),any());verify(models,never()).patch(any(),any(),any(),any());verify(models,never()).command(any(),any(),any(),any(),any());assertNull(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication());
    }
    @Test void multipartAcceptsOneFileAndJsonMetaAndRejectsAdditionalOrRepeatedParts()throws Exception {
        var permission=new Permission();permission.setName("models.write");permission.setUrl("/api/admin/products/*/models");permission.setMethod("POST");var user=new User();user.setId(1);user.setUsername("admin");user.setPermissions(List.of(permission));when(sessions.authenticate("admin-token")).thenReturn(user);
        var csrf=mvc.perform(get("/api/auth/csrf").servletPath("/api/auth/csrf")).andReturn().getResponse().getCookie("XSRF-TOKEN");String path="/api/admin/products/p/models";
        byte[] meta=("{\"requestId\":\""+UUID.randomUUID()+"\",\"sourceType\":\"SELF_MADE\",\"aiGenerated\":false}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for(String extra:List.of("none","file","meta","actorId")){
            var b=multipart(path).file(new org.springframework.mock.web.MockMultipartFile("file","model.glb","model/gltf-binary",bytes)).file(new org.springframework.mock.web.MockMultipartFile("meta","","application/json",meta));
            if(!extra.equals("none"))b.file(new org.springframework.mock.web.MockMultipartFile(extra,"extra","application/json",meta));
            mvc.perform(b.header("Content-Length",extra.equals("none")?15*1048576:bytes.length+meta.length+1024).servletPath(path).cookie(csrf,new Cookie("accessToken","admin-token")).header("X-XSRF-TOKEN",csrf.getValue())).andExpect(extra.equals("none")?status().isOk():status().isBadRequest());
        }
        verify(models,times(1)).upload(eq("p"),any(),any(),any());
        // A standard JSON form part has Content-Type but no filename (e.g. curl -F meta=...;type=application/json).
        var part=new org.springframework.mock.web.MockPart("meta",meta);part.getHeaders().setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        mvc.perform(multipart(path).file(new org.springframework.mock.web.MockMultipartFile("file","model.glb","model/gltf-binary",bytes)).part(part).header("Content-Length",bytes.length+meta.length+1024).servletPath(path).cookie(csrf,new Cookie("accessToken","admin-token")).header("X-XSRF-TOKEN",csrf.getValue())).andExpect(status().isOk());
        verify(models,times(2)).upload(eq("p"),any(),any(),any());
    }
}
