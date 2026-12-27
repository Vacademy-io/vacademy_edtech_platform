package vacademy.io.admin_core_service.core.security;

/**
 * Kinds of record that belong to an institute, each with the statement that finds the institutes.
 * A statement takes {@code :ids} and returns rows of (id, institute id), at least one for each record
 * and institute; a record that exists without an institute comes back with an empty one, and an id
 * that names no record does not come back. Read through {@link RecordInstituteResolver#institutesOf}.
 */
public enum InstituteRecord {

    /** The id is the institute's own. */
    INSTITUTE("SELECT i.id, i.id FROM institutes i WHERE i.id IN (:ids)"),

    /** Every institute the course is linked to. */
    COURSE("SELECT p.id, pi.institute_id FROM package p "
            + "LEFT JOIN package_institute pi ON pi.package_id = p.id WHERE p.id IN (:ids)"),

    /**
     * The institute the course was linked to first, the one it belongs to. A later link gives the
     * use of a course, not the right to delete it. Links written in one transaction carry the same
     * time and own the course together.
     */
    COURSE_OWNER("SELECT p.id, pi.institute_id FROM package p "
            + "LEFT JOIN package_institute pi ON pi.package_id = p.id "
            + "AND NOT EXISTS (SELECT 1 FROM package_institute older WHERE older.package_id = pi.package_id "
            + "AND older.institute_id IS DISTINCT FROM pi.institute_id "
            + "AND (older.created_at IS NULL OR pi.created_at IS NULL OR older.created_at < pi.created_at)) "
            + "WHERE p.id IN (:ids)"),

    BATCH("SELECT ps.id, pi.institute_id FROM package_session ps " + Sql.COURSE_OF_BATCH + "WHERE ps.id IN (:ids)"),

    /** A level or a session belongs to the institutes whose batches use it. */
    LEVEL("SELECT DISTINCT l.id, pi.institute_id FROM level l "
            + "LEFT JOIN package_session ps ON ps.level_id = l.id " + Sql.COURSE_OF_BATCH + "WHERE l.id IN (:ids)"),
    SESSION("SELECT DISTINCT s.id, pi.institute_id FROM session s "
            + "LEFT JOIN package_session ps ON ps.session_id = s.id " + Sql.COURSE_OF_BATCH + "WHERE s.id IN (:ids)"),

    /** Subjects, modules, chapters and slides belong to the institutes in whose batches they appear. */
    SUBJECT("SELECT DISTINCT s.id, pi.institute_id FROM subject s "
            + "LEFT JOIN subject_session ss ON ss.subject_id = s.id " + Sql.BATCH_OF_SUBJECT + "WHERE s.id IN (:ids)"),
    MODULE("SELECT DISTINCT m.id, pi.institute_id FROM modules m "
            + "LEFT JOIN subject_module_mapping sm ON sm.module_id = m.id "
            + "LEFT JOIN subject_session ss ON ss.subject_id = sm.subject_id " + Sql.BATCH_OF_SUBJECT
            + "WHERE m.id IN (:ids)"),
    CHAPTER("SELECT DISTINCT c.id, pi.institute_id FROM chapter c "
            + "LEFT JOIN chapter_package_session_mapping cp ON cp.chapter_id = c.id" + Sql.LIVE_CHAPTER_LINK
            + Sql.BATCH_OF_CHAPTER + "WHERE c.id IN (:ids)", Sql.LIVE_CHAPTER_LINK),
    SLIDE("SELECT DISTINCT s.id, pi.institute_id FROM slide s " + Sql.BATCH_OF_SLIDE + "WHERE s.id IN (:ids)",
            Sql.LIVE_SLIDE_LINK, Sql.LIVE_CHAPTER_LINK),
    /** What a slide shows: its video, document, quiz and so on, by the id the slide keeps of it. */
    SLIDE_CONTENT("SELECT DISTINCT s.source_id, pi.institute_id FROM slide s " + Sql.BATCH_OF_SLIDE
            + "WHERE s.source_id IN (:ids) AND s.status <> 'DELETED'", Sql.LIVE_SLIDE_LINK, Sql.LIVE_CHAPTER_LINK),

    /** The slides that show an assessment, by the id of that assessment. */
    ASSESSMENT_IN_SLIDES("SELECT DISTINCT a.assessment_id, pi.institute_id FROM assessment_slide a "
            + "LEFT JOIN slide s ON s.source_id = a.id AND s.status <> 'DELETED' " + Sql.BATCH_OF_SLIDE
            + "WHERE a.assessment_id IN (:ids)", Sql.LIVE_SLIDE_LINK, Sql.LIVE_CHAPTER_LINK),

    /**
     * A payment option has one institute: the one it names, or that of the batch or class it names;
     * without one, its instalment plan's, and else that of the first invite that offers it.
     */
    PAYMENT_OPTION("SELECT po.id, " + Sql.PAYMENT_OPTION_INSTITUTE + " FROM payment_option po WHERE po.id IN (:ids)"),
    PAYMENT_PLAN("SELECT pp.id, " + Sql.PAYMENT_OPTION_INSTITUTE + " FROM payment_plan pp "
            + "LEFT JOIN payment_option po ON po.id = pp.payment_option_id WHERE pp.id IN (:ids)"),
    /** A plan's price for one country or currency. */
    REGIONAL_PRICE("SELECT rp.id, " + Sql.PAYMENT_OPTION_INSTITUTE + " FROM payment_plan_regional_price rp "
            + "LEFT JOIN payment_plan pp ON pp.id = rp.payment_plan_id "
            + "LEFT JOIN payment_option po ON po.id = pp.payment_option_id WHERE rp.id IN (:ids)"),
    INSTALMENT_PLAN("SELECT t.id, t.institute_id FROM complex_payment_option t WHERE t.id IN (:ids)"),

    ENROLL_INVITE("SELECT t.id, t.institute_id FROM enroll_invite t WHERE t.id IN (:ids)"),
    /** One batch and payment option offered by an invite. */
    INVITE_OFFER("SELECT o.id, ei.institute_id FROM package_session_learner_invitation_to_payment_option o "
            + "LEFT JOIN enroll_invite ei ON ei.id = o.enroll_invite_id WHERE o.id IN (:ids)"),
    PRODUCT_PAGE("SELECT t.id, t.institute_id FROM product_page t WHERE t.id IN (:ids)"),
    COUPON_CODE("SELECT t.id, t.institute_id FROM coupon_code t WHERE t.id IN (:ids)"),

    /** A form field as one institute uses it. */
    INSTITUTE_FIELD("SELECT t.id, t.institute_id FROM institute_custom_fields t WHERE t.id IN (:ids)"),
    /** The form field itself, its name, type and choices: of the institutes that use it. */
    FORM_FIELD("SELECT DISTINCT f.id, t.institute_id FROM custom_fields f "
            + "LEFT JOIN institute_custom_fields t ON t.custom_field_id = f.id WHERE f.id IN (:ids)"),
    /** A group of courses: of the institutes whose courses are in it. */
    COURSE_GROUP("SELECT DISTINCT g.id, used.institute_id FROM groups g LEFT JOIN ("
            + "SELECT pi.group_id, pi.institute_id FROM package_institute pi UNION "
            + "SELECT m.group_id, pi.institute_id FROM package_group_mapping m "
            + "JOIN package_institute pi ON pi.package_id = m.package_id) used ON used.group_id = g.id "
            + "WHERE g.id IN (:ids)"),
    LEAD_LIST("SELECT t.id, t.institute_id FROM audience t WHERE t.id IN (:ids)"),
    /** An enquiry belongs to the lead list it came in through. */
    ENQUIRY("SELECT ar.enquiry_id, a.institute_id FROM audience_response ar "
            + "LEFT JOIN audience a ON a.id = ar.audience_id WHERE ar.enquiry_id IN (:ids)"),
    LIVE_SESSION("SELECT t.id, t.institute_id FROM live_session t WHERE t.id IN (:ids)"),
    LIVE_SCHEDULE("SELECT ss.id, ls.institute_id FROM session_schedules ss "
            + "LEFT JOIN live_session ls ON ls.id = ss.session_id WHERE ss.id IN (:ids)"),
    /** A reminder set for one class. */
    CLASS_REMINDER("SELECT n.id, ls.institute_id FROM schedule_notifications n "
            + "LEFT JOIN live_session ls ON ls.id = n.session_id WHERE n.id IN (:ids)"),
    /** A booking type without an institute is offered to every institute. */
    BOOKING_TYPE("SELECT t.id, t.institute_id FROM booking_types t WHERE t.id IN (:ids)"),

    /** One answer to a lead form: of the institute the form is of, or the application it came with. */
    LEAD("SELECT ar.id, COALESCE(a.institute_id, st.institute_id) FROM audience_response ar"
            + RecordInstituteResolver.LEAD_OWNER + " WHERE ar.id IN (:ids)"),
    LEAD_PROFILE("SELECT t.id, t.institute_id FROM user_lead_profile t WHERE t.id IN (:ids)"),
    COUNSELOR_POOL("SELECT t.id, t.institute_id FROM counselor_pool t WHERE t.id IN (:ids)"),
    TIMELINE_EVENT("SELECT t.id, t.institute_id FROM timeline_event t WHERE t.id IN (:ids)"),
    MESSAGE_TEMPLATE("SELECT t.id, t.institute_id FROM templates t WHERE t.id IN (:ids)"),
    WORKFLOW("SELECT t.id, t.institute_id FROM workflow t WHERE t.id IN (:ids)"),
    PHONE_NUMBER("SELECT t.id, t.institute_id FROM telephony_provider_number t WHERE t.id IN (:ids)"),
    INVOICE("SELECT t.id, t.institute_id FROM invoice t WHERE t.id IN (:ids)"),
    /** What one person bought: a membership or a course, with its price and end. */
    USER_PLAN("SELECT up.id, " + RecordInstituteResolver.PLAN_INSTITUTE + " FROM user_plan up WHERE up.id IN (:ids)"),
    /** The account an institute takes payments with. */
    PAYMENT_ACCOUNT("SELECT t.id, t.institute_id FROM institute_payment_gateway_mapping t WHERE t.id IN (:ids)"),
    /** A sub-organisation: of the institutes it is linked under, and its own. */
    SUB_ORGANISATION("SELECT so.suborg_id, so.institute_id FROM institute_suborg so WHERE so.suborg_id IN (:ids) "
            + "UNION SELECT i.id, i.id FROM institutes i WHERE i.id IN (:ids)"),
    /** A learner by the id of their own row, not by user id. */
    LEARNER_ROW("SELECT DISTINCT st.id, m.institute_id FROM student st "
            + "LEFT JOIN student_session_institute_group_mapping m ON m.user_id = st.user_id WHERE st.id IN (:ids)"),
    /** A form field linked to one of the fields every person has. */
    FIELD_MAPPING("SELECT t.id, t.institute_id FROM system_field_custom_field_mapping t WHERE t.id IN (:ids)"),
    /** What was made from the recording of a lesson: its notes, slides and questions. */
    LESSON_NOTES("SELECT t.id, t.institute_id FROM instructor_copilot_logs t WHERE t.id IN (:ids)"),
    /** A recording on its way to the institute's video channel. */
    VIDEO_UPLOAD("SELECT t.id, t.institute_id FROM youtube_upload_job t WHERE t.id IN (:ids)"),
    /** A phone or tablet with lessons for use without a connection. */
    OFFLINE_DEVICE("SELECT t.id, t.institute_id FROM offline_device t WHERE t.id IN (:ids)"),
    /** An answer given without a connection that was marked differently later. */
    OFFLINE_DIFFERENCE("SELECT d.id, pi.institute_id FROM offline_sync_discrepancy d "
            + "LEFT JOIN package_session ps ON ps.id = d.package_session_id " + Sql.COURSE_OF_BATCH + "WHERE d.id IN (:ids)"),
    /** What a learner handed in or answered on a slide, by the row a teacher marks. */
    SLIDE_ANSWER("SELECT DISTINCT h.id, pi.institute_id FROM ("
            + "SELECT t.id, t.activity_id FROM assignment_slide_tracked t WHERE t.id IN (:ids) UNION ALL "
            + "SELECT q.id, q.activity_id FROM quiz_slide_question_tracked q WHERE q.id IN (:ids)) h "
            + "LEFT JOIN activity_log al ON al.id = h.activity_id LEFT JOIN slide s ON s.id = al.slide_id " + Sql.BATCH_OF_SLIDE,
            Sql.LIVE_SLIDE_LINK, Sql.LIVE_CHAPTER_LINK),
    /** A learner or a lead, by user id: {@link RecordInstituteResolver#ofPeople} knows the institutes. */
    PERSON(null);

    final String statement;
    /**
     * For records found without an institute: the same question without the conditions that let the
     * first statement use an index, so that links marked as deleted, or without a status, count too.
     * Null when there are none.
     */
    final String widerStatement;

    InstituteRecord(String statement, String... conditionsToDrop) {
        this.statement = statement;
        String wider = statement;
        for (String condition : conditionsToDrop) {
            wider = wider.replace(condition, " ");
        }
        this.widerStatement = conditionsToDrop.length == 0 ? null : wider;
    }

    /** Whether a record of this kind that names no institute is every institute's, and not nobody's. */
    boolean isEveryonesWithoutInstitute() {
        return this == BOOKING_TYPE;
    }

    private static final class Sql {

        static final String COURSE_OF_BATCH = "LEFT JOIN package_institute pi ON pi.package_id = ps.package_id ";
        static final String BATCH_OF_SUBJECT = "LEFT JOIN package_session ps ON ps.id = ss.session_id " + COURSE_OF_BATCH;
        static final String BATCH_OF_CHAPTER = "LEFT JOIN package_session ps ON ps.id = cp.package_session_id " + COURSE_OF_BATCH;
        static final String LIVE_CHAPTER_LINK = " AND cp.status <> 'DELETED' ";
        static final String LIVE_SLIDE_LINK = " AND cs.status <> 'DELETED' ";
        static final String BATCH_OF_SLIDE = "LEFT JOIN chapter_to_slides cs ON cs.slide_id = s.id" + LIVE_SLIDE_LINK
                + "LEFT JOIN chapter_package_session_mapping cp ON cp.chapter_id = cs.chapter_id" + LIVE_CHAPTER_LINK
                + BATCH_OF_CHAPTER;

        static final String PAYMENT_OPTION_INSTITUTE = "COALESCE("
                + "CASE UPPER(po.source) WHEN 'INSTITUTE' THEN NULLIF(po.source_id, '') "
                + "WHEN 'PACKAGE_SESSION' THEN COALESCE((SELECT pi.institute_id FROM package_session ps "
                + "JOIN package_institute pi ON pi.package_id = ps.package_id "
                + "WHERE ps.id = po.source_id ORDER BY pi.created_at LIMIT 1), "
                // A price made while courses are added in bulk names the institute here.
                + "(SELECT i.id FROM institutes i WHERE i.id = po.source_id)) "
                + "WHEN 'LIVE_SESSION' THEN (SELECT ls.institute_id FROM live_session ls WHERE ls.id = po.source_id) END, "
                + "(SELECT cpo.institute_id FROM complex_payment_option cpo WHERE cpo.id = po.complex_payment_option_id), "
                + "(SELECT ei.institute_id FROM package_session_learner_invitation_to_payment_option offered "
                + "JOIN enroll_invite ei ON ei.id = offered.enroll_invite_id "
                + "WHERE offered.payment_option_id = po.id ORDER BY offered.created_at LIMIT 1))";

        private Sql() {
        }
    }
}
