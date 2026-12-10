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

    // The scheduler silently falls back to "every minute" on a cron Quartz rejects, so every cron
    // the report setup can produce (see schedule-model.ts buildCron) is checked against Quartz and
    // against the dates it should really fire on.
    private static java.time.ZonedDateTime next(String cron, java.time.ZonedDateTime after) throws Exception {
        org.quartz.CronExpression ce = new org.quartz.CronExpression(cron);
        ce.setTimeZone(java.util.TimeZone.getTimeZone(after.getZone()));
        return ce.getNextValidTimeAfter(java.util.Date.from(after.toInstant())).toInstant().atZone(after.getZone());
    }

    @Test
    void everyFrequencyCronIsValidAndFiresWhenItShould() throws Exception {
        java.time.ZoneId ist = java.time.ZoneId.of("Asia/Kolkata");
        java.time.ZonedDateTime base = java.time.ZonedDateTime.of(2026, 12, 2, 12, 0, 0, 0, ist);
        for (String cron : List.of("0 0 9 * * ?", "0 0 9 ? * MON", "0 0 9 1,16 * ?", "0 0 9 15 * ?",
                "0 0 9 2 1/3 ?", "0 0 9 2 1/6 ?", "0 0 9 1 4 ?")) {
            assertTrue(org.quartz.CronExpression.isValidExpression(cron), "invalid cron " + cron);
        }
        // daily: tomorrow 09:00
        assertEquals(java.time.ZonedDateTime.of(2026, 12, 3, 9, 0, 0, 0, ist), next("0 0 9 * * ?", base));
        // weekly Monday: 2026-12-07
        assertEquals(java.time.LocalDate.of(2026, 12, 7), next("0 0 9 ? * MON", base).toLocalDate());
        // twice a month: 16 Dec, then 1 Jan
        java.time.ZonedDateTime sixteenth = next("0 0 9 1,16 * ?", base);
        assertEquals(java.time.LocalDate.of(2026, 12, 16), sixteenth.toLocalDate());
        assertEquals(java.time.LocalDate.of(2027, 1, 1), next("0 0 9 1,16 * ?", sixteenth).toLocalDate());
        // monthly day 15
        assertEquals(java.time.LocalDate.of(2026, 12, 15), next("0 0 9 15 * ?", base).toLocalDate());
        // quarterly (Jan, Apr, Jul, Oct) day 2: from 2 Dec the next is 2 Jan, then 2 Apr
        java.time.ZonedDateTime q1 = next("0 0 9 2 1/3 ?", base);
        assertEquals(java.time.LocalDate.of(2027, 1, 2), q1.toLocalDate());
        assertEquals(java.time.LocalDate.of(2027, 4, 2), next("0 0 9 2 1/3 ?", q1).toLocalDate());
        // half-yearly (Jan, Jul): 2 Jan then 2 Jul
        java.time.ZonedDateTime h1 = next("0 0 9 2 1/6 ?", base);
        assertEquals(java.time.LocalDate.of(2027, 1, 2), h1.toLocalDate());
        assertEquals(java.time.LocalDate.of(2027, 7, 2), next("0 0 9 2 1/6 ?", h1).toLocalDate());
        // yearly on 1 April
        assertEquals(java.time.LocalDate.of(2027, 4, 1), next("0 0 9 1 4 ?", base).toLocalDate());
    }

    @Test
    void theScheduleServiceAcceptsThemWithoutFallingBackToEveryMinute() {
        WorkflowScheduleService svc = new WorkflowScheduleService(null, null);
        java.time.Instant now = java.time.Instant.now();
        for (String cron : List.of("0 0 9 * * ?", "0 0 9 ? * MON", "0 0 9 1,16 * ?", "0 0 9 15 * ?",
                "0 0 9 2 1/3 ?", "0 0 9 2 1/6 ?", "0 0 9 1 4 ?")) {
            java.time.Instant at = svc.calculateNextRunTime(cron, "Asia/Dubai");
            // The fallback is "now + 60s"; a real schedule is never that close.
            assertTrue(at.isAfter(now.plusSeconds(600)), "fell back to every-minute for " + cron);
        }
    }

    /** The shape the dialog saves when some members are ticked for email and others for WhatsApp. */
    private static WorkflowBuilderDTO emailAndWhatsAppWorkflow() {
        Map<String, Object> waVars = new LinkedHashMap<>();
        waVars.put("1", "#ctx['item'].fullName");
        waVars.put("2", "#ctx['reportTitle']");
        waVars.put("3", "#ctx['periodLabel']");
        List<WorkflowBuilderDTO.NodeDTO> nodes = new java.util.ArrayList<>(workflow().getNodes());
        // email send now continues to the WhatsApp lookup instead of ending
        @SuppressWarnings("unchecked")
        Map<String, Object> mailCfg = new LinkedHashMap<>((Map<String, Object>) nodes.get(2).getConfig());
        mailCfg.put("routing", List.of(Map.of("type", "goto", "targetNodeId", "q3")));
        nodes.set(2, WorkflowBuilderDTO.NodeDTO.builder().id("s1").name("Send").nodeType("SEND_EMAIL")
                .config(mailCfg).build());
        nodes.add(WorkflowBuilderDTO.NodeDTO.builder().id("q3").name("Fetch WhatsApp team").nodeType("QUERY")
                .config(Map.of("prebuiltKey", "fetch_institute_admin_emails",
                        "params", Map.of("roles", "ADMIN", "userIds", "w1,w2", "contact", "MOBILE"),
                        "routing", List.of(Map.of("type", "goto", "targetNodeId", "s2")))).build());
        nodes.add(WorkflowBuilderDTO.NodeDTO.builder().id("s2").name("WhatsApp").nodeType("SEND_WHATSAPP")
                .config(Map.of("templateName", "payment_status_report",
                        "on", "#ctx['adminContacts']",
                        "forEach", Map.of("operation", "SEND_WHATSAPP", "eval", "#ctx['item']"),
                        "recipientField", "mobileNumber",
                        "templateVars", waVars,
                        "_templateParams", Map.of("1", "Name", "2", "Report", "3", "Period"),
                        "routing", List.of(Map.of("type", "end")))).build());
        WorkflowBuilderDTO base = workflow();
        return WorkflowBuilderDTO.builder().name(base.getName()).workflowType("SCHEDULED").nodes(nodes)
                .edges(List.of(
                        WorkflowBuilderDTO.EdgeDTO.builder().id("e1").sourceNodeId("q1").targetNodeId("q2").build(),
                        WorkflowBuilderDTO.EdgeDTO.builder().id("e2").sourceNodeId("q2").targetNodeId("s1").build(),
                        WorkflowBuilderDTO.EdgeDTO.builder().id("e3").sourceNodeId("s1").targetNodeId("q3").build(),
                        WorkflowBuilderDTO.EdgeDTO.builder().id("e4").sourceNodeId("q3").targetNodeId("s2").build()))
                .schedule(base.getSchedule()).build();
    }

    @Test
    void theEmailPlusWhatsAppWorkflowHasNoValidationErrors() {
        ObjectMapper om = new ObjectMapper();
        WorkflowValidationService validator = new WorkflowValidationService(om,
                new IdempotencyStrategyFactory(List.of(), om),
                new TriggerContextKeyRegistry(new WorkflowCatalogController()));
        var errors = validator.validate(emailAndWhatsAppWorkflow()).stream()
                .filter(e -> "ERROR".equals(e.getSeverity())).toList();
        assertTrue(errors.isEmpty(), () -> "validator rejected the workflow: " + errors);
    }
}
