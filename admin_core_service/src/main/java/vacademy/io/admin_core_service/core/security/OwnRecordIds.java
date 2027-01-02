package vacademy.io.admin_core_service.core.security;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.BeanUtils;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.chapter.dto.ChapterDTO;
import vacademy.io.admin_core_service.features.common.dto.CustomFieldDTO;
import vacademy.io.admin_core_service.features.common.dto.InstituteCustomFieldDTO;
import vacademy.io.admin_core_service.features.common.dto.SystemFieldCustomFieldMappingDTO;
import vacademy.io.admin_core_service.features.course.dto.AddCourseDTO;
import vacademy.io.admin_core_service.features.course.dto.bulk.BulkCourseBatchDTO;
import vacademy.io.admin_core_service.features.course_settings.dto.DripConditionItemDTO;
import vacademy.io.admin_core_service.features.enquiry.dto.LinkCounselorDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.PackageSessionToPaymentOptionDTO;
import vacademy.io.admin_core_service.features.faculty.dto.AddUserAccessDTO;
import vacademy.io.admin_core_service.features.group.dto.AddGroupDTO;
import vacademy.io.admin_core_service.features.institute.dto.template.TemplateUpdateRequest;
import vacademy.io.admin_core_service.features.learner_offline.dto.OfflineRuleUpsertDTO;
import vacademy.io.admin_core_service.features.level.dto.AddLevelWithCourseDTO;
import vacademy.io.admin_core_service.features.level.dto.AddLevelWithSessionDTO;
import vacademy.io.admin_core_service.features.level.service.LevelService;
import vacademy.io.admin_core_service.features.live_session.dto.DeleteLiveSessionRequest;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep2RequestDTO;
import vacademy.io.admin_core_service.features.module.dto.ModuleDTO;
import vacademy.io.admin_core_service.features.session.dto.AddNewSessionDTO;
import vacademy.io.admin_core_service.features.slide.dto.AddAudioSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AddDocumentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AddScormSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AddVideoSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AssessmentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AssignmentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AudioSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.DocumentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.HtmlVideoSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.QuestionSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.QuizSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.ScormSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.VideoSlideDTO;
import vacademy.io.admin_core_service.features.system_files.dto.AccessDTO;
import vacademy.io.admin_core_service.features.telephony.controller.dto.TelephonyProviderNumberDTO;
import vacademy.io.admin_core_service.features.timeline.dto.TimelineEventRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentOptionDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentPlanDTO;
import vacademy.io.common.institute.dto.LevelDTO;
import vacademy.io.common.institute.dto.PackageDTO;
import vacademy.io.common.institute.dto.SubjectDTO;

import java.beans.PropertyDescriptor;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static java.util.Map.entry;
import static vacademy.io.admin_core_service.core.security.InstituteRecord.*;

/**
 * The ids of an institute's records in one request, each with the kind of record it names.
 *
 * <p>An id is known by the name it is given ({@link #NAMES}), in the address and anywhere in the
 * body. What is only called {@code id} is known by the class that carries it ({@link #CLASSES}). Some
 * ids say in a second field what they name ({@link #PAIRS}), and a body that is a bare list is known
 * by its route ({@link #LISTS}).
 *
 * <p>Not looked at: the questions, answers and texts inside a slide, files and people, and ids whose
 * own route asks for them together with the institute. The route test lists each with its reason.
 */
final class OwnRecordIds {

    static final Map<String, InstituteRecord> NAMES = Map.ofEntries(
            entry("instituteId", INSTITUTE),
            entry("courseId", COURSE), entry("packageId", COURSE), entry("originalCourseId", COURSE),
            entry("packageSessionId", BATCH), entry("packageSessionIds", BATCH),
            entry("commaSeparatedPackageSessionIds", BATCH), entry("commaSeparatedHiddenPackageSessionIds", BATCH),
            entry("commaSeparatedVisiblePackageSessionIds", BATCH), entry("existingPackageSessionId", BATCH),
            entry("newPackageSessionId", BATCH), entry("oldPackageSessionId", BATCH),
            entry("fromPackageSessionId", BATCH), entry("toPackageSessionId", BATCH),
            entry("sourcePackageSessionId", BATCH), entry("targetPackageSessionIds", BATCH),
            entry("parentPackageSessionId", BATCH), entry("childPackageSessionIds", BATCH),
            entry("deletedPackageSessionIds", BATCH), entry("batchId", BATCH),
            entry("destinationPackageSessionId", BATCH), entry("currentPackageSessionId", BATCH),
            entry("applicablePackageSessionIds", BATCH),
            entry("levelId", LEVEL), entry("sessionId", SESSION),
            entry("subjectId", SUBJECT), entry("oldSubjectId", SUBJECT), entry("newSubjectId", SUBJECT),
            entry("subjectIds", SUBJECT),
            entry("moduleId", MODULE), entry("oldModuleId", MODULE), entry("newModuleId", MODULE),
            entry("chapterId", CHAPTER), entry("oldChapterId", CHAPTER), entry("newChapterId", CHAPTER),
            entry("slideId", SLIDE), entry("slideIds", SLIDE),
            entry("questionSlideId", SLIDE_CONTENT), entry("quizSlideId", SLIDE_CONTENT),
            entry("paymentOptionId", PAYMENT_OPTION), entry("paymentPlanId", PAYMENT_PLAN),
            entry("regionalPriceId", REGIONAL_PRICE), entry("complexPaymentOptionId", INSTALMENT_PLAN),
            entry("cpoId", INSTALMENT_PLAN), entry("enrollInviteId", ENROLL_INVITE),
            entry("applicableEnrollInviteIds", ENROLL_INVITE),
            entry("planId", PAYMENT_PLAN), entry("pricePlanId", PAYMENT_PLAN),
            entry("userPlanId", USER_PLAN), entry("resultUserPlanId", USER_PLAN),
            entry("invoiceId", INVOICE), entry("editingInvoiceId", INVOICE),
            entry("institutePaymentGatewayMappingId", PAYMENT_ACCOUNT), entry("paymentGatewayMappingId", PAYMENT_ACCOUNT),
            entry("subOrgId", SUB_ORGANISATION), entry("suborgId", SUB_ORGANISATION),
            entry("psInvitePaymentOptionId", INVITE_OFFER), entry("oldPackageSessionPaymentOptionId", INVITE_OFFER),
            entry("productPageId", PRODUCT_PAGE), entry("coursePageId", PRODUCT_PAGE),
            entry("couponCodeId", COUPON_CODE), entry("liveSessionId", LIVE_SESSION),
            entry("scheduleId", LIVE_SCHEDULE), entry("deletedScheduleIds", LIVE_SCHEDULE),
            entry("joinScheduleId", LIVE_SCHEDULE),
            entry("deletedNotificationActionIds", CLASS_REMINDER),
            entry("enquiryIds", ENQUIRY), entry("audienceIds", LEAD_LIST), entry("audienceId", LEAD_LIST),
            entry("customFieldId", FORM_FIELD), entry("fieldId", FORM_FIELD), entry("commaSeparatedFieldsIds", FORM_FIELD),
            entry("deletedFieldIds", FORM_FIELD), entry("removedFieldIds", FORM_FIELD),
            entry("responseId", LEAD), entry("responseIds", LEAD), entry("audienceResponseId", LEAD),
            entry("poolId", COUNSELOR_POOL), entry("poolIds", COUNSELOR_POOL),
            entry("workflowId", WORKFLOW), entry("workflowIds", WORKFLOW),
            entry("mappingId", FIELD_MAPPING), entry("trackedId", SLIDE_ANSWER), entry("studentUserId", PERSON));

    static final Map<Class<?>, InstituteRecord> CLASSES = Map.ofEntries(
            entry(AddCourseDTO.class, COURSE), entry(PackageDTO.class, COURSE),
            entry(LevelDTO.class, LEVEL), entry(AddLevelWithCourseDTO.class, LEVEL), entry(AddLevelWithSessionDTO.class, LEVEL),
            entry(AddNewSessionDTO.class, SESSION),
            entry(SubjectDTO.class, SUBJECT), entry(ModuleDTO.class, MODULE), entry(ChapterDTO.class, CHAPTER),
            entry(SlideDTO.class, SLIDE), entry(AddVideoSlideDTO.class, SLIDE), entry(AddDocumentSlideDTO.class, SLIDE),
            entry(AddAudioSlideDTO.class, SLIDE), entry(AddScormSlideDTO.class, SLIDE),
            entry(VideoSlideDTO.class, SLIDE_CONTENT), entry(DocumentSlideDTO.class, SLIDE_CONTENT),
            entry(QuestionSlideDTO.class, SLIDE_CONTENT), entry(AssignmentSlideDTO.class, SLIDE_CONTENT),
            entry(QuizSlideDTO.class, SLIDE_CONTENT), entry(AudioSlideDTO.class, SLIDE_CONTENT),
            entry(HtmlVideoSlideDTO.class, SLIDE_CONTENT), entry(ScormSlideDTO.class, SLIDE_CONTENT),
            entry(AssessmentSlideDTO.class, SLIDE_CONTENT),
            entry(PaymentOptionDTO.class, PAYMENT_OPTION), entry(PaymentPlanDTO.class, PAYMENT_PLAN),
            entry(EnrollInviteDTO.class, ENROLL_INVITE), entry(PackageSessionToPaymentOptionDTO.class, INVITE_OFFER),
            entry(InstituteCustomFieldDTO.class, INSTITUTE_FIELD), entry(CustomFieldDTO.class, FORM_FIELD),
            entry(LiveSessionStep1RequestDTO.ScheduleDTO.class, LIVE_SCHEDULE),
            entry(LiveSessionStep2RequestDTO.NotificationActionDTO.class, CLASS_REMINDER),
            entry(LiveSessionStep2RequestDTO.CustomFieldDTO.class, FORM_FIELD),
            entry(AddGroupDTO.class, COURSE_GROUP),
            entry(TemplateUpdateRequest.class, MESSAGE_TEMPLATE), entry(TelephonyProviderNumberDTO.class, PHONE_NUMBER),
            entry(SystemFieldCustomFieldMappingDTO.class, FIELD_MAPPING));

    /** What {@code parentId} names in the classes where it is stored as it was sent. */
    static final Map<Class<?>, InstituteRecord> PARENTS = Map.of(
            SlideDTO.class, SLIDE, BulkCourseBatchDTO.class, BATCH,
            AddLevelWithCourseDTO.class, BATCH, AddLevelWithSessionDTO.class, BATCH);

    /** A field that says what the id in another field names. */
    record Pair(String type, String id, Map<String, InstituteRecord> kinds) {
    }

    private static final Pair PRICE_OF = new Pair("source", "sourceId",
            Map.of("INSTITUTE", INSTITUTE, "PACKAGE_SESSION", BATCH, "LIVE_SESSION", LIVE_SESSION));
    private static final Pair FIELD_OF = new Pair("type", "typeId",
            Map.of("ENROLL_INVITE", ENROLL_INVITE, "SESSION", LIVE_SESSION, "AUDIENCE_FORM", LEAD_LIST));

    private static final Pair EVENT_OF = new Pair("type", "typeId",
            Map.of("AUDIENCE_RESPONSE", LEAD, "LEAD", LEAD, "USER_LEAD_PROFILE", LEAD_PROFILE, "STUDENT", PERSON));

    static final Map<Class<?>, Pair> PAIRS = Map.of(
            PaymentOptionDTO.class, PRICE_OF, TimelineEventRequestDTO.class, EVENT_OF,
            InstituteCustomFieldDTO.class, FIELD_OF,
            DripConditionItemDTO.class, new Pair("level", "levelId", Map.of("PACKAGE", COURSE, "CHAPTER", CHAPTER, "SLIDE", SLIDE)),
            AccessDTO.class, new Pair("level", "levelId", Map.of("BATCH", BATCH)),
            DeleteLiveSessionRequest.class, new Pair("type", "ids", Map.of("SESSION", LIVE_SESSION, "SCHEDULE", LIVE_SCHEDULE)),
            LinkCounselorDTO.class, new Pair("sourceType", "sourceId", Map.of("ENQUIRY", ENQUIRY)),
            AddUserAccessDTO.class, new Pair("accessType", "accessId", Map.of("PACKAGE_SESSION", BATCH, "PACKAGESESSION", BATCH,
                    "PACKAGE", COURSE, "ENROLL_INVITE", ENROLL_INVITE)),
            OfflineRuleUpsertDTO.class, new Pair("sourceType", "sourceId", Map.of("PACKAGE", COURSE, "PACKAGE_SESSION", BATCH,
                    "SUBJECT", SUBJECT, "MODULE", MODULE, "CHAPTER", CHAPTER, "SLIDE", SLIDE)));

    static final Map<String, Pair> PAIRS_IN_ADDRESS = Map.of(
            "/v1/payment-option/**", PRICE_OF, "/common/custom-fields/**", FIELD_OF, "/timeline/v1/**", EVENT_OF,
            "/common/field-mapping/sync/**", new Pair("entityType", "entityId", Map.of("STUDENT", LEARNER_ROW)));

    /** Fields that repeat what the row says, or that their own route looks up, and are not read. */
    static final Map<Class<?>, Set<String>> NOT_READ = Map.of(CustomFieldDTO.class, Set.of("sessionId", "liveSessionId"),
            EnrollInviteDTO.class, Set.of("subOrgId"));

    static final Map<String, InstituteRecord> LISTS = Map.ofEntries(
            entry("/chapter/v1/delete-chapters", CHAPTER), entry("/subject/v1/delete-module", MODULE),
            entry("/subject/v1/delete-subject", SUBJECT), entry("/catalouge-batch/v1/delete-batches", BATCH),
            entry("/v1/enroll-invite/enroll-invites", ENROLL_INVITE),
            entry("/common/custom-fields/delete-multiple-mapping", INSTITUTE_FIELD),
            entry("/common/custom-fields/mappings", INSTITUTE_FIELD),
            entry("/institute/learner-batch/v1/approve-learner-request", BATCH),
            entry("/timeline/v1/student/journey-batch", PERSON), entry("/timeline/v1/student/latest-notes-batch", PERSON),
            entry("/v1/lead-followup/history-batch", LEAD));

    /** Route -> name and kind of an id that means this only there. */
    static final Map<String, Map.Entry<String, InstituteRecord>> ROUTES = Map.ofEntries(
            entry("/booking/v1/types/{id}", entry("id", BOOKING_TYPE)),
            entry("/slide/assessment-slide/linked-slides", entry("assessmentId", ASSESSMENT_IN_SLIDES)),
            entry("/institute/template/v1/{id}", entry("id", MESSAGE_TEMPLATE)),
            entry("/instructor-copilot/v1/{id}", entry("id", LESSON_NOTES)),
            entry("/instructor-copilot/v1/retry-generate/{id}", entry("id", LESSON_NOTES)),
            entry("/v1/telephony/numbers/{id}", entry("id", PHONE_NUMBER)),
            entry("/v1/telephony/numbers/{id}/attach", entry("id", PHONE_NUMBER)),
            entry("/admin/offline/v1/devices/{id}/revoke", entry("id", OFFLINE_DEVICE)),
            entry("/admin/offline/v1/discrepancies/{id}/review", entry("id", OFFLINE_DIFFERENCE)),
            entry("/admin/offline/v1/devices", entry("userId", PERSON)),
            entry("/timeline/v1/event/{eventId}/pin", entry("eventId", TIMELINE_EVENT)),
            entry("/timeline/v1/student/{studentUserId}/all", entry("typeIds", LEAD)),
            entry("/learner-credentials/v1/**", entry("templateId", MESSAGE_TEMPLATE)),
            entry("/learner-password-reset/v1/**", entry("templateId", MESSAGE_TEMPLATE)),
            entry("/youtube/uploads/{jobId}/retry", entry("jobId", VIDEO_UPLOAD)),
            entry("/lms-report-setting/learner/update", entry("userId", PERSON)),
            entry("/lms-report-setting/learner-setting", entry("userId", PERSON)));

    /**
     * Rows every institute uses: named in most requests and not looked up. The routes in
     * {@link #CHANGES_THE_ROW} are the ones that would change such a row; everywhere else the services
     * leave it as it is.
     */
    static final Map<InstituteRecord, Set<String>> SHARED = Map.of(
            LEVEL, LevelService.SHARED_IDS, SESSION, LevelService.SHARED_IDS, SUBJECT, Set.of("DEFAULT"));
    private static final Map<String, InstituteRecord> CHANGES_THE_ROW = Map.of(
            "/level/v1/update-level/**", LEVEL, "/subject/v1/update-subject", SUBJECT, "/subject/v1/delete-subject", SUBJECT);

    static final int MAX_OBJECTS = 50_000;
    private static final int MAX_DEPTH = 25;

    /** The ids by kind, the shared rows the request would change, and whether all of it was read. */
    record Found(Map<InstituteRecord, Set<String>> records, Set<String> sharedRows, boolean complete) {
    }

    private record Named(InstituteRecord kind, String name, Method read) {
    }

    /** What to read of a class: its ids, the pair it has, and the parts that may hold more. */
    private record Plan(List<Named> ids, Pair pair, Method pairType, Method pairId, List<Method> parts) {
    }

    private final AntPathMatcher paths;
    private final Map<Class<?>, Plan> plans = new ConcurrentHashMap<>();

    OwnRecordIds(AntPathMatcher paths) {
        this.paths = paths;
    }

    Found inAddress(String path, Map<String, String[]> sent, Map<?, ?> variables) {
        Reader reader = new Reader(path);
        // A list may be written ids[]=a; the handler is given it as ids.
        Map<String, String[]> parameters = new LinkedHashMap<>(sent);
        sent.forEach((name, values) -> {
            if (name.endsWith("[]")) {
                parameters.putIfAbsent(name.substring(0, name.length() - 2), values);
            }
        });
        parameters.forEach((name, values) -> reader.named(name, Arrays.asList(values)));
        variables.forEach((name, value) -> reader.named(String.valueOf(name), value));
        PAIRS_IN_ADDRESS.forEach((area, pair) -> {
            if (paths.match(area, path) && parameters.containsKey(pair.type())) {
                reader.pair(pair, parameters.get(pair.type())[0], Arrays.asList(parameters.getOrDefault(pair.id(), new String[0])));
            }
        });
        return reader.found();
    }

    Found inBody(String path, Object body) {
        Reader reader = new Reader(path);
        InstituteRecord ofList = LISTS.entrySet().stream().filter(list -> paths.match(list.getKey(), path))
                .map(Map.Entry::getValue).findFirst().orElse(null);
        if (ofList != null) {
            reader.add(ofList, body);
        } else {
            reader.read(body, 0);
        }
        return reader.found();
    }

    private InstituteRecord kindOf(String path, String name) {
        if ("sessionId".equals(name) && (path.startsWith("/live-sessions/") || path.startsWith("/booking/"))) {
            return LIVE_SESSION;
        }
        // The id of a presentation, or of a conversation with the assistant.
        if ("sessionId".equals(name) && (path.startsWith("/live-presenter/") || path.startsWith("/v1/agent/"))) {
            return null;
        }
        return NAMES.get(name);
    }

    private final class Reader {

        private final String path;
        private final InstituteRecord changed;
        private final Map<InstituteRecord, Set<String>> records = new EnumMap<>(InstituteRecord.class);
        private final Set<String> sharedRows = new LinkedHashSet<>();
        private final Map<Object, Boolean> seen = new IdentityHashMap<>();
        private boolean complete = true;

        private Reader(String path) {
            this.path = path;
            this.changed = CHANGES_THE_ROW.entrySet().stream().filter(route -> paths.match(route.getKey(), path))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
        }

        private Found found() {
            return new Found(records, sharedRows, complete);
        }

        private void named(String name, Object value) {
            ROUTES.forEach((route, id) -> {
                if (id.getKey().equals(name) && paths.match(route, path)) {
                    add(id.getValue(), value);
                }
            });
            add(kindOf(path, name), value);
        }

        private void pair(Pair pair, Object type, Object id) {
            add(type == null ? null : pair.kinds().get(type.toString().trim().toUpperCase(Locale.ROOT)), id);
        }

        /** One id, several in a list, or several in one text with commas between them. */
        private void add(InstituteRecord kind, Object value) {
            if (kind == null || value == null) {
                return;
            }
            if (value instanceof Collection<?> several) {
                several.forEach(one -> add(kind, one));
            } else if (value instanceof Object[] several) {
                Arrays.asList(several).forEach(one -> add(kind, one));
            } else if (value instanceof JsonNode node && node.isArray()) {
                node.forEach(one -> add(kind, one));
            } else {
                String text = value instanceof JsonNode node ? node.asText() : value.toString();
                for (String id : StringUtils.commaDelimitedListToStringArray(text)) {
                    String one = kind == ENQUIRY ? sameForm(id.trim()) : id.trim();
                    if (one.chars().anyMatch(Character::isISOControl)) {
                        // The database takes no such text, and then answers for none of the ids asked with it.
                        complete = false;
                    } else if (SHARED.getOrDefault(kind, Set.of()).contains(one)) {
                        if (kind == changed) {
                            sharedRows.add(one);
                        }
                    } else if (!one.isEmpty()) {
                        records.computeIfAbsent(kind, k -> new LinkedHashSet<>()).add(one);
                    }
                }
            }
        }

        private void read(Object value, int depth) {
            if (value == null || isText(value.getClass())) {
                return;
            }
            if (depth > MAX_DEPTH || seen.size() >= MAX_OBJECTS) {
                complete = false;
                return;
            }
            if (seen.put(value, Boolean.TRUE) != null) {
                return;
            }
            if (value instanceof Map<?, ?> map) {
                map.forEach((name, part) -> member(String.valueOf(name), part, depth));
            } else if (value instanceof JsonNode node) {
                node.fields().forEachRemaining(field -> member(field.getKey(), field.getValue(), depth));
                if (node.isArray()) {
                    node.forEach(part -> read(part, depth + 1));
                }
            } else if (value instanceof Iterable<?> several) {
                several.forEach(part -> read(part, depth + 1));
            } else if (value.getClass().isArray()) {
                for (int i = 0; i < Array.getLength(value); i++) {
                    read(Array.get(value, i), depth + 1);
                }
            } else {
                bean(value, plans.computeIfAbsent(value.getClass(), OwnRecordIds::plan), depth);
            }
        }

        private void member(String name, Object part, int depth) {
            InstituteRecord kind = kindOf(path, withoutUnderscores(name));
            if (kind != null) {
                add(kind, part);
            } else {
                read(part, depth + 1);
            }
        }

        private void bean(Object value, Plan plan, int depth) {
            for (Named id : plan.ids()) {
                add(id.kind() != null ? id.kind() : kindOf(path, id.name()), get(value, id.read()));
            }
            if (plan.pair() != null) {
                pair(plan.pair(), get(value, plan.pairType()), get(value, plan.pairId()));
            }
            for (Method part : plan.parts()) {
                read(get(value, part), depth + 1);
            }
        }

        private Object get(Object value, Method read) {
            try {
                return read.invoke(value);
            } catch (ReflectiveOperationException | RuntimeException e) {
                complete = false;
                return null;
            }
        }
    }

    private static Plan plan(Class<?> type) {
        List<Named> ids = new ArrayList<>();
        List<Method> parts = new ArrayList<>();
        Pair pair = PAIRS.get(type);
        Method pairType = null;
        Method pairId = null;
        for (Map.Entry<String, Method> property : properties(type).entrySet()) {
            String name = property.getKey();
            Method read = property.getValue();
            if (pair != null && name.equals(pair.type())) {
                pairType = read;
            } else if (pair != null && name.equals(pair.id())) {
                pairId = read;
            } else if ("id".equals(name) && CLASSES.containsKey(type)) {
                ids.add(new Named(CLASSES.get(type), name, read));
            } else if ("parentId".equals(name) && PARENTS.containsKey(type)) {
                ids.add(new Named(PARENTS.get(type), name, read));
            } else if (NAMES.containsKey(name)) {
                if (!NOT_READ.getOrDefault(type, Set.of()).contains(name)) {
                    ids.add(new Named(null, name, read));
                }
            } else if (!isText(read.getReturnType())) {
                parts.add(read);
            }
        }
        return new Plan(ids, pairType != null && pairId != null ? pair : null, pairType, pairId, parts);
    }

    /** The readable properties of a class of ours; nothing of any other class. */
    static Map<String, Method> properties(Class<?> type) {
        Map<String, Method> properties = new java.util.LinkedHashMap<>();
        if (!type.getName().startsWith("vacademy.")) {
            return properties;
        }
        if (type.isRecord()) {
            for (var component : type.getRecordComponents()) {
                properties.put(component.getName(), component.getAccessor());
            }
        } else {
            for (PropertyDescriptor property : BeanUtils.getPropertyDescriptors(type)) {
                if (property.getReadMethod() != null && property.getReadMethod().getDeclaringClass() != Object.class) {
                    properties.put(property.getName(), property.getReadMethod());
                }
            }
        }
        properties.values().forEach(Method::trySetAccessible);
        return properties;
    }

    static boolean isText(Class<?> type) {
        return BeanUtils.isSimpleValueType(type) || type == void.class;
    }

    /** "package_session_ids" as "packageSessionIds". */
    static String withoutUnderscores(String name) {
        StringBuilder plain = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '_' && i + 1 < name.length() && plain.length() > 0) {
                plain.append(Character.toUpperCase(name.charAt(++i)));
            } else {
                plain.append(c);
            }
        }
        return plain.toString();
    }

    /** Enquiries have a UUID as their id, which may be written in more than one way. */
    private static String sameForm(String id) {
        try {
            return UUID.fromString(id).toString();
        } catch (IllegalArgumentException e) {
            return id;
        }
    }
}
