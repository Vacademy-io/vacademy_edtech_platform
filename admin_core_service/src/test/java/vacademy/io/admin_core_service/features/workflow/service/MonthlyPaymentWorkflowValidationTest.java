package vacademy.io.admin_core_service.features.workflow.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.workflow.controller.WorkflowCatalogController;
import vacademy.io.admin_core_service.features.workflow.dto.WorkflowBuilderDTO;
import vacademy.io.admin_core_service.features.workflow.service.idempotency.IdempotencyStrategyFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The workflow the Manage Payments "Monthly payments report" button saves (same shape as the
 * admin_monthly_payment_export recipe) must pass the builder's validator, or creating it from the
 * UI would be refused. Also pins the query's output keys: a template placeholder fed by a key the
 * query does not emit renders empty in every mail.
 */
class MonthlyPaymentWorkflowValidationTest {

    private static WorkflowBuilderDTO workflow() {
        Map<String, Object> templateVars = new LinkedHashMap<>();
        for (String k : List.of("periodLabel", "paidCount", "paidAmount", "pendingCount", "pendingAmount",
                "failedCount", "failedAmount", "invoiceCount", "paymentsCsvRows", "invoiceZipUrl",
                "paymentsCsvUrl", "downloadsHtml", "instituteName")) {
            templateVars.put(k, "#ctx['" + k + "']");
        }
        templateVars.put("adminName", "#ctx['item'].fullName");

        List<WorkflowBuilderDTO.NodeDTO> nodes = List.of(
                WorkflowBuilderDTO.NodeDTO.builder().id("q1").name("Fetch payments").nodeType("QUERY").isStartNode(true)
                        .config(Map.of("prebuiltKey", "fetch_monthly_payment_export",
                                "params", Map.of("period", "PREVIOUS_MONTH"),
                                "routing", List.of(Map.of("type", "goto", "targetNodeId", "q2")))).build(),
                WorkflowBuilderDTO.NodeDTO.builder().id("q2").name("Fetch admins").nodeType("QUERY")
                        .config(Map.of("prebuiltKey", "fetch_institute_admin_emails",
                                "params", Map.of("roles", "ADMIN,TEACHER", "userIds", "u1,u2"),
                                "routing", List.of(Map.of("type", "goto", "targetNodeId", "s1")))).build(),
                WorkflowBuilderDTO.NodeDTO.builder().id("s1").name("Send").nodeType("SEND_EMAIL")
                        .config(Map.of("templateName", "Monthly Payments Report",
                                "on", "#ctx['adminContacts']",
                                "forEach", Map.of("operation", "SEND_EMAIL", "eval", "#ctx['item']"),
                                "recipientField", "email",
                                "templateVars", templateVars,
                                "routing", List.of(Map.of("type", "end")))).build());
        return WorkflowBuilderDTO.builder()
                .name("Email the team last month's payments").workflowType("SCHEDULED")
                .nodes(nodes)
                .edges(List.of(
                        WorkflowBuilderDTO.EdgeDTO.builder().id("e1").sourceNodeId("q1").targetNodeId("q2").build(),
                        WorkflowBuilderDTO.EdgeDTO.builder().id("e2").sourceNodeId("q2").targetNodeId("s1").build()))
                .schedule(WorkflowBuilderDTO.ScheduleDTO.builder()
                        .scheduleType("CRON").cronExpression("0 0 9 15 * ?").timezone("Asia/Dubai").build())
                .build();
    }

    @Test
    void theSavedWorkflowHasNoValidationErrors() {
        ObjectMapper om = new ObjectMapper();
        WorkflowValidationService validator = new WorkflowValidationService(om,
                new IdempotencyStrategyFactory(List.of(), om),
                new TriggerContextKeyRegistry(new WorkflowCatalogController()));
        var errors = validator.validate(workflow()).stream()
                .filter(e -> "ERROR".equals(e.getSeverity())).toList();
        assertTrue(errors.isEmpty(), () -> "validator rejected the workflow: " + errors);
    }

    @Test
    void theQueryAdvertisesEveryKeyTheTemplateReads() {
        List<String> keys = PrebuiltQueryOutputs.keysOf("fetch_monthly_payment_export").orElseThrow();
        for (String k : List.of("periodLabel", "paidCount", "paidAmount", "pendingCount", "pendingAmount",
                "failedCount", "failedAmount", "invoiceCount", "paymentsCsvRows", "invoiceZipUrl",
                "paymentsCsvUrl", "downloadsHtml")) {
            assertTrue(keys.contains(k), "missing output key " + k);
        }
        assertEquals(1, keys.stream().filter("downloadsHtml"::equals).count());
    }
}
