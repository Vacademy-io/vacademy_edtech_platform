package vacademy.io.admin_core_service.features.commerce.order.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.commerce.order.dto.ShippingRuleDTO;
import vacademy.io.admin_core_service.features.commerce.order.entity.CommerceShippingRule;
import vacademy.io.admin_core_service.features.commerce.order.repository.CommerceShippingRuleRepository;
import vacademy.io.admin_core_service.features.commerce.tax.enums.TaxMode;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceTaxClassService;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceTaxContext;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceTaxSettingService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.institute.entity.Institute;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A shipping rule save: institute lock, the replaced-rule check, the index clash and the audit. */
class CommerceShippingRuleServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private CommerceShippingRuleRepository rules;
    private CommerceTaxSettingService taxSettings;
    private CommerceAuditService audit;
    private InstituteRepository institutes;
    private CommerceShippingRuleService service;

    @BeforeEach
    void setUp() {
        rules = mock(CommerceShippingRuleRepository.class);
        taxSettings = mock(CommerceTaxSettingService.class);
        audit = mock(CommerceAuditService.class);
        institutes = mock(InstituteRepository.class);
        when(taxSettings.context(any())).thenReturn(CommerceTaxContext.builder().mode(TaxMode.UNREGISTERED).build());
        when(institutes.findByIdForUpdate("inst-1")).thenReturn(Optional.of(new Institute()));
        when(rules.saveAndFlush(any())).thenAnswer(call -> {
            CommerceShippingRule rule = call.getArgument(0);
            rule.setId("rule-new");
            return rule;
        });
        service = new CommerceShippingRuleService(rules, mock(CommerceTaxClassService.class), taxSettings, audit,
                JSON, institutes);
    }

    private static Map<String, Object> tier(BigDecimal upTo, String charge) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("up_to", upTo);
        row.put("charge", new BigDecimal(charge));
        return row;
    }

    private static ShippingRuleDTO flat(String charge, String replacesId) {
        return ShippingRuleDTO.builder().basis("FLAT").tiers(List.of(tier(null, charge)))
                .freeAbove(new BigDecimal("1500")).replacesId(replacesId).build();
    }

    private void live(String id, String charge) {
        CommerceShippingRule rule = new CommerceShippingRule();
        rule.setId(id);
        rule.setInstituteId("inst-1");
        rule.setBasis("FLAT");
        rule.setTiersJson(List.of(tier(null, charge)));
        rule.setCodCharge(BigDecimal.ZERO.setScale(2));
        rule.setStatus("ACTIVE");
        when(rules.findFirstByInstituteIdAndStatusOrderByCreatedAtDesc("inst-1", "ACTIVE"))
                .thenReturn(Optional.of(rule));
    }

    @Test
    void theFirstRuleIsSavedWithNoReplacedIdAndTheAuditHasNoBefore() throws Exception {
        ShippingRuleDTO saved = service.save("inst-1", "staff-1", flat("80", null));

        assertEquals("rule-new", saved.getId());
        var order = inOrder(institutes, rules);
        order.verify(institutes).findByIdForUpdate("inst-1");
        order.verify(rules).archiveActive("inst-1");
        order.verify(rules).saveAndFlush(any());
        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(audit).record(eq("inst-1"), eq("staff-1"), isNull(), eq("SHIPPING_RULE_SAVED"), eq("SHIPPING_RULE"),
                eq("rule-new"), isNull(), after.capture(), isNull());
        assertEquals("FLAT", JSON.readTree(after.getValue()).get("basis").asText());
    }

    @Test
    void aSaveOnTheLiveRuleArchivesItAndTheAuditHasBeforeAndAfter() throws Exception {
        live("rule-1", "50");

        service.save("inst-1", "staff-1", flat("80", "rule-1"));

        ArgumentCaptor<String> before = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(audit).record(eq("inst-1"), eq("staff-1"), isNull(), eq("SHIPPING_RULE_SAVED"), eq("SHIPPING_RULE"),
                eq("rule-new"), before.capture(), after.capture(), isNull());
        JsonNode was = JSON.readTree(before.getValue());
        assertEquals("rule-1", was.get("id").asText());
        assertEquals(0, new BigDecimal("50").compareTo(was.get("tiers").get(0).get("charge").decimalValue()));
        assertEquals(0, new BigDecimal("80").compareTo(
                JSON.readTree(after.getValue()).get("tiers").get(0).get("charge").decimalValue()));
        assertFalse(was.has("replaces_id"), "replaces_id is never written out");
        verify(rules).archiveActive("inst-1");
    }

    @Test
    void aSaveOnAReplacedRuleIs409AndChangesNothing() {
        live("rule-2", "60");
        for (String loaded : new String[] {"rule-1", null, " "}) {
            ConflictException e = assertThrows(ConflictException.class,
                    () -> service.save("inst-1", "staff-1", flat("80", loaded)), String.valueOf(loaded));
            assertTrue(e.getMessage().startsWith("SHIPPING_RULE_CHANGED"));
        }
        verify(rules, never()).archiveActive(anyString());
        verify(rules, never()).saveAndFlush(any());
        verify(audit, never()).record(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aReplacedIdWhenNoRuleIsLiveIs409() {
        assertThrows(ConflictException.class, () -> service.save("inst-1", "staff-1", flat("80", "rule-gone")));
        verify(rules, never()).saveAndFlush(any());
    }

    @Test
    void aClashOnTheOneLiveRuleIndexIs409NotA500() {
        doThrow(new DataIntegrityViolationException("uq_commerce_shipping_rule_active")).when(rules).saveAndFlush(any());
        ConflictException e = assertThrows(ConflictException.class,
                () -> service.save("inst-1", "staff-1", flat("80", null)));
        assertTrue(e.getMessage().startsWith("SHIPPING_RULE_CHANGED"));
        verify(audit, never()).record(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aBadRuleIsRefusedBeforeTheLockIsTaken() {
        ShippingRuleDTO bad = ShippingRuleDTO.builder().basis("FLAT").tiers(List.of()).build();
        assertThrows(InvalidRequestException.class, () -> service.save("inst-1", "staff-1", bad));
        verify(institutes, never()).findByIdForUpdate(any());
    }

    @Test
    void theReplacedIdIsNotInTheAnswer() throws Exception {
        ShippingRuleDTO saved = service.save("inst-1", "staff-1", flat("80", null));
        assertNull(saved.getReplacesId());
        assertFalse(JSON.readTree(JSON.writeValueAsString(saved)).has("replaces_id"));
        // and it is read from a request
        ShippingRuleDTO request = JSON.readValue("{\"basis\": \"FLAT\", \"replaces_id\": \"rule-1\"}",
                ShippingRuleDTO.class);
        assertEquals("rule-1", request.getReplacesId());
    }
}
