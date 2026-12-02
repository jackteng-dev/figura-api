package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.time.*;
import java.util.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AiAlgorithmsTest {
    private final ObjectMapper json=new ObjectMapper();
    @Test void vectorsAreLittleEndianFiniteAndCosineIsNormalized() {
        assertArrayEquals(new byte[]{0,0,(byte)128,63,0,0,0,(byte)192},AiVectors.encode(new float[]{1,-2}));
        assertArrayEquals(new float[]{1,-2},AiVectors.decode(AiVectors.encode(new float[]{1,-2})));
        assertEquals(1,AiVectors.cosine(new float[]{1,2},new float[]{2,4}),1e-9);assertEquals(-1,AiVectors.cosine(new float[]{1},new float[]{-1}));assertEquals(0,AiVectors.cosine(new float[]{1,0},new float[]{0,1}));assertEquals(-1,AiVectors.cosine(new float[]{1},new float[]{1,2}));
        for(float[] invalid:List.of(new float[]{0},new float[]{Float.NaN},new float[]{Float.POSITIVE_INFINITY},new float[0],new float[16385]))assertThrows(IllegalArgumentException.class,()->AiVectors.encode(invalid));
        for(byte[] invalid:List.of(new byte[0],new byte[3],new byte[65540],new byte[4]))assertThrows(IllegalArgumentException.class,()->AiVectors.decode(invalid));
    }
    private BufferedImage solid(Color color){var image=new BufferedImage(18,16,BufferedImage.TYPE_INT_RGB);var g=image.createGraphics();g.setColor(color);g.fillRect(0,0,18,16);g.dispose();return image;}
    @Test void generatedImagesHaveKnownDhashAndColourBins() throws Exception {
        var red=AiImageSignature.of(solid(Color.RED));var blue=AiImageSignature.of(solid(Color.BLUE));assertEquals(0,red.dhash());assertEquals(1,red.histogram()[48]);assertEquals(1,blue.histogram()[3]);assertEquals(1,red.score(red),1e-8);assertEquals(.6,red.score(blue),1e-8);
        assertEquals(red.score(blue),AiImageSignature.decode(red.dhash(),red.bytes()).score(blue));
        var png=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(solid(Color.RED),"png",png);assertEquals(1,red.score(AiImageSignature.of(png.toByteArray())),1e-8);
        var gradient=solid(Color.BLACK);for(int x=0;x<18;x++)for(int y=0;y<16;y++){int v=255-x*14;gradient.setRGB(x,y,new Color(v,v,v).getRGB());}assertEquals(-1L,AiImageSignature.of(gradient).dhash());
        var clear=new BufferedImage(9,8,BufferedImage.TYPE_INT_ARGB);assertEquals(1,AiImageSignature.of(clear).histogram()[63]);assertThrows(IllegalArgumentException.class,()->AiImageSignature.decode(0,new byte[256]));
    }
    @Test void paragraphChunkingPreservesContentAndUnicodeWithin600() {
        assertEquals(List.of(),AiChunks.split(" \n"));assertEquals(List.of("甲\n\n乙"),AiChunks.split("甲\r\n\r\n乙"));
        String longText="😀".repeat(1201);var parts=AiChunks.split(longText);assertEquals(3,parts.size());assertEquals(longText,String.join("",parts));for(String p:parts)assertTrue(p.codePointCount(0,p.length())<=600);
        assertEquals(List.of("甲".repeat(599),"乙"),AiChunks.split("甲".repeat(599)+"\n\n乙"));
    }
    @Test void strictModelValidationRejectsInjectedIdsExtraFieldsTypesLengthsAndInvalidJson() throws Exception {
        var output=json.readTree("{\"answer\":\"合成答案\",\"usedChunkIds\":[\"provided\"]}");assertEquals(List.of("provided"),AiModelOutput.usedChunks(output,Set.of("provided")));
        assertThrows(IllegalArgumentException.class,()->AiModelOutput.usedChunks(output,Set.of("other")));
        for(String raw:List.of("not json","{} {}","{\"answer\":1,\"answer\":2}"))assertThrows(IllegalArgumentException.class,()->AiModelOutput.parse(json,raw.getBytes()));
        assertThrows(IllegalArgumentException.class,()->AiModelOutput.parse(json,new byte[1048577]));
        for(String raw:List.of("{\"answer\":\"ok\",\"usedChunkIds\":[]}","{\"answer\":123,\"usedChunkIds\":[\"provided\"]}","{\"answer\":\"ok\",\"usedChunkIds\":[\"provided\"],\"html\":\"bad\"}"))assertThrows(IllegalArgumentException.class,()->AiModelOutput.validate(json.readTree(raw),AiModelOutput.RAG));
        ((com.fasterxml.jackson.databind.node.ObjectNode)output).put("answer","字".repeat(1201));assertThrows(IllegalArgumentException.class,()->AiModelOutput.validate(output,AiModelOutput.RAG));
        var draft=json.readTree("{\"title\":\"\",\"subtitle\":\"\",\"description\":\"\",\"specs\":[],\"tags\":[],\"missingFacts\":[]}");AiModelOutput.validate(draft,AiModelOutput.DRAFT);((com.fasterxml.jackson.databind.node.ObjectNode)draft).put("title","x".repeat(121));assertThrows(IllegalArgumentException.class,()->AiModelOutput.validate(draft,AiModelOutput.DRAFT));
        assertThrows(IllegalArgumentException.class,()->AiModelOutput.validate(json.readTree("{\"summary\":\""+"x".repeat(1501)+"\"}"),AiModelOutput.SUMMARY));
    }
    @Test void toolWhitelistAndParameterValidationAreClosed()throws Exception {
        for(String name:CommerceReportService.NAMES){var tool=AiTools.validate(json.readTree("{\"tool\":\"report:"+name+"\",\"params\":{\"from\":\"2026-01-01\",\"to\":\"2026-02-01\"}}"));assertEquals("reports."+name,tool.permission());assertEquals("/api/admin/reports/"+name,tool.endpoint());}
        assertEquals(3,AiTools.validate(json.readTree("{\"tool\":\"low-stock\",\"params\":{}}")).params().get("threshold"));
        // Inclusive end date: single day and 366 calendar days are accepted, 367 are not (same rule for sales and reports).
        for(String name:List.of("sales","report:refunds")){
            AiTools.validate(json.readTree("{\"tool\":\""+name+"\",\"params\":{\"from\":\"2026-03-01\",\"to\":\"2026-03-01\"}}"));
            AiTools.validate(json.readTree("{\"tool\":\""+name+"\",\"params\":{\"from\":\"2026-01-01\",\"to\":\"2027-01-01\"}}"));
            assertThrows(RuntimeException.class,()->AiTools.validate(json.readTree("{\"tool\":\""+name+"\",\"params\":{\"from\":\"2026-01-01\",\"to\":\"2027-01-02\"}}")));
        }
        for(String raw:List.of("{\"tool\":\"sql\",\"params\":{}}","{\"tool\":\"report:unknown\",\"params\":{}}","{\"tool\":\"sales\",\"params\":{\"threshold\":1}}","{\"tool\":\"low-stock\",\"params\":{\"threshold\":101}}","{\"tool\":\"low-stock\",\"params\":{\"threshold\":1.2}}","{\"tool\":\"sales\",\"params\":{\"sql\":\"select\"}}","{\"tool\":\"sales\",\"params\":{\"from\":\"2020-01-01\",\"to\":\"2026-01-01\"}}","{\"tool\":\"sales\",\"params\":{\"from\":\"2026-02-30\"}}","{\"tool\":\"sales\",\"params\":{\"from\":\"2026-02-01\",\"to\":\"2026-01-01\"}}"))assertThrows(RuntimeException.class,()->AiTools.validate(json.readTree(raw)),raw);
    }
    @Test void breakerOpensOnThreeConsecutiveFailuresAndRecoversAfter60Seconds() {
        class MutableClock extends Clock {Instant now=Instant.parse("2026-01-01T00:00:00Z");public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return now;}}
        var clock=new MutableClock();var breaker=new AiCircuitBreaker(clock);breaker.failure();breaker.failure();assertFalse(breaker.open());breaker.success();breaker.failure();breaker.failure();assertFalse(breaker.open());breaker.failure();assertTrue(breaker.open());assertThrows(IllegalStateException.class,breaker::check);clock.now=clock.now.plusSeconds(59);assertTrue(breaker.open());clock.now=clock.now.plusSeconds(1);assertFalse(breaker.open());breaker.success();assertFalse(breaker.open());
    }
    @Test void settingsAreOffAndModelsBlankByDefault() {
        var s=new AiSettings(new MockEnvironment());assertFalse(s.enabled());assertFalse(s.supportEnabled());assertFalse(s.imageSearchEnabled());assertFalse(s.indexWorkerEnabled());assertEquals("",s.embedModel());assertEquals("",s.chatModel());assertEquals(Duration.ofSeconds(25),s.chatTimeout());assertEquals(.35,s.semanticMinScore());assertEquals("http://127.0.0.1:11434",s.baseUri().toString());assertTrue(s.loopback());
    }
    @Test void summaryRowBudgetIsGlobal() throws Exception {var arrays=json.createObjectNode();var a=arrays.putArray("a");for(int n=0;n<80;n++)a.add(n);var b=arrays.putArray("b");for(int n=0;n<80;n++)b.add(n);var bounded=AiAdminService.boundedRows(arrays);assertEquals(50,bounded.path("a").size()+bounded.path("b").size());}
}
