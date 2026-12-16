package vacademy.io.admin_core_service.features.product_page.service;

import vacademy.io.admin_core_service.features.product_page.dto.ProductPageAggregatedFieldDTO;
import vacademy.io.admin_core_service.features.product_page.dto.ProductPageInviteMappingResponse;
import vacademy.io.admin_core_service.features.product_page.dto.ProductPageResponse;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentPlanDTO;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shrinks a product-page response for the public learner landing without losing anything.
 *
 * <p>A page selling many courses repeats the same few payment plans on every mapping and
 * repeats the full invite list on every custom field that applies to the whole page. On one
 * live page that was 1,618 mappings carrying 17 distinct plans, and 3 fields each listing all
 * 1,618 invites: about 0.95 MB of a 2.16 MB response.
 *
 * <p>Two lossless changes, both applied after regional pricing so what is shared is what the
 * viewer would have been sent:
 * <ul>
 *   <li>each distinct plan (compared on every field, so two plans that share an id but differ
 *       in price stay separate) moves to {@code paymentPlans}; the mapping keeps only
 *       {@code paymentPlanRef}, its index there.</li>
 *   <li>a field whose invite list covers every mapping's invite sends {@code appliesToAll} and
 *       an empty list; the reader rebuilds the list from the mappings.</li>
 * </ul>
 * Mutates the response in place; callers build a fresh one per request.
 */
public final class ProductPageCompactor {

    private ProductPageCompactor() {
    }

    public static void compact(ProductPageResponse page) {
        if (page == null) {
            return;
        }
        compactPlans(page);
        compactFieldInvites(page);
    }

    private static void compactPlans(ProductPageResponse page) {
        List<ProductPageInviteMappingResponse> mappings = page.getMappings();
        Map<PaymentPlanDTO, Integer> indexByPlan = new LinkedHashMap<>();
        if (mappings != null) {
            for (ProductPageInviteMappingResponse m : mappings) {
                PaymentPlanDTO plan = m.getPaymentPlan();
                if (plan == null) {
                    continue;
                }
                Integer idx = indexByPlan.get(plan);
                if (idx == null) {
                    idx = indexByPlan.size();
                    indexByPlan.put(plan, idx);
                }
                m.setPaymentPlanRef(idx);
                m.setPaymentPlan(null);
            }
        }
        // Always present once compacted, even when empty, so the reader can tell a compact
        // response from one served by an older backend.
        page.setPaymentPlans(new ArrayList<>(indexByPlan.keySet()));
    }

    private static void compactFieldInvites(ProductPageResponse page) {
        List<ProductPageAggregatedFieldDTO> fields = page.getAggregatedCustomFields();
        List<ProductPageInviteMappingResponse> mappings = page.getMappings();
        if (fields == null || fields.isEmpty() || mappings == null || mappings.isEmpty()) {
            return;
        }
        Set<String> pageInvites = new HashSet<>();
        for (ProductPageInviteMappingResponse m : mappings) {
            if (m.getEnrollInviteId() != null) {
                pageInvites.add(m.getEnrollInviteId());
            }
        }
        if (pageInvites.isEmpty()) {
            return;
        }
        for (ProductPageAggregatedFieldDTO f : fields) {
            List<String> ids = f.getEnrollInviteIds();
            // HashSet, not List.containsAll: this runs once per field over every invite.
            if (ids != null && new HashSet<>(ids).containsAll(pageInvites)) {
                f.setAppliesToAll(Boolean.TRUE);
                f.setEnrollInviteIds(new ArrayList<>());
            }
        }
    }
}
