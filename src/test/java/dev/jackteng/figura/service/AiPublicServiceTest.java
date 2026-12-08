package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.CatalogPayloads.PublicView;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiPublicServiceTest {
    private final AiProvider provider=mock(AiProvider.class);private final AiIndexStore index=mock(AiIndexStore.class);private final CatalogService catalog=mock(CatalogService.class);private final ImageDecoder decoder=new ImageDecoder();
    private final MockEnvironment env=new MockEnvironment();
    private AiPublicService service(){return new AiPublicService(new AiSettings(env),provider,index,catalog,decoder,new ObjectMapper());}
    private void enabled(){env.withProperty("shop.ai.enabled","true").withProperty("shop.ai.support-enabled","true").withProperty("shop.ai.embed-model","embed").withProperty("shop.ai.chat-model","chat");}
    @Test void disabledFeaturesNeverCallModelOrReadIndexes(){when(catalog.aiKeywordSearch(anyString(),anyInt())).thenReturn(List.of());assertEquals("DISABLED",service().semantic("Shop",20).fallbackReason());assertFalse(service().ask("合成問題").answered());assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service().imageSearch(null));verifyNoInteractions(provider,index);var job=new AiIndexJob(new AiSettings(env),provider,index,mock(ImageObjectStore.class));job.runOnce();verifyNoInteractions(provider,index);}
    @Test void everyFallbackAndSemanticHitKeepPublicProjection(){enabled();when(index.coverage("embed")).thenReturn(new AiIndexStore.Coverage(1,1));when(catalog.aiKeywordSearch(anyString(),anyInt())).thenReturn(List.of());when(index.vectors("embed")).thenReturn(List.of());assertEquals("NOT_INDEXED",service().semantic("Shop",20).fallbackReason());env.withProperty("shop.ai.embed-model","");assertEquals("UNAVAILABLE",service().semantic("Shop",20).fallbackReason());env.withProperty("shop.ai.embed-model","embed");when(index.vectors("embed")).thenReturn(List.of(new AiIndexStore.Vector("public",new float[]{1,0})));when(provider.embed(anyList())).thenThrow(new IllegalStateException());assertEquals("UNAVAILABLE",service().semantic("Shop",20).fallbackReason());doReturn(List.of(new float[]{1,0})).when(provider).embed(anyList());PublicView view=mock(PublicView.class);when(catalog.publicViews(List.of("public"))).thenReturn(Map.of("public",view));var result=service().semantic("Shop",20);assertEquals("SEMANTIC",result.mode());assertNull(result.fallbackReason());assertEquals(List.of(view),result.items());}
    @Test void ragNoIndexOrLowScoreNeverCallsChatAndInjectedIdsAreRejected()throws Exception{enabled();when(index.chunks("embed")).thenReturn(List.of());assertFalse(service().ask("合成問題").answered());verifyNoInteractions(provider);var chunk=new AiIndexStore.Chunk("offered","terms","條款",1,0,"已發布政策",new float[]{1,0});when(index.chunks("embed")).thenReturn(List.of(chunk));when(provider.embed(anyList())).thenReturn(List.of(new float[]{0,1}));assertFalse(service().ask("合成問題").answered());verify(provider,never()).chatJson(anyString(),anyString(),any());when(provider.embed(anyList())).thenReturn(List.of(new float[]{1,0}));when(provider.chatJson(anyString(),anyString(),any())).thenReturn(new ObjectMapper().readTree("{\"answer\":\"bad\",\"usedChunkIds\":[\"extra\"]}"));assertFalse(service().ask("合成問題").answered());}
    @Test void inputBoundsUseTrimmedUnicodeAndRejectBadLimits(){assertEquals("字",AiPublicService.text(" 字 ",1,1));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service().semantic(" ",20));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service().semantic("字".repeat(201),20));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service().semantic("字",41));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service().ask("字"));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service().ask("字".repeat(501)));}
    @Test void partialIndexBelowCoverageFallsBackAndExactThresholdAnswers(){
        enabled();when(catalog.aiKeywordSearch(anyString(),anyInt())).thenReturn(List.of());
        var nine=new ArrayList<AiIndexStore.Vector>();for(int i=0;i<9;i++)nine.add(new AiIndexStore.Vector("p"+i,new float[]{1,0}));
        when(index.vectors("embed")).thenReturn(nine);doReturn(List.of(new float[]{1,0})).when(provider).embed(anyList());
        when(catalog.publicViews(anyList())).thenReturn(Map.of());
        when(index.coverage("embed")).thenReturn(new AiIndexStore.Coverage(8,10));// ceil(10*0.9)=9 > 8
        assertEquals("NOT_INDEXED",service().semantic("Shop",20).fallbackReason());verify(provider,never()).embed(anyList());
        when(index.coverage("embed")).thenReturn(new AiIndexStore.Coverage(9,10));
        assertEquals("SEMANTIC",service().semantic("Shop",20).mode());
        env.withProperty("shop.ai.embed-index-key","embed-v2");when(index.vectors("embed-v2")).thenReturn(List.of(new AiIndexStore.Vector("public",new float[]{1,0,0})));when(index.coverage("embed-v2")).thenReturn(new AiIndexStore.Coverage(10,10));
        assertEquals("NOT_INDEXED",service().semantic("Shop",20).fallbackReason(),"query dimension differs from stored vectors");
        env.withProperty("shop.ai.embed-index-key","embed");when(index.coverage("embed")).thenReturn(new AiIndexStore.Coverage(20001,20001));
        assertEquals("NOT_INDEXED",service().semantic("Shop",20).fallbackReason(),"more indexed rows than can be ranked in memory");
    }
}
