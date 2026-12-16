package vacademy.io.admin_core_service.features.product_page.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.product_page.dto.ProductPageAggregatedFieldDTO;
import vacademy.io.admin_core_service.features.product_page.dto.ProductPageInviteMappingResponse;
import vacademy.io.admin_core_service.features.product_page.dto.ProductPageResponse;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentPlanDTO;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProductPageCompactorTest {

    private static PaymentPlanDTO plan(String id, double price) {
        return PaymentPlanDTO.builder().id(id).name("Plan " + id).actualPrice(price).currency("INR").build();
    }

    private static ProductPageInviteMappingResponse mapping(String invite, PaymentPlanDTO plan) {
        ProductPageInviteMappingResponse m = new ProductPageInviteMappingResponse();
        m.setId("m-" + invite);
        m.setEnrollInviteId(invite);
        m.setPaymentPlan(plan);
        return m;
    }

    private static ProductPageAggregatedFieldDTO field(String... invites) {
        ProductPageAggregatedFieldDTO f = new ProductPageAggregatedFieldDTO(null, invites[0]);
        for (int i = 1; i < invites.length; i++) {
            f.addInviteId(invites[i]);
        }
        return f;
    }

    private static ProductPageResponse page(List<ProductPageInviteMappingResponse> maps,
                                            List<ProductPageAggregatedFieldDTO> fields) {
        ProductPageResponse p = new ProductPageResponse();
        p.setMappings(maps);
        p.setAggregatedCustomFields(fields);
        return p;
    }

    @Test
    @DisplayName("equal plans are sent once; every mapping points at its plan")
    void sharesEqualPlans() {
        // Separate but equal objects, as the builder produces them: one per mapping.
        ProductPageResponse p = page(List.of(
                mapping("i1", plan("a", 10)),
                mapping("i2", plan("a", 10)),
                mapping("i3", plan("b", 20))), List.of());

        ProductPageCompactor.compact(p);

        assertEquals(2, p.getPaymentPlans().size());
        assertEquals(List.of(0, 0, 1), p.getMappings().stream().map(ProductPageInviteMappingResponse::getPaymentPlanRef).toList());
        p.getMappings().forEach(m -> assertNull(m.getPaymentPlan()));
        assertEquals("a", p.getPaymentPlans().get(0).getId());
        assertEquals("b", p.getPaymentPlans().get(1).getId());
    }

    @Test
    @DisplayName("same plan id with a different (regional) price is NOT merged")
    void keepsSameIdDifferentContentApart() {
        ProductPageResponse p = page(List.of(
                mapping("i1", plan("a", 10)),
                mapping("i2", plan("a", 12))), List.of());

        ProductPageCompactor.compact(p);

        assertEquals(2, p.getPaymentPlans().size());
        assertEquals(10.0, p.getPaymentPlans().get(p.getMappings().get(0).getPaymentPlanRef()).getActualPrice());
        assertEquals(12.0, p.getPaymentPlans().get(p.getMappings().get(1).getPaymentPlanRef()).getActualPrice());
    }

    @Test
    @DisplayName("a mapping with no plan stays without one and gets no ref")
    void leavesPlanlessMappingAlone() {
        ProductPageResponse p = page(List.of(mapping("i1", null), mapping("i2", plan("a", 10))), List.of());

        ProductPageCompactor.compact(p);

        assertNull(p.getMappings().get(0).getPaymentPlanRef());
        assertEquals(0, p.getMappings().get(1).getPaymentPlanRef());
        assertEquals(1, p.getPaymentPlans().size());
    }

    @Test
    @DisplayName("a field on every invite sends the flag and an empty list; a partial one is untouched")
    void collapsesOnlyFullCoverageFields() {
        ProductPageAggregatedFieldDTO all = field("i1", "i2", "i3");
        ProductPageAggregatedFieldDTO some = field("i1", "i3");
        ProductPageResponse p = page(List.of(
                mapping("i1", plan("a", 1)), mapping("i2", plan("a", 1)), mapping("i3", plan("a", 1))),
                List.of(all, some));

        ProductPageCompactor.compact(p);

        assertEquals(Boolean.TRUE, all.getAppliesToAll());
        assertTrue(all.getEnrollInviteIds().isEmpty());
        assertNull(some.getAppliesToAll());
        assertEquals(List.of("i1", "i3"), some.getEnrollInviteIds());
    }

    @Test
    @DisplayName("an empty page compacts without error and still marks itself compact")
    void emptyPage() {
        ProductPageResponse p = page(new ArrayList<>(), new ArrayList<>());
        ProductPageCompactor.compact(p);
        assertEquals(List.of(), p.getPaymentPlans());
        ProductPageCompactor.compact(null);
    }

    @Test
    @DisplayName("default response JSON gains no new keys; compact JSON adds payment_plans/payment_plan_ref/applies_to_all")
    void jsonShape() throws Exception {
        ObjectMapper om = new ObjectMapper();
        ProductPageResponse full = page(List.of(mapping("i1", plan("a", 1))), List.of(field("i1")));
        JsonNode before = om.valueToTree(full);
        assertFalse(before.has("payment_plans"));
        assertFalse(before.get("mappings").get(0).has("payment_plan_ref"));
        assertFalse(before.get("aggregated_custom_fields").get(0).has("applies_to_all"));
        assertTrue(before.get("mappings").get(0).get("payment_plan").has("id"));

        ProductPageCompactor.compact(full);
        JsonNode after = om.valueToTree(full);
        assertEquals(1, after.get("payment_plans").size());
        assertEquals(0, after.get("mappings").get(0).get("payment_plan_ref").asInt());
        assertTrue(after.get("aggregated_custom_fields").get(0).get("applies_to_all").asBoolean());
        assertEquals(0, after.get("aggregated_custom_fields").get(0).get("enroll_invite_ids").size());
    }
}
