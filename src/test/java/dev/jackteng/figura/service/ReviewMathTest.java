package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ReviewMathTest {
    @Test void masksByUnicodeCodePointWithAtMostThreeStars() {
        assertEquals("王",ReviewService.mask("王"));assertEquals("王*",ReviewService.mask("王小"));assertEquals("王**",ReviewService.mask("王小明"));
        assertEquals("A***",ReviewService.mask("Alexander"));assertEquals("😀**",ReviewService.mask("😀小明"));assertEquals("*",ReviewService.mask(null));
    }
    @Test void ratingSummaryUsesHalfUpOneDecimalAndAllFiveBuckets() {
        var zero=ReviewService.summarize(Map.of());assertEquals(new BigDecimal("0.0"),zero.average());assertEquals(5,zero.stars().size());assertEquals(0,zero.total());
        var half=ReviewService.summarize(Map.of(4,19L,5,1L));assertEquals(new BigDecimal("4.1"),half.average());assertEquals(20,half.total());assertEquals(19,half.stars().get(4));assertEquals(0,half.stars().get(1));
        assertEquals(new BigDecimal("3.3"),ReviewService.summarize(Map.of(1,1L,4,1L,5,1L)).average());
    }
    @org.junit.jupiter.api.Test void ownerImageUrlsStayInTheCallersRealm() {
        try {
            var mobile=new org.springframework.mock.web.MockHttpServletRequest();mobile.setServletPath("/api/mobile/customer/reviews");
            org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(new org.springframework.web.context.request.ServletRequestAttributes(mobile));
            org.junit.jupiter.api.Assertions.assertEquals("/api/mobile/customer/reviews/",ReviewService.ownerBase());
            var web=new org.springframework.mock.web.MockHttpServletRequest();web.setServletPath("/api/customer/reviews");
            org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(new org.springframework.web.context.request.ServletRequestAttributes(web));
            org.junit.jupiter.api.Assertions.assertEquals("/api/customer/reviews/",ReviewService.ownerBase());
        } finally {org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();}
    }
}
