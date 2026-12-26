package vacademy.io.admin_core_service.core.security;

import jakarta.persistence.Column;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.entity.UserLeadProfile;
import vacademy.io.admin_core_service.features.common.entity.InstituteCustomField;
import vacademy.io.admin_core_service.features.institute_learner.entity.StudentSessionInstituteGroupMapping;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.workflow.entity.Workflow;
import vacademy.io.common.institute.entity.PackageInstitute;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/**
 * What the statements of {@link RecordInstituteResolver#ofOtherInstitutes} find: they run against an in-memory
 * database whose tables and columns are the ones the entities name. A column that a test does not mention holds
 * a text of its own, so a statement that reads another column than it should finds something else.
 */
class RecordsOfOtherInstitutesDbTest {

    private static final String URL = "jdbc:h2:mem:records_of_other_institutes;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
    private static final String OWN = "inst-1";
    private static final String OTHER = "inst-2";
    private static final String THIRD = "inst-3";

    /** Each way a row places a person in an institute, or in none. */
    private final List<BiConsumer<String, String>> learnerOrLead =
            List.of(this::enrolled, this::gaveAResponse, this::isInAResponse);

    private JdbcTemplate db;
    private RecordInstituteResolver records;
    private int applications;

    @BeforeEach
    void setUp() {
        db = new JdbcTemplate(new DriverManagerDataSource(URL, "sa", ""));
        db.execute("DROP ALL OBJECTS");
        for (Class<?> entity : List.of(PackageSession.class, PackageInstitute.class, LiveSession.class,
                SessionSchedule.class, StudentSessionInstituteGroupMapping.class, Audience.class, AudienceResponse.class,
                UserLeadProfile.class, Workflow.class, InstituteCustomField.class)) {
            db.execute("CREATE TABLE " + table(entity) + " ("
                    + String.join(" VARCHAR(255), ", columns(entity)) + " VARCHAR(255))");
        }
        // Their ids are of type uuid, and a lead names them as text.
        db.execute("CREATE TABLE applicant (id UUID, application_stage_id VARCHAR(255))");
        db.execute("CREATE TABLE application_stage (id UUID, institute_id VARCHAR(255))");
        for (String institute : List.of(OWN, OTHER, THIRD, "")) {
            row(Audience.class, "id", form(institute), "institute_id", institute);
        }
        DataSourceProperties database = new DataSourceProperties();
        database.setUrl(URL);
        database.setUsername("sa");
        database.setPassword("");
        records = new RecordInstituteResolver(database, 2, 5000);
    }

    @AfterEach
    void tearDown() {
        records.close();
        db.execute("SHUTDOWN");
    }

    private static String table(Class<?> entity) {
        return entity.getAnnotation(Table.class).name();
    }

    private static List<String> columns(Class<?> entity) {
        return Arrays.stream(entity.getDeclaredFields()).filter(field -> !field.isSynthetic()).map(field -> {
            Column column = field.getAnnotation(Column.class);
            JoinColumn link = field.getAnnotation(JoinColumn.class);
            String name = link != null ? link.name() : column != null ? column.name() : "";
            return name.isEmpty() ? field.getName().replaceAll("([A-Z])", "_$1").toLowerCase(Locale.ROOT) : name;
        }).toList();
    }

    private void row(Class<?> entity, String... columnsAndValues) {
        Map<String, String> row = new LinkedHashMap<>();
        columns(entity).forEach(column -> row.put(column, "other " + column));
        for (int i = 0; i < columnsAndValues.length; i += 2) {
            row.put(columnsAndValues[i], columnsAndValues[i + 1]);
        }
        db.update("INSERT INTO " + table(entity) + " (" + String.join(", ", row.keySet()) + ") VALUES ("
                + String.join(", ", Collections.nCopies(row.size(), "?")) + ")", row.values().toArray());
    }

    /** A form of this institute; null is a response that belongs to no form. */
    private static String form(String institute) {
        return institute == null ? null : "form of " + institute;
    }

    private void enrolled(String person, String institute) {
        row(StudentSessionInstituteGroupMapping.class, "user_id", person, "institute_id", institute);
    }

    private void gaveAResponse(String person, String institute) {
        row(AudienceResponse.class, "user_id", person, "audience_id", form(institute));
    }

    /** The response is about the person; somebody else gave it. */
    private void isInAResponse(String person, String institute) {
        row(AudienceResponse.class, "student_user_id", person, "audience_id", form(institute));
    }

    private void leadProfile(String person, String institute) {
        row(UserLeadProfile.class, "user_id", person, "institute_id", institute);
    }

    /** A lead that came with an application: it has no form, and its application is in a stage of this institute. */
    private void leadOfAnApplication(String id, String institute) {
        String stage = new UUID(1, ++applications).toString();
        String application = new UUID(2, applications).toString();
        db.update("INSERT INTO application_stage (id, institute_id) VALUES (CAST(? AS UUID), ?)", stage, institute);
        db.update("INSERT INTO applicant (id, application_stage_id) VALUES (CAST(? AS UUID), ?)", application, stage);
        row(AudienceResponse.class, "id", id, "audience_id", null, "applicant_id", application);
    }

    /** One record of this kind that belongs to these institutes. */
    private void stored(Kind kind, String id, String... institutes) {
        if (kind == Kind.PACKAGE_SESSION) {
            row(PackageSession.class, "id", id, "package_id", "package of " + id);
        } else if (kind == Kind.LIVE_SESSION_SCHEDULE) {
            row(SessionSchedule.class, "id", id, "session_id", "class of " + id);
        }
        for (String institute : institutes) {
            switch (kind) {
                case PACKAGE_SESSION -> row(PackageInstitute.class, "package_id", "package of " + id, "institute_id", institute);
                case PACKAGE -> row(PackageInstitute.class, "package_id", id, "institute_id", institute);
                case LIVE_SESSION -> row(LiveSession.class, "id", id, "institute_id", institute);
                case LIVE_SESSION_SCHEDULE -> row(LiveSession.class, "id", "class of " + id, "institute_id", institute);
                case ENROLMENT -> row(StudentSessionInstituteGroupMapping.class, "id", id, "institute_id", institute);
                case LEAD -> row(AudienceResponse.class, "id", id, "audience_id", form(institute));
                case WORKFLOW -> row(Workflow.class, "id", id, "institute_id", institute);
                case PERSON -> enrolled(id, institute);
                case CUSTOM_FIELD -> row(InstituteCustomField.class, "custom_field_id", id, "institute_id", institute);
            }
        }
    }

    private Set<String> ofOthers(Kind kind, String askedFor, String... ids) {
        return records.ofOtherInstitutes(kind, List.of(ids), askedFor);
    }

    @Test
    void everyKindOfRecordIsFoundInItsInstitute() {
        for (Kind kind : Kind.values()) {
            String own = kind + "-own";
            String other = kind + "-other";
            String none = kind + "-none";
            String blank = kind + "-blank";
            stored(kind, own, OWN);
            stored(kind, other, OTHER);
            stored(kind, none, (String) null);
            stored(kind, blank, "");
            // Asked from both sides, so that each of the two records is found once.
            String[] all = {own, other, none, blank, "names nothing"};
            assertEquals(Set.of(other), ofOthers(kind, OWN, all), kind.name());
            assertEquals(Set.of(own), ofOthers(kind, OTHER, all), kind.name());
            assertEquals(Set.of(own, other), ofOthers(kind, THIRD, all), kind.name());
        }
    }

    /** As {@code institutesByLead} says: without a form, the stage its application is in says whose the lead is. */
    @Test
    void theLeadOfAnApplicationBelongsToTheInstituteOfItsStage() {
        leadOfAnApplication("lead-own", OWN);
        leadOfAnApplication("lead-other", OTHER);
        String[] both = {"lead-own", "lead-other"};
        assertEquals(Map.of("lead-own", OWN, "lead-other", OTHER), records.institutesByLead(List.of(both)));
        assertEquals(Set.of("lead-other"), ofOthers(Kind.LEAD, OWN, both));
        assertEquals(Set.of("lead-own"), ofOthers(Kind.LEAD, OTHER, both));
        assertEquals(Set.of("lead-own", "lead-other"), ofOthers(Kind.LEAD, THIRD, both));
    }

    @Test
    void aRecordOfSeveralInstitutesBelongsToEachOfThem() {
        for (Kind kind : List.of(Kind.PACKAGE_SESSION, Kind.PACKAGE, Kind.PERSON, Kind.CUSTOM_FIELD)) {
            String shared = kind + "-shared";
            stored(kind, shared, OWN, OTHER);
            assertEquals(Set.of(), ofOthers(kind, OWN, shared), kind.name());
            assertEquals(Set.of(), ofOthers(kind, OTHER, shared), kind.name());
            assertEquals(Set.of(shared), ofOthers(kind, THIRD, shared), kind.name());
        }
    }

    /** The fields an institute uses are found on its own rows; only the others are asked for a second time. */
    @Test
    void theFieldsOfAnInstituteAreFoundOnItsOwnRows() {
        stored(Kind.CUSTOM_FIELD, "own", OWN);
        stored(Kind.CUSTOM_FIELD, "shared", OTHER, OWN);
        stored(Kind.CUSTOM_FIELD, "other", OTHER);
        NamedParameterJdbcTemplate jdbc = spy((NamedParameterJdbcTemplate) ReflectionTestUtils.getField(records, "jdbc"));
        ReflectionTestUtils.setField(records, "jdbc", jdbc);

        assertEquals(Set.of(), ofOthers(Kind.CUSTOM_FIELD, OWN, "own", "shared"));
        verify(jdbc, never()).query(anyString(), anyMap(), any(RowCallbackHandler.class));

        assertEquals(Set.of("other"), ofOthers(Kind.CUSTOM_FIELD, OWN, "own", "shared", "other"));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> asked = ArgumentCaptor.forClass(Map.class);
        verify(jdbc).query(anyString(), asked.capture(), any(RowCallbackHandler.class));
        assertEquals(List.of("other"), asked.getValue().get("ids"));
    }

    @Test
    void eachOfAPersonsRowsPlacesThem() {
        List<BiConsumer<String, String>> ways = new ArrayList<>(learnerOrLead);
        ways.add(this::leadProfile);
        for (int way = 0; way < ways.size(); way++) {
            String person = "person-" + way;
            ways.get(way).accept(person, OTHER);
            assertEquals(Set.of(person), ofOthers(Kind.PERSON, OWN, person), person);
            assertEquals(Set.of(), ofOthers(Kind.PERSON, OTHER, person), person);
            assertEquals(List.of(OTHER), records.ofPerson(person));
        }
    }

    @Test
    void aLeadProfileOnlyCountsForSomeoneNoOtherRowPlaces() {
        for (int way = 0; way < learnerOrLead.size(); way++) {
            // Placed elsewhere: a profile in the own institute, as a step of its workflow stores one, changes nothing.
            String placed = "placed-" + way;
            learnerOrLead.get(way).accept(placed, OTHER);
            assertEquals(Set.of(placed), ofOthers(Kind.PERSON, OWN, placed));
            leadProfile(placed, OWN);
            assertEquals(Set.of(placed), ofOthers(Kind.PERSON, OWN, placed), placed);
            assertEquals(Set.of(), ofOthers(Kind.PERSON, OTHER, placed), placed);
            assertEquals(List.of(OTHER), records.ofPerson(placed));

            // A row without an institute, and a response without a form, place nobody.
            for (String none : new String[] {null, ""}) {
                String profileOnly = "profile-only-" + way + none;
                learnerOrLead.get(way).accept(profileOnly, none);
                assertEquals(Set.of(), ofOthers(Kind.PERSON, OWN, profileOnly), profileOnly);
                leadProfile(profileOnly, OTHER);
                assertEquals(Set.of(profileOnly), ofOthers(Kind.PERSON, OWN, profileOnly), profileOnly);
                assertEquals(Set.of(), ofOthers(Kind.PERSON, OTHER, profileOnly), profileOnly);
                assertEquals(List.of(OTHER), records.ofPerson(profileOnly));
            }
        }
    }

    /** Whatever rows somebody has, the lookup for many people says of them what {@code ofPerson} says. */
    @Test
    void manyPeopleAreLookedUpAsOnePersonIs() {
        List<BiConsumer<String, String>> ways = new ArrayList<>(learnerOrLead);
        ways.add(this::leadProfile);
        String[] institutes = {OWN, OTHER, THIRD, null, ""};
        Random random = new Random(7);
        Map<String, List<String>> known = new HashMap<>();
        for (int i = 0; i < 300; i++) {
            String person = "person-" + i;
            for (int rows = random.nextInt(4); rows > 0; rows--) {
                ways.get(random.nextInt(ways.size())).accept(person, institutes[random.nextInt(institutes.length)]);
            }
            known.put(person, records.ofPerson(person));
        }
        for (String institute : List.of(OWN, OTHER, THIRD)) {
            Set<String> elsewhere = new HashSet<>(known.keySet());
            elsewhere.removeIf(person -> known.get(person).isEmpty() || known.get(person).contains(institute));
            assertTrue(elsewhere.size() > 50 && elsewhere.size() < 250, institute + ": " + elsewhere.size());
            assertEquals(elsewhere, records.ofOtherInstitutes(Kind.PERSON, known.keySet(), institute), institute);
        }
    }
}
