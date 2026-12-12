package vacademy.io.admin_core_service.features.centre;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ImportSelector;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.AdminCoreServiceApplication;
import vacademy.io.admin_core_service.features.auth_service.service.AsyncEnrollmentEmailService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.centre.dto.CentreBackfillRequestDTO;
import vacademy.io.admin_core_service.features.centre.dto.CentreBackfillResultDTO;
import vacademy.io.admin_core_service.features.centre.service.CentreBackfillService;
import vacademy.io.admin_core_service.features.centre.service.CentreResolver;
import vacademy.io.admin_core_service.features.centre.service.CentreStampService;
import vacademy.io.admin_core_service.features.fee_management.controller.CpoSideViewController;
import vacademy.io.admin_core_service.features.fee_management.controller.FeeTrackingAdminController;
import vacademy.io.admin_core_service.features.fee_management.dto.CollectionDashboardRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.CollectionDashboardResponseDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.FeeSearchFilterDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.InstituteAdjustmentHistoryFilterDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.RecordOfflinePaymentRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.StudentFeePaymentRowDTO;
import vacademy.io.admin_core_service.features.fee_management.enums.AllocationScope;
import vacademy.io.admin_core_service.features.fee_management.service.CpoSideViewService;
import vacademy.io.admin_core_service.features.fee_management.service.FeeLedgerAllocationService;
import vacademy.io.admin_core_service.features.fee_management.service.FeeTrackingService;
import vacademy.io.admin_core_service.features.fee_management.service.StudentFeePaymentGenerationService;
import vacademy.io.admin_core_service.features.institute.dto.settings.GenericSettingRequest;
import vacademy.io.admin_core_service.features.institute.manager.InstituteSettingManager;
import vacademy.io.admin_core_service.features.invoice.controller.InvoiceController;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceDTO;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceData;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.learner.service.SubOrgAutoLinkService;
import vacademy.io.admin_core_service.features.live_session.dto.AttendanceFilterRequest;
import vacademy.io.admin_core_service.features.live_session.service.AttendanceReportService;
import vacademy.io.common.media.dto.FileDetailsDTO;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification_service.service.PaymentNotificatonService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgMemberMoveService;
import vacademy.io.admin_core_service.features.user_subscription.controller.PaymentDashboardController;
import vacademy.io.admin_core_service.features.user_subscription.controller.UserPlanController;
import vacademy.io.admin_core_service.features.user_subscription.dto.BillingSummaryRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.BillingSummaryResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentDashboardRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentDashboardResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogFilterRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogWithUserPlanDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentDashboardService;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

/**
 * Database-backed proof of the centre on fee records: the real Spring context on a local
 * Postgres whose schema came from the real Flyway chain. An institute with two centres and a
 * head-office batch; bills, payments and receipts written by the real services; the backfill;
 * every centre filter with its totals reconciled; and centre scoping through the controllers.
 *
 * <p>Same harness, database preparation and launch command as ClassBoardDatabaseProofIT /
 * CommerceM1DatabaseProofIT: skipped unless {@code COMMERCE_IT_PG_URL} names a database on this
 * machine; nothing leaves the machine. The tests run in order and build on each other.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(CentreOnRecordsDatabaseProofIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = CentreOnRecordsDatabaseProofIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CentreOnRecordsDatabaseProofIT {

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
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("CentreOnRecordsDatabaseProofIT")) continue;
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
    @Autowired private CentreResolver resolver;
    @Autowired private CentreStampService stampService;
    @Autowired private CentreBackfillService backfill;
    @Autowired private StudentFeePaymentGenerationService billGeneration;
    @Autowired private FeeLedgerAllocationService allocation;
    @Autowired private CpoSideViewService sideView;
    @Autowired private PaymentLogService paymentLogService;
    @Autowired private PaymentLogRepository paymentLogRepository;
    @Autowired private UserPlanRepository userPlanRepository;
    @Autowired private InvoiceService invoiceService;
    @Autowired private FeeTrackingService feeTracking;
    @Autowired private PaymentDashboardService paymentDashboard;
    @Autowired private AttendanceReportService attendance;
    @Autowired private SubOrgAutoLinkService autoLink;
    @Autowired private SubOrgMemberMoveService moveService;
    @Autowired private InstituteSettingManager instituteSettingManager;
    @Autowired private FeeTrackingAdminController feeController;
    @Autowired private CpoSideViewController sideViewController;
    @Autowired private UserPlanController userPlanController;
    @Autowired private PaymentDashboardController dashboardController;
    @Autowired private InvoiceController invoiceController;

    @MockBean private AuthService authService;
    @MockBean private WorkflowTriggerService workflowTriggerService;
    @MockBean private PaymentNotificatonService paymentNotificatonService;
    @MockBean private DynamicNotificationService dynamicNotificationService;
    @MockBean private AsyncEnrollmentEmailService asyncEnrollmentEmailService;
    @MockBean private MediaService mediaService;
    /** The real manager, with only its HTTP call to the auth service replaced. */
    @org.springframework.boot.test.mock.mockito.SpyBean
    private vacademy.io.admin_core_service.features.institute_learner.manager.StudentRegistrationManager registrationManager;
    @Autowired private vacademy.io.admin_core_service.features.learner.service.SubOrgLearnerService subOrgLearnerService;
    @Autowired private vacademy.io.admin_core_service.features.admission.service.SchoolEnrollService schoolEnrollService;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String inst = id();
    private final String centreA = id();
    private final String centreB = id();
    private final String plainInst = id();
    private final String batchA = id();
    private final String batchB = id();
    private final String batchHo = id();
    private final String plainBatch = id();
    private String cpo;
    private String plainCpo;
    private String paymentOption;
    private String plainPaymentOption;
    private String inviteHo;
    private String inviteB;
    private String plainInvite;

    private final CustomUserDetails admin = principal("admin-" + run, "ADMIN");
    private final CustomUserDetails centreUser = principal("centre-a-staff-" + run, "CENTRE MANAGER");
    private final CustomUserDetails plainAdmin = principal("plain-admin-" + run, "ADMIN");
    private final CustomUserDetails assignedAdmin = principal("assigned-admin-" + run, "ADMIN");

    // learners, by how they reached their centre
    private final String addMember = "l-add-member-" + run;   // centre A: enrolment row + plan name the centre
    private final String viaInvite = "l-invite-" + run;       // centre B: the invite belongs to the centre
    private final String headOffice = "l-head-office-" + run; // no centre
    private final String both = "l-both-" + run;              // a plan in A and a plan in B
    private final String autoLinked = "l-auto-link-" + run;   // enrolled by centre A's admin, linked afterwards
    private final String plainLearner = "l-plain-" + run;     // an institute with no centres
    private String planAdd, planInvite, planHo, planBothA, planBothB, planAuto, planPlain;
    private String mappingAuto;
    private final Map<String, String> snapshot = new HashMap<>();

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

    private static void as(String instituteId, String... subOrgIds) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", instituteId);
        if (subOrgIds.length > 0) {
            request.addParameter("sub_org_ids", subOrgIds);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterAll
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private JsonNode json(Object value) {
        try {
            return objectMapper.readTree(objectMapper.writeValueAsString(value));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ seed

    @BeforeAll
    void seed() {
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO client_secret_key (client_name, secret_key) VALUES ('admin_core_service', 'local-only') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", inst, "Centre Proof " + run);
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", centreA, "Centre A " + run);
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", centreB, "Centre B " + run);
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", plainInst, "Plain Proof " + run);
        for (String centre : List.of(centreA, centreB)) {
            db.update("INSERT INTO institute_suborg (id, institute_id, suborg_id, name, status) VALUES (?, ?, ?, 'Centre', 'ACTIVE')",
                    id(), inst, centre);
        }
        batches(inst, batchA, batchB, batchHo);
        batches(plainInst, plainBatch);

        cpo = feePlan(inst);
        plainCpo = feePlan(plainInst);
        paymentOption = paymentOption(cpo);
        plainPaymentOption = paymentOption(plainCpo);
        inviteHo = invite(inst, null, paymentOption, cpo, batchA, batchHo);
        inviteB = invite(inst, centreB, paymentOption, cpo, batchB);
        plainInvite = invite(plainInst, null, plainPaymentOption, plainCpo, plainBatch);

        // Centre A's staff member: a custom role with a centre assignment, not an institute admin.
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                        + "user_type, access_type, access_id, linkage_type, suborg_id) "
                        + "VALUES (?, ?, ?, 'Centre staff', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                id(), centreUser.getUserId(), batchA, batchA, centreA);

        // A second admin who is also assigned to both centres (needed to move a learner between
        // them); holding ADMIN, they are still never narrowed.
        for (String centre : List.of(centreA, centreB)) {
            db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                            + "user_type, access_type, access_id, linkage_type, suborg_id) "
                            + "VALUES (?, ?, ?, 'Admin', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                    id(), assignedAdmin.getUserId(), batchA, batchA, centre);
        }

        planAdd = plan(addMember, inviteHo, paymentOption, centreA);
        enrol(addMember, inst, batchA, planAdd, centreA);
        planInvite = plan(viaInvite, inviteB, paymentOption, null);
        enrol(viaInvite, inst, batchB, planInvite, null);
        planHo = plan(headOffice, inviteHo, paymentOption, null);
        enrol(headOffice, inst, batchHo, planHo, null);
        planBothA = plan(both, inviteHo, paymentOption, null);
        enrol(both, inst, batchA, planBothA, centreA);
        planBothB = plan(both, inviteB, paymentOption, null);
        enrol(both, inst, batchB, planBothB, null);
        planAuto = plan(autoLinked, inviteHo, paymentOption, null);
        mappingAuto = enrol(autoLinked, inst, batchA, planAuto, null);
        planPlain = plan(plainLearner, plainInvite, plainPaymentOption, null);
        enrol(plainLearner, plainInst, plainBatch, planPlain, null);

    }

    /** Stubbed before each test: a MockBean forgets its stubbing after every test. */
    @org.junit.jupiter.api.BeforeEach
    void outsideServices() throws Exception {
        when(authService.getUsersFromAuthServiceByUserIds(anyList())).thenAnswer(call -> {
            List<String> ids = call.getArgument(0);
            List<UserDTO> users = new ArrayList<>();
            for (String userId : ids) {
                UserDTO user = new UserDTO();
                user.setId(userId);
                user.setFullName("Learner " + userId);
                user.setEmail(userId + "@example.test");
                users.add(user);
            }
            return users;
        });
        FileDetailsDTO file = new FileDetailsDTO();
        file.setId("file-" + run);
        when(mediaService.uploadFileV2(any())).thenReturn(file);
    }

    private void batches(String institute, String... batchIds) {
        String pkg = id();
        db.update("INSERT INTO package (id, status, package_name) VALUES (?, 'ACTIVE', ?)", pkg, "Course " + run);
        db.update("INSERT INTO package_institute (id, package_id, institute_id) VALUES (?, ?, ?)", id(), pkg, institute);
        for (String batch : batchIds) {
            db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status) "
                    + "VALUES (?, ?, 'DEFAULT', 'DEFAULT', 'ACTIVE')", batch, pkg);
        }
    }

    /** A fee plan of one fee head, 3000 in three instalments of 1000: two already due, one to come. */
    private String feePlan(String institute) {
        String cpoId = id();
        String feeType = id();
        String value = id();
        db.update("INSERT INTO complex_payment_option (id, name, institute_id, status) VALUES (?, 'Tuition', ?, 'ACTIVE')", cpoId, institute);
        db.update("INSERT INTO fee_type (id, name, code, cpo_id, status) VALUES (?, 'Tuition', 'TUITION', ?, 'ACTIVE')", feeType, cpoId);
        db.update("INSERT INTO assigned_fee_value (id, fee_type_id, amount, no_of_installments, has_installment, status) "
                + "VALUES (?, ?, 3000, 3, true, 'ACTIVE')", value, feeType);
        LocalDate today = LocalDate.now();
        int n = 1;
        for (LocalDate due : List.of(today.minusDays(40), today.minusDays(10), today.plusDays(20))) {
            db.update("INSERT INTO aft_installments (id, assigned_fee_value_id, installment_number, amount, due_date, status) "
                    + "VALUES (?, ?, ?, 1000, ?, 'ACTIVE')", id(), value, n++, java.sql.Date.valueOf(due));
        }
        return cpoId;
    }

    private String paymentOption(String cpoId) {
        String option = id();
        db.update("INSERT INTO payment_option (id, name, status, type, complex_payment_option_id) VALUES (?, 'Fee plan', 'ACTIVE', 'CPO', ?)",
                option, cpoId);
        return option;
    }

    private String invite(String institute, String centre, String option, String cpoId, String... batchIds) {
        String invite = id();
        db.update("INSERT INTO enroll_invite (id, name, institute_id, status, currency, tag, sub_org_id) "
                + "VALUES (?, 'Admission', ?, 'ACTIVE', 'INR', 'DEFAULT', ?)", invite, institute, centre);
        for (String batch : batchIds) {
            db.update("INSERT INTO package_session_learner_invitation_to_payment_option (id, enroll_invite_id, package_session_id, "
                    + "payment_option_id, status, cpo_id) VALUES (?, ?, ?, ?, 'ACTIVE', ?)", id(), invite, batch, option, cpoId);
        }
        return invite;
    }

    private String plan(String userId, String invite, String option, String planCentre) {
        String plan = id();
        db.update("INSERT INTO user_plan (id, user_id, status, enroll_invite_id, payment_option_id, source, sub_org_id, quantity) "
                        + "VALUES (?, ?, 'ACTIVE', ?, ?, ?, ?, 1)",
                plan, userId, invite, option, planCentre == null ? "USER" : "SUB_ORG", planCentre);
        db.update("INSERT INTO student (id, user_id, username, full_name, email) VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING",
                id(), userId, userId, "Learner " + userId, userId + "@example.test");
        return plan;
    }

    private String enrol(String userId, String institute, String batch, String plan, String centre) {
        String mapping = id();
        db.update("INSERT INTO student_session_institute_group_mapping (id, user_id, package_session_id, institute_id, status, "
                        + "type, enrolled_date, user_plan_id, sub_org_id, comma_separated_org_roles) "
                        + "VALUES (?, ?, ?, ?, 'ACTIVE', 'PACKAGE_SESSION', now(), ?, ?, ?)",
                mapping, userId, batch, institute, plan, centre, centre == null ? null : "LEARNER");
        return mapping;
    }

    // ------------------------------------------------------------------ reads

    private List<String> billCentres(String plan) {
        return db.queryForList("SELECT sub_org_id FROM student_fee_payment WHERE user_plan_id = ? ORDER BY due_date", String.class, plan);
    }

    private List<String> billIds(String plan) {
        return db.queryForList("SELECT id FROM student_fee_payment WHERE user_plan_id = ? ORDER BY due_date", String.class, plan);
    }

    private String centreOf(String table, String rowId) {
        return db.queryForObject("SELECT sub_org_id FROM " + table + " WHERE id = ?", String.class, rowId);
    }

    private String latestPayment(String userId) {
        return db.queryForObject("SELECT id FROM payment_log WHERE user_id = ? ORDER BY created_at DESC, id DESC LIMIT 1", String.class, userId);
    }

    private static List<String> same(String centre, int times) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < times; i++) {
            out.add(centre);
        }
        return out;
    }

    // ------------------------------------------------------------------ 1. stamping

    @Test
    @Order(1)
    void theResolverGivesOneAnswerForEveryWayALearnerReachesACentre() {
        assertEquals(centreA, resolver.centreOf(addMember, batchA));
        assertEquals(centreB, resolver.centreOf(viaInvite, batchB), "the invite's centre when the enrolment row names none");
        assertNull(resolver.centreOf(headOffice, batchHo));
        assertNull(resolver.centreOf(addMember, batchB), "not enrolled in that batch");
        assertEquals(centreA, resolver.centreOfPlan(planAdd));
        assertEquals(centreB, resolver.centreOfPlan(planInvite));
        assertNull(resolver.centreOfPlan(planHo));
        assertNull(resolver.centreOfPlan("no-such-plan"));

        Map<String, String> plans = resolver.centresOfPlans(List.of(planAdd, planInvite, planHo, planBothA, planBothB));
        assertEquals(Map.of(planAdd, centreA, planInvite, centreB, planBothA, centreA, planBothB, centreB), plans);
        assertEquals(Map.of(addMember, centreA, both, centreA), resolver.centresOf(List.of(addMember, both, headOffice), batchA));

        assertEquals(centreA, resolver.centreOfLearner(addMember, inst));
        assertNull(resolver.centreOfLearner(both, inst), "two centres: no single answer");
        assertNull(resolver.centreOfLearner(headOffice, inst));
    }

    @Test
    @Order(2)
    void billsAreStampedWithTheCentreOfTheirEnrolment() {
        billGeneration.generateFeeBills(planAdd, cpo, addMember, inst);
        billGeneration.generateFeeBills(planInvite, cpo, viaInvite, inst);
        billGeneration.generateFeeBills(planHo, cpo, headOffice, inst);
        billGeneration.generateFeeBills(planBothA, cpo, both, inst);
        billGeneration.generateFeeBills(planBothB, cpo, both, inst);
        billGeneration.generateFeeBills(planAuto, cpo, autoLinked, inst);
        billGeneration.generateFeeBills(planPlain, plainCpo, plainLearner, plainInst);

        assertEquals(same(centreA, 3), billCentres(planAdd));
        assertEquals(same(centreB, 3), billCentres(planInvite));
        assertEquals(same(null, 3), billCentres(planHo));
        assertEquals(same(centreA, 3), billCentres(planBothA));
        assertEquals(same(centreB, 3), billCentres(planBothB));
        assertEquals(same(null, 3), billCentres(planAuto), "not linked to a centre yet");
        assertEquals(same(null, 3), billCentres(planPlain));
        // Nothing but the centre differs from a head-office plan's bills.
        assertEquals(
                db.queryForList("SELECT amount_expected, amount_paid, status, due_date FROM student_fee_payment WHERE user_plan_id = ? ORDER BY due_date", planHo),
                db.queryForList("SELECT amount_expected, amount_paid, status, due_date FROM student_fee_payment WHERE user_plan_id = ? ORDER BY due_date", planAdd));
    }

    @Test
    @Order(3)
    void linkingAnEnrolmentToACentreMovesItsUnpaidBills() {
        autoLink.linkIfSubOrgAdmin(autoLinked, batchA, mappingAuto, centreUser.getUserId());
        assertEquals(centreA, db.queryForObject(
                "SELECT sub_org_id FROM student_session_institute_group_mapping WHERE id = ?", String.class, mappingAuto));
        assertEquals(same(centreA, 3), billCentres(planAuto));
    }

    @Test
    @Order(4)
    void anOfflinePaymentAgainstChosenBillsTakesTheirCentreAndSoDoesItsReceipt() {
        String firstBill = billIds(planAdd).get(0);
        String invoiceId = allocation.allocatePaymentForSelectedInstallments(addMember, inst, List.of(firstBill),
                new BigDecimal("1000"), "counter");
        String payment = latestPayment(addMember);
        assertEquals(centreA, centreOf("payment_log", payment));
        assertEquals("PAID", db.queryForObject("SELECT status FROM student_fee_payment WHERE id = ?", String.class, firstBill));
        assertNotNull(invoiceId, "the receipt was written");
        assertEquals(centreA, centreOf("invoice", invoiceId));
    }

    @Test
    @Order(5)
    void anOfflinePaymentRecordedOnAPlanTakesThePlansCentre() {
        RecordOfflinePaymentRequestDTO request = new RecordOfflinePaymentRequestDTO();
        request.setAmount(1000d);
        request.setReference("UTR-" + run);
        request.setCurrency("INR");
        request.setGenerateInvoice(false);
        String payment = sideView.recordOfflinePaymentLog(planInvite, request, admin.getUserId());
        assertEquals(centreB, centreOf("payment_log", payment));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM student_fee_allocation_ledger WHERE payment_log_id = ?", Integer.class, payment));

        // The "pay whatever is due" route: a payment with no plan, filed by the bills it reaches.
        allocation.allocatePaymentForUser(autoLinked, new BigDecimal("500"), inst, AllocationScope.ALL_DUES);
        assertEquals(centreA, centreOf("payment_log", latestPayment(autoLinked)));
    }

    @Test
    @Order(6)
    void aGatewayPaymentIsStampedWhenItIsOpenedAndItsInvoiceFollows() {
        UserPlan plan = userPlanRepository.findById(planBothA).orElseThrow();
        String payment = paymentLogService.createPaymentLog(both, 1000d, "RAZORPAY", "rzp", "INR", plan);
        assertEquals(centreA, centreOf("payment_log", payment), "stamped on insert, before any webhook");
        // What the webhook does on success: mark paid, allocate oldest first.
        db.update("UPDATE payment_log SET payment_status = 'PAID', status = 'SUCCESS' WHERE id = ?", payment);
        allocation.allocatePayment(payment, new BigDecimal("1000"), planBothA);
        assertEquals(centreA, centreOf("payment_log", payment));

        PaymentLog log = paymentLogRepository.findById(payment).orElseThrow();
        Invoice invoice = invoiceService.saveInvoiceWithMultiplePaymentLogs(invoiceData("GW-" + run), "GW-" + run, null,
                List.of(log), inst);
        assertEquals(centreA, centreOf("invoice", invoice.getId()));

        // A head-office gateway payment stays without a centre, and so does its invoice.
        String hoPayment = paymentLogService.createPaymentLog(headOffice, 1000d, "RAZORPAY", "rzp", "INR",
                userPlanRepository.findById(planHo).orElseThrow());
        db.update("UPDATE payment_log SET payment_status = 'PAID', status = 'SUCCESS' WHERE id = ?", hoPayment);
        allocation.allocatePayment(hoPayment, new BigDecimal("1000"), planHo);
        assertNull(centreOf("payment_log", hoPayment));
        Invoice hoInvoice = invoiceService.saveInvoiceWithMultiplePaymentLogs(invoiceData("GWH-" + run), "GWH-" + run, null,
                List.of(paymentLogRepository.findById(hoPayment).orElseThrow()), inst);
        assertNull(centreOf("invoice", hoInvoice.getId()));
    }

    private InvoiceData invoiceData(String number) {
        InvoiceData data = new InvoiceData();
        data.setInvoiceNumber(number);
        data.setInvoiceDate(LocalDateTime.now());
        data.setDueDate(LocalDateTime.now());
        data.setSubtotal(new BigDecimal("1000"));
        data.setDiscountAmount(BigDecimal.ZERO);
        data.setTaxAmount(BigDecimal.ZERO);
        data.setTotalAmount(new BigDecimal("1000"));
        data.setCurrency("INR");
        data.setTaxIncluded(false);
        data.setLineItems(List.of());
        return data;
    }

    @Test
    @Order(7)
    void aPaymentSpanningTwoCentresHasNoCentreAndStaysDerivableThroughItsBills() {
        // The second bill of the centre-A plan (the first was paid at the gateway) and the first of centre B.
        String billA = billIds(planBothA).get(1);
        String billB = billIds(planBothB).get(0);
        String invoiceId = allocation.allocatePaymentForSelectedInstallments(both, inst, List.of(billA, billB),
                new BigDecimal("2000"), "one cheque");
        String payment = latestPayment(both);
        assertNull(centreOf("payment_log", payment));
        assertEquals(new TreeSet<>(Set.of(centreA, centreB)), new TreeSet<>(db.queryForList(
                "SELECT b.sub_org_id FROM student_fee_allocation_ledger l JOIN student_fee_payment b ON b.id = l.student_fee_payment_id "
                        + "WHERE l.payment_log_id = ?", String.class, payment)));
        assertNotNull(invoiceId);
        assertNull(centreOf("invoice", invoiceId), "one receipt for bills of two centres");
    }

    // ------------------------------------------------------------------ 2. backfill

    @Test
    @Order(10)
    void theBackfillRestoresEveryDerivableCentreAndASecondRunChangesNothing() {
        for (String table : List.of("student_fee_payment", "payment_log", "invoice")) {
            String scope = switch (table) {
                case "student_fee_payment" -> "institute_id = ?";
                case "invoice" -> "institute_id = ?";
                default -> "user_id IN (SELECT user_id FROM student_session_institute_group_mapping WHERE institute_id = ?)";
            };
            for (Map<String, Object> row : db.queryForList("SELECT id, sub_org_id FROM " + table + " WHERE " + scope, inst)) {
                snapshot.put(table + ":" + row.get("id"), (String) row.get("sub_org_id"));
            }
            db.update("UPDATE " + table + " SET sub_org_id = NULL WHERE " + scope, inst);
        }
        long stamped = snapshot.values().stream().filter(java.util.Objects::nonNull).count();
        assertTrue(stamped > 15, "rows with a centre to restore: " + stamped);

        CentreBackfillRequestDTO dry = new CentreBackfillRequestDTO();
        dry.setInstituteId(inst);
        dry.setBatchSize(4);
        dry.setPauseMs(0);
        CentreBackfillResultDTO dryResult = backfill.run(dry);
        assertTrue(dryResult.isDryRun(), "a dry run unless asked otherwise");
        assertTrue(dryResult.isDone());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM student_fee_payment WHERE institute_id = ? AND sub_org_id IS NOT NULL",
                Integer.class, inst), "a dry run writes nothing");
        assertEquals(Set.of(inst), dryResult.getPerInstitute().keySet());

        // The real run, stopped after two batches and resumed from its cursors.
        CentreBackfillRequestDTO real = new CentreBackfillRequestDTO();
        real.setInstituteId(inst);
        real.setDryRun(false);
        real.setBatchSize(4);
        real.setPauseMs(0);
        real.setMaxBatches(2);
        CentreBackfillResultDTO part = backfill.run(real);
        assertFalse(part.isDone());
        long billsSet = part.getBills().getSet(), paymentsSet = part.getPayments().getSet(), invoicesSet = part.getInvoices().getSet();
        long examined = part.getBills().getExamined() + part.getPayments().getExamined() + part.getInvoices().getExamined();
        int guard = 0;
        while (!part.isDone() && guard++ < 50) {
            real.setBillCursor(part.getBillCursor());
            real.setPaymentCursor(part.getPaymentCursor());
            real.setInvoiceCursor(part.getInvoiceCursor());
            part = backfill.run(real);
            billsSet += part.getBills().getSet();
            paymentsSet += part.getPayments().getSet();
            invoicesSet += part.getInvoices().getSet();
            examined += part.getBills().getExamined() + part.getPayments().getExamined() + part.getInvoices().getExamined();
        }
        assertTrue(part.isDone());

        // Exactly what the dry run promised, and exactly what was there before.
        assertEquals(dryResult.getBills().getSet(), billsSet);
        assertEquals(dryResult.getPayments().getSet(), paymentsSet);
        assertEquals(dryResult.getInvoices().getSet(), invoicesSet);
        assertEquals(dryResult.getBills().getExamined() + dryResult.getPayments().getExamined()
                + dryResult.getInvoices().getExamined(), examined);
        for (Map.Entry<String, String> row : snapshot.entrySet()) {
            String[] key = row.getKey().split(":", 2);
            assertEquals(row.getValue(), centreOf(key[0], key[1]), row.getKey());
        }
        assertEquals(stamped, billsSet + paymentsSet + invoicesSet);

        CentreBackfillRequestDTO again = new CentreBackfillRequestDTO();
        again.setInstituteId(inst);
        again.setDryRun(false);
        again.setPauseMs(0);
        CentreBackfillResultDTO second = backfill.run(again);
        assertTrue(second.isDone());
        assertEquals(0, second.getBills().getSet() + second.getPayments().getSet() + second.getInvoices().getSet());
        assertEquals(second.getBills().getExamined(), second.getBills().getSkipped(), "what is left has no centre to derive");

        // An institute with no centre is not visited at all.
        CentreBackfillRequestDTO plain = new CentreBackfillRequestDTO();
        plain.setInstituteId(plainInst);
        plain.setDryRun(false);
        CentreBackfillResultDTO plainResult = backfill.run(plain);
        assertTrue(plainResult.isDone());
        assertEquals(0, plainResult.getBills().getExamined());
    }

    // ------------------------------------------------------------------ 3. filters

    private FeeSearchFilterDTO search(String... centres) {
        FeeSearchFilterDTO filter = new FeeSearchFilterDTO();
        filter.setSize(100);
        FeeSearchFilterDTO.Filters filters = new FeeSearchFilterDTO.Filters();
        if (centres.length > 0) {
            filters.setSubOrgIds(List.of(centres));
        }
        filter.setFilters(filters);
        return filter;
    }

    private CollectionDashboardRequestDTO collection(String institute, String... centres) {
        CollectionDashboardRequestDTO request = new CollectionDashboardRequestDTO();
        request.setInstituteId(institute);
        if (centres.length > 0) {
            request.setSubOrgIds(List.of(centres));
        }
        return request;
    }

    private PaymentLogFilterRequestDTO payments(String institute, String... centres) {
        PaymentLogFilterRequestDTO filter = new PaymentLogFilterRequestDTO();
        filter.setInstituteId(institute);
        if (centres.length > 0) {
            filter.setSubOrgIds(List.of(centres));
        }
        return filter;
    }

    private BillingSummaryRequestDTO billing(String institute, String... centres) {
        BillingSummaryRequestDTO request = new BillingSummaryRequestDTO();
        request.setInstituteId(institute);
        if (centres.length > 0) {
            request.setSubOrgIds(List.of(centres));
        }
        return request;
    }

    private PaymentDashboardRequestDTO dashboard(String institute, String... centres) {
        PaymentDashboardRequestDTO request = new PaymentDashboardRequestDTO();
        request.setInstituteId(institute);
        // Rows are written with this machine's clock; an explicit window keeps them inside it.
        request.setStartDateInUtc(LocalDateTime.now().minusDays(30));
        request.setEndDateInUtc(LocalDateTime.now().plusDays(2));
        if (centres.length > 0) {
            request.setSubOrgIds(List.of(centres));
        }
        return request;
    }

    private static BigDecimal sum(List<StudentFeePaymentRowDTO> rows, java.util.function.Function<StudentFeePaymentRowDTO, BigDecimal> f) {
        return rows.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private double paidTotal(PaymentLogFilterRequestDTO filter) {
        JsonNode summary = json(paymentLogService.getPaymentLogSummary(filter));
        double total = 0;
        for (JsonNode node : summary.findValues("paid_amount")) {
            total += node.asDouble();
        }
        return total;
    }

    @Test
    @Order(20)
    void theFeeSearchReturnsExactlyACentresRowsAndTheCentresAddUp() {
        List<StudentFeePaymentRowDTO> all = feeTracking.searchFeePayments(inst, search()).getContent();
        List<StudentFeePaymentRowDTO> a = feeTracking.searchFeePayments(inst, search(centreA)).getContent();
        List<StudentFeePaymentRowDTO> b = feeTracking.searchFeePayments(inst, search(centreB)).getContent();
        List<StudentFeePaymentRowDTO> none = feeTracking.searchFeePayments(inst, search("NONE")).getContent();

        assertEquals(Set.of(addMember, both, autoLinked), a.stream().map(StudentFeePaymentRowDTO::getStudentId).collect(Collectors.toSet()));
        assertEquals(Set.of(viaInvite, both), b.stream().map(StudentFeePaymentRowDTO::getStudentId).collect(Collectors.toSet()));
        assertEquals(Set.of(headOffice), none.stream().map(StudentFeePaymentRowDTO::getStudentId).collect(Collectors.toSet()));
        assertTrue(a.stream().allMatch(r -> centreA.equals(r.getSubOrgId()) && ("Centre A " + run).equals(r.getSubOrgName())));
        assertTrue(none.stream().allMatch(r -> r.getSubOrgId() == null));

        for (java.util.function.Function<StudentFeePaymentRowDTO, BigDecimal> figure : List.<java.util.function.Function<StudentFeePaymentRowDTO, BigDecimal>>of(
                StudentFeePaymentRowDTO::getTotalExpectedAmount, StudentFeePaymentRowDTO::getTotalPaidAmount,
                StudentFeePaymentRowDTO::getDueAmount, StudentFeePaymentRowDTO::getOverdueAmount)) {
            assertEquals(0, sum(all, figure).compareTo(sum(a, figure).add(sum(b, figure)).add(sum(none, figure))));
        }
        // One row is a learner on a fee plan: the learner in both centres is one row when both are asked for.
        assertEquals(Set.of(addMember, both, autoLinked, viaInvite), feeTracking.searchFeePayments(inst, search(centreA, centreB))
                .getContent().stream().map(StudentFeePaymentRowDTO::getStudentId).collect(Collectors.toSet()));
        assertEquals(0, feeTracking.searchFeePayments(inst, search("no-such-centre")).getContent().size());
    }

    @Test
    @Order(21)
    void theCollectionDashboardBreaksDownByCentreAndEachFilterMatchesItsRow() {
        CollectionDashboardResponseDTO all = feeTracking.getCollectionDashboard(collection(inst));
        assertNotNull(all.getCentreWiseBreakdown());
        assertEquals(3, all.getCentreWiseBreakdown().size(), "centre A, centre B, no centre");
        BigDecimal projected = BigDecimal.ZERO, expected = BigDecimal.ZERO, collected = BigDecimal.ZERO, overdue = BigDecimal.ZERO;
        for (CollectionDashboardResponseDTO.CentreWiseBreakdownDTO row : all.getCentreWiseBreakdown()) {
            projected = projected.add(row.getProjectedRevenue());
            expected = expected.add(row.getExpectedToDate());
            collected = collected.add(row.getCollectedToDate());
            overdue = overdue.add(row.getOverdue());
            CollectionDashboardResponseDTO one = feeTracking.getCollectionDashboard(
                    collection(inst, row.getSubOrgId() == null ? "NONE" : row.getSubOrgId()));
            assertEquals(0, row.getProjectedRevenue().compareTo(one.getProjectedRevenue()));
            assertEquals(0, row.getExpectedToDate().compareTo(one.getExpectedToDate()));
            assertEquals(0, row.getCollectedToDate().compareTo(one.getCollectedToDate()));
            assertEquals(0, row.getOverdue().compareTo(one.getTotalOverdue()));
            assertEquals(1, one.getCentreWiseBreakdown() == null ? 1 : one.getCentreWiseBreakdown().size());
        }
        assertEquals(0, all.getProjectedRevenue().compareTo(projected));
        assertEquals(0, all.getExpectedToDate().compareTo(expected));
        assertEquals(0, all.getCollectedToDate().compareTo(collected));
        assertEquals(0, all.getTotalOverdue().compareTo(overdue));
        assertTrue(collected.compareTo(new BigDecimal("6500")) == 0, "1000 + 1000 + 500 + 1000 + 1000 + 2000 collected: " + collected);
        // The payment-mode split under a centre filter adds up to that centre's collected.
        BigDecimal modesA = feeTracking.getCollectionDashboard(collection(inst, centreA)).getPaymentModeBreakdown().stream()
                .map(CollectionDashboardResponseDTO.PaymentModeBreakdownDTO::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, modesA.compareTo(feeTracking.getCollectionDashboard(collection(inst, centreA)).getCollectedToDate()));
    }

    @Test
    @Order(22)
    void thePaymentListAndItsSummaryFilterByThePaymentsCentre() {
        Set<String> all = paymentIds(payments(inst));
        Set<String> a = paymentIds(payments(inst, centreA));
        Set<String> b = paymentIds(payments(inst, centreB));
        Set<String> none = paymentIds(payments(inst, "NONE"));
        assertEquals(all.size(), a.size() + b.size() + none.size());
        Set<String> union = new TreeSet<>(a);
        union.addAll(b);
        union.addAll(none);
        assertEquals(new TreeSet<>(all), union);
        for (String row : a) {
            assertEquals(centreA, listedRowCentre(row));
        }
        for (String row : none) {
            assertNull(listedRowCentre(row));
        }
        assertEquals(1, b.size(), "the one payment recorded on centre B's plan");

        double paidAll = paidTotal(payments(inst));
        assertEquals(paidAll, paidTotal(payments(inst, centreA)) + paidTotal(payments(inst, centreB)) + paidTotal(payments(inst, "NONE")), 0.001);

        // Grouped listing and grouped summary run the same filter.
        PaymentLogFilterRequestDTO grouped = payments(inst, centreA);
        grouped.setGroupPayments(true);
        assertEquals(a.size(), paymentLogService.getPaymentLogsForInstitute(grouped, 0, 100).getContent().size());
        paymentLogService.getPaymentLogSummary(grouped);

        // The row carries the centre and, on the institute list, its name.
        PaymentLogWithUserPlanDTO row = paymentLogService.getPaymentLogsForInstitute(payments(inst, centreB), 0, 100).getContent().get(0);
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM payment_log WHERE id = ?", Integer.class, row.getPaymentLog().getId()));
        assertEquals(centreB, row.getPaymentLog().getSubOrgId());
        assertEquals("Centre B " + run, row.getPaymentLog().getSubOrgName());
    }

    /** The list mixes payments with invoices that have no payment row behind them. */
    private String listedRowCentre(String rowId) {
        return db.queryForObject("SELECT sub_org_id FROM payment_log WHERE id = ? UNION ALL SELECT sub_org_id FROM invoice WHERE id = ?",
                String.class, rowId, rowId);
    }

    private Set<String> paymentIds(PaymentLogFilterRequestDTO filter) {
        Page<PaymentLogWithUserPlanDTO> page = paymentLogService.getPaymentLogsForInstitute(filter, 0, 100);
        return page.getContent().stream().map(r -> r.getPaymentLog().getId()).collect(Collectors.toSet());
    }

    @Test
    @Order(23)
    void theBillingSummaryTheOutstandingListAndTheForecastFilterByTheEnrolmentsCentre() {
        BillingSummaryResponseDTO all = paymentLogService.getBillingSummary(billing(inst));
        BillingSummaryResponseDTO a = paymentLogService.getBillingSummary(billing(inst, centreA));
        BillingSummaryResponseDTO b = paymentLogService.getBillingSummary(billing(inst, centreB));
        BillingSummaryResponseDTO none = paymentLogService.getBillingSummary(billing(inst, "NONE"));
        assertEquals(all.getDue(), a.getDue() + b.getDue() + none.getDue(), 0.001);
        assertEquals(all.getOutstanding(), a.getOutstanding() + b.getOutstanding() + none.getOutstanding(), 0.001);
        assertEquals(all.getCollected(), a.getCollected() + b.getCollected() + none.getCollected(), 0.001);
        assertEquals(all.getPlanCount(), a.getPlanCount() + b.getPlanCount() + none.getPlanCount());
        assertEquals(3L, a.getPlanCount(), "add-member, the centre-A plan of the two-centre learner, the auto-linked one");
        assertEquals(2L, b.getPlanCount());
        assertEquals(1L, none.getPlanCount());

        for (boolean notYetDue : List.of(false, true)) {
            long everyone = paymentLogService.getOutstandingLearners(billing(inst), 0, 100, notYetDue, null).getTotalElements();
            Set<String> inA = paymentLogService.getOutstandingLearners(billing(inst, centreA), 0, 100, notYetDue, null)
                    .getContent().stream().map(l -> json(l).path("user_id").asText()).collect(Collectors.toSet());
            assertTrue(inA.size() <= everyone);
            assertFalse(inA.contains(viaInvite));
            assertFalse(inA.contains(headOffice));
        }
        String month = java.time.YearMonth.from(LocalDate.now().plusDays(20)).toString();
        paymentLogService.getOutstandingLearners(billing(inst, centreA), 0, 100, true, month);
        JsonNode forecastAll = json(paymentLogService.getInstalmentForecast(billing(inst)));
        JsonNode forecastA = json(paymentLogService.getInstalmentForecast(billing(inst, centreA)));
        JsonNode forecastB = json(paymentLogService.getInstalmentForecast(billing(inst, centreB)));
        JsonNode forecastNone = json(paymentLogService.getInstalmentForecast(billing(inst, "NONE")));
        assertEquals(forecastAll.path("outstanding").asDouble(), forecastA.path("outstanding").asDouble()
                + forecastB.path("outstanding").asDouble() + forecastNone.path("outstanding").asDouble(), 0.001);
        assertEquals(1, paymentLogService.getLearnerPlanBreakdown(billing(inst, centreA), both).size(), "only the centre-A plan");
        assertEquals(1, paymentLogService.getLearnerPlanBreakdown(billing(inst, centreB), both).size(), "only the centre-B plan");
        assertEquals(paymentLogService.getLearnerPlanBreakdown(billing(inst), both).size(),
                2 + paymentLogService.getLearnerPlanBreakdown(billing(inst, "NONE"), both).size(),
                "both plans, plus whatever of this learner belongs to no centre");
    }

    @Test
    @Order(24)
    void thePaymentDashboardSplitsCollectedByCentre() {
        PaymentDashboardResponseDTO all = paymentDashboard.getDashboard(dashboard(inst));
        assertNotNull(all.getCentres());
        double sum = all.getCentres().stream().mapToDouble(PaymentDashboardResponseDTO.CentreSlice::getCollected).sum();
        assertEquals(all.getKpis().getCollected(), sum, 0.001);
        for (PaymentDashboardResponseDTO.CentreSlice slice : all.getCentres()) {
            PaymentDashboardResponseDTO one = paymentDashboard.getDashboard(
                    dashboard(inst, slice.getSubOrgId() == null ? "NONE" : slice.getSubOrgId()));
            assertEquals(slice.getCollected(), one.getKpis().getCollected(), 0.001);
        }
        PaymentDashboardResponseDTO a = paymentDashboard.getDashboard(dashboard(inst, centreA));
        assertTrue(a.getKpis().getOutstanding() <= all.getKpis().getOutstanding());
    }

    @Test
    @Order(25)
    void invoicesAdjustmentsAndAttendanceTakeTheFilterToo() {
        long allInvoices = db.queryForObject("SELECT COUNT(*) FROM invoice WHERE institute_id = ?", Long.class, inst);
        Page<InvoiceDTO> a = inRequestSession(() -> invoiceService.getInvoicesByInstituteId(inst, null, null, null, null, 0, 100, List.of(centreA)));
        long none = inRequestSession(() -> invoiceService.getInvoicesByInstituteId(inst, null, null, null, null, 0, 100, List.of("NONE"))).getTotalElements();
        long b = inRequestSession(() -> invoiceService.getInvoicesByInstituteId(inst, null, null, null, null, 0, 100, List.of(centreB))).getTotalElements();
        assertEquals(allInvoices, a.getTotalElements() + b + none);
        assertEquals(3, a.getTotalElements(), "two counter receipts and the gateway invoice");
        assertEquals(0, b);
        assertEquals(2, none, "the two-centre receipt and the head-office gateway invoice");
        assertTrue(a.getContent().stream().allMatch(i -> centreA.equals(i.getSubOrgId()) && ("Centre A " + run).equals(i.getSubOrgName())));
        // With a date window as well.
        assertEquals(3, inRequestSession(() -> invoiceService.getInvoicesByInstituteId(inst, null, null,
                LocalDateTime.now().minusDays(2), LocalDateTime.now().plusDays(2), 0, 100, List.of(centreA))).getTotalElements());

        // The adjustment history and the attendance reports run with the filter (no rows here).
        InstituteAdjustmentHistoryFilterDTO history = new InstituteAdjustmentHistoryFilterDTO();
        history.setSubOrgIds(List.of(centreA, "NONE"));
        as(inst);
        assertEquals(0, feeController.getInstituteAdjustmentHistory(history, inst, admin).getBody().getTotalElements());
        assertEquals(0, feeTracking.getPendingAdjustments(inst, List.of(centreA)).size());
        AttendanceFilterRequest attendanceFilter = new AttendanceFilterRequest();
        attendanceFilter.setInstituteId(inst);
        attendanceFilter.setStartDate(LocalDate.now().minusDays(30));
        attendanceFilter.setEndDate(LocalDate.now());
        attendanceFilter.setSubOrgIds(List.of(centreA, "NONE"));
        assertEquals(0, attendance.getAllByAttendanceFilterRequest(attendanceFilter, PageRequest.of(0, 10)).getTotalElements());
        attendanceFilter.setSubOrgIds(null);
        assertEquals(0, attendance.getAllByAttendanceFilterRequest(attendanceFilter, PageRequest.of(0, 10)).getTotalElements());
        assertEquals(0, attendance.getGroupedAttendanceReport(batchA, LocalDate.now().minusDays(30), LocalDate.now(), List.of(centreA)).size());
    }

    // ------------------------------------------------------------------ 4. scoping

    private void scoping(boolean on) {
        as(inst);
        instituteSettingManager.saveGenericSetting(admin, inst, "CENTRE_SETTING",
                new GenericSettingRequest("Centres", Map.of("scopeFinanceToCentre", on)));
    }

    @Test
    @Order(30)
    void withTheSettingOffACentresStaffSeeTheWholeInstitute() {
        as(inst);
        JsonNode adminSearch = json(feeController.searchStudentFeePayments(inst, search(), admin).getBody());
        as(inst);
        JsonNode staffSearch = json(feeController.searchStudentFeePayments(inst, search(), centreUser).getBody());
        assertEquals(adminSearch, staffSearch);
        as(inst);
        assertEquals(json(feeController.getCollectionDashboard(collection(inst), admin).getBody()),
                json(feeController.getCollectionDashboard(collection(inst), centreUser).getBody()));
        as(inst);
        assertNotNull(feeController.getStudentDues(viaInvite, inst, null, centreUser).getBody());
    }

    @Test
    @Order(31)
    void withTheSettingOnACentresStaffSeeOnlyTheirCentreInEveryListAndTotal() {
        scoping(true);

        as(inst);
        List<StudentFeePaymentRowDTO> rows = feeController.searchStudentFeePayments(inst, search(), centreUser).getBody().getContent();
        assertEquals(Set.of(addMember, both, autoLinked), rows.stream().map(StudentFeePaymentRowDTO::getStudentId).collect(Collectors.toSet()));
        as(inst);
        assertEquals(0, feeController.searchStudentFeePayments(inst, search(centreB), centreUser).getBody().getContent().size(),
                "asking for another centre returns nothing");
        as(inst);
        assertEquals(0, feeController.searchStudentFeePayments(inst, search("NONE"), centreUser).getBody().getContent().size());

        as(inst);
        CollectionDashboardResponseDTO scoped = feeController.getCollectionDashboard(collection(inst), centreUser).getBody();
        CollectionDashboardResponseDTO filtered = feeTracking.getCollectionDashboard(collection(inst, centreA));
        assertEquals(json(filtered), json(scoped));
        assertEquals(1, scoped.getCentreWiseBreakdown().size());

        as(inst);
        Set<String> listed = userPlanController.getPaymentLogs(centreUser, 0, 100, payments(inst)).getBody().getContent().stream()
                .map(r -> r.getPaymentLog().getId()).collect(Collectors.toSet());
        assertEquals(paymentIds(payments(inst, centreA)), listed);
        as(inst);
        assertEquals(json(paymentLogService.getPaymentLogSummary(payments(inst, centreA))),
                json(userPlanController.getPaymentLogSummary(centreUser, payments(inst)).getBody()));
        as(inst);
        assertEquals(json(paymentLogService.getBillingSummary(billing(inst, centreA))),
                json(userPlanController.getBillingSummary(centreUser, billing(inst)).getBody()));
        as(inst);
        assertEquals(paymentLogService.getOutstandingLearners(billing(inst, centreA), 0, 100, true, null).getTotalElements(),
                userPlanController.getOutstandingLearners(centreUser, billing(inst), 0, 100, true, null).getBody().getTotalElements());
        as(inst);
        assertEquals(json(paymentLogService.getInstalmentForecast(billing(inst, centreA))),
                json(userPlanController.getInstalmentForecast(centreUser, billing(inst)).getBody()));
        as(inst);
        assertEquals(paymentDashboard.getDashboard(dashboard(inst, centreA)).getKpis().getCollected(),
                dashboardController.getDashboard(centreUser, dashboard(inst)).getBody().getKpis().getCollected());
        as(inst);
        List<InvoiceDTO> scopedInvoices = inRequestSession(() -> invoiceController.getInvoicesByInstitute(inst, 0, 100, null, null,
                LocalDateTime.now().minusYears(1), LocalDateTime.now().plusDays(1), centreUser).getBody().getContent());
        assertEquals(3, scopedInvoices.size(), "two counter receipts and the gateway invoice of centre A");
        assertTrue(scopedInvoices.stream().allMatch(i -> centreA.equals(i.getSubOrgId())));
        as(inst);
        assertEquals(0, feeController.getPendingAdjustments(inst, centreUser).getBody() instanceof List<?> l ? l.size() : -1);
    }

    @Test
    @Order(32)
    void withTheSettingOnACentresStaffAreRefusedOnAnotherCentresLearnerPlanBillAndInvoice() {
        as(inst);
        assertNotNull(feeController.getStudentDues(addMember, inst, null, centreUser).getBody(), "their own learner");
        as(inst);
        assertThrows(ForbiddenException.class, () -> feeController.getStudentDues(viaInvite, inst, null, centreUser));
        as(inst);
        assertThrows(ForbiddenException.class, () -> feeController.getStudentDues(headOffice, inst, null, centreUser));
        as(inst);
        assertThrows(ForbiddenException.class, () -> feeController.getStudentReceipts(viaInvite, inst, centreUser));

        as(inst);
        assertNotNull(sideViewController.list(planAdd, centreUser).getBody());
        as(inst);
        assertThrows(ForbiddenException.class, () -> sideViewController.list(planInvite, centreUser));
        as(inst);
        assertThrows(ForbiddenException.class, () -> sideViewController.list(planHo, centreUser));
        as(inst);
        assertThrows(ForbiddenException.class, () -> sideViewController.listForUser(viaInvite, centreUser));
        as(inst);
        String otherBill = billIds(planInvite).get(1);
        assertThrows(ForbiddenException.class, () -> feeController.getAdjustmentHistory(otherBill, 0, 20, centreUser));
        as(inst);
        assertNotNull(feeController.getAdjustmentHistory(billIds(planAdd).get(1), 0, 20, centreUser).getBody());
        // A plan of centre A held by a learner who is also in centre B is still centre A's.
        as(inst);
        assertNotNull(sideViewController.list(planBothA, centreUser).getBody());
        as(inst);
        assertThrows(ForbiddenException.class, () -> sideViewController.list(planBothB, centreUser));
        as(inst);
        assertThrows(ForbiddenException.class, () -> userPlanController.getLearnerPlanBreakdown(centreUser, billing(inst), viaInvite));

        String otherInvoice = db.queryForObject("SELECT id FROM invoice WHERE institute_id = ? AND sub_org_id IS NULL "
                + "AND user_id = ? LIMIT 1", String.class, inst, headOffice);
        as(inst);
        assertThrows(ForbiddenException.class, () -> inRequestSession(() -> invoiceController.getInvoice(otherInvoice, centreUser)));
        as(inst);
        assertNotNull(inRequestSession(() -> invoiceController.getInvoice(otherInvoice, admin)).getBody());
        as(inst);
        assertThrows(ForbiddenException.class, () -> feeController.downloadReceiptPdf(otherInvoice, centreUser));
    }

    @Test
    @Order(33)
    void theInstituteAdminIsNeverNarrowedAndSwitchingOffRestoresEverything() {
        as(inst);
        JsonNode adminOn = json(feeController.searchStudentFeePayments(inst, search(), admin).getBody());
        assertEquals(json(feeTracking.searchFeePayments(inst, search())), adminOn);
        as(inst);
        assertNotNull(feeController.getStudentDues(viaInvite, inst, null, admin).getBody());
        as(inst);
        assertNotNull(sideViewController.list(planHo, admin).getBody());
        as(inst);
        assertEquals(json(feeTracking.getCollectionDashboard(collection(inst))),
                json(feeController.getCollectionDashboard(collection(inst), admin).getBody()));

        as(inst);
        assertEquals(adminOn, json(feeController.searchStudentFeePayments(inst, search(), assignedAdmin).getBody()),
                "an admin who also holds centre assignments is not narrowed");

        scoping(false);
        as(inst);
        assertEquals(adminOn, json(feeController.searchStudentFeePayments(inst, search(), centreUser).getBody()));
        as(inst);
        assertNotNull(sideViewController.list(planInvite, centreUser).getBody());
    }

    @Test
    @Order(34)
    void anInstituteWithNoCentresGetsNoNewFieldsAnywhere() {
        as(plainInst);
        String search = json(feeController.searchStudentFeePayments(plainInst, search(), plainAdmin).getBody()).toString();
        as(plainInst);
        String collection = json(feeController.getCollectionDashboard(collection(plainInst), plainAdmin).getBody()).toString();
        as(plainInst);
        String summary = json(userPlanController.getPaymentLogSummary(plainAdmin, payments(plainInst)).getBody()).toString();
        as(plainInst);
        String billingJson = json(userPlanController.getBillingSummary(plainAdmin, billing(plainInst)).getBody()).toString();
        as(plainInst);
        String dashboardJson = json(dashboardController.getDashboard(plainAdmin, dashboard(plainInst)).getBody()).toString();
        for (String body : List.of(search, collection, summary, billingJson, dashboardJson)) {
            assertFalse(body.contains("sub_org") || body.contains("subOrg") || body.contains("centre"), body);
        }
        assertTrue(search.contains(plainLearner), "the search did return the institute's learner");
        // The same answers with and without an explicit empty filter.
        assertEquals(json(feeTracking.getCollectionDashboard(collection(plainInst))), json(feeTracking.getCollectionDashboard(
                body(CollectionDashboardRequestDTO.class, "{\"instituteId\":\"" + plainInst + "\",\"sub_org_ids\":[]}"))));
        assertEquals(1, feeTracking.searchFeePayments(plainInst, search("NONE")).getContent().size(), "all of it is head office");
    }

    @Autowired private org.springframework.transaction.PlatformTransactionManager transactionManager;

    /** A real request keeps the persistence session open while the controller maps entities. */
    private <T> T inRequestSession(java.util.function.Supplier<T> call) {
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        return tx.execute(status -> call.get());
    }

    private <T> T body(Class<T> type, String jsonText) {
        try {
            return objectMapper.readValue(jsonText, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ 5. moves

    @Test
    @Order(40)
    void movingALearnerToAnotherCentreMovesOnlyTheBillsNobodyHasPaidOn() {
        // The auto-linked learner is in centre A: 500 paid on bill 1 (payment and receipt in A), bills 2 and 3 untouched.
        List<String> bills = billIds(planAuto);
        String payment = db.queryForObject("SELECT payment_log_id FROM student_fee_allocation_ledger WHERE student_fee_payment_id = ? LIMIT 1",
                String.class, bills.get(0));
        String receipt = db.queryForObject("SELECT id FROM invoice WHERE user_id = ? AND institute_id = ? LIMIT 1",
                String.class, autoLinked, inst);
        assertEquals(same(centreA, 3), billCentres(planAuto));
        List<Map<String, Object>> moneyBefore = db.queryForList(
                "SELECT id, amount_expected, amount_paid, status, due_date FROM student_fee_payment WHERE user_plan_id = ? ORDER BY due_date", planAuto);

        as(inst);
        assertEquals(SubOrgMemberMoveService.Outcome.MOVED,
                moveService.moveActiveEnrollment(autoLinked, batchA, inst, centreB, assignedAdmin));

        assertEquals(centreA, centreOf("student_fee_payment", bills.get(0)), "money was taken on it: stays");
        assertEquals(centreB, centreOf("student_fee_payment", bills.get(1)), "nothing paid: follows the learner");
        assertEquals(centreB, centreOf("student_fee_payment", bills.get(2)));
        assertEquals(centreA, centreOf("payment_log", payment));
        assertEquals(centreA, centreOf("invoice", receipt));
        // Amounts, statuses and dates were not touched by the move.
        assertEquals(moneyBefore, db.queryForList(
                "SELECT id, amount_expected, amount_paid, status, due_date FROM student_fee_payment WHERE user_plan_id = ? ORDER BY due_date", planAuto));
        // A new bill or payment for the plan is now filed under the new centre.
        assertEquals(centreB, stampService.centreForNewBills(planAuto));
        // A learner whose own plan belongs to a centre cannot be moved, and nothing of theirs changes.
        as(inst);
        assertThrows(vacademy.io.common.exceptions.VacademyException.class,
                () -> moveService.moveActiveEnrollment(addMember, batchA, inst, centreB, assignedAdmin));
        assertEquals(same(centreA, 3), billCentres(planAdd));
    }

    // ------------------------------------------------------------------ 6. the real enrolment services

    private final String realLearner = "l-real-" + run;
    private String realPlan;

    private UserDTO realUser() {
        UserDTO user = new UserDTO();
        user.setId(realLearner);
        user.setUsername(realLearner);
        user.setFullName("Real Path " + run);
        user.setEmail(realLearner + "@example.test");
        user.setRoles(new ArrayList<>(List.of("STUDENT")));
        return user;
    }

    /**
     * The sequence an admin runs: add the learner to a centre's batch (add-member), then put
     * the same learner on a fee plan of that batch through the batch's ordinary invite, which
     * belongs to no centre. Both through the real services; only the auth-service calls are
     * replaced.
     */
    @Test
    @Order(50)
    void aLearnerAddedToACentreAndThenPutOnAFeePlanGetsBillsOfThatCentre() {
        when(authService.createUserFromAuthService(any(), any(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenAnswer(call -> call.getArgument(0));
        org.mockito.Mockito.doAnswer(call -> call.getArgument(0)).when(registrationManager)
                .createUserFromAuthService(any(), any(), org.mockito.ArgumentMatchers.anyBoolean());

        // 1. add-member into centre A's batch
        vacademy.io.admin_core_service.features.learner.dto.SubOrgEnrollRequestDTO add =
                new vacademy.io.admin_core_service.features.learner.dto.SubOrgEnrollRequestDTO();
        add.setUser(realUser());
        add.setPackageSessionIds(List.of(batchA));
        add.setSubOrgId(centreA);
        add.setInstituteId(inst);
        add.setCommaSeparatedOrgRoles("LEARNER");
        as(inst);
        subOrgLearnerService.enrollLearnerToSubOrg(add, assignedAdmin);

        List<Map<String, Object>> rows = db.queryForList("SELECT status, sub_org_id, user_plan_id FROM "
                + "student_session_institute_group_mapping WHERE user_id = ? AND package_session_id = ?", realLearner, batchA);
        assertEquals(1, rows.size());
        assertEquals("ACTIVE", rows.get(0).get("status"));
        assertEquals(centreA, rows.get(0).get("sub_org_id"));
        Object firstPlan = rows.get(0).get("user_plan_id");

        // 2. school enrol on the same batch with the fee plan, through the invite with no centre
        vacademy.io.admin_core_service.features.admission.dto.SchoolEnrollRequestDTO enrol =
                new vacademy.io.admin_core_service.features.admission.dto.SchoolEnrollRequestDTO();
        enrol.setUser(realUser());
        enrol.setInstituteId(inst);
        enrol.setPackageSessionId(batchA);
        enrol.setCpoId(cpo);
        enrol.setPaymentOptionId(paymentOption);
        enrol.setEnrollInviteId(inviteHo);
        enrol.setSchoolPayment(null);
        as(inst);
        var response = schoolEnrollService.enrollStudent(enrol);
        realPlan = response.getUserPlanId();
        assertEquals(3, response.getStudentFeePaymentIds().size());

        // What the two services left behind: still one enrolment row, still on its first plan,
        // and a second plan that no enrolment row points at. This is why the plan alone names no centre.
        rows = db.queryForList("SELECT status, sub_org_id, user_plan_id FROM "
                + "student_session_institute_group_mapping WHERE user_id = ? AND package_session_id = ?", realLearner, batchA);
        assertEquals(1, rows.size());
        assertEquals(centreA, rows.get(0).get("sub_org_id"));
        assertEquals(firstPlan, rows.get(0).get("user_plan_id"), "the row keeps the plan it was created with");
        assertFalse(realPlan.equals(firstPlan));
        assertNull(db.queryForObject("SELECT sub_org_id FROM user_plan WHERE id = ?", String.class, realPlan));
        assertNull(db.queryForObject("SELECT sub_org_id FROM enroll_invite WHERE id = ?", String.class, inviteHo));

        assertEquals(centreA, resolver.centreOfPlan(realPlan));
        assertEquals(same(centreA, 3), billCentres(realPlan));

        Set<String> inA = feeTracking.searchFeePayments(inst, search(centreA)).getContent().stream()
                .map(StudentFeePaymentRowDTO::getStudentId).collect(Collectors.toSet());
        assertTrue(inA.contains(realLearner));
        assertFalse(feeTracking.searchFeePayments(inst, search("NONE")).getContent().stream()
                .anyMatch(r -> realLearner.equals(r.getStudentId())));
        JsonNode row = rowOf(json(feeTracking.searchFeePayments(inst, search())), realLearner);
        assertEquals(centreA, row.path("sub_org_id").asText());
        assertEquals("Centre A " + run, row.path("sub_org_name").asText());
    }

    private JsonNode rowOf(JsonNode page, String studentId) {
        for (JsonNode row : page.path("content")) {
            if (studentId.equals(row.path("student_id").asText())) {
                return row;
            }
        }
        throw new AssertionError("no row for " + studentId);
    }

    @Test
    @Order(51)
    void billsOfSuchALearnerWrittenBeforeTheCentreWasRecordedAreBackfilledAndShownMeanwhile() {
        // An offline payment on the fee plan, then everything of this learner back to "no centre",
        // as rows written before the column existed.
        RecordOfflinePaymentRequestDTO request = new RecordOfflinePaymentRequestDTO();
        request.setAmount(1000d);
        request.setCurrency("INR");
        request.setGenerateInvoice(false);
        String payment = sideView.recordOfflinePaymentLog(realPlan, request, admin.getUserId());
        assertEquals(centreA, centreOf("payment_log", payment));
        db.update("UPDATE student_fee_payment SET sub_org_id = NULL WHERE user_plan_id = ?", realPlan);
        db.update("UPDATE payment_log SET sub_org_id = NULL WHERE id = ?", payment);

        // Not stamped yet: the centre filter cannot find them, but the row already shows the centre.
        assertFalse(feeTracking.searchFeePayments(inst, search(centreA)).getContent().stream()
                .anyMatch(r -> realLearner.equals(r.getStudentId())));
        JsonNode before = rowOf(json(feeTracking.searchFeePayments(inst, search("NONE"))), realLearner);
        assertEquals(centreA, before.path("sub_org_id").asText());
        assertEquals("Centre A " + run, before.path("sub_org_name").asText());

        CentreBackfillRequestDTO dry = new CentreBackfillRequestDTO();
        dry.setInstituteId(inst);
        dry.setPauseMs(0);
        CentreBackfillResultDTO dryResult = backfill.run(dry);
        assertEquals(3, dryResult.getBills().getSet());
        assertEquals(1, dryResult.getPayments().getSet());
        CentreBackfillRequestDTO real = new CentreBackfillRequestDTO();
        real.setInstituteId(inst);
        real.setDryRun(false);
        real.setPauseMs(0);
        CentreBackfillResultDTO result = backfill.run(real);
        assertTrue(result.isDone());
        assertEquals(3, result.getBills().getSet());
        assertEquals(1, result.getPayments().getSet());

        assertEquals(same(centreA, 3), billCentres(realPlan));
        assertEquals(centreA, centreOf("payment_log", payment));
        assertTrue(feeTracking.searchFeePayments(inst, search(centreA)).getContent().stream()
                .anyMatch(r -> realLearner.equals(r.getStudentId())));
        assertFalse(feeTracking.searchFeePayments(inst, search("NONE")).getContent().stream()
                .anyMatch(r -> realLearner.equals(r.getStudentId())));

        // Payment rows carry the centre at the top level and inside payment_log; invoices on their row.
        JsonNode payments = json(paymentLogService.getPaymentLogsForInstitute(payments(inst, centreA), 0, 100));
        JsonNode mine = null;
        for (JsonNode p : payments.path("content")) {
            if (payment.equals(p.path("payment_log").path("id").asText())) {
                mine = p;
            }
        }
        assertNotNull(mine);
        assertEquals(centreA, mine.path("sub_org_id").asText());
        assertEquals("Centre A " + run, mine.path("sub_org_name").asText());
        assertEquals(centreA, mine.path("payment_log").path("sub_org_id").asText());
        assertEquals("Centre A " + run, mine.path("payment_log").path("sub_org_name").asText());
        JsonNode invoices = json(inRequestSession(() -> invoiceService.getInvoicesByInstituteId(inst, null, null, null, null, 0, 100, List.of(centreA))));
        assertTrue(invoices.path("content").size() > 0);
        for (JsonNode invoice : invoices.path("content")) {
            assertEquals(centreA, invoice.path("sub_org_id").asText());
            assertEquals("Centre A " + run, invoice.path("sub_org_name").asText());
        }
    }
}
