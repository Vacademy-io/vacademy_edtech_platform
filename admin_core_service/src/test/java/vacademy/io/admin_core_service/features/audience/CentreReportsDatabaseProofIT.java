package vacademy.io.admin_core_service.features.audience;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ImportSelector;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.AdminCoreServiceApplication;
import vacademy.io.admin_core_service.features.audience.controller.LeadReportController;
import vacademy.io.admin_core_service.features.audience.controller.PipelineReportController;
import vacademy.io.admin_core_service.features.audience.controller.RevenueReportController;
import vacademy.io.admin_core_service.features.audience.dto.reports.CentrePerformanceReportDTO;
import vacademy.io.admin_core_service.features.audience.dto.reports.SourcePerformanceReportDTO;
import vacademy.io.admin_core_service.features.audience.service.ReportScopeResolver;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.counsellor_workbench.service.CounsellorScopeService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.admin_core_service.features.telephony.controller.CallDashboardController;
import vacademy.io.admin_core_service.features.telephony.controller.RecordingPlaybackController;
import vacademy.io.admin_core_service.features.telephony.controller.TelephonyCallController;
import vacademy.io.admin_core_service.features.telephony.core.dto.BulkCallActionRequestDTO;
import vacademy.io.admin_core_service.features.telephony.core.dto.CallSearchFilterDTO;
import vacademy.io.admin_core_service.features.utm_attribution.service.UtmDashboardService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Database-backed proof of the reports by centre: which centre a lead and an enrolment count for,
 * and that centre staff see only their own. Same harness and launch command as
 * StudentFeesDatabaseProofIT; skipped unless {@code COMMERCE_IT_PG_URL} is set.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(CentreReportsDatabaseProofIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = CentreReportsDatabaseProofIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CentreReportsDatabaseProofIT {

    private static final String COMMERCE_PROOF = "vacademy.io.admin_core_service.features.commerce.CommerceM1DatabaseProofIT";

    /** As in ClassBoardDatabaseProofIT: keeps the nested configurations and controllers of other tests out of this context. */
    static class NoOtherProofConfigs implements
            org.springframework.context.ApplicationContextInitializer<org.springframework.context.ConfigurableApplicationContext> {
        @Override
        public void initialize(org.springframework.context.ConfigurableApplicationContext context) {
            org.springframework.beans.factory.support.BeanDefinitionRegistry registry =
                    (org.springframework.beans.factory.support.BeanDefinitionRegistry) context.getBeanFactory();
            org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider finder =
                    new org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider(false);
            // Component, not only Configuration: a test's nested controller is scanned in as well.
            finder.addIncludeFilter(new org.springframework.core.type.filter.AnnotationTypeFilter(
                    org.springframework.stereotype.Component.class));
            for (org.springframework.beans.factory.config.BeanDefinition found : finder.findCandidateComponents("vacademy.io")) {
                String name = found.getBeanClassName();
                int dollar = name == null ? -1 : name.indexOf('$');
                if (dollar < 0) continue;
                String outer = name.substring(0, dollar);
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("CentreReportsDatabaseProofIT")) continue;
                String beanName = org.springframework.context.annotation.AnnotationBeanNameGenerator.INSTANCE
                        .generateBeanName(found, registry);
                if (!registry.containsBeanDefinition(beanName)) {
                    org.springframework.beans.factory.support.GenericBeanDefinition taken =
                            new org.springframework.beans.factory.support.GenericBeanDefinition();
                    taken.setBeanClassName(name);
                    taken.setFactoryMethodName("neverCreated");
                    taken.setAbstract(true);
                    taken.setLazyInit(true);
                    registry.registerBeanDefinition(beanName, taken);
                }
            }
        }
    }

    static class CommerceHarness implements ImportSelector {
        @Override
        public String[] selectImports(AnnotationMetadata metadata) {
            return new String[] { COMMERCE_PROOF + "$LocalOnly" };
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        Method m = Class.forName(COMMERCE_PROOF).getDeclaredMethod("database", DynamicPropertyRegistry.class);
        m.setAccessible(true);
        m.invoke(null, registry);
    }

    @Autowired private JdbcTemplate db;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PipelineReportController pipeline;
    @Autowired private LeadReportController leadReports;
    @Autowired private RevenueReportController revenue;
    @Autowired private ReportScopeResolver resolver;
    @Autowired private UtmDashboardService utm;
    @Autowired private CallDashboardController calls;
    @Autowired private TelephonyCallController callHistory;
    @Autowired private RecordingPlaybackController recordings;
    @MockBean private AuthService authService;
    @MockBean private InstituteRoleUserClient roleClient;
    @MockBean private CounsellorScopeService counsellorScope;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String inst = id();
    private final String centreA = id();
    private final String centreB = id();
    private final String batch = id();
    private final CustomUserDetails admin = principal("admin-" + run, "ADMIN");
    private final CustomUserDetails head = principal("head-" + run, "CENTRE HEAD");
    private final CustomUserDetails regional = principal("regional-" + run, "REGIONAL");
    private final CustomUserDetails office = principal("office-" + run, "FRONT OFFICE");
    private final CustomUserDetails counsellor = principal("couA-" + run, "COUNSELLOR");

    private static String id() {
        return UUID.randomUUID().toString();
    }

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Proof User");
        dto.setRootUser(false);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private void as(CustomUserDetails user) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", inst);
        request.setAttribute("user", user);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterAll
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @BeforeAll
    void seed() throws Exception {
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO client_secret_key (client_name, secret_key) VALUES ('admin_core_service', 'local-only') ON CONFLICT DO NOTHING");
        String settings = objectMapper.writeValueAsString(Map.of("setting", Map.of("ROLE_DISPLAY_SETTINGS",
                Map.of("key", "ROLE_DISPLAY_SETTINGS", "name", "Roles", "data",
                        Map.of("role-regional", Map.of("subOrganizations", Map.of("assignedSubOrgIds", List.of(centreB))))))));
        db.update("INSERT INTO institutes (id, name, setting_json) VALUES (?, ?, ?)", inst, "Reports Proof " + run, settings);
        for (String centre : List.of(centreA, centreB)) {
            String name = centre.equals(centreA) ? "Alpha" : "Beta";
            db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", centre, name);
            db.update("INSERT INTO institute_suborg (id, institute_id, suborg_id, name, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                    id(), inst, centre, name);
        }
        String pkg = id();
        db.update("INSERT INTO package (id, status, package_name) VALUES (?, 'ACTIVE', 'Physics')", pkg);
        db.update("INSERT INTO package_institute (id, package_id, institute_id) VALUES (?, ?, ?)", id(), pkg, inst);
        db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status, name) VALUES (?, ?, 'DEFAULT', 'DEFAULT', 'ACTIVE', 'A')", batch, pkg);
        staff(head.getUserId(), centreA);
        staff("couA-" + run, centreA);
        staff("couB-" + run, centreB);
        staff("roams-" + run, centreA);
        staff("roams-" + run, centreB);

        String listA = list("Star test", "CP STAR", centreA);
        String listB = list("Refer a friend", "Referral", centreB);
        String open = list("Google ads", "Digital Marketing", null);
        lead("star-unowned", listA, null);
        lead("star-owned", listA, "couA");
        lead("star-owned-elsewhere", listA, "couB");
        lead("referral", listB, "couB");
        lead("ad-a", open, "couA");
        lead("ad-unowned", open, null);
        lead("ad-roams", open, "roams");

        enrol("star-owned", centreA);
        enrol("ad-unowned", centreA);
        enrol("referral", centreB);
        enrol("walk-in", centreB);

        lead("ad-pool", open, null);
        db.update("DELETE FROM audience_response WHERE user_id = ?", "ad-pool-" + run);
        call("by-couA", "ad-roams", "couA", "OUTBOUND");
        call("by-couB-own", "referral", "couB", "OUTBOUND");
        call("by-couB-on-list-A", "star-owned-elsewhere", "couB", "OUTBOUND");
        call("ai-on-list-A", "star-unowned", null, "OUTBOUND");
        call("ai-on-couA-lead", "ad-a", null, "OUTBOUND");
        call("ai-on-list-B", "referral", null, "OUTBOUND");
        call("in-list-B", "referral", null, "INBOUND");
        call("in-student-A", "ad-unowned", null, "INBOUND");
        call("in-student-B", "walk-in", null, "INBOUND");
        call("in-unknown", null, null, "INBOUND");
        call("in-no-centre", "ad-pool", null, "INBOUND");
        call("by-office", "ad-pool", "office", "OUTBOUND");

        for (String who : List.of("star-unowned", "referral", "ad-unowned")) {
            db.update("INSERT INTO utm_attribution (id, institute_id, user_id, source_type, utm_source, created_at) "
                    + "VALUES (?, ?, ?, 'LEAD', 'google', now())", id(), inst, who + "-" + run);
        }
    }

    private void staff(String userId, String centre) {
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                        + "user_type, access_type, access_id, linkage_type, suborg_id) "
                        + "VALUES (?, ?, ?, 'Staff', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                id(), userId, batch, batch, centre);
    }

    private String list(String name, String type, String centre) {
        String list = id();
        db.update("INSERT INTO audience (id, institute_id, campaign_name, campaign_type, status, sub_org_id) VALUES (?, ?, ?, ?, 'ACTIVE', ?)",
                list, inst, name, type, centre);
        return list;
    }

    private void lead(String name, String list, String owner) {
        String user = name + "-" + run;
        db.update("INSERT INTO audience_response (id, audience_id, user_id, source_type, audience_status, tat_reminder_count, submitted_at, created_at) "
                + "VALUES (?, ?, ?, 'WEBSITE', 'ACTIVE', 0, now(), now())", id(), list, user);
        db.update("INSERT INTO user_lead_profile (id, user_id, institute_id, best_score, conversion_status, assigned_counselor_id, "
                        + "campaign_count, total_timeline_events, demo_login_count, demo_attendance_count, last_calculated_at, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 10, 'LEAD', ?, 1, 0, 0, 0, now(), now(), now())",
                id(), user, inst, owner == null ? null : owner + "-" + run);
    }

    /** A call names its lead when there is one; a student who was never a lead is known by user id only. */
    private void call(String name, String who, String by, String direction) {
        String user = who == null ? "UNKNOWN" : who + "-" + run;
        db.update("INSERT INTO telephony_call_log (id, institute_id, provider_type, direction, status, user_id, response_id, "
                        + "counsellor_user_id, from_number, to_number, created_at, updated_at) "
                        + "VALUES (?, ?, 'EXOTEL', ?, 'COMPLETED', ?, (SELECT MIN(id) FROM audience_response WHERE user_id = ?), "
                        + "?, '1', '2', now(), now())",
                name + "-" + run, inst, direction, user, user, by == null ? null : by + "-" + run);
    }

    private void enrol(String name, String centre) {
        db.update("INSERT INTO student_session_institute_group_mapping (id, user_id, package_session_id, institute_id, status, "
                        + "type, enrolled_date, sub_org_id) VALUES (?, ?, ?, ?, 'ACTIVE', 'PACKAGE_SESSION', current_date, ?)",
                id(), name + "-" + run, batch, inst, centre);
    }

    @BeforeEach
    void roles() {
        when(roleClient.findRoleIdsOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of()));
        when(roleClient.findRoleIdsOfUser(inst, regional.getUserId())).thenReturn(Optional.of(Set.of("role-regional")));
        when(counsellorScope.isScopedCaller(anyString(), anyString())).thenReturn(false);
        when(counsellorScope.isScopedCaller(inst, counsellor.getUserId())).thenReturn(true);
        when(counsellorScope.scopedCounsellorUserIds(inst, counsellor.getUserId())).thenReturn(List.of(counsellor.getUserId()));
        when(counsellorScope.isScopedCaller(anyString(), any(CustomUserDetails.class))).thenReturn(false);
    }

    // ------------------------------------------------------------------ reads

    private CentrePerformanceReportDTO byCentre(CustomUserDetails user, String... centres) {
        as(user);
        return pipeline.getCentrePerformance(inst, null, null, null, null, null,
                centres.length == 0 ? null : Arrays.asList(centres), user).getBody();
    }

    private SourcePerformanceReportDTO sources(CustomUserDetails user, String... centres) {
        as(user);
        return pipeline.getSourcePerformance(inst, null, null, null, null, null,
                centres.length == 0 ? null : Arrays.asList(centres), user).getBody();
    }

    private List<Long> overview(CustomUserDetails user, String... centres) {
        as(user);
        var totals = leadReports.getLeadSummary(inst, null, null, null, null, null, null,
                centres.length == 0 ? null : Arrays.asList(centres), user).getBody().getTotals();
        return List.of(totals.getTotalLeads(), totals.getConvertedLeads());
    }

    private long admissions(CustomUserDetails user, String... centres) {
        as(user);
        return revenue.getAdmissions(inst, null, null, null, null,
                centres.length == 0 ? null : Arrays.asList(centres), user).getBody().getTotals().getAdmissions();
    }

    private static Map<String, List<Object>> table(CentrePerformanceReportDTO report) {
        return report.getRows().stream().collect(Collectors.toMap(r -> String.valueOf(r.getCentreName()),
                r -> Arrays.asList(r.getLeads(), r.getEnrolments(), r.getConversionRate())));
    }

    private static Map<String, List<Long>> split(CentrePerformanceReportDTO report, String centre) {
        return report.getRows().stream().filter(r -> centre.equals(r.getCentreName())).findFirst().orElseThrow()
                .getSources().stream().collect(Collectors.toMap(CentrePerformanceReportDTO.SourceRow::getSourceType,
                        s -> List.of(s.getLeads(), s.getEnrolments())));
    }

    // ------------------------------------------------------------------ the figures

    @Test
    void eachCentreGetsItsLeadsEnrolmentsAndRate() {
        CentrePerformanceReportDTO report = byCentre(admin);
        assertEquals(Map.of(
                "Alpha", List.<Object>of(4L, 2L, 50.0),
                "Beta", List.<Object>of(1L, 2L, 200.0),
                "null", List.<Object>of(2L, 0L, 0.0)), table(report));
        assertEquals(List.of(7L, 4L), List.of(report.getTotals().getLeads(), report.getTotals().getEnrolments()));
        assertNull(report.getRows().get(2).getCentreId(), "no centre comes last");
        assertEquals(Map.of("CP STAR", List.of(3L, 1L), "Digital Marketing", List.of(1L, 1L)), split(report, "Alpha"));
        assertEquals(Map.of("Referral", List.of(1L, 1L), "UNKNOWN", List.of(0L, 1L)), split(report, "Beta"));
        assertEquals("CP STAR", objectMapper.valueToTree(report).at("/rows/0/sources/0/campaign_type").asText());
    }

    @Test
    void theOtherReportsAgreeWhenFilteredToThatCentre() {
        assertEquals(List.of(7L, 4L), overview(admin));
        assertEquals(List.of(4L, 2L), overview(admin, centreA));
        assertEquals(List.of(2L, 0L), overview(admin, "NONE"));
        assertEquals(List.of(6L, 2L), overview(admin, centreA, "NONE"));
        assertEquals(4, admissions(admin));
        assertEquals(2, admissions(admin, centreB));
        Map<String, List<Long>> alpha = sources(admin, centreA).getRows().stream().collect(Collectors.toMap(
                SourcePerformanceReportDTO.Row::getSourceType, r -> List.of(r.getLeads(), r.getWon())));
        assertEquals(split(byCentre(admin), "Alpha"), alpha);
    }

    @Test
    void aDeletedLeadIsNotCounted() {
        String user = "referral-" + run;
        db.update("UPDATE audience_response SET audience_status = 'DELETED' WHERE user_id = ?", user);
        try {
            assertEquals(List.<Object>of(0L, 2L), table(byCentre(admin)).get("Beta").subList(0, 2));
            assertEquals(overview(admin).get(0), byCentre(admin).getTotals().getLeads());
        } finally {
            db.update("UPDATE audience_response SET audience_status = 'ACTIVE' WHERE user_id = ?", user);
        }
    }

    // ------------------------------------------------------------------ who sees what

    @Test
    void centreStaffSeeOnlyTheirOwnCentre() {
        assertEquals(Map.of("Alpha", List.<Object>of(4L, 2L, 50.0)), table(byCentre(head)));
        assertEquals(List.of(4L, 2L), overview(head));
        assertEquals(2, admissions(head));
        assertEquals(4, sources(head).getTotals().getLeads());
        as(head);
        assertEquals(2, revenue.getAdmissionStudents(inst, null, null, null, null, null, head).getBody().getRows().size());
        // A role given a centre in Display Settings counts as being in it.
        assertEquals(Set.of("Beta"), table(byCentre(regional)).keySet());
        // Staff of no centre, and an admin, keep the whole institute.
        assertEquals(List.of(7L, 4L), overview(office));
    }

    @Test
    void askingForAnotherCentreShowsNothing() {
        assertEquals(Map.of(), table(byCentre(head, centreB)));
        assertEquals(List.of(0L, 0L), overview(head, centreB));
        assertEquals(List.of(0L, 0L), overview(head, "NONE"));
        assertEquals(0, admissions(head, centreB));
        assertEquals(0, sources(head, centreB).getRows().size());
        assertEquals(List.of(4L, 2L), overview(head, centreA, centreB));
    }

    @Test
    void reportsAboutPeopleShowTheCentresOwnStaff() {
        as(head);
        assertEquals(Set.of(head.getUserId(), "couA-" + run, "roams-" + run),
                Set.of(resolver.resolveScopeUsersCsv(inst, head.getUserId(), null, null).split(",")));
        assertThrows(VacademyException.class,
                () -> resolver.resolveScopeUsersCsv(inst, head.getUserId(), null, "couB-" + run));
        assertEquals("couA-" + run, resolver.resolveScopeUsersCsv(inst, head.getUserId(), null, "couA-" + run));
        assertNull(resolver.resolveReportingLineCsv(inst, head.getUserId(), null, null), "the Calls page narrows by call, not here");
        var people = leadReports.getCounselorPerformance(inst, null, null, null, null, null, null, head).getBody();
        assertEquals(Set.of("couA-" + run, "roams-" + run),
                people.getRows().stream().map(r -> r.getCounselorId()).collect(Collectors.toSet()));
        as(admin);
        assertNull(resolver.resolveScopeUsersCsv(inst, admin.getUserId(), null, null));
    }

    @Test
    void aCounsellorKeepsTheirOwnReportingLine() {
        assertEquals(2L, overview(counsellor).get(0), "their own two leads, not the whole centre's four");
    }

    @Test
    void campaignVisitsAreNarrowedToo() {
        as(admin);
        assertEquals(3, utm.dashboard(inst, null, null, admin.getUserId()).getTotals().getPeople());
        as(head);
        var mine = utm.dashboard(inst, null, null, head.getUserId()).getTotals();
        assertEquals(2, mine.getPeople(), "the lead of their list, and the student who joined them");
        assertEquals(4, mine.getLeadsInWindow());
    }

    @Test
    void anUncheckedRoleIsRefusedNotWidened() {
        when(roleClient.findRoleIdsOfUser(inst, regional.getUserId())).thenReturn(Optional.empty());
        assertThrows(VacademyException.class, () -> overview(regional));
    }

    // ------------------------------------------------------------------ the Calls page

    private CallSearchFilterDTO callFilter() {
        CallSearchFilterDTO filter = new CallSearchFilterDTO();
        filter.setInstituteId(inst);
        filter.setSize(100);
        return filter;
    }

    private Set<String> callsSeen(CustomUserDetails user) {
        as(user);
        Set<String> seen = calls.search(callFilter(), user).getBody().getContent().stream()
                .map(c -> c.getId().replace("-" + run, "")).collect(Collectors.toSet());
        assertEquals(seen.size(), calls.metrics(callFilter(), user).getBody().getTotalCalls(), "the counts match the list");
        assertEquals(seen.size(), calls.dispositionCounts(callFilter(), user).getBody().stream()
                .mapToLong(d -> d.getCount()).sum());
        return seen;
    }

    private static final Set<String> ALL_CALLS = Set.of("by-couA", "by-couB-own", "by-couB-on-list-A", "ai-on-list-A",
            "ai-on-couA-lead", "ai-on-list-B", "in-list-B", "in-student-A", "in-student-B", "in-unknown", "in-no-centre", "by-office");

    private static final Set<String> CALLS_OF_A = Set.of("by-couA", "by-couB-on-list-A", "ai-on-list-A",
            "ai-on-couA-lead", "in-student-A", "in-unknown");

    @Test
    void centreStaffSeeTheirOwnCentresCalls() {
        assertEquals(ALL_CALLS, callsSeen(admin));
        assertEquals(ALL_CALLS, callsSeen(office), "staff of no centre are not limited");
        assertEquals(CALLS_OF_A, callsSeen(head));
        // A role given a centre counts. "by-couA" is about a lead whose counsellor works in both centres.
        assertEquals(Set.of("by-couA", "by-couB-own", "by-couB-on-list-A", "ai-on-list-B", "in-list-B", "in-student-B",
                "in-unknown"), callsSeen(regional));
    }

    @Test
    void aCentreCounsellorLosesOnlyOtherCentresUnclaimedCalls() {
        assertEquals(Set.of("by-couA", "ai-on-couA-lead", "in-student-A", "in-unknown", "in-no-centre"), callsSeen(counsellor));
    }

    @Test
    void openingACallByIdFollowsTheList() {
        for (CustomUserDetails user : List.of(head, regional, admin, office)) {
            Set<String> seen = callsSeen(user);
            for (String name : ALL_CALLS) {
                String id = name + "-" + run;
                if (seen.contains(name)) {
                    recordings.recording(id, inst, user);
                    calls.detail(id, inst, user);
                } else {
                    assertThrows(ForbiddenException.class, () -> recordings.recording(id, inst, user), name);
                    assertThrows(ForbiddenException.class, () -> calls.detail(id, inst, user), name);
                    assertThrows(ForbiddenException.class, () -> calls.actions(id, inst, user), name);
                }
            }
        }
        as(head);
        BulkCallActionRequestDTO bulk = new BulkCallActionRequestDTO();
        bulk.setInstituteId(inst);
        bulk.setCallLogIds(List.of("by-couB-own-" + run));
        bulk.setDispositionKey("INTERESTED");
        assertThrows(VacademyException.class, () -> calls.bulkDisposition(bulk, head));
        assertThrows(ForbiddenException.class, () -> calls.actionQueue(inst, "OPEN", 50, head));
    }

    @Test
    void callHistoryIsLimitedToo() {
        as(head);
        assertEquals(List.of("by-couB-on-list-A-" + run), callHistory.list(null, "couB-" + run, inst, 0, 20, head)
                .getBody().getContent().stream().map(c -> c.getId()).toList());
        assertEquals(0, callHistory.list("referral-" + run, null, inst, 0, 20, head).getBody().getTotalElements());
        as(admin);
        assertEquals(2, callHistory.list(null, "couB-" + run, inst, 0, 20, admin).getBody().getTotalElements());
        assertEquals(3, callHistory.list("referral-" + run, null, inst, 0, 20, admin).getBody().getTotalElements());
    }

    @Test
    void aStudentCannotReadTheCallLog() {
        CustomUserDetails student = principal("student-" + run, "STUDENT");
        as(student);
        String id = "by-couA-" + run;
        assertThrows(ForbiddenException.class, () -> calls.search(callFilter(), student));
        assertThrows(ForbiddenException.class, () -> calls.metrics(callFilter(), student));
        assertThrows(ForbiddenException.class, () -> calls.dispositionCounts(callFilter(), student));
        assertThrows(ForbiddenException.class, () -> calls.detail(id, inst, student));
        assertThrows(ForbiddenException.class, () -> calls.actions(id, inst, student));
        assertThrows(ForbiddenException.class, () -> calls.actionQueue(inst, "OPEN", 50, student));
    }
}
