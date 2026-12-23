package vacademy.io.admin_core_service.features.workflow.engine;

import vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

import static vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind.CUSTOM_FIELD;
import static vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind.ENROLMENT;
import static vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind.LIVE_SESSION;
import static vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind.LIVE_SESSION_SCHEDULE;
import static vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind.PACKAGE;
import static vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind.PACKAGE_SESSION;
import static vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind.PERSON;

/**
 * What decides whose rows a ready-made query ({@link QueryNodeHandler.QueryService}) reads or writes:
 * the institute it is given as {@value #INSTITUTE}, or the records it is given by id. Every key of the
 * query service has an entry here; {@link StepInstituteGuard} compares what a step gives a query with the
 * institute of the workflow by it.
 */
final class PrebuiltQueryInputs {

    static final String INSTITUTE = "instituteId";

    /** Whose rows a query answers or changes. */
    enum Rows {
        /** Those of the institute it is given. */
        OF_THE_INSTITUTE,
        /** Those of the institute it is given; without one, of every institute. */
        OF_THE_INSTITUTE_OR_ALL,
        /** Those of the records it is given by id, whatever their institute. */
        OF_THE_RECORDS,
        /** Those of the records it is given by id; without any, those of the institute it is given. */
        OF_THE_RECORDS_OR_THE_INSTITUTE
    }

    /**
     * A record a query is given.
     *
     * @param kind       what the id names
     * @param parameters the parameters it can come in; the query reads the first that is not null.
     *                   {@code a.b} is the entry b of a map given as a
     * @param when       whether these parameters give this kind of record
     */
    record Input(Kind kind, List<String> parameters, Predicate<Map<String, Object>> when) {
    }

    /** What a step gave for an {@link Input}: the parameter it came in, and its value. */
    record Given(String parameter, Kind kind, Object value) {
    }

    record Entry(Rows rows, List<Input> records) {

        /** The records these parameters name, in the parameter the query reads each of them from. */
        List<Given> given(Map<String, Object> parameters) {
            List<Given> given = new ArrayList<>();
            for (Input input : records) {
                if (!input.when().test(parameters)) {
                    continue;
                }
                for (String name : input.parameters()) {
                    Object value = read(parameters, name);
                    if (value != null) {
                        given.add(new Given(name, input.kind(), value));
                        break;
                    }
                }
            }
            return given;
        }

        private static Object read(Map<String, Object> parameters, String name) {
            int dot = name.indexOf('.');
            if (dot < 0) {
                return parameters.get(name);
            }
            return parameters.get(name.substring(0, dot)) instanceof Map<?, ?> map
                    ? map.get(name.substring(dot + 1)) : null;
        }
    }

    private static final Map<String, Entry> BY_KEY;

    static {
        Map<String, Entry> entries = new TreeMap<>();

        entries.put("createLiveSession", ofInstitute());
        entries.put("fetchInstituteSetting", ofInstitute());
        entries.put("fetch_audience_responses_filtered", ofInstitute());
        entries.put("fetch_enroll_invites", ofInstitute());
        entries.put("fetch_enrollment_details", ofInstitute());
        entries.put("fetch_expiring_memberships", ofInstitute());
        entries.put("fetch_institute_admin_emails", ofInstitute());
        entries.put("fetch_live_sessions", ofInstitute());
        entries.put("fetch_monthly_payment_export", ofInstitute());
        entries.put("getAbandonedCartPlans", ofInstitute());
        entries.put("getAudienceResponsesByDayDifference", ofInstitute());
        // A new link is made for the institute. One that exists for the source and the source id is answered
        // whatever institute it was made for.
        entries.put("getOrCreateShortLink", ofInstitute());

        entries.put("getUpcomingFeeInstallments", new Entry(Rows.OF_THE_INSTITUTE_OR_ALL, List.of()));

        entries.put("fetch_ssigm_by_package", new Entry(Rows.OF_THE_RECORDS_OR_THE_INSTITUTE, List.of(
                input(PACKAGE_SESSION, "package_session_ids", "packageSessionIds", "batchId"))));
        entries.put("fetch_students_by_batch", new Entry(Rows.OF_THE_RECORDS_OR_THE_INSTITUTE, List.of(
                input(PACKAGE_SESSION, "batchId"))));
        entries.put("fetch_batch_attendance_report", new Entry(Rows.OF_THE_RECORDS_OR_THE_INSTITUTE, List.of(
                input(PACKAGE_SESSION, "batchId"))));

        entries.put("getSSIGMByStatusAndPackageSessionIds", ofRecords(input(PACKAGE_SESSION, "packageSessionIds")));
        entries.put("getUpcomingAutopayCharges", ofRecords(input(PACKAGE_SESSION, "packageSessionIds")));
        entries.put("getManualRenewalDuePlans", ofRecords(input(PACKAGE_SESSION, "packageSessionIds")));
        entries.put("getRenewalFailedPlans", ofRecords(input(PACKAGE_SESSION, "packageSessionIds")));
        entries.put("checkStudentIsPresentInPackageSession", ofRecords(input(PACKAGE_SESSION, "packageSessionId")));
        entries.put("fetchPackageLMSSetting", ofRecords(input(PACKAGE, "packageId")));
        entries.put("fetch_live_session_participants", ofRecords(input(LIVE_SESSION, "liveSessionId")));
        entries.put("fetch_live_session_attendance", ofRecords(input(LIVE_SESSION, "sessionId"),
                input(LIVE_SESSION_SCHEDULE, "scheduleId")));
        // The person's own sessions are in the answer next to the batch's.
        entries.put("fetch_student_attendance_report", ofRecords(input(PERSON, "userId"),
                input(PACKAGE_SESSION, "batchId")));

        entries.put("updateSSIGMRemaingDaysByOne", ofRecords(input(ENROLMENT, "ssigm.ssigmId")));
        entries.put("createSessionSchedule", ofRecords(input(LIVE_SESSION, "sessionId")));
        entries.put("createSessionParticipent", ofRecords(input(LIVE_SESSION, "sessionId"),
                new Input(PACKAGE_SESSION, List.of("sourceId"), PrebuiltQueryInputs::participantIsABatch),
                new Input(PERSON, List.of("sourceId"), Predicate.not(PrebuiltQueryInputs::participantIsABatch))));
        entries.put("upsertUserCustomField", ofRecords(input(PERSON, "userId"),
                input(CUSTOM_FIELD, "customFieldId")));

        BY_KEY = Collections.unmodifiableMap(entries);
    }

    private PrebuiltQueryInputs() {
    }

    /** The entry of a key as the query service spells it; null for a key it does not know. */
    static Entry of(String prebuiltKey) {
        return prebuiltKey == null ? null : BY_KEY.get(prebuiltKey);
    }

    /** Every entry, by key. */
    static Map<String, Entry> all() {
        return BY_KEY;
    }

    private static boolean participantIsABatch(Map<String, Object> parameters) {
        return "BATCH".equals(String.valueOf(parameters.get("sourceType")).trim());
    }

    private static Entry ofInstitute() {
        return new Entry(Rows.OF_THE_INSTITUTE, List.of());
    }

    private static Entry ofRecords(Input... records) {
        return new Entry(Rows.OF_THE_RECORDS, List.of(records));
    }

    private static Input input(Kind kind, String... parameters) {
        return new Input(kind, List.of(parameters), given -> true);
    }
}
