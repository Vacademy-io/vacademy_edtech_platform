package vacademy.io.admin_core_service.features.fee_control.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import vacademy.io.admin_core_service.features.fee_control.controller.FeeControlRefusalAdvice;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.exception.ErrorInfo;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Each fee control refusal names its rule with a code, and keeps the sentence and the body it had. */
class FeeControlRefusalCodesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 15);

    private static FeeControlSettings.Values settings(Integer maxBackdateDays, boolean future) {
        ObjectMapper json = new ObjectMapper();
        var node = json.createObjectNode();
        if (maxBackdateDays != null) {
            node.put("maxBackdateDays", maxBackdateDays);
        }
        node.put("allowFutureDatedPayments", future);
        return FeeControlSettings.parse(node);
    }

    @Test
    void theDateRulesNameThemselves() {
        FeeControlGuard.Refusal future = FeeControlGuard.newPaymentRefusalOf(settings(null, false), null, TODAY,
                TODAY.plusDays(1), TODAY.plusDays(1));
        assertEquals(FeeControlRefusal.FUTURE_DATE, future.code());

        FeeControlGuard.Refusal back = FeeControlGuard.newPaymentRefusalOf(settings(2, true), null, TODAY,
                TODAY.minusDays(3), TODAY.minusDays(3));
        assertEquals(FeeControlRefusal.BACKDATE_LIMIT, back.code());

        FeeControlGuard.Refusal locked = FeeControlGuard.newPaymentRefusalOf(settings(null, true), TODAY.minusDays(1),
                TODAY, TODAY.minusDays(1), TODAY.minusDays(1));
        assertEquals(FeeControlRefusal.PERIOD_LOCKED, locked.code());

        FeeControlGuard.Refusal closed = FeeControlGuard.closedRefusalOf(Set.of("centre-1"), List.of("centre-1"), TODAY);
        assertEquals(FeeControlRefusal.DAY_CLOSED, closed.code());

        assertNull(FeeControlGuard.newPaymentRefusalOf(settings(null, true), null, TODAY, TODAY, TODAY));
        assertNull(FeeControlGuard.closedRefusalOf(Set.of("centre-1"), List.of("centre-2"), TODAY));
    }

    @Test
    void theSentencesAreTheOnesTheStringFormsGive() {
        FeeControlSettings.Values rules = settings(2, false);
        assertEquals(FeeControlGuard.newPaymentRefusal(rules, null, TODAY, TODAY.minusDays(3), TODAY.minusDays(3)),
                FeeControlGuard.newPaymentRefusalOf(rules, null, TODAY, TODAY.minusDays(3), TODAY.minusDays(3)).message());
        assertEquals(FeeControlGuard.lockRefusal(TODAY, TODAY), FeeControlGuard.lockRefusalOf(TODAY, TODAY).message());
        assertEquals(FeeControlGuard.closedRefusal(Set.of(""), null, TODAY),
                FeeControlGuard.closedRefusalOf(Set.of(""), null, TODAY).message());
    }

    @Test
    void decidingOnesOwnRequestAndADiscountAboveTheLimitNameThemselves() {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u-1");
        dto.setAuthorities(List.of("ADMIN"));
        CustomUserDetails maker = new CustomUserDetails(dto);
        FeeControlRefusal own = assertThrows(FeeControlRefusal.class, () -> FeeApprovals.requireNotOwnRequest(maker, "u-1"));
        assertEquals(FeeControlRefusal.OWN_REQUEST, own.getCode());
        assertEquals(HttpStatus.BAD_REQUEST, own.getStatus());
        // Still the exception everything else catches.
        assertEquals(VacademyException.class, FeeControlRefusal.class.getSuperclass());
        assertEquals("A discount needs approval. Raise a concession request instead.",
                FeeApprovals.directDiscountRefusal(BigDecimal.ZERO, new BigDecimal("5")));
    }

    @Test
    void theAnswerIsTheSharedErrorBodyWithACodeAdded() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/admin-core-service/v1/fee-control/refunds");
        FeeControlRefusal refusal = new FeeControlRefusal(FeeControlRefusal.PERIOD_LOCKED,
                "Payments dated on or before 31 Oct 2026 are locked.");
        ResponseEntity<FeeControlRefusalAdvice.RefusalInfo> answer = new FeeControlRefusalAdvice().refused(request, refusal);
        assertEquals(HttpStatus.BAD_REQUEST, answer.getStatusCode());

        ObjectMapper json = new ObjectMapper();
        JsonNode body = json.valueToTree(answer.getBody());
        // What the shared handler writes for the same refusal thrown as a plain VacademyException.
        JsonNode shared = json.valueToTree(new ErrorInfo(request.getRequestURL().toString(), refusal.getMessage(),
                String.valueOf(HttpStatus.BAD_REQUEST), new Date()));
        Set<String> extra = new TreeSet<>();
        for (Iterator<String> names = body.fieldNames(); names.hasNext();) {
            String name = names.next();
            if (!shared.has(name)) {
                extra.add(name);
            } else if (!"date".equals(name)) {
                assertEquals(shared.get(name), body.get(name), name);
            }
        }
        assertEquals(Set.of("code"), extra);
        assertEquals(shared.size() + 1, body.size());
        assertEquals("PERIOD_LOCKED", body.get("code").asText());
        assertEquals("Payments dated on or before 31 Oct 2026 are locked.", body.get("ex").asText());
    }
}
