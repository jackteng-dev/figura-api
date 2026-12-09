package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import java.time.Duration;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class OllamaAiProviderTest {
    private LocalOllama fake;private OllamaAiProvider provider;private final ObjectMapper json=new ObjectMapper();
    @BeforeEach void init()throws Exception {fake=new LocalOllama();provider=new OllamaAiProvider(new AiSettings(new MockEnvironment().withProperty("shop.ai.enabled","true").withProperty("shop.ai.base-url",fake.url()).withProperty("shop.ai.embed-model","test-embed").withProperty("shop.ai.chat-model","test-chat").withProperty("shop.ai.chat-timeout","100ms")),json);}
    @AfterEach void close(){fake.close();}
    @Test void embedUsesDeterministicVectorsAndChatSendsJsonFormatNoStreaming() {
        assertArrayEquals(LocalOllama.hashVector("合成文字"),provider.embed(List.of("合成文字")).get(0));assertFalse(fake.embeds.get(0).path("stream").asBoolean(true));
        var output=provider.chatJson("system","user",AiModelOutput.SUMMARY);assertTrue(output.has("summary"));assertEquals(AiModelOutput.SUMMARY,fake.chats.get(0).path("format"));assertFalse(fake.chats.get(0).path("stream").asBoolean(true));assertTrue(fake.chats.get(0).path("think").isBoolean());assertFalse(fake.chats.get(0).path("think").asBoolean(true));
    }
    @Test void invalidJsonAndInvalidSchemaTripCircuitAndFourthCallDoesNoHttp() {
        fake.chat=r->"not json";for(int i=0;i<3;i++)assertThrows(IllegalStateException.class,()->provider.chatJson("s","u",AiModelOutput.SUMMARY));assertTrue(provider.circuitOpen());int count=fake.chats.size();assertThrows(IllegalStateException.class,()->provider.chatJson("s","u",AiModelOutput.SUMMARY));assertEquals(count,fake.chats.size(),"open chat breaker sends nothing");provider.embed(List.of("embedding is a separate breaker"));assertEquals(1,fake.embeds.size());
    }
    @Test void rejectsOver1MbWithoutReturningModelOutput() {fake.oversized=true;var e=assertThrows(IllegalStateException.class,()->provider.embed(List.of("secret input")));assertEquals("AI unavailable",e.getMessage());assertNull(e.getCause());}
    @Test void totalDeadlineIncludesSlowResponseBody() {fake.slowBody=true;assertTimeoutPreemptively(Duration.ofSeconds(2),()->assertThrows(IllegalStateException.class,()->provider.chatJson("s","u",AiModelOutput.SUMMARY)));}
    @Test void delayedHeadersTimeoutAndSuccessResetsConsecutiveFailureCounter() {fake.status=500;assertThrows(IllegalStateException.class,()->provider.embed(List.of("a")));assertThrows(IllegalStateException.class,()->provider.embed(List.of("a")));fake.status=200;provider.embed(List.of("a"));fake.delayMs=300;assertThrows(IllegalStateException.class,()->provider.chatJson("s","u",AiModelOutput.SUMMARY));assertFalse(provider.circuitOpen());}
    @Test void rejectsInconsistentDimensionsAndZeroVectors(){fake.embedding=s->new float[]{0,0};assertThrows(IllegalStateException.class,()->provider.embed(List.of("a")));}
    @Test void sameRoleSuccessResetsItsOwnFailureCount(){
        fake.chat=r->"not json";for(int i=0;i<2;i++)assertThrows(IllegalStateException.class,()->provider.chatJson("s","u",AiModelOutput.SUMMARY));
        fake.reset();provider.chatJson("s","u",AiModelOutput.SUMMARY);// success on CHAT clears CHAT failures
        fake.chat=r->"not json";for(int i=0;i<2;i++)assertThrows(IllegalStateException.class,()->provider.chatJson("s","u",AiModelOutput.SUMMARY));
        assertFalse(provider.circuitOpen(AiSettings.Role.CHAT),"2+2 failures separated by a success never reach 3 consecutive");
        assertThrows(IllegalStateException.class,()->provider.chatJson("s","u",AiModelOutput.SUMMARY));assertTrue(provider.circuitOpen(AiSettings.Role.CHAT));
    }
}
