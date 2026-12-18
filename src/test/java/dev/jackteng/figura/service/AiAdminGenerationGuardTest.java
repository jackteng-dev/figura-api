package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.mapper.FulfillmentMapper;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Item C: staff generation limit (6/min default), fast 503 on an open chat breaker, 429 for a full queue; never a write. */
class AiAdminGenerationGuardTest {
    private final AiProvider provider = mock(AiProvider.class);
    private final AiRateLimiter limiter = mock(AiRateLimiter.class);
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final CustomUserDetails actor = new CustomUserDetails("staff", 7, List.of());
    private AiAdminService service() {
        var env = new MockEnvironment().withProperty("shop.ai.enabled", "true").withProperty("shop.ai.chat-model", "qwen3-8b");
        var staff = mock(FulfillmentMapper.class);
        when(staff.lockActor(anyInt())).thenReturn("staff");
        when(staff.lockPermission(anyInt(), anyString())).thenReturn(List.of(1));
        var tm = mock(PlatformTransactionManager.class); when(tm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(db.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
        return new AiAdminService(new AiSettings(env), provider, mock(AiIndexStore.class), db, staff, new ObjectMapper(),
                mock(CommerceReportService.class), mock(OpsService.class), tm, limiter);
    }
    private static int status(Throwable e) { return ((ResponseStatusException) e).getStatusCode().value(); }

    @Test void staffLimitIsCheckedBeforeAnyModelCall() {
        doThrow(ReviewService.fail(429, "請稍後再試")).when(limiter).staffGeneration(eq(7), eq(6));
        var e = assertThrows(ResponseStatusException.class, () -> service().createDraft(actor, UUID.randomUUID().toString(), null, "合成事實"));
        assertEquals(429, status(e)); verify(provider, never()).chatJson(anyString(), anyString(), any());
    }
    @Test void openChatBreakerFailsFastWithoutModelCall() {
        when(provider.circuitOpen(AiSettings.Role.CHAT)).thenReturn(true);
        var e = assertThrows(ResponseStatusException.class, () -> service().createDraft(actor, UUID.randomUUID().toString(), null, "合成事實"));
        assertEquals(503, status(e)); verify(provider, never()).chatJson(anyString(), anyString(), any());
        verifyNoInteractions(limiter);   // a known outage neither waits for Redis nor uses the staff allowance
    }
    @Test void fullQueueIs429AndNothingIsStored() {
        when(provider.chatJson(anyString(), anyString(), any())).thenThrow(new AiChatGate.Busy());
        var e = assertThrows(ResponseStatusException.class, () -> service().createDraft(actor, UUID.randomUUID().toString(), null, "合成事實"));
        assertEquals(429, status(e)); verify(db, never()).update(startsWith("INSERT INTO ai_product_draft"), any(Object[].class));
        doThrow(new IllegalStateException("AI unavailable")).when(provider).chatJson(anyString(), anyString(), any());
        assertEquals(503, status(assertThrows(ResponseStatusException.class, () -> service().createDraft(actor, UUID.randomUUID().toString(), null, "合成事實"))));
    }
}
