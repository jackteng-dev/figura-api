package dev.jackteng.figura;

import dev.jackteng.figura.config.WebConfig;
import dev.jackteng.figura.controller.CustomerSecurityController;
import dev.jackteng.figura.expection.GlobalExceptionHandler;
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
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real web Cookie+CSRF / mobile Bearer boundaries; no DB/Redis. */
@ExtendWith(SpringExtension.class) @WebAppConfiguration @ActiveProfiles("customer-security-test")
@ContextConfiguration(classes=CustomerSecurityChainTest.Config.class)
@TestPropertySource(properties="auth.cookie-secure=false")
class CustomerSecurityChainTest {
    @TestConfiguration @EnableWebMvc @EnableWebSecurity
    @Import({SecurityConfig.class,JwtAuthenticationFilter.class,WebConfig.class,CustomerSecurityController.class,GlobalExceptionHandler.class,CsrfProbe.class})
    static class Config {
        @Bean AdminSessionService staff(){return mock(AdminSessionService.class);}
        @Bean CustomerSessionService customers(){return mock(CustomerSessionService.class);}
        @Bean CustomerMfaService mfa(){return mock(CustomerMfaService.class);}
        @Bean CustomerAccountSecurityService security(){return mock(CustomerAccountSecurityService.class);}
    }
    @RestController @Profile("customer-security-test") static class CsrfProbe {@GetMapping("/auth/csrf") java.util.Map<String,String> csrf(CsrfToken token){return java.util.Map.of("token",token.getToken());}}
    @Autowired WebApplicationContext context;
    @Autowired CustomerSessionService customers;
    @Autowired CustomerMfaService mfa;
    @Autowired CustomerAccountSecurityService security;
    MockMvc mvc;
    @BeforeEach void setup(){reset(customers,mfa,security);mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(context.getBean("springSecurityFilterChain",Filter.class)).build();
        var customer=new Customer();customer.setId("owner");when(customers.authenticate("web")).thenReturn(customer);when(customers.mobileAuthenticate("app")).thenReturn(customer);
        when(customers.authenticate(isNull())).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED));
    }
    private Cookie csrf()throws Exception{return mvc.perform(get("/api/auth/csrf").servletPath("/api/auth/csrf")).andExpect(status().isOk()).andReturn().getResponse().getCookie("XSRF-TOKEN");}
    @Test void publicMfaLoginHasWebCsrfAndAppRequiresNoCookie()throws Exception{
        String body="{\"challenge\":\"a\",\"code\":\"123456\"}",web="/api/customer/auth/login/mfa",app="/api/mobile/customer/auth/login/mfa";
        mvc.perform(post(web).servletPath(web).contentType("application/json").content(body)).andExpect(status().isForbidden());
        var csrf=csrf();mvc.perform(post(web).servletPath(web).cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue()).contentType("application/json").content(body)).andExpect(status().isOk());
        mvc.perform(post(app).servletPath(app).contentType("application/json").content(body)).andExpect(status().isOk());
        verify(customers).loginMfa(eq("a"),eq("123456"),eq(false),any());verify(customers).loginMfa(eq("a"),eq("123456"),eq(true),any());
    }
    @Test void securityReadsUseOnlyTheCorrectRealmAndOwner()throws Exception{
        String web="/api/customer/security/mfa",app="/api/mobile/customer/security/mfa";
        mvc.perform(get(web).servletPath(web)).andExpect(status().isUnauthorized());
        mvc.perform(get(web).servletPath(web).header("Authorization","Bearer app")).andExpect(status().isUnauthorized());
        mvc.perform(get(app).servletPath(app).cookie(new Cookie(CustomerSessionService.ACCESS_COOKIE,"web"))).andExpect(status().isUnauthorized());
        mvc.perform(get(web).servletPath(web).cookie(new Cookie(CustomerSessionService.ACCESS_COOKIE,"web"))).andExpect(status().isOk());
        mvc.perform(get(app).servletPath(app).header("Authorization","Bearer app")).andExpect(status().isOk());verify(mfa,times(2)).status("owner");
    }
    @Test void authenticatedWebWritesRequireCsrfAndAppWritesTakeBearerOwner()throws Exception{
        String body="{\"password\":\"test-password\"}",web="/api/customer/security/mfa/setup",app="/api/mobile/customer/security/mfa/setup";
        mvc.perform(post(web).servletPath(web).cookie(new Cookie(CustomerSessionService.ACCESS_COOKIE,"web")).contentType("application/json").content(body)).andExpect(status().isForbidden());
        var csrf=csrf();mvc.perform(post(web).servletPath(web).cookie(csrf,new Cookie(CustomerSessionService.ACCESS_COOKIE,"web")).header("X-XSRF-TOKEN",csrf.getValue()).contentType("application/json").content(body)).andExpect(status().isOk());
        mvc.perform(post(app).servletPath(app).header("Authorization","Bearer app").contentType("application/json").content(body)).andExpect(status().isOk());verify(mfa,times(2)).setup("owner","test-password");
        assertNull(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication());
    }
}
