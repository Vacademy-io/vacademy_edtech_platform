package vacademy.io.admin_core_service.core.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.util.AntPathMatcher;
import vacademy.io.admin_core_service.features.common.dto.InstituteCustomFieldDTO;
import vacademy.io.admin_core_service.features.course.dto.AddCourseDTO;
import vacademy.io.admin_core_service.features.course.dto.bulk.BulkCourseBatchDTO;
import vacademy.io.admin_core_service.features.course_settings.dto.DripConditionSettingsDTO;
import vacademy.io.admin_core_service.features.enquiry.dto.LinkCounselorDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.admin_core_service.features.faculty.dto.AddUserAccessDTO;
import vacademy.io.admin_core_service.features.group.dto.AddGroupDTO;
import vacademy.io.admin_core_service.features.institute.dto.template.TemplateUpdateRequest;
import vacademy.io.admin_core_service.features.learner_offline.dto.OfflineRuleUpsertDTO;
import vacademy.io.admin_core_service.features.level.dto.AddLevelWithCourseDTO;
import vacademy.io.admin_core_service.features.level.dto.AddLevelWithSessionDTO;
import vacademy.io.admin_core_service.features.live_session.dto.CancelBookingRequest;
import vacademy.io.admin_core_service.features.live_session.dto.DeleteLiveSessionRequest;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep2RequestDTO;
import vacademy.io.admin_core_service.features.live_session.dto.RescheduleBookingRequest;
import vacademy.io.admin_core_service.features.live_session.dto.RescheduleClassRequestDTO;
import vacademy.io.admin_core_service.features.session.dto.AddNewSessionDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.system_files.dto.SystemFileRequestDTO;
import vacademy.io.admin_core_service.features.telephony.controller.dto.TelephonyProviderNumberDTO;
import vacademy.io.admin_core_service.features.timeline.dto.TimelineEventRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentOptionDTO;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vacademy.io.admin_core_service.core.security.InstituteRecord.*;

/** Which ids {@link OwnRecordIds} finds in a request, and as what. */
class OwnRecordIdsTest {

    /** Reads a body as the running service does. */
    private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();
    private final OwnRecordIds ids = new OwnRecordIds(new AntPathMatcher());

    private Map<InstituteRecord, Set<String>> body(String path, Class<?> type, String text) throws Exception {
        OwnRecordIds.Found found = ids.inBody(path, json.readValue(text, type));
        assertTrue(found.complete());
        return found.records();
    }

    private OwnRecordIds.Found address(String path, Map<String, String[]> parameters, Map<String, String> variables) {
        return ids.inAddress(path, parameters, variables);
    }

    private static String[] of(String... values) {
        return values;
    }

    @Test
    @DisplayName("in the address: parameters, several in one text, and the parts of the path")
    void theAddress() {
        assertEquals(Map.of(CHAPTER, Set.of("c1"), BATCH, Set.of("b1", "b2"), MODULE, Set.of("m1")),
                address("/chapter/v1/update-chapter", Map.of("chapterId", of("c1"), "moduleId", of("m1"),
                        "commaSeparatedPackageSessionIds", of("b1, b2,"), "status", of("ACTIVE")), Map.of()).records());
        assertEquals(Map.of(PRODUCT_PAGE, Set.of("p1"), COUPON_CODE, Set.of("k1")),
                address("/v1/product-page/x", Map.of(), Map.of("productPageId", "p1", "couponCodeId", "k1")).records());
        assertEquals(Map.of(BATCH, Set.of("b1", "b2")),
                address("/chapter/v1/copy", Map.of("newPackageSessionId", of("b1"), "oldPackageSessionId", of("b2")), Map.of()).records());
    }

    @Test
    @DisplayName("an id that means something only on one route, or something else on another")
    void byRoute() {
        assertEquals(Map.of(BOOKING_TYPE, Set.of("t1")),
                address("/booking/v1/types/t1", Map.of(), Map.of("id", "t1")).records());
        assertEquals(Map.of(), address("/vimotion/v1/avatars/a1", Map.of(), Map.of("id", "a1")).records());
        assertEquals(Map.of(ASSESSMENT_IN_SLIDES, Set.of("e1")),
                address("/slide/assessment-slide/linked-slides", Map.of("assessmentId", of("e1")), Map.of()).records());
        assertEquals(Map.of(SESSION, Set.of("s1")), address("/sessions/v1/edit", Map.of("sessionId", of("s1")), Map.of()).records());
        assertEquals(Map.of(LIVE_SESSION, Set.of("s1"), LIVE_SCHEDULE, Set.of("d1")),
                address("/live-sessions/provider/meeting/create", Map.of("sessionId", of("s1"), "scheduleId", of("d1")), Map.of()).records());
        assertEquals(Map.of(), address("/live-presenter/v1/x", Map.of("sessionId", of("s1")), Map.of()).records());
    }

    @Test
    @DisplayName("what a price or a form field belongs to is said in a second field")
    void pairs() throws Exception {
        assertEquals(Map.of(BATCH, Set.of("b1"), PAYMENT_OPTION, Set.of("o1")),
                address("/v1/payment-option/make-default-payment-option",
                        Map.of("source", of("PACKAGE_SESSION"), "sourceId", of("b1"), "paymentOptionId", of("o1")), Map.of()).records());
        assertEquals(Map.of(ENROLL_INVITE, Set.of("i1")), address("/common/custom-fields/feature-fields",
                Map.of("type", of("ENROLL_INVITE"), "typeId", of("i1")), Map.of()).records());
        assertEquals(Map.of(), address("/common/custom-fields/feature-fields",
                Map.of("type", of("DEFAULT_CUSTOM_FIELD"), "typeId", of("i1")), Map.of()).records());

        assertEquals(Map.of(PAYMENT_OPTION, Set.of("o1"), INSTITUTE, Set.of("a"), PAYMENT_PLAN, Set.of("p1", "p2")),
                body("/v1/payment-option", PaymentOptionDTO.class,
                        "{\"id\":\"o1\",\"source\":\"INSTITUTE\",\"source_id\":\"a\",\"payment_plans\":[{\"id\":\"p1\"},{\"id\":\"p2\"}]}"));
        assertEquals(Map.of(COURSE, Set.of("c1"), SLIDE, Set.of("s1")),
                body("/course-settings/v1/save-drip-settings", DripConditionSettingsDTO.class,
                        "{\"conditions\":[{\"id\":\"x\",\"level\":\"package\",\"level_id\":\"c1\"},{\"level\":\"slide\",\"level_id\":\"s1\"}]}"));
        assertEquals(Map.of(BATCH, Set.of("b1")), body("/system-files/v1/add", SystemFileRequestDTO.class,
                "{\"view_access\":[{\"level\":\"batch\",\"level_id\":\"b1\"},{\"level\":\"user\",\"level_id\":\"u1\"}]}"));
    }

    @Test
    @DisplayName("a course with its sessions and levels: what is only called id is known by its class")
    void aCourse() throws Exception {
        assertEquals(Map.of(COURSE, Set.of("c1", "c2"), SESSION, Set.of("s1"), LEVEL, Set.of("l1", "l2"), BATCH, Set.of("b1")),
                body("/course/v1/add-course/a", AddCourseDTO.class, "{\"id\":\"c1\",\"original_course_id\":\"c2\",\"sessions\":["
                        + "{\"id\":\"s1\",\"levels\":[{\"id\":\"l1\",\"package_session_id\":\"b1\"},{\"id\":\"l2\"}]},"
                        + "{\"id\":\"DEFAULT\",\"levels\":[{\"id\":\"DEFAULT\"}]}]}"));
    }

    @Test
    @DisplayName("a slide, what it shows, and nothing of the questions in it")
    void aSlide() throws Exception {
        assertEquals(Map.of(SLIDE, Set.of("s1"), SLIDE_CONTENT, Set.of("q1", "v1")),
                body("/slide/quiz-slide/add-or-update-quiz-slide", SlideDTO.class, "{\"id\":\"s1\",\"quiz_slide\":{\"id\":\"q1\","
                        + "\"questions\":[{\"id\":\"question\",\"options\":[{\"id\":\"option\"}]}]},\"video_slide\":{\"id\":\"v1\"}}"));
    }

    @Test
    @DisplayName("an invite with its offers, prices and form fields; its sub-organisation is its own route's to look up")
    void anInvite() throws Exception {
        assertEquals(Map.of(ENROLL_INVITE, Set.of("i1", "i2"), INVITE_OFFER, Set.of("f1"), BATCH, Set.of("b1"),
                        PAYMENT_OPTION, Set.of("o1"), INSTALMENT_PLAN, Set.of("n1"), INSTITUTE_FIELD, Set.of("k1"),
                        FORM_FIELD, Set.of("x", "y")),
                body("/v1/enroll-invite", EnrollInviteDTO.class, "{\"id\":\"i1\",\"sub_org_id\":\"o1\",\"package_session_to_payment_options\":["
                        + "{\"id\":\"f1\",\"package_session_id\":\"b1\",\"enroll_invite_id\":\"i2\",\"cpo_id\":\"n1\",\"payment_option\":{\"id\":\"o1\"}}],"
                        + "\"institute_custom_fields\":[{\"id\":\"k1\",\"field_id\":\"x\",\"custom_field\":{\"id\":\"y\"}}]}"));
    }

    @Test
    @DisplayName("a live class: the class, its dates, batches, reminders and form fields")
    void aClass() throws Exception {
        assertEquals(Map.of(INSTITUTE, Set.of("a"), LIVE_SESSION, Set.of("s1"), LIVE_SCHEDULE, Set.of("d1", "d2", "d3")),
                body("/live-sessions/v1/create/step1", LiveSessionStep1RequestDTO.class, "{\"session_id\":\"s1\",\"institute_id\":\"a\","
                        + "\"added_schedules\":[{\"id\":\"d1\"},{\"day\":\"MONDAY\"}],\"updated_schedules\":[{\"id\":\"d2\"}],"
                        + "\"deleted_schedule_ids\":[\"d3\"],\"booking_type_id\":\"t1\",\"venue_id\":\"v1\"}"));
        assertEquals(Map.of(LIVE_SESSION, Set.of("s1"), BATCH, Set.of("b1", "b2"), LEAD_LIST, Set.of("l1"),
                        CLASS_REMINDER, Set.of("n1", "n2", "n3"), FORM_FIELD, Set.of("f1", "f2", "f3")),
                body("/live-sessions/v1/create/step2", LiveSessionStep2RequestDTO.class, "{\"session_id\":\"s1\","
                        + "\"package_session_ids\":[\"b1\"],\"deleted_package_session_ids\":[\"b2\"],\"audience_push_config\":{\"audience_ids\":[\"l1\"]},"
                        + "\"individual_user_ids\":[\"u1\"],"
                        + "\"added_notification_actions\":[{\"id\":\"n1\"}],\"updated_notification_actions\":[{\"id\":\"n2\"}],"
                        + "\"deleted_notification_action_ids\":[\"n3\"],\"added_fields\":[{\"id\":\"f1\"}],"
                        + "\"updated_fields\":[{\"id\":\"f2\"}],\"deleted_field_ids\":[\"f3\"]}"));
    }

    @Test
    @DisplayName("what a request to delete classes names is said by its type; under bookings a session is a class")
    void classesNamedInOtherWays() throws Exception {
        for (String[] typeAndKind : new String[][] {{"session", "LIVE_SESSION"}, {"SCHEDULE", "LIVE_SCHEDULE"}, {"schedule", "LIVE_SCHEDULE"}}) {
            assertEquals(Map.of(InstituteRecord.valueOf(typeAndKind[1]), Set.of("x", "y")), body("/live-sessions/v1/delete",
                    DeleteLiveSessionRequest.class, "{\"type\":\"" + typeAndKind[0] + "\",\"ids\":[\"x\",\"y\"]}"), typeAndKind[0]);
        }
        assertEquals(Map.of(LIVE_SESSION, Set.of("s1")), address("/booking/v1/s1/status", Map.of(), Map.of("sessionId", "s1")).records());
        assertEquals(Map.of(LIVE_SCHEDULE, Set.of("d1")), body("/booking/v1/reschedule", RescheduleBookingRequest.class,
                "{\"schedule_id\":\"d1\"}"));
        assertEquals(Map.of(LIVE_SESSION, Set.of("s1"), LIVE_SCHEDULE, Set.of("d1")), body("/booking/v1/cancel",
                CancelBookingRequest.class, "{\"session_id\":\"s1\",\"schedule_id\":\"d1\"}"));
        assertEquals(Map.of(LIVE_SCHEDULE, Set.of("d1")), body("/live-sessions/v1/reschedule-date",
                RescheduleClassRequestDTO.class, "{\"schedule_id\":\"d1\"}"));
    }

    @Test
    @DisplayName("who may see what of a sub-organisation, and what may be used without a connection: said by a second field")
    void accessAndOfflineRules() throws Exception {
        Map<String, InstituteRecord> kinds = Map.of("PACKAGE_SESSION", BATCH, "PackageSession", BATCH, "PACKAGE", COURSE,
                "ENROLL_INVITE", ENROLL_INVITE);
        for (Map.Entry<String, InstituteRecord> kind : kinds.entrySet()) {
            assertEquals(Map.of(kind.getValue(), Set.of("x"), SUB_ORGANISATION, Set.of("o1")), body("/institute/v1/faculty/user-access",
                    AddUserAccessDTO.class, "{\"user_id\":\"u1\",\"type_id\":\"t1\",\"linkage_type\":\"SUB_ORG\",\"suborg_id\":\"o1\","
                            + "\"access_type\":\"" + kind.getKey() + "\",\"access_id\":\"x\"}"), kind.getKey());
        }
        assertEquals(Map.of(CHAPTER, Set.of("c1"), BATCH, Set.of("b1")), body("/admin/offline/v1/rules", OfflineRuleUpsertDTO.class,
                "{\"source_type\":\"CHAPTER\",\"source_id\":\"c1\",\"package_session_id\":\"b1\",\"allow\":true}"));
    }

    @Test
    @DisplayName("a line on the timeline of a learner or of a lead")
    void theTimeline() throws Exception {
        assertEquals(Map.of(PERSON, Set.of("u1", "u2")), body("/timeline/v1/event", TimelineEventRequestDTO.class,
                "{\"type\":\"STUDENT\",\"type_id\":\"u1\",\"student_user_id\":\"u2\"}"));
        assertEquals(Map.of(LEAD, Set.of("r1")), body("/timeline/v1/event", TimelineEventRequestDTO.class,
                "{\"type\":\"AUDIENCE_RESPONSE\",\"type_id\":\"r1\"}"));
        assertEquals(Map.of(LEAD, Set.of("r1")), address("/timeline/v1/events", Map.of("type", of("LEAD"), "typeId", of("r1")), Map.of()).records());
        assertEquals(Map.of(PERSON, Set.of("u1"), LEAD, Set.of("r1", "r2")),
                address("/timeline/v1/student/u1/all", Map.of("typeIds", of("r1,r2")), Map.of("studentUserId", "u1")).records());
        assertEquals(Map.of(TIMELINE_EVENT, Set.of("e1")), address("/timeline/v1/event/e1/pin", Map.of(), Map.of("eventId", "e1")).records());
        assertEquals(Map.of(PERSON, Set.of("u1", "u2")), ids.inBody("/timeline/v1/student/journey-batch", List.of("u1", "u2")).records());
        assertEquals(Map.of(LEAD, Set.of("r1")), ids.inBody("/v1/lead-followup/history-batch", List.of("r1")).records());
    }

    @Test
    @DisplayName("templates, numbers, purchases and what is synchronised, each by the name its screen uses")
    void otherScreens() throws Exception {
        assertEquals(Map.of(MESSAGE_TEMPLATE, Set.of("t1")), address("/institute/template/v1/t1", Map.of(), Map.of("id", "t1")).records());
        assertEquals(Map.of(MESSAGE_TEMPLATE, Set.of("t1")), body("/institute/template/v1/update", TemplateUpdateRequest.class,
                "{\"id\":\"t1\",\"name\":\"Welcome\"}"));
        assertEquals(Map.of(MESSAGE_TEMPLATE, Set.of("t1")), address("/learner-credentials/v1/send", Map.of("templateId", of("t1")), Map.of()).records());
        assertEquals(Map.of(), address("/v1/workflow/templates/apply", Map.of("templateId", of("t1")), Map.of()).records());
        assertEquals(Map.of(PHONE_NUMBER, Set.of("n1"), INSTITUTE, Set.of("a")), body("/v1/telephony/numbers",
                TelephonyProviderNumberDTO.class, "{\"id\":\"n1\",\"instituteId\":\"a\",\"inboundIvrMenuId\":\"m1\"}"));
        assertEquals(Map.of(INVOICE, Set.of("i1"), USER_PLAN, Set.of("p1"), PAYMENT_PLAN, Set.of("p2"), PAYMENT_ACCOUNT, Set.of("g1")),
                address("/v1/x", Map.of("invoiceId", of("i1"), "userPlanId", of("p1"), "planId", of("p2"),
                        "institutePaymentGatewayMappingId", of("g1")), Map.of()).records());
        assertEquals(Map.of(LEARNER_ROW, Set.of("r1")), address("/common/field-mapping/sync/to-custom",
                Map.of("entityType", of("STUDENT"), "entityId", of("r1")), Map.of()).records());
        assertEquals(Map.of(), address("/common/field-mapping/sync/to-custom",
                Map.of("entityType", of("OTHER"), "entityId", of("r1")), Map.of()).records());
        // The same word on another route is another thing, or nobody's.
        assertEquals(Map.of(PERSON, Set.of("u1")), address("/admin/offline/v1/devices", Map.of("userId", of("u1")), Map.of()).records());
        assertEquals(Map.of(), address("/institute/v1/faculty/x", Map.of("userId", of("u1")), Map.of()).records());
    }

    @Test
    @DisplayName("a form field repeats the class it was read for; that id is not looked at")
    void notRead() {
        InstituteCustomFieldDTO field = new InstituteCustomFieldDTO();
        field.setId("k1");
        vacademy.io.admin_core_service.features.common.dto.CustomFieldDTO of =
                new vacademy.io.admin_core_service.features.common.dto.CustomFieldDTO();
        of.setSessionId("s1");
        of.setLiveSessionId("s2");
        field.setCustomField(of);
        assertEquals(Map.of(INSTITUTE_FIELD, Set.of("k1")), ids.inBody("/common/custom-fields/feature-fields", List.of(field)).records());
    }

    @Test
    @DisplayName("a form field's own id, a group of courses and the institute named in a body")
    void fieldsGroupsAndInstitutes() throws Exception {
        assertEquals(Map.of(FORM_FIELD, Set.of("y"), INSTITUTE, Set.of("b")), body("/common/custom-fields/create",
                InstituteCustomFieldDTO.class, "{\"institute_id\":\"b\",\"custom_field\":{\"id\":\"y\"}}"));
        assertEquals(Map.of(FORM_FIELD, Set.of("y", "z")), address("/common/custom-fields/x",
                Map.of("customFieldId", of("y"), "commaSeparatedFieldsIds", of("y,z")), Map.of()).records());
        assertEquals(Map.of(INSTITUTE, Set.of("a", "b")),
                address("/course/v1/add-course/a", Map.of("instituteId", of("b")), Map.of("instituteId", "a")).records());
        AddNewSessionDTO session = new AddNewSessionDTO();
        AddGroupDTO group = new AddGroupDTO();
        group.setId("g1");
        AddLevelWithSessionDTO level = new AddLevelWithSessionDTO();
        level.setGroup(group);
        session.setLevels(List.of(level));
        assertEquals(Map.of(COURSE_GROUP, Set.of("g1")), ids.inBody("/sessions/v1/add", session).records());
    }

    @Test
    @DisplayName("what parentId names depends on the class that carries it")
    void parents() {
        SlideDTO slide = new SlideDTO();
        slide.setId("s1");
        slide.setParentId("s0");
        assertEquals(Map.of(SLIDE, Set.of("s1", "s0")), ids.inBody("/slide/v1/add-update-document-slide", slide).records());
        for (Object batch : List.of(new BulkCourseBatchDTO(), new AddLevelWithCourseDTO(), new AddLevelWithSessionDTO())) {
            org.springframework.beans.BeanWrapper written = new org.springframework.beans.BeanWrapperImpl(batch);
            written.setPropertyValue("parentId", "b0");
            assertEquals(Map.of(BATCH, Set.of("b0")), ids.inBody("/course/v1/x", batch).records(), batch.getClass().getSimpleName());
        }
        assertEquals(Map.of(), address("/course-discussion/v1/x", Map.of("parentId", of("p1")), Map.of()).records());
    }

    @Test
    @DisplayName("a list written ids[]=a is read as ids, as the handler reads it; the plain name comes first")
    void listsInTheAddress() {
        assertEquals(Map.of(CHAPTER, Set.of("c1", "c2"), BATCH, Set.of("b1")),
                address("/chapter/v1/update-chapter", Map.of("chapterId[]", of("c1", "c2"), "packageSessionId[]", of("b1")), Map.of()).records());
        assertEquals(Map.of(CHAPTER, Set.of("c1")),
                address("/chapter/v1/update-chapter", Map.of("chapterId", of("c1"), "chapterId[]", of("c2")), Map.of()).records());
        assertEquals(Map.of(BATCH, Set.of("b1")), address("/v1/payment-option/x",
                Map.of("source[]", of("PACKAGE_SESSION"), "sourceId[]", of("b1")), Map.of()).records());
    }

    @Test
    @DisplayName("an id with a control character is not looked up, and the request counts as one not read to its end")
    void idsTheDatabaseDoesNotTake() {
        OwnRecordIds.Found found = address("/chapter/v1/update-chapter", Map.of("chapterId", of("c\u00001"), "moduleId", of("m1")), Map.of());
        assertFalse(found.complete());
        assertEquals(Map.of(MODULE, Set.of("m1")), found.records());
        // One before or after the id is taken off like a space, and the id is looked up.
        OwnRecordIds.Found around = address("/chapter/v1/update-chapter", Map.of("chapterId", of("\u0000c1\n")), Map.of());
        assertTrue(around.complete());
        assertEquals(Map.of(CHAPTER, Set.of("c1")), around.records());
    }

    /** A part of a body that cannot be read. */
    public static class Unreadable {
        public String getChapterId() {
            throw new IllegalStateException("unreadable");
        }

        public String getModuleId() {
            return "m1";
        }
    }

    @Test
    @DisplayName("a part of a body that cannot be read is said to be missing, and the rest is read")
    void unreadableParts() {
        OwnRecordIds.Found found = ids.inBody("/course/v1/x", Map.of("part", new Unreadable()));
        assertFalse(found.complete());
        assertEquals(Map.of(MODULE, Set.of("m1")), found.records());
    }

    @Test
    @DisplayName("every name with the kind of record it stands for")
    void everyName() {
        Map<InstituteRecord, String> names = new java.util.EnumMap<>(InstituteRecord.class);
        names.put(INSTITUTE, "instituteId");
        names.put(COURSE, "courseId originalCourseId packageId");
        names.put(BATCH, "applicablePackageSessionIds batchId childPackageSessionIds commaSeparatedHiddenPackageSessionIds "
                + "commaSeparatedPackageSessionIds commaSeparatedVisiblePackageSessionIds currentPackageSessionId "
                + "deletedPackageSessionIds destinationPackageSessionId existingPackageSessionId "
                + "fromPackageSessionId newPackageSessionId "
                + "oldPackageSessionId packageSessionId packageSessionIds parentPackageSessionId sourcePackageSessionId "
                + "targetPackageSessionIds toPackageSessionId");
        names.put(LEVEL, "levelId");
        names.put(SESSION, "sessionId");
        names.put(SUBJECT, "newSubjectId oldSubjectId subjectId subjectIds");
        names.put(MODULE, "moduleId newModuleId oldModuleId");
        names.put(CHAPTER, "chapterId newChapterId oldChapterId");
        names.put(SLIDE, "slideId slideIds");
        names.put(SLIDE_CONTENT, "questionSlideId quizSlideId");
        names.put(PAYMENT_OPTION, "paymentOptionId");
        names.put(PAYMENT_PLAN, "paymentPlanId planId pricePlanId");
        names.put(REGIONAL_PRICE, "regionalPriceId");
        names.put(INSTALMENT_PLAN, "complexPaymentOptionId cpoId");
        names.put(ENROLL_INVITE, "applicableEnrollInviteIds enrollInviteId");
        names.put(INVITE_OFFER, "oldPackageSessionPaymentOptionId psInvitePaymentOptionId");
        names.put(PRODUCT_PAGE, "coursePageId productPageId");
        names.put(COUPON_CODE, "couponCodeId");
        names.put(LIVE_SESSION, "liveSessionId");
        names.put(LIVE_SCHEDULE, "deletedScheduleIds joinScheduleId scheduleId");
        names.put(CLASS_REMINDER, "deletedNotificationActionIds");
        names.put(ENQUIRY, "enquiryIds");
        names.put(LEAD_LIST, "audienceId audienceIds");
        names.put(FORM_FIELD, "commaSeparatedFieldsIds customFieldId deletedFieldIds fieldId removedFieldIds");
        names.put(LEAD, "audienceResponseId responseId responseIds");
        names.put(COUNSELOR_POOL, "poolId poolIds");
        names.put(WORKFLOW, "workflowId workflowIds");
        names.put(FIELD_MAPPING, "mappingId");
        names.put(SLIDE_ANSWER, "trackedId");
        names.put(PERSON, "studentUserId");
        names.put(INVOICE, "editingInvoiceId invoiceId");
        names.put(USER_PLAN, "resultUserPlanId userPlanId");
        names.put(PAYMENT_ACCOUNT, "institutePaymentGatewayMappingId paymentGatewayMappingId");
        names.put(SUB_ORGANISATION, "subOrgId suborgId");
        Map<InstituteRecord, String> found = new java.util.EnumMap<>(InstituteRecord.class);
        OwnRecordIds.NAMES.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(name -> found.merge(name.getValue(), name.getKey(), (a, b) -> a + " " + b));
        assertEquals(names, found);
    }

    @Test
    @DisplayName("a body that is a bare list is known by its route")
    void lists() {
        assertEquals(Map.of(CHAPTER, Set.of("c1", "c2")), ids.inBody("/chapter/v1/delete-chapters", List.of("c1", "c2")).records());
        assertEquals(Map.of(BATCH, Set.of("b1")), ids.inBody("/catalouge-batch/v1/delete-batches", of("b1")).records());
        assertEquals(Map.of(), ids.inBody("/course/v1/delete-courses", List.of("c1")).records(), "asked for in CourseService");
    }

    @Test
    @DisplayName("a body without a class of its own is read by its names, written either way")
    void maps() throws Exception {
        assertEquals(Map.of(BATCH, Set.of("b1", "b2"), CHAPTER, Set.of("c1")), ids.inBody("/course/v1/x",
                Map.of("package_session_ids", List.of("b1", "b2"), "deeper", Map.of("chapterId", "c1"))).records());
        assertEquals(Map.of(BATCH, Set.of("b1"), CHAPTER, Set.of("c1")), ids.inBody("/course/v1/x",
                json.readTree("{\"package_session_ids\":[\"b1\"],\"list\":[{\"chapter_id\":\"c1\"}]}")).records());
        assertEquals("packageSessionIds", OwnRecordIds.withoutUnderscores("package_session_ids"));
    }

    @Test
    @DisplayName("an enquiry's id is compared in one form, however it is written")
    void enquiries() {
        LinkCounselorDTO link = new LinkCounselorDTO();
        link.setSourceType("ENQUIRY");
        link.setSourceId("4F0A0000-0000-4000-8000-00000000000A");
        assertEquals(Map.of(ENQUIRY, Set.of("4f0a0000-0000-4000-8000-00000000000a")), ids.inBody("/enquiry/link-counselor", link).records());
    }

    @Test
    @DisplayName("a level or session every institute uses is left out, unless the request is about that row")
    void sharedRows() {
        assertEquals(Set.of("DEFAULT"), address("/level/v1/update-level/DEFAULT", Map.of(), Map.of("levelId", "DEFAULT")).sharedRows());
        assertEquals(Set.of("DEFAULT"), address("/subject/v1/update-subject", Map.of("subjectId", of("DEFAULT")), Map.of()).sharedRows());
        assertEquals(Set.of("DEFAULT"), ids.inBody("/subject/v1/delete-subject", List.of("DEFAULT", "s1")).sharedRows());
        // SessionService and LevelService leave the shared row itself alone on these.
        for (String id : List.of("DEFAULT", "INVITED")) {
            OwnRecordIds.Found edit = address("/sessions/v1/edit", Map.of("sessionId", of(id)), Map.of());
            assertEquals(Set.of(), edit.sharedRows());
            assertEquals(Map.of(), edit.records());
        }
        // An id that is shared as a level says nothing about a record of another kind.
        assertEquals(Map.of(COURSE, Set.of("DEFAULT"), CHAPTER, Set.of("INVITED"), SUBJECT, Set.of("INVITED")),
                address("/chapter/v1/update-chapter", Map.of("packageId", of("DEFAULT"), "chapterId", of("INVITED"),
                        "subjectId", of("INVITED")), Map.of()).records());
        OwnRecordIds.Found other = address("/level/v1/add-level", Map.of("sessionId", of("DEFAULT"), "packageId", of("c1")), Map.of());
        assertEquals(Set.of(), other.sharedRows());
        assertEquals(Map.of(COURSE, Set.of("c1")), other.records());
    }

    @Test
    @DisplayName("a body too large or too deep to be read says so, and a circle ends")
    void limits() {
        List<Object> many = new ArrayList<>();
        for (int i = 0; i <= OwnRecordIds.MAX_OBJECTS; i++) {
            many.add(new HashMap<>());
        }
        assertFalse(ids.inBody("/course/v1/x", many).complete());

        Object deep = Map.of("chapterId", "c1");
        for (int i = 0; i < 40; i++) {
            deep = Map.of("part", deep);
        }
        assertFalse(ids.inBody("/course/v1/x", deep).complete());

        Map<String, Object> circle = new HashMap<>();
        circle.put("self", circle);
        circle.put("chapterId", "c1");
        OwnRecordIds.Found found = ids.inBody("/course/v1/x", circle);
        assertTrue(found.complete());
        assertEquals(Map.of(CHAPTER, Set.of("c1")), found.records());
        assertEquals(Map.of(), ids.inBody("/course/v1/x", null).records());
    }
}
