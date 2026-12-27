package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The statements of {@link InstituteRecord} against an in-memory database. */
class InstituteRecordDbTest {

    private static final String URL = "jdbc:h2:mem:institute_records;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

    /** The kinds whose own row names the institute, with their tables. */
    private static final Map<InstituteRecord, String> NAMING_THEIR_INSTITUTE = Map.of(
            InstituteRecord.INSTALMENT_PLAN, "complex_payment_option", InstituteRecord.ENROLL_INVITE, "enroll_invite",
            InstituteRecord.PRODUCT_PAGE, "product_page", InstituteRecord.COUPON_CODE, "coupon_code",
            InstituteRecord.LEAD_LIST, "audience",
            InstituteRecord.LIVE_SESSION, "live_session", InstituteRecord.BOOKING_TYPE, "booking_types");

    /** The same, for what dashboard screens name. */
    private static final Map<InstituteRecord, String> NAMING_THEIR_INSTITUTE_TOO = Map.of(
            InstituteRecord.LEAD_PROFILE, "user_lead_profile", InstituteRecord.COUNSELOR_POOL, "counselor_pool",
            InstituteRecord.TIMELINE_EVENT, "timeline_event", InstituteRecord.MESSAGE_TEMPLATE, "templates",
            InstituteRecord.WORKFLOW, "workflow", InstituteRecord.PHONE_NUMBER, "telephony_provider_number",
            InstituteRecord.FIELD_MAPPING, "system_field_custom_field_mapping",
            InstituteRecord.LESSON_NOTES, "instructor_copilot_logs", InstituteRecord.VIDEO_UPLOAD, "youtube_upload_job",
            InstituteRecord.OFFLINE_DEVICE, "offline_device");
    /** The same again: a map made in one line takes ten. */
    private static final Map<InstituteRecord, String> AND_THESE = Map.of(InstituteRecord.INVOICE, "invoice",
            InstituteRecord.PAYMENT_ACCOUNT, "institute_payment_gateway_mapping");

    private static final String STAGE = "11111111-1111-4111-8111-111111111111";
    private static final String APPLICANT = "22222222-2222-4222-8222-222222222222";

    private JdbcTemplate db;
    private RecordInstituteResolver records;

    @BeforeEach
    void setUp() {
        db = new JdbcTemplate(new DriverManagerDataSource(URL, "sa", ""));
        db.execute("DROP ALL OBJECTS");
        table("institutes", "id");
        table("package", "id");
        table("package_institute", "package_id", "institute_id", "created_at TIMESTAMP", "group_id");
        table("groups", "id");
        table("package_group_mapping", "package_id", "group_id");
        table("custom_fields", "id");
        table("institute_custom_fields", "id", "institute_id", "custom_field_id");
        table("package_session", "id", "package_id", "level_id", "session_id");
        table("level", "id");
        table("session", "id");
        table("subject", "id");
        table("subject_session", "subject_id", "session_id");
        table("modules", "id");
        table("subject_module_mapping", "subject_id", "module_id");
        table("chapter", "id");
        table("chapter_package_session_mapping", "chapter_id", "package_session_id", "status");
        table("slide", "id", "source_id", "status");
        table("chapter_to_slides", "chapter_id", "slide_id", "status");
        table("assessment_slide", "id", "assessment_id");
        table("payment_option", "id", "source", "source_id", "complex_payment_option_id");
        table("payment_plan", "id", "payment_option_id");
        table("payment_plan_regional_price", "id", "payment_plan_id");
        table("package_session_learner_invitation_to_payment_option", "id", "enroll_invite_id", "payment_option_id", "created_at TIMESTAMP");
        for (String named : NAMING_THEIR_INSTITUTE.values()) {
            table(named, "id", "institute_id");
        }
        table("session_schedules", "id", "session_id");
        table("schedule_notifications", "id", "session_id");
        for (Map.Entry<InstituteRecord, String> named : NAMING_THEIR_INSTITUTE_TOO.entrySet()) {
            if (named.getKey() == InstituteRecord.LEAD_PROFILE) {
                table(named.getValue(), "id", "institute_id", "user_id");
            } else {
                table(named.getValue(), "id", "institute_id");
            }
        }
        AND_THESE.values().forEach(named -> table(named, "id", "institute_id"));
        table("audience_response", "enquiry_id", "audience_id", "id", "user_id", "student_user_id", "applicant_id");
        table("applicant", "id UUID", "application_stage_id");
        table("application_stage", "id UUID", "institute_id");
        table("user_plan", "id", "enroll_invite_id");
        table("student_fee_payment", "user_plan_id", "institute_id");
        table("institute_suborg", "suborg_id", "institute_id");
        table("student", "id", "user_id");
        table("student_session_institute_group_mapping", "user_id", "institute_id");
        table("offline_sync_discrepancy", "id", "package_session_id");
        table("assignment_slide_tracked", "id", "activity_id");
        table("quiz_slide_question_tracked", "id", "activity_id");
        table("activity_log", "id", "slide_id");
        DataSourceProperties database = new DataSourceProperties();
        database.setUrl(URL);
        database.setUsername("sa");
        database.setPassword("");
        records = new RecordInstituteResolver(database, 2, 5000);
        course("course-a", "a", "2026-01-01 10:00:00");
        course("course-b", "b", "2026-01-01 10:00:00");
    }

    @AfterEach
    void tearDown() {
        records.close();
        db.execute("SHUTDOWN");
    }

    private void table(String name, String... columns) {
        db.execute("CREATE TABLE " + name + " (" + java.util.Arrays.stream(columns)
                .map(column -> column.contains(" ") ? column : column + " VARCHAR(255)")
                .collect(java.util.stream.Collectors.joining(", ")) + ")");
    }

    private void row(String table, String... values) {
        db.update("INSERT INTO " + table + " VALUES (" + String.join(", ", java.util.Collections.nCopies(values.length, "?")) + ")",
                (Object[]) values);
    }

    private void course(String id, String institute, String linkedAt) {
        row("package", id);
        link(id, institute, linkedAt);
        row("package_session", "batch-of-" + id, id, "level-of-" + id, "session-of-" + id);
    }

    private void link(String course, String institute, String at) {
        db.update("INSERT INTO package_institute VALUES (?, ?, CAST(? AS TIMESTAMP), NULL)", course, institute, at);
    }

    private void option(String id, String source, String sourceId, String plan) {
        row("payment_option", id, source, sourceId, plan);
    }

    private void offered(String option, String invite, String institute, String at) {
        row("enroll_invite", invite, institute);
        db.update("INSERT INTO package_session_learner_invitation_to_payment_option VALUES (?, ?, ?, CAST(? AS TIMESTAMP))",
                "offer-in-" + invite, invite, option, at);
    }

    @Test
    void aCourseBelongsToTheInstituteItWasLinkedToFirst() {
        link("course-a", "b", "2026-02-01 10:00:00");
        course("course-ab", "a", "2026-01-01 10:00:00");
        link("course-ab", "b", "2026-01-01 10:00:00");
        row("package", "course-of-nobody");

        List<String> all = List.of("course-a", "course-b", "course-ab", "course-of-nobody", "no-such-course");
        assertEquals(Map.of("course-a", Set.of("a"), "course-b", Set.of("b"), "course-ab", Set.of("a", "b"),
                "course-of-nobody", Set.of()), records.institutesOf(InstituteRecord.COURSE_OWNER, all));
        assertEquals(Map.of("course-a", Set.of("a", "b"), "course-b", Set.of("b"), "course-ab", Set.of("a", "b"),
                "course-of-nobody", Set.of()), records.institutesOf(InstituteRecord.COURSE, all));
    }

    @Test
    void aCourseLinkWithoutATimeDoesNotSettleWhoWasFirst() {
        link("course-a", "b", null);
        assertEquals(Map.of("course-a", Set.of()), records.institutesOf(InstituteRecord.COURSE_OWNER, List.of("course-a")));
    }

    @Test
    void aPaymentOptionBelongsToWhatItIsFor() {
        row("live_session", "class-b", "b");
        row("complex_payment_option", "plan-b", "b");
        option("of-institute", "INSTITUTE", "a", null);
        option("of-institute-small-letters", "institute", "a", "plan-b");
        option("of-batch", "PACKAGE_SESSION", "batch-of-course-b", null);
        link("course-b", "a", "2026-03-01 10:00:00");
        option("of-class", "LIVE_SESSION", "class-b", null);
        option("of-plan", "INSTITUTE", "", "plan-b");
        option("of-invite", "INSTITUTE", null, null);
        offered("of-invite", "invite-later", "a", "2026-02-01 10:00:00");
        offered("of-invite", "invite-first", "b", "2026-01-01 10:00:00");
        option("of-nobody", null, null, null);

        assertEquals(Map.of("of-institute", Set.of("a"), "of-institute-small-letters", Set.of("a"),
                        "of-batch", Set.of("b"), "of-class", Set.of("b"), "of-plan", Set.of("b"),
                        "of-invite", Set.of("b"), "of-nobody", Set.of()),
                records.institutesOf(InstituteRecord.PAYMENT_OPTION, List.of("of-institute", "of-institute-small-letters",
                        "of-batch", "of-class", "of-plan", "of-invite", "of-nobody", "no-such-option")));
    }

    @Test
    void aPriceMadeWithItsCourseMayNameTheInstituteInPlaceOfTheBatch() {
        row("institutes", "a");
        option("names-an-institute", "PACKAGE_SESSION", "a", null);
        option("names-a-batch", "PACKAGE_SESSION", "batch-of-course-b", null);
        option("names-nothing-known", "PACKAGE_SESSION", "x", null);
        offered("names-an-institute", "invite-b", "b", "2026-01-01 10:00:00");
        row("payment_plan", "price-a", "names-an-institute");
        belongs(InstituteRecord.PAYMENT_OPTION, Map.of("names-an-institute", Set.of("a"), "names-a-batch", Set.of("b"),
                "names-nothing-known", Set.of()));
        belongs(InstituteRecord.PAYMENT_PLAN, Map.of("price-a", Set.of("a")));
    }

    @Test
    void aFormFieldBelongsToTheInstitutesThatUseIt() {
        for (String field : List.of("field-a", "field-both", "field-of-nobody")) {
            row("custom_fields", field);
        }
        row("institute_custom_fields", "use-1", "a", "field-a");
        row("institute_custom_fields", "use-2", "a", "field-a");
        row("institute_custom_fields", "use-3", "a", "field-both");
        row("institute_custom_fields", "use-4", "b", "field-both");
        row("institute_custom_fields", "use-5", null, "field-of-nobody");
        belongs(InstituteRecord.FORM_FIELD, Map.of("field-a", Set.of("a"), "field-both", Set.of("a", "b"), "field-of-nobody", Set.of()));
        belongs(InstituteRecord.INSTITUTE_FIELD, Map.of("use-1", Set.of("a"), "use-4", Set.of("b"), "use-5", Set.of()));
    }

    @Test
    void aGroupBelongsToTheInstitutesWhoseCoursesAreInIt() {
        for (String group : List.of("group-of-link", "group-of-mapping", "group-of-both", "group-of-nobody")) {
            row("groups", group);
        }
        db.update("UPDATE package_institute SET group_id = 'group-of-link' WHERE package_id = 'course-a'");
        db.update("UPDATE package_institute SET group_id = 'group-of-both' WHERE package_id = 'course-b'");
        row("package_group_mapping", "course-b", "group-of-mapping");
        row("package_group_mapping", "course-a", "group-of-both");
        belongs(InstituteRecord.COURSE_GROUP, Map.of("group-of-link", Set.of("a"), "group-of-mapping", Set.of("b"),
                "group-of-both", Set.of("a", "b"), "group-of-nobody", Set.of()));
    }

    /** The institutes of these, one after the other; an id that names nothing is asked for with them. */
    private void belongs(InstituteRecord kind, Map<String, Set<String>> expected) {
        List<String> asked = new java.util.ArrayList<>(expected.keySet());
        asked.add("no-such-id");
        assertEquals(expected, records.institutesOf(kind, asked), kind.name());
    }

    @Test
    void whatACourseIsMadeOfBelongsToTheInstitutesThatUseIt() {
        link("course-b", "c", "2026-03-01 10:00:00");
        belongs(InstituteRecord.BATCH, Map.of("batch-of-course-a", Set.of("a"), "batch-of-course-b", Set.of("b", "c")));

        for (String each : List.of("level", "session")) {
            row(each, each + "-of-course-a");
            row(each, each + "-of-course-b");
            row(each, each + "-of-nobody");
        }
        belongs(InstituteRecord.LEVEL, Map.of("level-of-course-a", Set.of("a"), "level-of-course-b", Set.of("b", "c"),
                "level-of-nobody", Set.of()));
        belongs(InstituteRecord.SESSION, Map.of("session-of-course-a", Set.of("a"), "session-of-course-b", Set.of("b", "c"),
                "session-of-nobody", Set.of()));

        for (String each : List.of("a", "b", "both", "nobody")) {
            row("subject", "subject-" + each);
            row("modules", "module-" + each);
        }
        row("subject_session", "subject-a", "batch-of-course-a");
        row("subject_session", "subject-b", "batch-of-course-b");
        row("subject_session", "subject-both", "batch-of-course-a");
        row("subject_session", "subject-both", "batch-of-course-b");
        for (String each : List.of("a", "b", "both")) {
            row("subject_module_mapping", "subject-" + each, "module-" + each);
        }
        belongs(InstituteRecord.SUBJECT, Map.of("subject-a", Set.of("a"), "subject-b", Set.of("b", "c"),
                "subject-both", Set.of("a", "b", "c"), "subject-nobody", Set.of()));
        belongs(InstituteRecord.MODULE, Map.of("module-a", Set.of("a"), "module-b", Set.of("b", "c"),
                "module-both", Set.of("a", "b", "c"), "module-nobody", Set.of()));
    }

    @Test
    void chaptersAndSlidesAndWhatTheyShow() {
        row("chapter", "chapter-a");
        row("chapter_package_session_mapping", "chapter-a", "batch-of-course-a", "ACTIVE");
        row("chapter_package_session_mapping", "chapter-a", "batch-of-course-b", "DELETED");
        row("chapter", "chapter-taken-out");
        row("chapter_package_session_mapping", "chapter-taken-out", "batch-of-course-b", "DELETED");
        row("chapter", "chapter-of-nobody");
        belongs(InstituteRecord.CHAPTER, Map.of("chapter-a", Set.of("a"), "chapter-taken-out", Set.of("b"),
                "chapter-of-nobody", Set.of()));

        row("slide", "slide-a", "content-a", "PUBLISHED");
        row("chapter_to_slides", "chapter-a", "slide-a", "PUBLISHED");
        row("chapter_to_slides", "chapter-taken-out", "slide-a", "DELETED");
        row("slide", "slide-taken-out", "content-taken-out", "DELETED");
        row("chapter_to_slides", "chapter-a", "slide-taken-out", "DELETED");
        row("slide", "slide-in-chapter-taken-out", "content-b", "DRAFT");
        row("chapter_to_slides", "chapter-taken-out", "slide-in-chapter-taken-out", "DRAFT");
        row("slide", "slide-of-nobody", "content-of-nobody", "DRAFT");
        // Without a link in use every link counts, also the chapter's own to course b.
        belongs(InstituteRecord.SLIDE, Map.of("slide-a", Set.of("a"), "slide-taken-out", Set.of("a", "b"),
                "slide-in-chapter-taken-out", Set.of("b"), "slide-of-nobody", Set.of()));
        // A slide that is gone does not say whose its content is, not even for content a live slide shows too.
        course("course-c", "c", "2026-01-01 10:00:00");
        row("chapter", "chapter-c");
        row("chapter_package_session_mapping", "chapter-c", "batch-of-course-c", "ACTIVE");
        row("slide", "slide-c-taken-out", "content-a", "DELETED");
        row("chapter_to_slides", "chapter-c", "slide-c-taken-out", "PUBLISHED");
        belongs(InstituteRecord.SLIDE_CONTENT, Map.of("content-a", Set.of("a"), "content-b", Set.of("b"),
                "content-of-nobody", Set.of()));
        assertEquals(Map.of(), records.institutesOf(InstituteRecord.SLIDE_CONTENT, List.of("content-taken-out")));

        row("assessment_slide", "content-a", "test-1");
        row("assessment_slide", "content-b", "test-1");
        row("assessment_slide", "content-taken-out", "test-2");
        belongs(InstituteRecord.ASSESSMENT_IN_SLIDES, Map.of("test-1", Set.of("a"), "test-2", Set.of()));
    }

    @Test
    void pricesAndOffers() {
        option("option-b", "INSTITUTE", "b", null);
        row("payment_plan", "price-b", "option-b");
        row("payment_plan", "price-of-nothing", null);
        row("payment_plan_regional_price", "regional-b", "price-b");
        belongs(InstituteRecord.PAYMENT_PLAN, Map.of("price-b", Set.of("b"), "price-of-nothing", Set.of()));
        belongs(InstituteRecord.REGIONAL_PRICE, Map.of("regional-b", Set.of("b")));

        offered("option-b", "invite-a", "a", "2026-01-01 10:00:00");
        belongs(InstituteRecord.INVITE_OFFER, Map.of("offer-in-invite-a", Set.of("a")));
    }

    @Test
    void recordsThatNameTheirInstitute() {
        row("institutes", "a");
        belongs(InstituteRecord.INSTITUTE, Map.of("a", Set.of("a")));
        NAMING_THEIR_INSTITUTE.forEach((kind, table) -> {
            row(table, table + "-a", "a");
            row(table, table + "-of-nobody", null);
            belongs(kind, Map.of(table + "-a", Set.of("a"), table + "-of-nobody", Set.of()));
        });
        row("session_schedules", "date-1", "live_session-a");
        belongs(InstituteRecord.LIVE_SCHEDULE, Map.of("date-1", Set.of("a")));
        row("schedule_notifications", "reminder-1", "live_session-a");
        row("schedule_notifications", "reminder-of-no-class", "no-such-class");
        belongs(InstituteRecord.CLASS_REMINDER, Map.of("reminder-1", Set.of("a"), "reminder-of-no-class", Set.of()));
        row("audience_response", "enquiry-1", "audience-a", "answer-1", "lead-1", "child-1", null);
        belongs(InstituteRecord.ENQUIRY, Map.of("enquiry-1", Set.of("a")));
    }

    @Test
    void whatDashboardScreensName() {
        NAMING_THEIR_INSTITUTE_TOO.forEach((kind, table) -> {
            String[] rest = kind == InstituteRecord.LEAD_PROFILE ? new String[]{"someone"} : new String[0];
            row(table, java.util.stream.Stream.concat(java.util.stream.Stream.of(table + "-a", "a"),
                    java.util.Arrays.stream(rest)).toArray(String[]::new));
            row(table, java.util.stream.Stream.concat(java.util.stream.Stream.of(table + "-of-nobody", null),
                    java.util.Arrays.stream(rest)).toArray(String[]::new));
            belongs(kind, Map.of(table + "-a", Set.of("a"), table + "-of-nobody", Set.of()));
        });
        AND_THESE.forEach((kind, table) -> {
            row(table, table + "-a", "a");
            row(table, table + "-of-nobody", null);
            belongs(kind, Map.of(table + "-a", Set.of("a"), table + "-of-nobody", Set.of()));
        });
        row("audience", "form-b", "b");
        row("audience_response", null, "form-b", "answer-b", "lead-b", null, null);
        row("audience_response", null, "no-such-form", "answer-to-no-form", null, null, null);
        db.update("INSERT INTO application_stage VALUES (CAST(? AS UUID), 'a')", STAGE);
        db.update("INSERT INTO applicant VALUES (CAST(? AS UUID), ?)", APPLICANT, STAGE);
        row("audience_response", null, null, "answer-with-an-application", null, null, APPLICANT);
        belongs(InstituteRecord.LEAD, Map.of("answer-b", Set.of("b"), "answer-to-no-form", Set.of(),
                "answer-with-an-application", Set.of("a")));
        row("offline_sync_discrepancy", "difference-a", "batch-of-course-a");
        row("offline_sync_discrepancy", "difference-in-no-batch", null);
        belongs(InstituteRecord.OFFLINE_DIFFERENCE, Map.of("difference-a", Set.of("a"), "difference-in-no-batch", Set.of()));
    }

    @Test
    void whatAPersonBoughtBelongsToTheInstituteOfItsBillsOrItsInvite() {
        row("enroll_invite", "invite-a", "a");
        row("user_plan", "bought", "invite-a");
        row("user_plan", "bought-with-bills", "invite-a");
        row("student_fee_payment", "bought-with-bills", "b");
        row("user_plan", "bought-long-ago", null);
        belongs(InstituteRecord.USER_PLAN, Map.of("bought", Set.of("a"), "bought-with-bills", Set.of("b"), "bought-long-ago", Set.of()));
    }

    @Test
    void aSubOrganisationBelongsToTheInstituteAboveItAndToItself() {
        row("institutes", "centre");
        row("institutes", "a");
        row("institute_suborg", "centre", "a");
        belongs(InstituteRecord.SUB_ORGANISATION, Map.of("centre", Set.of("a", "centre"), "a", Set.of("a")));
    }

    @Test
    void aLearnerByTheirOwnRowBelongsToTheInstitutesTheyLearnIn() {
        row("student", "row-1", "learner-1");
        row("student", "row-2", "learner-2");
        row("student_session_institute_group_mapping", "learner-1", "a");
        row("student_session_institute_group_mapping", "learner-1", "b");
        belongs(InstituteRecord.LEARNER_ROW, Map.of("row-1", Set.of("a", "b"), "row-2", Set.of()));
    }

    @Test
    void anAnswerOnASlideBelongsToTheInstitutesOfTheSlide() {
        row("chapter", "chapter-a");
        row("chapter_package_session_mapping", "chapter-a", "batch-of-course-a", "ACTIVE");
        row("slide", "slide-a", "content-a", "PUBLISHED");
        row("chapter_to_slides", "chapter-a", "slide-a", "PUBLISHED");
        row("slide", "slide-taken-out", "content-b", "DELETED");
        row("chapter_to_slides", "chapter-a", "slide-taken-out", "DELETED");
        row("activity_log", "work-1", "slide-a");
        row("activity_log", "work-2", "slide-taken-out");
        row("assignment_slide_tracked", "handed-in", "work-1");
        row("assignment_slide_tracked", "handed-in-before", "work-2");
        row("assignment_slide_tracked", "without-work", "no-such-work");
        row("quiz_slide_question_tracked", "answered", "work-1");
        belongs(InstituteRecord.SLIDE_ANSWER, Map.of("handed-in", Set.of("a"), "handed-in-before", Set.of("a"),
                "without-work", Set.of(), "answered", Set.of("a")));
    }

    @Test
    void aPersonBelongsToTheInstitutesTheyAreOnRecordIn() {
        row("student_session_institute_group_mapping", "learner", "a");
        row("audience", "form-b", "b");
        row("audience_response", null, "form-b", "answer-b", "learner", "child", null);
        row("user_lead_profile", "profile-c", "c", "caller");
        assertEquals(Map.of("learner", Set.of("a", "b"), "child", Set.of("b"), "caller", Set.of("c"), "stranger", Set.of()),
                records.institutesOf(InstituteRecord.PERSON, List.of("learner", "child", "caller", "stranger")));
    }

    @Test
    void everyStatementRuns() {
        for (InstituteRecord kind : InstituteRecord.values()) {
            // Anyone may be a person; one on record nowhere is of no institute.
            Map<String, Set<String>> none = kind == InstituteRecord.PERSON ? Map.of("no-such-id", Set.of()) : Map.of();
            assertEquals(none, records.institutesOf(kind, List.of("no-such-id")), kind.name());
            if (kind.widerStatement != null) {
                org.junit.jupiter.api.Assertions.assertNotEquals(kind.statement, kind.widerStatement, kind.name());
                org.junit.jupiter.api.Assertions.assertFalse(kind.widerStatement.contains("cs.status")
                        || kind.widerStatement.contains("cp.status"), kind.name());
            }
        }
    }

    @Test
    void noIdsAskNothing() {
        db.execute("DROP ALL OBJECTS");
        assertEquals(Map.of(), records.institutesOf(InstituteRecord.COURSE, java.util.Arrays.asList(null, " ", "")));
        assertEquals(Map.of(), records.institutesOf(InstituteRecord.COURSE, null));
    }
}
