package dev.jackteng.figura;

import dev.jackteng.figura.config.WebConfig;
import dev.jackteng.figura.config.MultipartRequestLimitFilter;
import dev.jackteng.figura.controller.AiController;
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
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.*;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real security filters and real AI controller, mocked services: no DB/Redis/Spring Boot startup. */
@ExtendWith(SpringExtension.class) @WebAppConfiguration @ActiveProfiles("ai-security-test")
@ContextConfiguration(classes=AiSecurityChainTest.Config.class)
@TestPropertySource(properties="auth.cookie-secure=false")
class AiSecurityChainTest {
    @TestConfiguration @EnableWebMvc @EnableWebSecurity
    @Import({SecurityConfig.class,JwtAuthenticationFilter.class,WebConfig.class,AiController.class,CsrfProbe.class})
    static class Config {
        @Bean AdminSessionService sessions(){return mock(AdminSessionService.class);}
        @Bean CustomerSessionService customers(){return mock(CustomerSessionService.class);}
        @Bean AiPublicService ai(){return mock(AiPublicService.class);}
        @Bean AiAdminService admin(){return mock(AiAdminService.class);}
        @Bean AiRateLimiter rate(){return mock(AiRateLimiter.class);}
    }
    @RestController @Profile("ai-security-test") static class CsrfProbe {@GetMapping("/auth/csrf") Map<String,String> csrf(CsrfToken token){return Map.of("token",token.getToken());}}
    @Autowired WebApplicationContext context;
    @Autowired CustomerSessionService customers;
    @Autowired AdminSessionService sessions;
    @Autowired AiRateLimiter rate;
    @Autowired AiPublicService ai;
    private MockMvc mvc;
    @BeforeEach void setup(){reset(customers,sessions,rate,ai);mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(new MultipartRequestLimitFilter(),context.getBean("springSecurityFilterChain",Filter.class)).build();}
    private Cookie csrf()throws Exception{return mvc.perform(get("/api/auth/csrf").servletPath("/api/auth/csrf")).andExpect(status().isOk()).andReturn().getResponse().getCookie("XSRF-TOKEN");}
    @Test void guestAndMobilePublicPostsRequireCsrfWhileSearchIsPublic()throws Exception{
        for(String prefix:List.of("/api","/api/mobile")){
            String search=prefix+"/catalog/semantic-search";mvc.perform(get(search).servletPath(search).param("q","合成商品")).andExpect(status().isOk());
            String ask=prefix+"/support/ai/ask";mvc.perform(post(ask).servletPath(ask).contentType("application/json").content("{\"question\":\"合成問題\"}")).andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("CSRF_INVALID"));
            var csrf=csrf();mvc.perform(post(ask).servletPath(ask).cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue()).contentType("application/json").content("{\"question\":\"合成問題\"}")).andExpect(status().isOk());
            String image=prefix+"/catalog/image-search";mvc.perform(multipart(image).file(new org.springframework.mock.web.MockMultipartFile("file","x.png","image/png",new byte[]{0})).header("Content-Length",1024).servletPath(image)).andExpect(status().isForbidden());mvc.perform(multipart(image).file(new org.springframework.mock.web.MockMultipartFile("file","x.png","image/png",new byte[]{0})).header("Content-Length",1024).servletPath(image).cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue())).andExpect(status().isOk());
        }verifyNoInteractions(sessions);
    }
    @Test void authenticatedSupportAddsCustomerBudgetForCookieAndMobileBearer()throws Exception{
        var c=new Customer();c.setId("customer-id");when(customers.authenticate("web-token")).thenReturn(c);when(customers.mobileAuthenticate("mobile-token")).thenReturn(c);
        var csrf=csrf();mvc.perform(post("/api/support/ai/ask").servletPath("/api/support/ai/ask").cookie(csrf,new Cookie(CustomerSessionService.ACCESS_COOKIE,"web-token")).header("X-XSRF-TOKEN",csrf.getValue()).contentType("application/json").content("{\"question\":\"合成問題\"}")).andExpect(status().isOk());
        mvc.perform(post("/api/mobile/support/ai/ask").servletPath("/api/mobile/support/ai/ask").cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue()).header("Authorization","Bearer mobile-token").contentType("application/json").content("{\"question\":\"合成問題\"}")).andExpect(status().isOk());verify(rate,times(2)).check("support","127.0.0.1","customer-id");
    }
    @Test void oversizedOrUnknownLengthPublicImagesAreRejectedBeforeControllerAndLimiter()throws Exception {
        var csrf=csrf();
        for(String prefix:List.of("/api","/api/mobile")){
            String path=prefix+"/catalog/image-search";
            mvc.perform(post(path).servletPath(path).cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue()).contentType("multipart/form-data; boundary=test").header("Content-Length",7*1048576)).andExpect(status().isPayloadTooLarge());
            mvc.perform(post(path).servletPath(path).cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue()).contentType("multipart/form-data; boundary=test")).andExpect(status().isLengthRequired());
        }
        verifyNoInteractions(ai,rate,sessions,customers);
    }
    @Test void publicAllowlistDoesNotBypassStaffPermissions()throws Exception{
        var permission=new Permission();permission.setName("ai.status.read");permission.setUrl("/api/admin/ai/status");permission.setMethod("GET");var user=new User();user.setId(1);user.setUsername("staff");user.setPermissions(List.of(permission));when(sessions.authenticate("staff-token")).thenReturn(user);
        var csrf=csrf();mvc.perform(get("/api/admin/ai/status").servletPath("/api/admin/ai/status").cookie(new Cookie("accessToken","staff-token"))).andExpect(status().isOk());mvc.perform(post("/api/admin/ai/product-drafts").servletPath("/api/admin/ai/product-drafts").cookie(csrf,new Cookie("accessToken","staff-token")).header("X-XSRF-TOKEN",csrf.getValue()).contentType("application/json").content("{}")).andExpect(status().isForbidden());assertNull(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication());
    }
}
