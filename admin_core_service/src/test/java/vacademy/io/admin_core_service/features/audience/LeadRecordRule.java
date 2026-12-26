package vacademy.io.admin_core_service.features.audience;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.audience.service.LeadRecordGuard;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * What the tests of the lead routes share: the service started once for each value of
 * security.lead-record.mode, the people who ask, and what a request inside or outside the rule
 * comes to in each mode. Spring wires the classes under test and the rule as in the service; the
 * real institute check and the real reader of the caller's token run, and everything else is a
 * mock ({@link Collaborators}).
 */
abstract class LeadRecordRule {

    static final ObjectMapper JSON = new ObjectMapper();
    static final List<String> MODES = List.of("off", "log", "enforce");

    static final String HERE = "inst-here";
    static final String ELSEWHERE = "inst-elsewhere";

    static final SignedInCaller STAFF = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);

    /** Works in the record's institute, whatever the app has selected. */
    static final List<SignedInCaller> STAFF_HERE = List.of(STAFF, STAFF.selecting(null),
            STAFF.with(ELSEWHERE, "TEACHER").selecting(ELSEWHERE),
            SignedInCaller.of("staff-2").with(HERE, "SALES OFFICE").selecting(HERE),
            SignedInCaller.of("staff-3").with(HERE, "STUDENT", "COUNSELLOR").selecting(null));

    /** Works in an institute of their own, or in none, and is at most a learner in the record's. */
    static final List<SignedInCaller> NOT_STAFF_HERE = List.of(
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(ELSEWHERE),
            SignedInCaller.of("other-2").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            SignedInCaller.of("other-3").with(HERE, "STUDENT").selecting(HERE));

    /** The institute of each record the lookups find; a record that has none is there with null. */
    final Map<String, String> institutes = new HashMap<>();
    final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    final LogLines log = LogLines.of(LeadRecordGuard.class);
    private final Map<String, RuleDeployment> services = new LinkedHashMap<>();
    private final Map<String, MockMvc> routes = new HashMap<>();

    LeadRecordRule() {
        institutes.put("record-1", HERE);
        institutes.put("record-2", ELSEWHERE);
        institutes.put("record-of-none", null);
        when(records.institutesByLead(any())).thenAnswer(call -> found(call.getArgument(0)));
        when(records.institutesByAudience(any())).thenAnswer(call -> found(call.getArgument(0)));
        when(records.institutesByLeadFollowup(any())).thenAnswer(call -> found(call.getArgument(0)));
        when(records.institutesByLeadStatus(any())).thenAnswer(call -> found(call.getArgument(0)));
        when(records.institutesByLeadTier(any())).thenAnswer(call -> found(call.getArgument(0)));
    }

    @AfterEach
    void stop() {
        services.values().forEach(RuleDeployment::close);
        log.close();
    }

    private Map<String, String> found(Collection<String> ids) {
        Map<String, String> found = new LinkedHashMap<>();
        ids.stream().filter(institutes::containsKey).forEach(id -> found.put(id, institutes.get(id)));
        return found;
    }

    /** What the classes under test are wired with, once per test. */
    abstract Collaborators collaborators();

    /** The classes under test. */
    abstract Class<?>[] started();

    /** The collaborators every class under test shares: the real check and reader, the lookups. */
    final Collaborators mocksFor(Class<?>... classes) {
        return Collaborators.of(classes).with(InstituteAccessValidator.class, validator)
                .with(AudienceRoleAccessService.class, new AudienceRoleAccessService(
                        mock(InstituteSettingService.class), mock(CounselorPoolRepository.class)))
                .with(RecordInstituteResolver.class, records);
    }

    // ── requests and answers ───────────────────────────────────────────────────────────────

    record Answer(int status, String body) {
        String sentence() throws Exception {
            return JSON.readTree(body).get("ex").asText();
        }
    }

    final RuleDeployment start(RuleDeployment service) {
        Class<?>[] rule = {InstituteStaffCheck.class, LeadRecordGuard.class};
        return collaborators().giveTo(service)
                .start(Stream.of(rule, started()).flatMap(Arrays::stream).toArray(Class<?>[]::new));
    }

    final RuleDeployment service(String mode) {
        return services.computeIfAbsent(mode,
                value -> start(RuleDeployment.with(Map.of("SECURITY_LEAD_RECORD_MODE", value))));
    }

    /** {@code request} as this caller sends it, to a service with this mode. The line it writes is in {@link #log}. */
    final Answer send(String mode, SignedInCaller caller, Class<?> controller, MockHttpServletRequestBuilder request)
            throws Exception {
        validator.knows(caller);
        MockMvc service = routes.computeIfAbsent(mode + controller.getName(), key -> service(mode).routes(controller));
        log.clear();
        Mockito.clearInvocations(collaborators().mocks());
        Mockito.clearInvocations(records);
        MockHttpServletResponse response = service.perform(caller.send(request)).andReturn().getResponse();
        return new Answer(response.getStatus(), response.getContentAsString());
    }

    static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
    }

    /** The line of the rule for this caller, up to the mode. */
    static String line(String route, SignedInCaller caller, String institute, String reason) {
        return "INFO LEAD_RECORD_WOULD_REFUSE route=" + route + " user=" + caller.userId() + " institute=" + institute
                + " reason=" + reason + " mode=";
    }

    final void assertLines(String what, String... lines) {
        assertEquals(Arrays.asList(lines), log.all(), what);
    }

    static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }
}
