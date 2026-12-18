package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class OpenAiCompatibleAiProviderTest {
    private LocalOllama fake;private final ObjectMapper json=new ObjectMapper();
    @BeforeEach void init()throws Exception{fake=new LocalOllama();}
    @AfterEach void close(){fake.close();}
    private MockEnvironment env(){return new MockEnvironment().withProperty("shop.ai.enabled","true").withProperty("shop.ai.provider","openai-compatible").withProperty("shop.ai.base-url",fake.url()+"/v1").withProperty("shop.ai.embed-model","bge-m3").withProperty("shop.ai.chat-model","qwen3-8b").withProperty("shop.ai.chat-timeout","500ms");}
    private OpenAiCompatibleAiProvider provider(MockEnvironment env){return new OpenAiCompatibleAiProvider(new AiSettings(env),json);}

    @Test void chatSendsJsonSchemaAndBothNoThinkSwitchesAndStripsThinkBlock(){
        fake.chatPrefix="<think>\n\n</think>\n\n";
        var out=provider(env()).chatJson("system","user",AiModelOutput.SUMMARY);
        assertTrue(out.has("summary"));
        var req=fake.chats.get(0);
        assertEquals("json_schema",req.path("response_format").path("type").asText());
        assertEquals(AiModelOutput.SUMMARY,req.path("response_format").path("json_schema").path("schema"));
        assertFalse(req.path("chat_template_kwargs").path("enable_thinking").asBoolean(true));
        assertTrue(req.path("messages").get(1).path("content").asText().endsWith("/no_think"));
        assertFalse(req.path("stream").asBoolean(true));
        assertEquals("qwen3-8b",req.path("model").asText());
    }
    @Test void jsonObjectModePutsSchemaInSystemPromptAndAcceptsFencedJson(){
        fake.chatPrefix="";var p=provider(env().withProperty("shop.ai.openai.response-format","json_object").withProperty("shop.ai.openai.no-think","template-kwargs"));
        fake.chat=r->"```json\n{\"summary\":\"ok\"}\n```";
        assertEquals("ok",p.chatJson("s","u",AiModelOutput.SUMMARY).path("summary").asText());
        var req=fake.chats.get(0);
        assertEquals("json_object",req.path("response_format").path("type").asText());
        assertTrue(req.path("messages").get(0).path("content").asText().contains("\"summary\""));
        assertEquals("u",req.path("messages").get(1).path("content").asText());
    }
    @Test void noneModeSendsNeitherResponseFormatNorTemplateKwargs(){
        var p=provider(env().withProperty("shop.ai.openai.response-format","none").withProperty("shop.ai.openai.no-think","none"));
        fake.chat=r->"{\"summary\":\"ok\"}";p.chatJson("s","u",AiModelOutput.SUMMARY);
        var req=fake.chats.get(0);assertTrue(req.path("response_format").isMissingNode());assertTrue(req.path("chat_template_kwargs").isMissingNode());
    }
    @Test void schemaViolationIsInvalidOutputAndTripsCircuit(){
        var p=provider(env());fake.chat=r->"{\"summary\":\"x\",\"extra\":1}";
        for(int i=0;i<3;i++)assertThrows(AiProvider.InvalidOutput.class,()->p.chatJson("s","u",AiModelOutput.SUMMARY));
        assertTrue(p.circuitOpen());int n=fake.chats.size();
        assertThrows(IllegalStateException.class,()->p.chatJson("s","u",AiModelOutput.SUMMARY));assertEquals(n,fake.chats.size(),"open chat breaker sends nothing");p.embed(List.of("separate breaker"));assertEquals(1,fake.embeds.size());
    }
    @Test void unterminatedThinkingIsInvalid(){
        var p=provider(env());fake.chatPrefix="<think>reasoning that never ends";
        assertThrows(AiProvider.InvalidOutput.class,()->p.chatJson("s","u",AiModelOutput.SUMMARY));
    }
    @Test void embeddingsReorderedByIndexAndSendFloatEncoding(){
        fake.reverseEmbeddings=true;
        var out=provider(env()).embed(List.of("第一","第二"));
        assertArrayEquals(LocalOllama.hashVector("第一"),out.get(0));assertArrayEquals(LocalOllama.hashVector("第二"),out.get(1));
        assertEquals("float",fake.embeds.get(0).path("encoding_format").asText());assertEquals("bge-m3",fake.embeds.get(0).path("model").asText());
    }
    @Test void separateRoleBaseUrlModelAndBearerOnlyWhenConfigured(){
        var p=provider(env().withProperty("shop.ai.embed-base-url",fake.url()+"/v1").withProperty("shop.ai.embed-api-key","local-test-token").withProperty("shop.ai.chat-base-url","http://127.0.0.1:1/v1"));
        p.embed(List.of("a"));assertEquals("Bearer local-test-token",fake.authorizations.get(0));
        var e=assertThrows(IllegalStateException.class,()->p.chatJson("s","u",AiModelOutput.SUMMARY));assertEquals("AI unavailable",e.getMessage());assertNull(e.getCause());
        provider(env()).embed(List.of("b"));assertEquals("",fake.authorizations.get(1));
    }
    @Test void errorsNeverCarryInputOrOversizedBody(){
        fake.oversized=true;var e=assertThrows(IllegalStateException.class,()->provider(env()).embed(List.of("secret input")));assertEquals("AI unavailable",e.getMessage());assertNull(e.getCause());
        fake.oversized=false;fake.status=500;assertThrows(IllegalStateException.class,()->provider(env()).chatJson("s","secret",AiModelOutput.SUMMARY));
    }
    @Test void disabledMakesNoRequestAndCleanHelperIsStrict(){
        var p=provider(env().withProperty("shop.ai.enabled","false"));assertThrows(IllegalStateException.class,()->p.embed(List.of("a")));assertTrue(fake.embeds.isEmpty());
        assertEquals("{\"a\":1}",OpenAiCompatibleAiProvider.clean("<think></think>{\"a\":1}"));
        assertEquals("x {\"a\":1}",OpenAiCompatibleAiProvider.clean("x {\"a\":1}"));
    }
    @Test void routerSelectsPerRoleAndUnknownProviderFailsClosed(){
        var env=env().withProperty("shop.ai.embed-provider","ollama").withProperty("shop.ai.embed-base-url",fake.url());
        var settings=new AiSettings(env);
        var router=new RoutingAiProvider(settings,new OllamaAiProvider(settings,json),new OpenAiCompatibleAiProvider(settings,json),new AiChatGate(2,4,java.time.Duration.ofSeconds(1)));
        router.embed(List.of("a"));assertTrue(fake.embeds.get(0).has("stream"));// native Ollama body
        router.chatJson("s","u",AiModelOutput.SUMMARY);assertTrue(fake.chats.get(0).has("response_format"));// OpenAI body
        var bad=new AiSettings(env().withProperty("shop.ai.provider","paid-cloud"));
        var r2=new RoutingAiProvider(bad,new OllamaAiProvider(bad,json),new OpenAiCompatibleAiProvider(bad,json),new AiChatGate(2,4,java.time.Duration.ofSeconds(1)));
        assertThrows(IllegalStateException.class,()->r2.embed(List.of("a")));assertTrue(r2.circuitOpen());
    }
    @Test void indexKeyOverridesModelNameAndCoverageIsBounded(){
        assertEquals("bge-m3",new AiSettings(env()).embedIndexKey());
        assertEquals("bge-m3-llamacpp-q8",new AiSettings(env().withProperty("shop.ai.embed-index-key","bge-m3-llamacpp-q8")).embedIndexKey());
        assertThrows(IllegalArgumentException.class,()->new AiSettings(env().withProperty("shop.ai.semantic-min-coverage","2")).semanticMinCoverage());
    }
    @Test void allFormatAndNoThinkCombinationsProduceTheMatchingRequest(){
        for(var format:List.of("json_schema","json_object","none"))for(var noThink:List.of("template-kwargs","prompt","both","none")){
            fake.reset();fake.chat=r->"{\"summary\":\"ok\"}";
            var p=provider(env().withProperty("shop.ai.openai.response-format",format).withProperty("shop.ai.openai.no-think",noThink));
            assertEquals("ok",p.chatJson("s","u",AiModelOutput.SUMMARY).path("summary").asText(),format+"/"+noThink);
            var req=fake.chats.get(0);
            assertEquals(format.equals("none"),req.path("response_format").isMissingNode(),format);
            assertEquals(noThink.equals("template-kwargs")||noThink.equals("both"),req.has("chat_template_kwargs"),noThink);
            assertEquals(noThink.equals("prompt")||noThink.equals("both"),req.path("messages").get(1).path("content").asText().endsWith("/no_think"),noThink);
            assertEquals(!format.equals("json_schema"),req.path("messages").get(0).path("content").asText().contains("JSON Schema"),format);
        }
    }
    @Test void cleanIsLinearOnHostileOutputAndOnlyStripsOneJsonFence(){
        String hostile="```json"+" ".repeat(400_000)+"x";
        assertTimeoutPreemptively(java.time.Duration.ofMillis(500),()->OpenAiCompatibleAiProvider.clean(hostile));
        assertEquals("{\"a\":1}",OpenAiCompatibleAiProvider.clean("```json\n{\"a\":1}\n```"));
        assertEquals("{\"a\":1}",OpenAiCompatibleAiProvider.clean("<think>\n</think>\n```\n{\"a\":1}\n```"));
        assertTrue(OpenAiCompatibleAiProvider.clean("```python\nprint(1)\n```").startsWith("```"));
        assertTrue(OpenAiCompatibleAiProvider.clean("<think>never closed").startsWith("<think>"));
    }
    @Test void nonIntegralOrDuplicateEmbeddingIndexIsRejected()throws Exception{
        var srv=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var body=new java.util.concurrent.atomic.AtomicReference<String>();
        srv.createContext("/v1/embeddings",x->{byte[] b=body.get().getBytes(java.nio.charset.StandardCharsets.UTF_8);x.sendResponseHeaders(200,b.length);x.getResponseBody().write(b);x.close();});srv.start();
        try{
            var p=new OpenAiCompatibleAiProvider(new AiSettings(env().withProperty("shop.ai.base-url","http://127.0.0.1:"+srv.getAddress().getPort()+"/v1")),json);
            body.set("{\"data\":[{\"index\":0.9,\"embedding\":[1,0]},{\"index\":1.9,\"embedding\":[0,1]}]}");
            assertThrows(IllegalStateException.class,()->p.embed(List.of("a","b")));
            body.set("{\"data\":[{\"index\":0,\"embedding\":[1,0]},{\"index\":0,\"embedding\":[0,1]}]}");
            assertThrows(IllegalStateException.class,()->p.embed(List.of("a","b")));
            body.set("{\"data\":[{\"index\":1,\"embedding\":[0,1]},{\"index\":0,\"embedding\":[1,0]}]}");
            assertArrayEquals(new float[]{1,0},p.embed(List.of("a","b")).get(0));
        }finally{srv.stop(0);}
    }
    @Test void breakersArePerRoleEvenWithTheSameProviderType(){
        var p=provider(env().withProperty("shop.ai.chat-base-url","http://127.0.0.1:1/v1"));// chat down, embed healthy
        for(int i=0;i<3;i++){assertThrows(IllegalStateException.class,()->p.chatJson("s","u",AiModelOutput.SUMMARY));p.embed(List.of("ok"));}
        assertTrue(p.circuitOpen(AiSettings.Role.CHAT),"interleaved embed successes must not reset chat failures");
        assertFalse(p.circuitOpen(AiSettings.Role.EMBED));
        int before=fake.embeds.size();p.embed(List.of("still works"));assertEquals(before+1,fake.embeds.size());
    }
    @Test void chatSendsConfiguredMaxTokensAndConnectTimeoutIsValidated(){
        provider(env().withProperty("shop.ai.chat-max-tokens","300")).chatJson("s","u",AiModelOutput.SUMMARY);
        assertEquals(300,fake.chats.get(fake.chats.size()-1).path("max_tokens").asInt());
        assertThrows(IllegalArgumentException.class,()->provider(env().withProperty("shop.ai.connect-timeout","0s")));
        assertThrows(IllegalArgumentException.class,()->new AiSettings(env().withProperty("shop.ai.chat-max-tokens","5")).chatMaxTokens());
    }
    @Test void routerFailsFastOnOpenChatBreakerWithoutQueueing(){
        fake.status=500;var settings=new AiSettings(env());var openAi=new OpenAiCompatibleAiProvider(settings,json);
        var gate=new AiChatGate(1,0,java.time.Duration.ZERO);var router=new RoutingAiProvider(settings,new OllamaAiProvider(settings,json),openAi,gate);
        for(int i=0;i<3;i++)assertThrows(IllegalStateException.class,()->router.chatJson("s","u",AiModelOutput.SUMMARY));
        assertTrue(router.circuitOpen(AiSettings.Role.CHAT));assertFalse(router.circuitOpen(AiSettings.Role.EMBED));
        int sent=fake.chats.size();long start=System.nanoTime();
        assertThrows(IllegalStateException.class,()->router.chatJson("s","u",AiModelOutput.SUMMARY));
        assertTrue(System.nanoTime()-start<100_000_000L,"open breaker answers within 0.1 s");assertEquals(sent,fake.chats.size());assertEquals(0,gate.running());
    }
}
