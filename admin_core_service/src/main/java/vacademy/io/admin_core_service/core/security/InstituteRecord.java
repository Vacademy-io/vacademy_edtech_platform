package vacademy.io.admin_core_service.core.security;

/**
 * Kinds of record that belong to an institute, each with the statement that finds the institutes.
 * A statement takes {@code :ids} and returns one row per record and institute, (id, institute id);
 * a record that exists without an institute comes back with an empty one, and an id that names no
 * record does not come back. Read through {@link RecordInstituteResolver#institutesOf}.
 */
public enum InstituteRecord {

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

    /**
     * A payment option: the institute it names, or that of the batch or class it names; without one,
     * its instalment plan's, and else that of the first invite that offers it.
     */
    PAYMENT_OPTION("SELECT po.id, " + Sql.PAYMENT_OPTION_INSTITUTE + " FROM payment_option po WHERE po.id IN (:ids)");

    final String statement;

    InstituteRecord(String statement) {
        this.statement = statement;
    }

    private static final class Sql {

        static final String PAYMENT_OPTION_INSTITUTE = "COALESCE("
                + "CASE UPPER(po.source) WHEN 'INSTITUTE' THEN NULLIF(po.source_id, '') "
                + "WHEN 'PACKAGE_SESSION' THEN (SELECT pi.institute_id FROM package_session ps "
                + "JOIN package_institute pi ON pi.package_id = ps.package_id "
                + "WHERE ps.id = po.source_id ORDER BY pi.created_at LIMIT 1) "
                + "WHEN 'LIVE_SESSION' THEN (SELECT ls.institute_id FROM live_session ls WHERE ls.id = po.source_id) END, "
                + "(SELECT cpo.institute_id FROM complex_payment_option cpo WHERE cpo.id = po.complex_payment_option_id), "
                + "(SELECT ei.institute_id FROM package_session_learner_invitation_to_payment_option offered "
                + "JOIN enroll_invite ei ON ei.id = offered.enroll_invite_id "
                + "WHERE offered.payment_option_id = po.id ORDER BY offered.created_at LIMIT 1))";

        private Sql() {
        }
    }
}
