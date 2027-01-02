package vacademy.io.admin_core_service.features.user_subscription.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.ReferralOption;
import vacademy.io.admin_core_service.features.user_subscription.repository.CouponCodeRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.ReferralOptionRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionInstituteGuard;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * The referral option routes for each value of security.referral-option.mode: who may list, add,
 * change and delete the options of an institute, what is stored and which line is written. Spring
 * wires the classes as in the service; the real institute check and the real reader of the
 * caller's token run, what auth_service says of a caller comes from the test, and the repositories
 * keep their rows in memory.
 */
class ReferralOptionInstituteRouteTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROUTE = "/admin-core-service/v1/referral-option";
    private static final String REFUSED = "Only staff of the institute a referral option belongs to can do this";
    private static final List<String> MODES = List.of("off", "log", "enforce");

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";

    /** The stored options: three of this institute, one of another, and four that belong to none. */
    private static final String FIRST = "option-1";
    private static final String SECOND = "option-2";
    private static final String SMALL_LETTERS = "option-with-its-source-in-small-letters";
    private static final String OF_ELSEWHERE = "option-elsewhere";
    private static final String OTHER_SOURCE = "option-of-a-campaign";
    private static final String NO_SOURCE_ID = "option-without-source-id";
    private static final String EMPTY_SOURCE_ID = "option-with-an-empty-source-id";
    private static final String UNKNOWN_INSTITUTE = "option-of-an-unknown-institute";

    private static final SignedInCaller STAFF = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
    private static final SignedInCaller STAFF_OF_BOTH = STAFF.with(ELSEWHERE, "BRANCH OFFICE");

    /** Works in an institute of their own, and is at most a learner in this one. */
    private static final List<SignedInCaller> NOT_STAFF_HERE = List.of(
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            SignedInCaller.of("other-2").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(ELSEWHERE),
            SignedInCaller.of("other-3").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT", "TEACHER").selecting(ELSEWHERE),
            SignedInCaller.of("other-4").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(HERE),
            SignedInCaller.of("other-5").with(ELSEWHERE, "ADMIN").selecting(null));

    /** Works in this institute, whatever the app has selected. */
    private static final List<SignedInCaller> STAFF_HERE = List.of(STAFF, STAFF.selecting(null),
            STAFF_OF_BOTH, STAFF_OF_BOTH.selecting(ELSEWHERE),
            SignedInCaller.of("staff-2").with(HERE, "SALES OFFICE").selecting(HERE),
            SignedInCaller.of("staff-3").with(HERE, "STUDENT", "COUNSELLOR").selecting(HERE));

    private final ReferralOptionRepository options = mock(ReferralOptionRepository.class);
    private final InstituteRepository institutes = mock(InstituteRepository.class);
    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final Map<String, ReferralOption> rows = new LinkedHashMap<>();
    /** What an add handed to the repository. */
    private final List<ReferralOption> saved = new ArrayList<>();
    private final Logger guardLog = (Logger) LoggerFactory.getLogger(ReferralOptionInstituteGuard.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        rowsAsEveryTestFindsThem();
        when(institutes.existsById(any())).thenAnswer(call ->
                List.of(HERE, ELSEWHERE).contains(call.<String>getArgument(0)));
        when(options.findById(any())).thenAnswer(call -> Optional.ofNullable(rows.get(call.<String>getArgument(0))));
        when(options.findAllById(any())).thenAnswer(call -> {
            List<ReferralOption> found = new ArrayList<>();
            call.<Iterable<String>>getArgument(0).forEach(id -> Optional.ofNullable(rows.get(id)).ifPresent(found::add));
            return found;
        });
        when(options.findBySourceAndSourceIdAndStatusIn(any(), any(), any())).thenAnswer(call -> rows.values().stream()
                .filter(row -> call.getArgument(0).equals(row.getSource())
                        && call.getArgument(1).equals(row.getSourceId())
                        && call.<List<String>>getArgument(2).contains(row.getStatus())).toList());
        when(options.save(any())).thenAnswer(call -> {
            saved.add(call.getArgument(0));
            return call.getArgument(0);
        });
        levelBefore = guardLog.getLevel();
        guardLog.setLevel(Level.INFO);
        logs.start();
        guardLog.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        guardLog.detachAppender(logs);
        guardLog.setLevel(levelBefore);
    }

    private void rowsAsEveryTestFindsThem() {
        rows.clear();
        row(FIRST, "INSTITUTE", HERE);
        row(SECOND, "INSTITUTE", HERE);
        row(SMALL_LETTERS, "institute", HERE);
        row(OF_ELSEWHERE, "INSTITUTE", ELSEWHERE);
        row(OTHER_SOURCE, "CAMPAIGN", HERE);
        row(NO_SOURCE_ID, "INSTITUTE", null);
        row(EMPTY_SOURCE_ID, "INSTITUTE", "");
        row(UNKNOWN_INSTITUTE, "INSTITUTE", "inst-of-nobody");
    }

    private void row(String id, String source, String sourceId) {
        ReferralOption row = new ReferralOption();
        row.setId(id);
        row.setName("Stored");
        row.setSource(source);
        row.setSourceId(sourceId);
        row.setStatus("ACTIVE");
        row.setRefereeDiscountJson("{\"rewards\":10}");
        rows.put(id, row);
    }

    // ── requests, answers and what they leave behind ───────────────────────────────────────

    private record Call(HttpMethod method, String path, String body) {
    }

    private record Answer(int status, String body) {
    }

    private static Call change(String id, String... fields) {
        return new Call(HttpMethod.PUT, ROUTE + "/" + id, object(fields));
    }

    private static Call delete(String... ids) throws Exception {
        return new Call(HttpMethod.DELETE, ROUTE, JSON.writeValueAsString(ids));
    }

    private static Call add(String... fields) {
        return new Call(HttpMethod.POST, ROUTE, object(fields));
    }

    private static Call list(String sourceId) {
        return new Call(HttpMethod.GET, ROUTE + "?source=INSTITUTE&sourceId=" + sourceId, null);
    }

    /** A JSON object of name, value, name, value... */
    private static String object(String... fields) {
        Map<String, String> body = new LinkedHashMap<>();
        for (int i = 0; i < fields.length; i += 2) {
            body.put(fields[i], fields[i + 1]);
        }
        return JSON.valueToTree(body).toString();
    }

    private RuleDeployment service(Map<String, Object> environment) {
        return start(RuleDeployment.with(environment));
    }

    private RuleDeployment start(RuleDeployment service) {
        return service.given(options, institutes, mock(CouponCodeRepository.class),
                        mock(StudentSessionInstituteGroupMappingRepository.class), new ObjectMapper(),
                        mock(InstituteSettingService.class), mock(CounselorPoolRepository.class), validator)
                .start(AudienceRoleAccessService.class, InstituteStaffCheck.class, ReferralOptionInstituteGuard.class,
                        ReferralOptionService.class, ReferralOptionController.class);
    }

    private static Answer send(MockMvc routes, SignedInCaller caller, Call call) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(call.method(), call.path());
        if (call.body() != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(call.body());
        }
        MockHttpServletResponse response =
                routes.perform(caller == null ? request : caller.send(request)).andReturn().getResponse();
        return new Answer(response.getStatus(), response.getContentAsString());
    }

    /** One request to a service started with {@code mode}, on the rows every test starts from. */
    private Answer answer(String mode, SignedInCaller caller, Call call) throws Exception {
        rowsAsEveryTestFindsThem();
        saved.clear();
        if (caller != null) {
            validator.knows(caller);
        }
        try (RuleDeployment service = service(Map.of("SECURITY_REFERRAL_OPTION_MODE", mode))) {
            logs.list.clear(); // the line written at startup has its own test
            clearInvocations(options, institutes);
            return send(service.routes(ReferralOptionController.class), caller, call);
        }
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private String storedRows() {
        return JSON.valueToTree(rows.values()).toString();
    }

    private interface Check {
        void run() throws Exception;
    }

    /** A route by its word in the line, a request to it, and what the request leaves behind when it is served. */
    private record Route(String word, Call call, Check done) {
    }

    /** One request to each route, for the options of this institute. */
    private List<Route> everyRoute() throws Exception {
        return List.of(
                new Route("update", change(FIRST, "name", "Edited"),
                        () -> assertEquals("Edited", rows.get(FIRST).getName())),
                new Route("delete", delete(FIRST), () -> assertEquals("DELETED", rows.get(FIRST).getStatus())),
                new Route("add", add("name", "New", "source", "INSTITUTE", "source_id", HERE),
                        () -> assertEquals("New", saved.get(0).getName())),
                new Route("list", list(HERE), () -> verify(options)
                        .findBySourceAndSourceIdAndStatusIn("INSTITUTE", HERE, List.of("ACTIVE"))));
    }

    /** Every mode serves the request, {@code done} holds afterwards and no line is written. */
    private void inside(SignedInCaller caller, Call call, Check done) throws Exception {
        for (String mode : MODES) {
            assertEquals(200, answer(mode, caller, call).status(), mode + " " + caller);
            done.run();
            assertEquals(List.of(), lines(), mode + " " + caller);
        }
    }

    /**
     * off and log serve the request, with the same answer and {@code done} afterwards; log writes the
     * line. enforce answers 403 in plain words, stores nothing and writes the line.
     */
    private void outside(SignedInCaller caller, Call call, String line, Check done) throws Exception {
        String written = "REFERRAL_OPTION_WOULD_REFUSE " + line;
        Answer served = answer("off", caller, call);
        assertEquals(200, served.status(), "off " + caller);
        done.run();
        assertEquals(List.of(), lines(), "off " + caller);

        assertEquals(served, answer("log", caller, call), "log " + caller);
        done.run();
        assertEquals(List.of(written + " mode=log"), lines(), "log " + caller);

        Answer refused = answer("enforce", caller, call);
        assertEquals(403, refused.status(), "enforce " + caller);
        assertEquals(REFUSED, JSON.readTree(refused.body()).get("ex").asText());
        assertEquals(List.of(written + " mode=enforce"), lines(), "enforce " + caller);
        assertNothingStored();
    }

    private void assertNothingStored() {
        String now = storedRows();
        verify(options, never()).save(any());
        verify(options, never()).saveAll(any());
        rowsAsEveryTestFindsThem();
        assertEquals(storedRows(), now);
    }

    private static String line(String route, SignedInCaller caller, String institute, String reason) {
        return "route=" + route + " user=" + caller.userId() + " institute=" + institute + " reason=" + reason;
    }

    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    // ── change ─────────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("change: staff of the option's institute, whichever institute is selected")
    void change_byStaffOfItsInstitute() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            // What the settings page sends: every field, the institute included.
            inside(staff, change(FIRST, "id", FIRST, "name", "Edited", "source", "INSTITUTE", "source_id", HERE,
                    "status", "ACTIVE"), () -> {
                assertEquals("Edited", rows.get(FIRST).getName());
                assertEquals(HERE, rows.get(FIRST).getSourceId());
                verify(options).save(rows.get(FIRST));
            });
            inside(staff, change(FIRST, "name", "Edited"), () -> assertEquals("Edited", rows.get(FIRST).getName()));
        }
    }

    @Test
    @DisplayName("change: anyone who does not work in the option's institute is outside the rule")
    void change_byAnyoneElse() throws Exception {
        for (SignedInCaller other : NOT_STAFF_HERE) {
            outside(other, change(FIRST, "name", "Edited"), line("update", other, HERE, "not_staff"), () -> {
                assertEquals("Edited", rows.get(FIRST).getName());
                assertNull(rows.get(FIRST).getRefereeDiscountJson());
                verify(options).save(rows.get(FIRST));
            });
        }
        // Taking the option into the caller's own institute is the same request to the rule.
        SignedInCaller other = NOT_STAFF_HERE.get(0);
        outside(other, change(FIRST, "source_id", ELSEWHERE), line("update", other, HERE, "not_staff"),
                () -> assertEquals(ELSEWHERE, rows.get(FIRST).getSourceId()));
    }

    @Test
    @DisplayName("change: a source in small letters names an institute as well")
    void change_ofAnOptionWithItsSourceInSmallLetters() throws Exception {
        inside(STAFF, change(SMALL_LETTERS, "name", "Edited"),
                () -> assertEquals("Edited", rows.get(SMALL_LETTERS).getName()));
        SignedInCaller other = NOT_STAFF_HERE.get(0);
        outside(other, change(SMALL_LETTERS, "name", "Edited"), line("update", other, HERE, "not_staff"),
                () -> assertEquals("Edited", rows.get(SMALL_LETTERS).getName()));
    }

    @Test
    @DisplayName("change: a body that gives the option away needs the caller to work there as well")
    void change_toAnotherInstitute() throws Exception {
        outside(STAFF, change(FIRST, "source_id", ELSEWHERE), line("update", STAFF, HERE, "moved"),
                () -> assertEquals(ELSEWHERE, rows.get(FIRST).getSourceId()));
        // To no institute: another source, or an empty source id, which replaces the stored one.
        outside(STAFF, change(FIRST, "source", "CAMPAIGN"), line("update", STAFF, HERE, "moved"),
                () -> assertEquals("CAMPAIGN", rows.get(FIRST).getSource()));
        outside(STAFF, change(FIRST, "source_id", ""), line("update", STAFF, HERE, "moved"),
                () -> assertEquals("", rows.get(FIRST).getSourceId()));

        for (SignedInCaller both : List.of(STAFF_OF_BOTH, STAFF_OF_BOTH.selecting(ELSEWHERE), STAFF_OF_BOTH.selecting(null))) {
            inside(both, change(FIRST, "source_id", ELSEWHERE),
                    () -> assertEquals(ELSEWHERE, rows.get(FIRST).getSourceId()));
        }
    }

    @Test
    @DisplayName("change: an unknown id is answered 404 in every mode")
    void change_ofAnUnknownOption() throws Exception {
        for (String mode : MODES) {
            assertEquals(404, answer(mode, NOT_STAFF_HERE.get(0), change("option-of-nobody", "name", "Edited")).status(), mode);
            assertEquals(List.of(), lines(), mode);
            assertNothingStored();
        }
    }

    // ── delete ─────────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("delete: staff of the institute of every option found; unknown ids are passed over")
    void delete_byStaffOfTheirInstitute() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            inside(staff, delete(FIRST, "option-of-nobody", SECOND), () -> {
                assertEquals("DELETED", rows.get(FIRST).getStatus());
                assertEquals("DELETED", rows.get(SECOND).getStatus());
                assertEquals("ACTIVE", rows.get(OF_ELSEWHERE).getStatus());
                verify(options).saveAll(List.of(rows.get(FIRST), rows.get(SECOND)));
            });
        }
        inside(STAFF_OF_BOTH, delete(FIRST, OF_ELSEWHERE), () -> {
            assertEquals("DELETED", rows.get(FIRST).getStatus());
            assertEquals("DELETED", rows.get(OF_ELSEWHERE).getStatus());
        });
        // Ids that match no row are nobody's, so anyone gets the answer the route gives for them.
        inside(NOT_STAFF_HERE.get(0), delete("option-of-nobody"), () -> verify(options).saveAll(List.of()));
        inside(STAFF, delete(), () -> verify(options).saveAll(List.of()));
    }

    @Test
    @DisplayName("delete: one option of another institute keeps the whole list")
    void delete_withAnOptionOfAnotherInstitute() throws Exception {
        outside(STAFF, delete(FIRST, OF_ELSEWHERE, SECOND), line("delete", STAFF, ELSEWHERE, "not_staff"), () -> {
            for (String id : List.of(FIRST, OF_ELSEWHERE, SECOND)) {
                assertEquals("DELETED", rows.get(id).getStatus(), id);
            }
        });
        for (SignedInCaller other : NOT_STAFF_HERE) {
            outside(other, delete(FIRST), line("delete", other, HERE, "not_staff"),
                    () -> assertEquals("DELETED", rows.get(FIRST).getStatus()));
        }
    }

    // ── options that belong to no institute ────────────────────────────────────────────────

    @Test
    @DisplayName("an option of no institute is for a platform super admin")
    void anOptionOfNoInstitute() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(HERE);
        for (String id : List.of(OTHER_SOURCE, NO_SOURCE_ID, EMPTY_SOURCE_ID, UNKNOWN_INSTITUTE)) {
            Check changed = () -> assertEquals("Edited", rows.get(id).getName(), id);
            Check deleted = () -> assertEquals("DELETED", rows.get(id).getStatus(), id);
            outside(STAFF, change(id, "name", "Edited"), line("update", STAFF, "-", "institute_unresolved"), changed);
            outside(STAFF, delete(FIRST, id), line("delete", STAFF, "-", "institute_unresolved"), deleted);
            // Naming one's own institute in the body does not make it theirs.
            outside(STAFF, change(id, "source", "INSTITUTE", "source_id", HERE),
                    line("update", STAFF, "-", "institute_unresolved"),
                    () -> assertEquals(HERE, rows.get(id).getSourceId()));
            try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
                inside(platform, change(id, "name", "Edited"), changed);
                inside(platform, delete(id), deleted);
            }
        }
    }

    // ── add ────────────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("add: for an institute the caller works in")
    void add_forAnInstituteOfTheCaller() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            inside(staff, add("name", "New", "source", "INSTITUTE", "source_id", HERE, "status", "ACTIVE"), () -> {
                assertEquals(1, saved.size());
                assertEquals("New", saved.get(0).getName());
                assertEquals(HERE, saved.get(0).getSourceId());
                assertNull(saved.get(0).getId());
            });
        }
    }

    @Test
    @DisplayName("add: for another institute, or for none, it is outside the rule")
    void add_forAnotherInstituteOrNone() throws Exception {
        Check stored = () -> {
            assertEquals(1, saved.size());
            assertEquals("New", saved.get(0).getName());
        };
        for (SignedInCaller other : NOT_STAFF_HERE) {
            outside(other, add("name", "New", "source", "INSTITUTE", "source_id", HERE),
                    line("add", other, HERE, "not_staff"), stored);
        }
        outside(STAFF, add("name", "New", "source", "INSTITUTE", "source_id", ""),
                line("add", STAFF, "-", "no_institute"), stored);
        outside(STAFF, add("name", "New", "source", "INSTITUTE"), line("add", STAFF, "-", "no_institute"), stored);
        outside(STAFF, add("name", "New", "source", "INSTITUTE", "source_id", "inst-of-nobody"),
                line("add", STAFF, "-", "institute_unresolved"), stored);
        outside(STAFF, add("name", "New", "source", "CAMPAIGN", "source_id", HERE),
                line("add", STAFF, "-", "institute_unresolved"), stored);
    }

    @Test
    @DisplayName("add: an id in the body is left out in every mode, and what is added is a new row")
    void add_withAnId() throws Exception {
        Call withId = add("id", OF_ELSEWHERE, "name", "New", "source", "INSTITUTE", "source_id", HERE);
        String line = "REFERRAL_OPTION_WOULD_REFUSE " + line("add", STAFF, HERE, "id_in_body");

        for (String mode : MODES) {
            assertEquals(200, answer(mode, STAFF, withId).status(), mode);
            assertEquals(1, saved.size(), mode);
            assertNull(saved.get(0).getId(), mode);
            assertEquals("New", saved.get(0).getName(), mode);
            assertEquals(HERE, saved.get(0).getSourceId(), mode);
            assertEquals("off".equals(mode) ? List.of() : List.of(line + " mode=" + mode), lines(), mode);
        }

        // An empty id names no row, so it is not worth a line; it is left out like any other.
        Call emptyId = add("id", "", "name", "New", "source", "INSTITUTE", "source_id", HERE);
        for (String mode : MODES) {
            assertEquals(200, answer(mode, STAFF, emptyId).status(), mode);
            assertNull(saved.get(0).getId(), mode);
            assertEquals(List.of(), lines(), mode);
        }
    }

    @Test
    @DisplayName("add: with an id and for another institute, log writes one line per reason")
    void add_withAnIdForAnotherInstitute() throws Exception {
        Call call = add("id", FIRST, "name", "New", "source", "INSTITUTE", "source_id", ELSEWHERE);
        String notStaff = "REFERRAL_OPTION_WOULD_REFUSE " + line("add", STAFF, ELSEWHERE, "not_staff");

        assertEquals(200, answer("log", STAFF, call).status());
        assertNull(saved.get(0).getId());
        assertEquals(List.of(notStaff + " mode=log", "REFERRAL_OPTION_WOULD_REFUSE "
                + line("add", STAFF, ELSEWHERE, "id_in_body") + " mode=log"), lines());

        assertEquals(403, answer("enforce", STAFF, call).status());
        assertEquals(List.of(notStaff + " mode=enforce"), lines());
        assertNothingStored();
    }

    // ── list ───────────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("list: the options of an institute the caller works in")
    void list_ofAnInstituteOfTheCaller() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            for (String mode : MODES) {
                Answer answer = answer(mode, staff, list(HERE));
                assertEquals(200, answer.status(), mode + " " + staff);
                assertEquals(List.of(FIRST, SECOND), ids(answer), mode + " " + staff);
                assertEquals(List.of(), lines(), mode + " " + staff);
            }
        }
    }

    @Test
    @DisplayName("list: another institute's options, or no institute's, are outside the rule")
    void list_ofAnotherInstituteOrNone() throws Exception {
        for (SignedInCaller other : NOT_STAFF_HERE) {
            assertListedOutside(other, HERE, List.of(FIRST, SECOND), line("list", other, HERE, "not_staff"));
        }
        assertListedOutside(STAFF, "", List.of(EMPTY_SOURCE_ID), line("list", STAFF, "-", "no_institute"));
        // Text that is no institute's id does not get into the line.
        assertListedOutside(STAFF, "inst-of-nobody", List.of(UNKNOWN_INSTITUTE),
                line("list", STAFF, "-", "institute_unresolved"));
    }

    private void assertListedOutside(SignedInCaller caller, String sourceId, List<String> listed, String line)
            throws Exception {
        for (String mode : List.of("off", "log")) {
            Answer answer = answer(mode, caller, list(sourceId));
            assertEquals(200, answer.status(), mode + " " + caller);
            assertEquals(listed, ids(answer), mode + " " + caller);
            assertEquals("off".equals(mode) ? List.of() : List.of("REFERRAL_OPTION_WOULD_REFUSE " + line + " mode=log"),
                    lines(), mode + " " + caller);
        }
        Answer refused = answer("enforce", caller, list(sourceId));
        assertEquals(403, refused.status());
        assertEquals(REFUSED, JSON.readTree(refused.body()).get("ex").asText());
        assertEquals(List.of("REFERRAL_OPTION_WOULD_REFUSE " + line + " mode=enforce"), lines());
        verifyNoInteractions(options);
    }

    private static List<String> ids(Answer answer) throws Exception {
        List<String> ids = new ArrayList<>();
        for (JsonNode option : JSON.readTree(answer.body())) {
            ids.add(option.get("id").asText());
        }
        return ids;
    }

    @Test
    @DisplayName("list: one line per caller and reason in ten minutes, and enforce refuses every time")
    void list_writesItsLineOnceInTenMinutes() throws Exception {
        SignedInCaller one = NOT_STAFF_HERE.get(0);
        SignedInCaller two = NOT_STAFF_HERE.get(1);
        for (String mode : List.of("log", "enforce")) {
            int expected = "log".equals(mode) ? 200 : 403;
            long[] now = {0L};
            try (RuleDeployment service = service(Map.of("SECURITY_REFERRAL_OPTION_MODE", mode))) {
                ReflectionTestUtils.setField(service.bean(ReferralOptionInstituteGuard.class), "clock",
                        (LongSupplier) () -> now[0]);
                MockMvc routes = service.routes(ReferralOptionController.class);
                logs.list.clear();
                String first = "REFERRAL_OPTION_WOULD_REFUSE " + line("list", one, HERE, "not_staff") + " mode=" + mode;
                String second = "REFERRAL_OPTION_WOULD_REFUSE " + line("list", two, HERE, "not_staff") + " mode=" + mode;
                String none = "REFERRAL_OPTION_WOULD_REFUSE " + line("list", one, "-", "no_institute") + " mode=" + mode;
                for (int i = 0; i < 3; i++) {
                    assertEquals(expected, send(routes, one, list(HERE)).status());
                    assertEquals(expected, send(routes, two, list(HERE)).status());
                    assertEquals(expected, send(routes, one, list("")).status());
                }
                assertEquals(List.of(first, second, none), lines());

                now[0] = Duration.ofMinutes(10).minusSeconds(1).toNanos();
                assertEquals(expected, send(routes, one, list(HERE)).status());
                assertEquals(3, lines().size());
                now[0] = Duration.ofMinutes(10).plusSeconds(1).toNanos();
                assertEquals(expected, send(routes, one, list(HERE)).status());
                assertEquals(List.of(first, second, none, first), lines());

                // A change, unlike the list, writes its line for every request.
                for (int i = 0; i < 2; i++) {
                    assertEquals(expected, send(routes, one, change(FIRST, "name", "Edited")).status());
                }
                assertEquals(6, lines().size());
            }
        }
    }

    // ── every route ────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a learner role next to an assigned one is inside the rule with the institute selected, not with another or none")
    void aLearnerRoleNextToAnAssignedRole() throws Exception {
        for (String[] roles : List.of(new String[]{"STUDENT", "SALES OFFICE"}, new String[]{"PARENT", "EVALUATOR"},
                new String[]{"STUDENT", "MENTOR"})) {
            SignedInCaller person = SignedInCaller.of("staff-5").with(HERE, roles).with(ELSEWHERE, "ADMIN");
            for (Route route : everyRoute()) {
                inside(person.selecting(HERE), route.call(), route.done());
                for (String selected : new String[]{ELSEWHERE, null}) {
                    outside(person.selecting(selected), route.call(), line(route.word(), person, HERE, "not_staff"),
                            route.done());
                }
            }
        }
    }

    @Test
    @DisplayName("TEACHER next to a learner role is inside the rule where learners may not create courses, outside where they may")
    void teacherNextToALearnerRole() throws Exception {
        SignedInCaller person = SignedInCaller.of("staff-6").with(HERE, "STUDENT", "TEACHER").selecting(HERE);
        for (Route route : everyRoute()) {
            validator.learnersCreateCourses(false);
            inside(person, route.call(), route.done());
            validator.learnersCreateCourses(true);
            outside(person, route.call(), line(route.word(), person, HERE, "not_staff"), route.done());
        }
    }

    @Test
    @DisplayName("a platform super admin is inside the rule on every route, with any institute selected")
    void aPlatformSuperAdmin() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
            for (String selected : new String[]{null, HERE, ELSEWHERE}) {
                SignedInCaller platform = SignedInCaller.of("platform-1").selecting(selected);
                inside(platform, change(FIRST, "source_id", ELSEWHERE),
                        () -> assertEquals(ELSEWHERE, rows.get(FIRST).getSourceId()));
                inside(platform, delete(FIRST, OF_ELSEWHERE), () -> assertEquals("DELETED", rows.get(FIRST).getStatus()));
                inside(platform, add("name", "New", "source", "INSTITUTE", "source_id", HERE),
                        () -> assertEquals("New", saved.get(0).getName()));
                inside(platform, list(HERE), () -> verify(options)
                        .findBySourceAndSourceIdAndStatusIn("INSTITUTE", HERE, List.of("ACTIVE")));
            }
        }
        // The same account when the list does not name it.
        SignedInCaller account = SignedInCaller.of("platform-1").selecting(HERE);
        outside(account, delete(FIRST), line("delete", account, HERE, "not_staff"),
                () -> assertEquals("DELETED", rows.get(FIRST).getStatus()));
    }

    @Test
    @DisplayName("a request without a caller is served by off and log, and refused by enforce")
    void aRequestWithoutACaller() throws Exception {
        for (Route route : everyRoute()) {
            assertEquals(200, answer("off", null, route.call()).status());
            assertEquals(List.of(), lines());
            assertEquals(200, answer("log", null, route.call()).status());
            assertEquals(List.of("REFERRAL_OPTION_WOULD_REFUSE route=" + route.word() + " user=- institute=" + HERE
                    + " reason=not_staff mode=log"), lines());
            assertEquals(403, answer("enforce", null, route.call()).status());
            assertNothingStored();
        }
    }

    @Test
    @DisplayName("the stored rows are read once, and the institute is looked up only for a line")
    void lookupsPerRequest() throws Exception {
        for (String mode : List.of("log", "enforce")) {
            for (SignedInCaller caller : List.of(STAFF_OF_BOTH.selecting(ELSEWHERE), NOT_STAFF_HERE.get(0))) {
                boolean staff = caller.userId().equals(STAFF.userId());
                boolean stores = staff || "log".equals(mode);

                answer(mode, caller, change(FIRST, "name", "Edited"));
                verify(options).findById(FIRST);
                verify(options, times(stores ? 1 : 0)).save(any());
                verifyNoMoreInteractions(options);
                verify(institutes, times(staff ? 0 : 1)).existsById(HERE);
                verifyNoMoreInteractions(institutes);

                answer(mode, caller, delete(FIRST, SECOND));
                verify(options).findAllById(List.of(FIRST, SECOND));
                verify(options, times(stores ? 1 : 0)).saveAll(any());
                verifyNoMoreInteractions(options);
                verify(institutes, times(staff ? 0 : 1)).existsById(HERE);
                verifyNoMoreInteractions(institutes);
            }
        }
        answer("off", NOT_STAFF_HERE.get(0), change(FIRST, "name", "Edited"));
        verifyNoInteractions(institutes);
    }

    @Test
    @DisplayName("a lookup that fails: log mode changes no answer and writes its own line, enforce mode lets nothing through")
    void aFailedLookup() throws Exception {
        doThrow(new IllegalStateException("down")).when(institutes).existsById(any());
        SignedInCaller other = NOT_STAFF_HERE.get(0);
        for (Route route : everyRoute()) {
            Answer served = answer("off", other, route.call());
            assertEquals(200, served.status(), route.word());
            route.done().run();
            assertEquals(List.of(), lines(), route.word());

            assertEquals(served, answer("log", other, route.call()), route.word());
            route.done().run();
            assertEquals(List.of("REFERRAL_OPTION_CHECK_FAILED route=" + route.word()
                    + " mode=log error=IllegalStateException"), lines());
            assertEquals(Level.WARN, logs.list.get(0).getLevel());

            assertNotEquals(200, answer("enforce", other, route.call()).status(), route.word());
            assertEquals(List.of(), lines(), route.word());
            assertNothingStored();
            verify(options, never()).findBySourceAndSourceIdAndStatusIn(any(), any(), any());
        }
    }

    // ── the switch ─────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the switch is log unless SECURITY_REFERRAL_OPTION_MODE says off or enforce, and startup names it")
    void theSwitch() {
        assertEquals("${SECURITY_REFERRAL_OPTION_MODE:log}",
                RuleDeployment.propertyFile().getProperty(ReferralOptionInstituteGuard.PROPERTY));
        assertStartsWith("log", RuleDeployment.withoutSettings());
        assertStartsWith("log", RuleDeployment.with(Map.of()));
        for (String value : List.of("", "log", "on", "true", "enforced")) {
            assertStartsWith("log", RuleDeployment.with(Map.of("SECURITY_REFERRAL_OPTION_MODE", value)));
        }
        assertStartsWith("off", RuleDeployment.with(Map.of("SECURITY_REFERRAL_OPTION_MODE", "off")));
        assertStartsWith("enforce", RuleDeployment.with(Map.of("SECURITY_REFERRAL_OPTION_MODE", " Enforce ")));
    }

    private void assertStartsWith(String mode, RuleDeployment deployment) {
        logs.list.clear();
        try (RuleDeployment service = start(deployment)) {
            assertEquals("enforce".equals(mode), service.bean(ReferralOptionInstituteGuard.class).enforces());
        }
        assertEquals(List.of("Referral options are for staff of the institute they belong to: "
                + "security.referral-option.mode=" + mode + "."), lines());
        assertEquals(Level.INFO, logs.list.get(0).getLevel());
    }
}
