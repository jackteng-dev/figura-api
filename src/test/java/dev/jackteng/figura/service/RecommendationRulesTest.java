package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;
import dev.jackteng.figura.service.RecommendationService.Card;

class RecommendationRulesTest {
    private List<Card> cards(String reason,int start,int end) {return IntStream.range(start,end).mapToObj(i->new Card("p"+i,"Product "+i,reason)).toList();}
    @Test void ordersBySourceKeepsFirstReasonAndDedupesWithTwelveTotalAndEightPerSource() {
        var result=RecommendationService.merge("p0",List.of(cards("SAME_WORK",0,12),cards("SAME_BRAND",5,15),cards("SAME_CATEGORY",10,20),cards("BOUGHT_TOGETHER",20,30)));
        assertEquals(12,result.size());assertEquals(12,result.stream().map(Card::productId).distinct().count());assertFalse(result.stream().anyMatch(c->c.productId().equals("p0")));
        assertEquals("p1",result.get(0).productId());assertEquals("SAME_WORK",result.stream().filter(c->c.productId().equals("p5")).findFirst().orElseThrow().reason());
        assertEquals("SAME_BRAND",result.stream().filter(c->c.productId().equals("p8")).findFirst().orElseThrow().reason());
        assertFalse(result.stream().anyMatch(c->c.productId().equals("p13")));
    }
    @Test void omitsMissingSourcesAndUsesAffinityWhenSpaceRemains() {
        var result=RecommendationService.merge("self",List.of(List.of(),List.of(),cards("SAME_CATEGORY",1,3),cards("BOUGHT_TOGETHER",2,5)));
        assertEquals(List.of("p1","p2","p3","p4"),result.stream().map(Card::productId).toList());assertEquals("BOUGHT_TOGETHER",result.get(2).reason());
    }
}
