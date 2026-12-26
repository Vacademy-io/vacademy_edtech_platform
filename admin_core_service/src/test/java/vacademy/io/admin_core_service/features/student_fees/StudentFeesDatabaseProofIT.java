package vacademy.io.admin_core_service.features.student_fees;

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
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.admin_core_service.features.student_fees.controller.StudentFeesController;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Filter;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Group;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Learner;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.LearnerPage;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Summary;
import vacademy.io.admin_core_service.features.user_subscription.controller.UserPlanController;
import vacademy.io.admin_core_service.features.user_subscription.dto.BillingSummaryRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.BillingSummaryResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogFilterRequestDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Database-backed proof of the Student Fees page: one learner of every payment type, two centres
 * and head office, an invite that sells two batches, and who may see what. Same harness and launch
 * command as CentreOnRecordsDatabaseProofIT; skipped unless {@code COMMERCE_IT_PG_URL} is set.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(StudentFeesDatabaseProofIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = StudentFeesDatabaseProofIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StudentFeesDatabaseProofIT {

    private static final String COMMERCE_PROOF = "vacademy.io.admin_core_service.features.commerce.CommerceM1DatabaseProofIT";

    /** As in ClassBoardDatabaseProofIT: keeps the nested configurations of other proofs out of this context. */
    static class NoOtherProofConfigs implements
            org.springframework.context.ApplicationContextInitializer<org.springframework.context.ConfigurableApplicationContext> {
        @Override
        public void initialize(org.springframework.context.ConfigurableApplicationContext context) {
            org.springframework.beans.factory.support.BeanDefinitionRegistry registry =
                    (org.springframework.beans.factory.support.BeanDefinitionRegistry) context.getBeanFactory();
            org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider finder =
                    new org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider(false);
            finder.addIncludeFilter(new org.springframework.core.type.filter.AnnotationTypeFilter(
                    org.springframework.context.annotation.Configuration.class));
            for (org.springframework.beans.factory.config.BeanDefinition found : finder.findCandidateComponents("vacademy.io")) {
                String name = found.getBeanClassName();
                int dollar = name == null ? -1 : name.indexOf('$');
                if (dollar < 0) continue;
                String outer = name.substring(0, dollar);
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("StudentFeesDatabaseProofIT")) continue;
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
    @Autowired private StudentFeesController controller;
    @Autowired private UserPlanController userPlanController;
    @MockBean private AuthService authService;
    @MockBean private InstituteRoleUserClient roleClient;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String inst = id();
    private final String centreA = id();
    private final String centreB = id();
    private final String batchA = id();
    private final String batchB = id();
    private final String batchHo = id();
    private final String cpoId = id();
    private final String feeValue = id();
    private final CustomUserDetails admin = principal("admin-" + run, "ADMIN");
    private final CustomUserDetails head = principal("head-" + run, "CENTRE HEAD");
    private final CustomUserDetails accountant = principal("accountant-" + run, "ACCOUNTANT");
    private final CustomUserDetails regional = principal("regional-" + run, "REGIONAL");
    private final CustomUserDetails teacher = principal("teacher-" + run, "TEACHER");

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

    private void as(String instituteId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", instituteId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterAll
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private String learner(String name) {
        return name + "-" + run;
    }

    @BeforeAll
    void seed() throws Exception {
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO client_secret_key (client_name, secret_key) VALUES ('admin_core_service', 'local-only') ON CONFLICT DO NOTHING");
        Map<String, Object> on = Map.of("id", "membership-management", "visible", true);
        Map<String, Object> cards = Map.of(
                "role-head", Map.of("sidebar", List.of(on)),
                "role-accountant", Map.of("sidebar", List.of(on)),
                "role-regional", Map.of("sidebar", List.of(on), "subOrganizations", Map.of("assignedSubOrgIds", List.of(centreB))),
                "role-off", Map.of("sidebar", List.of(Map.of("id", "membership-management", "visible", true,
                        "subTabs", List.of(Map.of("id", "student-fees-sub", "visible", false))))));
        String settings = objectMapper.writeValueAsString(Map.of("setting", Map.of("ROLE_DISPLAY_SETTINGS",
                Map.of("key", "ROLE_DISPLAY_SETTINGS", "name", "Roles", "data", cards))));
        db.update("INSERT INTO institutes (id, name, setting_json) VALUES (?, ?, ?)", inst, "Fees Proof " + run, settings);
        for (String centre : List.of(centreA, centreB)) {
            String name = centre.equals(centreA) ? "Alpha" : "Beta";
            db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", centre, name);
            db.update("INSERT INTO institute_suborg (id, institute_id, suborg_id, name, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                    id(), inst, centre, name);
        }
        String pkg = id();
        db.update("INSERT INTO package (id, status, package_name) VALUES (?, 'ACTIVE', 'Physics')", pkg);
        db.update("INSERT INTO package_institute (id, package_id, institute_id) VALUES (?, ?, ?)", id(), pkg, inst);
        for (String batch : List.of(batchA, batchB, batchHo)) {
            db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status, name) VALUES (?, ?, 'DEFAULT', 'DEFAULT', 'ACTIVE', ?)",
                    batch, pkg, batch.equals(batchA) ? "A" : batch.equals(batchB) ? "B" : "HO");
        }
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                        + "user_type, access_type, access_id, linkage_type, suborg_id) "
                        + "VALUES (?, ?, ?, 'Head', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                id(), head.getUserId(), batchA, batchA, centreA);

        String feeType = id();
        db.update("INSERT INTO complex_payment_option (id, name, institute_id, status) VALUES (?, 'Tuition', ?, 'ACTIVE')", cpoId, inst);
        db.update("INSERT INTO fee_type (id, name, code, cpo_id, status) VALUES (?, 'Tuition', 'TUITION', ?, 'ACTIVE')", feeType, cpoId);
        db.update("INSERT INTO assigned_fee_value (id, fee_type_id, amount, no_of_installments, has_installment, status) "
                + "VALUES (?, ?, 3000, 3, true, 'ACTIVE')", feeValue, feeType);

        // One invite of each kind; the instalment one sells batch A and batch B.
        String cpo = option("CPO");
        String cpoInvite = invite(cpo, batchA, batchB);
        String once = option("ONE_TIME");
        String onceInvite = invite(once, batchHo);
        String sub = option("SUBSCRIPTION");
        String subInvite = invite(sub, batchHo);
        String free = option("FREE");
        String freeInvite = invite(free, batchHo);
        String price1000 = price(1000);
        String price0 = price(0);

        // Instalments, centre A: 1000 paid, 1000 overdue by 40 days, 1000 due in 60 days.
        String p = plan("cpo-late", cpoInvite, cpo, null, "ACTIVE", null);
        seat("cpo-late", batchA, p, centreA);
        bill("cpo-late", p, 1000, 1000, -70);
        bill("cpo-late", p, 1000, 0, -40);
        bill("cpo-late", p, 1000, 0, 60);
        paidLog("cpo-late", p, 1000);
        // Instalments, centre B: nothing due for two months. Seated on an older plan, so only the
        // invite ties the fee plan to the batch.
        String old = plan("cpo-later", freeInvite, free, price0, "CANCELED", null);
        seat("cpo-later", batchB, old, centreB);
        p = plan("cpo-later", cpoInvite, cpo, null, "ACTIVE", null);
        bill("cpo-later", p, 2000, 0, 60);
        // One-time, head office: paid with a coupon (900 of 1000); never recorded; abandoned checkout.
        p = plan("once-paid", onceInvite, once, price1000, "ACTIVE", null);
        seat("once-paid", batchHo, p, null);
        paidLog("once-paid", p, 900);
        p = plan("once-unrecorded", onceInvite, once, price1000, "ACTIVE", null);
        seat("once-unrecorded", batchHo, p, null);
        plan("once-abandoned", onceInvite, once, price1000, "PENDING_FOR_PAYMENT", null);
        // Subscriptions: renews in ten days; lapsed five days ago; live with nothing recorded.
        p = plan("sub-soon", subInvite, sub, price1000, "ACTIVE", 10);
        seat("sub-soon", batchHo, p, null);
        paidLog("sub-soon", p, 1000);
        // and a free plan beside it whose invite names no currency.
        String plainInvite = invite(free, batchHo);
        db.update("UPDATE enroll_invite SET currency = NULL WHERE id = ?", plainInvite);
        plan("sub-soon", plainInvite, free, null, "ACTIVE", null);
        p = plan("sub-lapsed", subInvite, sub, price1000, "ACTIVE", -5);
        seat("sub-lapsed", batchHo, p, null);
        paidLog("sub-lapsed", p, 1000);
        p = plan("sub-unrecorded", subInvite, sub, price1000, "ACTIVE", 200);
        seat("sub-unrecorded", batchHo, p, null);
        // Free, and enrolled with no plan at all.
        p = plan("free", freeInvite, free, price0, "ACTIVE", null);
        seat("free", batchHo, p, null);
        student("no-plan");
        seat("no-plan", batchA, null, centreA);
        // The free learner also has an unpaid invoice, and one that was paid.
        db.update("INSERT INTO invoice (id, invoice_number, user_id, institute_id, invoice_date, due_date, subtotal, "
                        + "total_amount, currency, status, created_at) VALUES (?, ?, ?, ?, now(), now() - interval '100 days', 500, 500, 'INR', 'GENERATED', now())",
                id(), "INV-1-" + run, learner("once-paid"), inst);
        String settled = id();
        db.update("INSERT INTO invoice (id, invoice_number, user_id, institute_id, invoice_date, due_date, subtotal, "
                        + "total_amount, currency, status, created_at) VALUES (?, ?, ?, ?, now(), now(), 70, 70, 'INR', 'PAID', now())",
                settled, "INV-2-" + run, learner("once-paid"), inst);
        String log = paidLog("once-paid", null, 70);
        db.update("INSERT INTO invoice_payment_log_mapping (id, invoice_id, payment_log_id) VALUES (?, ?, ?)", id(), settled, log);
    }

    private String option(String type) {
        String option = id();
        db.update("INSERT INTO payment_option (id, name, status, type) VALUES (?, 'Fee', 'ACTIVE', ?)", option, type);
        return option;
    }

    private String price(double amount) {
        String plan = id();
        db.update("INSERT INTO payment_plan (id, name, status, actual_price, currency) VALUES (?, 'Plan', 'ACTIVE', ?, 'INR')", plan, amount);
        return plan;
    }

    private String invite(String option, String... batchIds) {
        String invite = id();
        db.update("INSERT INTO enroll_invite (id, name, institute_id, status, currency, tag) VALUES (?, 'Admission', ?, 'ACTIVE', 'INR', 'DEFAULT')", invite, inst);
        for (String batch : batchIds) {
            db.update("INSERT INTO package_session_learner_invitation_to_payment_option (id, enroll_invite_id, package_session_id, "
                    + "payment_option_id, status) VALUES (?, ?, ?, ?, 'ACTIVE')", id(), invite, batch, option);
        }
        return invite;
    }

    private void student(String name) {
        db.update("INSERT INTO student (id, user_id, username, full_name, email, mobile_number, parents_mobile_number) "
                        + "SELECT ?, ?, ?, ?, ?, '9876543210', '9000000001' WHERE NOT EXISTS (SELECT 1 FROM student WHERE user_id = ?)",
                id(), learner(name), learner(name), name, name + "@example.test", learner(name));
    }

    private String plan(String name, String invite, String option, String price, String status, Integer endsInDays) {
        String plan = id();
        student(name);
        db.update("INSERT INTO user_plan (id, user_id, status, enroll_invite_id, payment_option_id, plan_id, source, quantity, end_date) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 'USER', 1, CASE WHEN CAST(? AS integer) IS NULL THEN NULL ELSE now() + CAST(? AS integer) * interval '1 day' END)",
                plan, learner(name), status, invite, option, price, endsInDays, endsInDays);
        return plan;
    }

    private void seat(String name, String batch, String plan, String centre) {
        db.update("INSERT INTO student_session_institute_group_mapping (id, user_id, package_session_id, institute_id, status, "
                        + "type, enrolled_date, user_plan_id, sub_org_id, institute_enrollment_number) "
                        + "VALUES (?, ?, ?, ?, 'ACTIVE', 'PACKAGE_SESSION', now(), ?, ?, 'E-1')",
                id(), learner(name), batch, inst, plan, centre);
    }

    private void bill(String name, String plan, double expected, double paid, int dueInDays) {
        db.update("INSERT INTO student_fee_payment (id, cpo_id, asv_id, user_id, user_plan_id, institute_id, amount_expected, amount_paid, due_date, status) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING')",
                id(), cpoId, feeValue, learner(name), plan, inst, expected, paid, java.sql.Date.valueOf(LocalDate.now().plusDays(dueInDays)));
    }

    /** Recorded before centres were stamped: it names no centre. */
    private String paidLog(String name, String plan, double amount) {
        String log = id();
        db.update("INSERT INTO payment_log (id, user_id, user_plan_id, payment_status, payment_amount, currency, vendor, status, created_at, date) "
                        + "VALUES (?, ?, ?, 'PAID', ?, 'INR', 'OFFLINE', 'ACTIVE', now(), current_date)",
                log, learner(name), plan, amount);
        return log;
    }

    @BeforeEach
    void roles() {
        as(inst);
        when(roleClient.findRoleIdsOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of()));
        when(roleClient.findRoleIdsOfUser(inst, head.getUserId())).thenReturn(Optional.of(Set.of("role-head")));
        when(roleClient.findRoleIdsOfUser(inst, accountant.getUserId())).thenReturn(Optional.of(Set.of("role-accountant")));
        when(roleClient.findRoleIdsOfUser(inst, regional.getUserId())).thenReturn(Optional.of(Set.of("role-regional")));
    }

    // ------------------------------------------------------------------ reads

    private Filter filter(List<String> centres, List<String> batches, String search, List<String> statuses, Integer days) {
        return new Filter(inst, centres, batches, search, statuses, days, null, null);
    }

    private Filter everything() {
        return filter(null, null, null, null, null);
    }

    private LearnerPage page(CustomUserDetails user, Filter filter) {
        as(inst);
        return controller.learners(user, filter, 0, 50);
    }

    private Set<String> names(LearnerPage page) {
        return page.content().stream().map(Learner::fullName).collect(Collectors.toCollection(TreeSet::new));
    }

    private Learner of(String name) {
        return page(admin, everything()).content().stream().filter(l -> name.equals(l.fullName())).findFirst().orElseThrow();
    }

    private void figures(String name, String status, double total, double paid, double pending, double overdue, double dueSoon) {
        Learner l = of(name);
        assertEquals(List.of(status, total, paid, pending, overdue, dueSoon),
                List.of(l.status(), l.total(), l.paid(), l.pending(), l.overdue(), l.dueSoon()), name);
    }

    // ------------------------------------------------------------------ every payment type

    @Test
    void everyPaymentTypeGetsItsOwnStatusAndFigures() {
        figures("cpo-late", "OVERDUE", 3000, 1000, 2000, 1000, 0);
        figures("cpo-later", "PENDING", 2000, 0, 2000, 0, 0);
        figures("once-unrecorded", "UNRECORDED", 0, 0, 0, 0, 0);
        figures("sub-soon", "DUE_SOON", 1000, 1000, 0, 0, 1000);
        figures("sub-lapsed", "OVERDUE", 2000, 1000, 1000, 1000, 0);
        figures("sub-unrecorded", "UNRECORDED", 0, 0, 0, 0, 0);
        figures("free", "NOTHING_DUE", 0, 0, 0, 0, 0);
        figures("no-plan", "NO_PLAN", 0, 0, 0, 0, 0);
        // A coupon is not a debt; the open invoice is, and the settled one is money received.
        figures("once-paid", "OVERDUE", 1470, 970, 500, 500, 0);
        assertFalse(names(page(admin, everything())).contains("once-abandoned"), "an unfinished checkout owes nothing");
        assertEquals(9, page(admin, everything()).totalElements());
    }

    @Test
    void aRowCarriesWhatIsNeededToActOnIt() {
        Learner l = of("cpo-late");
        assertEquals(40, l.daysOverdue());
        assertEquals(LocalDate.now().minusDays(40), l.nextDueDate());
        assertEquals(1000d, l.nextDueAmount());
        assertEquals(2, l.pendingInstallments());
        assertEquals(LocalDate.now(), l.lastPaymentDate());
        assertEquals("9876543210", l.mobileNumber());
        assertEquals("9000000001", l.parentMobileNumber());
        assertEquals("E-1", l.enrollmentNumber());
        assertEquals("Physics (A)", l.batches().get(0).name());
        assertEquals("Alpha", l.centres().get(0).name());
        assertEquals(LocalDate.now().plusDays(10), of("sub-soon").nextDueDate());
    }

    @Test
    void theSummaryAddsUpToTheListAndAgreesWithManagePayments() {
        List<Learner> all = page(admin, everything()).content();
        as(inst);
        Summary summary = controller.summary(admin, everything());
        assertEquals(all.size(), summary.learners());
        assertEquals(1, summary.money().size());
        var money = summary.money().get(0);
        assertEquals(all.stream().mapToDouble(Learner::paid).sum(), money.paid());
        assertEquals(all.stream().mapToDouble(Learner::pending).sum(), money.pending());
        assertEquals(List.of(1000d, 1000d, 0d, 500d), List.of(money.ageing().upTo30(), money.ageing().from31To60(),
                money.ageing().from61To90(), money.ageing().over90()));

        var json = objectMapper.valueToTree(summary);
        assertEquals(500d, json.at("/money/0/ageing/over90").asDouble());
        assertEquals(1000d, json.at("/money/0/ageing/up_to30").asDouble());
        assertEquals(1000d, json.at("/money/0/ageing/from31_to60").asDouble());
        assertEquals(30, json.at("/due_soon_days").asInt());

        BillingSummaryRequestDTO request = new BillingSummaryRequestDTO();
        request.setInstituteId(inst);
        as(inst);
        BillingSummaryResponseDTO cards = userPlanController.getBillingSummary(admin, request).getBody();
        assertEquals(cards.getDue(), money.overdue());
        assertEquals(cards.getUpcoming(), money.dueSoon());
        assertEquals(cards.getOutstanding(), money.pending());
    }

    @Test
    void statusSearchAndAgeNarrowTheList() {
        assertEquals(Set.of("cpo-late", "once-paid", "sub-lapsed"), names(page(admin, filter(null, null, null, List.of("OVERDUE"), null))));
        assertEquals(Set.of("cpo-late", "once-paid"), names(page(admin, filter(null, null, null, null, 30))));
        assertEquals(Set.of("once-paid"), names(page(admin, filter(null, null, null, null, 90))));
        assertEquals(Set.of("sub-lapsed"), names(page(admin, filter(null, null, "lapsed", null, null))));
        assertEquals(9, page(admin, filter(null, null, "+91 98765 43210", null, null)).totalElements());
        as(inst);
        assertEquals(Set.of("cpo-late"), names(controller.learners(admin, new Filter(inst, null, null, null, null, 30, 60, null), 0, 50)));
        as(inst);
        assertEquals(Set.of("sub-lapsed"), names(controller.learners(admin, new Filter(inst, null, null, null, null, null, 30, null), 0, 50)));
        for (String sort : List.of("PRIORITY", "OLDEST_OVERDUE", "NEXT_DUE", "PENDING", "PAID", "NAME", "x; drop table student")) {
            as(inst);
            assertEquals(9, controller.learners(admin, new Filter(inst, null, null, null, null, null, null, sort), 0, 2).totalElements(), sort);
        }
    }

    // ------------------------------------------------------------------ batch and centre

    @Test
    void aBatchListsOnlyItsOwnLearnersEvenWhenOneInviteSellsTwo() {
        assertEquals(Set.of("cpo-late", "no-plan"), names(page(admin, filter(null, List.of(batchA), null, null, null))));
        assertEquals(Set.of("cpo-later"), names(page(admin, filter(null, List.of(batchB), null, null, null))));
    }

    @Test
    void groupsAddUpToTheSummary() {
        as(inst);
        double pending = controller.summary(admin, everything()).money().get(0).pending();
        for (String by : List.of("BATCH", "CENTRE")) {
            as(inst);
            List<Group> groups = controller.groups(admin, everything(), by);
            assertEquals(pending, groups.stream().mapToDouble(Group::pending).sum(), by);
        }
        as(inst);
        Group alpha = controller.groups(admin, everything(), "CENTRE").stream().filter(g -> "Alpha".equals(g.name())).findFirst().orElseThrow();
        assertEquals(List.of(2L, 1L, 1000d), List.of(alpha.learners(), alpha.learnersOverdue(), alpha.overdue()));
        as(inst);
        Group headOffice = controller.groups(admin, everything(), "CENTRE").stream().filter(g -> g.id() == null).findFirst().orElseThrow();
        assertEquals(page(admin, filter(List.of("NONE"), null, null, null, null)).totalElements(), headOffice.learners(),
                "a learner with a priced and a free plan counts once");
        as(inst);
        Group none = controller.groups(admin, everything(), "BATCH").stream().filter(g -> g.id() == null).findFirst().orElseThrow();
        assertNull(none.name());
        assertEquals(500d, none.pending(), "an invoice belongs to no batch");
    }

    @Test
    void aCentreFilterSelectsThatCentreOrHeadOffice() {
        assertEquals(Set.of("cpo-late", "no-plan"), names(page(admin, filter(List.of(centreA), null, null, null, null))));
        assertEquals(Set.of("free", "once-paid", "once-unrecorded", "sub-lapsed", "sub-soon", "sub-unrecorded"),
                names(page(admin, filter(List.of("NONE"), null, null, null, null))));
    }

    @Test
    void managePaymentsFindsOldPaymentsByTheirPlansCentre() {
        PaymentLogFilterRequestDTO request = new PaymentLogFilterRequestDTO();
        request.setInstituteId(inst);
        request.setSubOrgIds(List.of(centreA));
        as(inst);
        assertEquals(1, userPlanController.getPaymentLogs(admin, 0, 20, request).getBody().getTotalElements());
        BillingSummaryRequestDTO billing = new BillingSummaryRequestDTO();
        billing.setInstituteId(inst);
        billing.setSubOrgIds(List.of(centreA));
        as(inst);
        assertEquals(1000d, userPlanController.getBillingSummary(admin, billing).getBody().getCollected());
        billing.setSubOrgIds(List.of("NONE"));
        as(inst);
        assertEquals(2970d, userPlanController.getBillingSummary(admin, billing).getBody().getCollected());
    }

    // ------------------------------------------------------------------ who sees what

    @Test
    void aCentreHeadSeesOnlyTheirCentreWhateverTheyAskFor() {
        as(inst);
        var access = controller.access(head, inst);
        assertTrue(access.allowed() && access.limitedToCentres());
        assertEquals(List.of("Alpha"), access.centres().stream().map(c -> c.name()).toList());
        Set<String> own = Set.of("cpo-late", "no-plan");
        assertEquals(own, names(page(head, everything())));
        assertEquals(own, names(page(head, filter(List.of(centreA, centreB), null, null, null, null))));
        assertEquals(Set.of(), names(page(head, filter(List.of(centreB), null, null, null, null))));
        assertEquals(Set.of(), names(page(head, filter(List.of("NONE"), null, null, null, null))));
        as(inst);
        assertEquals(2, controller.summary(head, everything()).learners());
        as(inst);
        assertEquals(Set.of("Alpha"), controller.groups(head, everything(), "CENTRE").stream().map(Group::name).collect(Collectors.toSet()));
    }

    @Test
    void staffOfNoCentreSeeEverythingAndARoleCanBeGivenCentres() {
        as(inst);
        assertFalse(controller.access(accountant, inst).limitedToCentres());
        assertEquals(9, page(accountant, everything()).totalElements());
        assertEquals(Set.of("cpo-later"), names(page(regional, everything())));
    }

    @Test
    void aRoleWithoutThePageIsRefused() {
        as(inst);
        assertFalse(controller.access(teacher, inst).allowed());
        assertThrows(ForbiddenException.class, () -> controller.summary(teacher, everything()));
        when(roleClient.findRoleIdsOfUser(inst, accountant.getUserId())).thenReturn(Optional.of(Set.of("role-off")));
        assertThrows(ForbiddenException.class, () -> controller.learners(accountant, everything(), 0, 20));
        when(roleClient.findRoleIdsOfUser(inst, accountant.getUserId())).thenReturn(Optional.empty());
        assertThrows(ForbiddenException.class, () -> controller.groups(accountant, everything(), "BATCH"));
    }
}
