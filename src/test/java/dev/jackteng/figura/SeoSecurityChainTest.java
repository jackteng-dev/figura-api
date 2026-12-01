package dev.jackteng.figura;

import dev.jackteng.figura.config.WebConfig;
import dev.jackteng.figura.controller.SeoController;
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
import org.springframework.test.context.*;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real controller and both authentication/authorization filters, no external services. */
@ExtendWith(SpringExtension.class) @WebAppConfiguration
@ContextConfiguration(classes=SeoSecurityChainTest.Config.class)
@TestPropertySource(properties="auth.cookie-secure=false")
class SeoSecurityChainTest {
    @TestConfiguration @EnableWebMvc @EnableWebSecurity
    @Import({SecurityConfig.class,JwtAuthenticationFilter.class,WebConfig.class,SeoController.class})
    static class Config {
        @Bean AdminSessionService sessions(){return mock(AdminSessionService.class);}
        @Bean CustomerSessionService customers(){return mock(CustomerSessionService.class);}
        @Bean SeoService seo(){return mock(SeoService.class);}
    }
    @Autowired WebApplicationContext context;
    @Autowired SeoService seo;
    @Autowired AdminSessionService sessions;
    @Autowired CustomerSessionService customers;
    MockMvc mvc;
    @BeforeEach void setup() {
        reset(seo,sessions,customers);
        mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(context.getBean("springSecurityFilterChain",Filter.class)).build();
    }
    @Test void indexAndPagesArePublicEvenWithExpiredCookies()throws Exception {
        when(seo.sitemap()).thenReturn("<sitemapindex/>");when(seo.sitemap(1)).thenReturn("<urlset/>");when(seo.sitemap(2)).thenReturn("<urlset/>");
        for(String file:List.of("sitemap.xml","sitemap-1.xml","sitemap-2.xml")) {
            String path="/api/seo/"+file;
            mvc.perform(get(path).servletPath(path).cookie(new Cookie("accessToken","expired"),new Cookie(CustomerSessionService.ACCESS_COOKIE,"expired")))
                    .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("application/xml")).andExpect(header().string("Cache-Control","max-age=300, public"));
        }
        verify(seo).sitemap();verify(seo).sitemap(1);verify(seo).sitemap(2);verifyNoInteractions(sessions,customers);
    }
    @Test void missingPageReachesControllerAndIs404InsteadOfAuthenticationFailure()throws Exception {
        when(seo.sitemap(0)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        String path="/api/seo/sitemap-0.xml";mvc.perform(get(path).servletPath(path)).andExpect(status().isNotFound());
        mvc.perform(post(path).servletPath(path)).andExpect(status().isForbidden());verifyNoInteractions(sessions,customers);
    }
}
