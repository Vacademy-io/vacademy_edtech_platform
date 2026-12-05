package vacademy.io.admin_core_service.features.fee_control;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.admin_core_service.AdminCoreServiceApplication;
import vacademy.io.admin_core_service.features.auth_service.service.AsyncEnrollmentEmailService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.fee_control.controller.FeeDayCloseController;
import vacademy.io.admin_core_service.features.fee_control.controller.FeePeriodLockController;
import vacademy.io.admin_core_service.features.fee_control.dto.CloseDayRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayCloseDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayCloseListDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayPreviewDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.ModeTotalDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.PeriodLockStateDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.ReleasePeriodLockRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.ReopenDayRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.SetPeriodLockRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.repository.FeeDayQuery;
import vacademy.io.admin_core_service.features.fee_management.controller.CpoSideViewController;
import vacademy.io.admin_core_service.features.fee_management.controller.FeeTrackingAdminController;
import vacademy.io.admin_core_service.features.fee_management.dto.RecordOfflinePaymentRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.SelectiveAllocationRequest;
import vacademy.io.admin_core_service.features.fee_management.service.StudentFeePaymentGenerationService;
import vacademy.io.admin_core_service.features.institute.dto.settings.GenericSettingRequest;
import vacademy.io.admin_core_service.features.institute.manager.InstituteSettingManager;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingAccessGuard;
import vacademy.io.admin_core_service.features.invoice.controller.InvoiceController;
import vacademy.io.admin_core_service.features.invoice.dto.AdminCreateInvoiceRequestDTO;
import vacademy.io.admin_core_service.features.invoice.dto.AdminInvoiceLineItemRequestDTO;
import vacademy.io.admin_core_service.features.invoice.dto.ManualInvoicePaymentRequestDTO;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.learner.dto.SubOrgEnrollRequestDTO;
import vacademy.io.admin_core_service.features.learner.service.SubOrgLearnerService;
import vacademy.io.admin_core_service.features.learner_management.dto.AssignmentItemDTO;
import vacademy.io.admin_core_service.features.learner_management.dto.BulkAssignOptionsDTO;
import vacademy.io.admin_core_service.features.learner_management.dto.BulkAssignRequestDTO;
import vacademy.io.admin_core_service.features.learner_management.dto.BulkAssignResponseDTO;
import vacademy.io.admin_core_service.features.learner_management.dto.BulkAssignResultItemDTO;
import vacademy.io.admin_core_service.features.learner_management.dto.NewUserDTO;
import vacademy.io.admin_core_service.features.learner_management.service.BulkAssignmentService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification_service.service.PaymentNotificatonService;
import vacademy.io.admin_core_service.features.offline_payment.dto.OfflinePaymentDetailsDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.ManualRenewalRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.service.AdminManualRenewalService;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentDeletionService;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentVoidService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.media.dto.FileDetailsDTO;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Database-backed proof of the fee controls: the period lock, the payment-date limits and the
 * day close, on the real Spring context and a local Postgres whose schema came from the real
 * Flyway chain. Payments are recorded through every route that records one by hand, then voided
 * and deleted, first with nothing configured, then under each rule.
 *
 * <p>Same harness, database preparation and launch command as ClassBoardDatabaseProofIT /
 * BillingProfilesDatabaseProofIT: skipped unless {@code COMMERCE_IT_PG_URL} names a database on
 * this machine; nothing leaves the machine. The tests run in order and build on each other.
 * Run with {@code -Duser.timezone=UTC}, the zone the service runs in.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(FeeControlsDatabaseProofIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = FeeControlsDatabaseProofIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FeeControlsDatabaseProofIT {

    private static final String COMMERCE_PROOF = "vacademy.io.admin_core_service.features.commerce.CommerceM1DatabaseProofIT";
    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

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
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("FeeControlsDatabaseProofIT")) continue;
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
    @Autowired private StudentFeePaymentGenerationService billGeneration;
    @Autowired private InvoiceService invoiceService;
    @Autowired private InvoiceController invoiceController;
    @Autowired private InstituteSettingManager instituteSettingManager;
    @Autowired private InstituteSettingAccessGuard settingAccessGuard;
    @Autowired private CpoSideViewController sideView;
    @Autowired private FeeTrackingAdminController feeController;
    @Autowired private SubOrgLearnerService subOrgLearnerService;
    @Autowired private BulkAssignmentService bulkAssignmentService;
    @Autowired private AdminManualRenewalService renewalService;
    @Autowired private PaymentVoidService voidService;
    @Autowired private PaymentDeletionService deletionService;
    @Autowired private FeePeriodLockController periodLock;
    @Autowired private FeeDayCloseController dayClose;

    @MockBean private AuthService authService;
    @MockBean private WorkflowTriggerService workflowTriggerService;
    @MockBean private PaymentNotificatonService paymentNotificatonService;
    @MockBean private DynamicNotificationService dynamicNotificationService;
    @MockBean private AsyncEnrollmentEmailService asyncEnrollmentEmailService;
    @MockBean private MediaService mediaService;
    @MockBean private InstituteRoleUserClient instituteRoleUserClient;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String inst = id();
    private final String centreA = id();
    private final String centreB = id();
    private final String otherInst = id();
    private final String batchA = id();
    private final String batchB = id();
    private final String batchHo = id();
    private final String otherBatch = id();
    private String cpo, otherCpo, paymentOption, otherPaymentOption, inviteHo, otherInvite;

    private final CustomUserDetails admin = principal("admin-" + run, false, "ADMIN");
    private final CustomUserDetails otherAdmin = principal("other-admin-" + run, false, "ADMIN");
    private final CustomUserDetails centreStaff = principal("centre-a-staff-" + run, false, "CENTRE MANAGER");
    private final CustomUserDetails rootLearner = principal("root-learner-" + run, true, "STUDENT");

    /** learner -> plan */
    private final Map<String, String> planOf = new ConcurrentHashMap<>();
    private int fresh;

    private final LocalDate today = LocalDate.now(ZONE);
    /** The day that gets closed for centre A. */
    private final LocalDate closedDay = today.minusDays(2);
    private String closeOfA;

    private static String id() {
        return UUID.randomUUID().toString();
    }

    private static CustomUserDetails principal(String userId, boolean root, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Proof User");
        dto.setRootUser(root);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    /** A new request for this institute: whatever an earlier call remembered for its request is gone. */
    private static void as(String instituteId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", instituteId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static void asWithJsonBody(String instituteId, String json) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", instituteId);
        request.setContentType("application/json");
        request.setContent(json.getBytes(StandardCharsets.UTF_8));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterAll
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ------------------------------------------------------------------ seed

    private String a(int n) { return "l-a" + n + "-" + run; }
    private String b(int n) { return "l-b" + n + "-" + run; }
    private String h(int n) { return "l-h" + n + "-" + run; }
    private String o(int n) { return "l-o" + n + "-" + run; }

    @BeforeAll
    void seed() throws Exception {
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO client_secret_key (client_name, secret_key) VALUES ('admin_core_service', 'local-only') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO institutes (id, name, address_line, city) VALUES (?, ?, '1 Main Road', 'Delhi')", inst, "Proof Institute " + run);
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", centreA, "Centre A " + run);
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", centreB, "Centre B " + run);
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", otherInst, "Other Institute " + run);
        for (String centre : List.of(centreA, centreB)) {
            db.update("INSERT INTO institute_suborg (id, institute_id, suborg_id, name, status) VALUES (?, ?, ?, 'Centre', 'ACTIVE')",
                    id(), inst, centre);
        }
        batches(inst, batchA, batchB, batchHo);
        batches(otherInst, otherBatch);

        cpo = feePlan(inst);
        otherCpo = feePlan(otherInst);
        paymentOption = paymentOption(cpo);
        otherPaymentOption = paymentOption(otherCpo);
        inviteHo = invite(inst, null, "DEFAULT", paymentOption, cpo, batchA, batchB, batchHo);
        otherInvite = invite(otherInst, null, "DEFAULT", otherPaymentOption, otherCpo, otherBatch);
        // Centre A's seat invite with its free plan, as the partner flow has it.
        String freeOption = id();
        db.update("INSERT INTO payment_option (id, name, status, type) VALUES (?, 'Free seat', 'ACTIVE', 'FREE')", freeOption);
        invite(inst, centreA, "SUB_ORG", freeOption, null, batchA);

        // Centre A's staff member: a custom role with a centre assignment, not an institute admin.
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                        + "user_type, access_type, access_id, linkage_type, suborg_id) "
                        + "VALUES (?, ?, ?, 'Centre staff', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                id(), centreStaff.getUserId(), batchA, batchA, centreA);

        for (int n = 1; n <= 8; n++) learner(a(n), inst, batchA, inviteHo, paymentOption, cpo, centreA);
        for (int n = 1; n <= 4; n++) learner(b(n), inst, batchB, inviteHo, paymentOption, cpo, centreB);
        for (int n = 1; n <= 6; n++) learner(h(n), inst, batchHo, inviteHo, paymentOption, cpo, null);
        for (int n = 1; n <= 3; n++) learner(o(n), otherInst, otherBatch, otherInvite, otherPaymentOption, otherCpo, null);

        // The two statements of the day query, for the query-plan check that follows this proof.
        String out = System.getenv("FEE_CONTROL_SQL_OUT");
        if (out != null && !out.isBlank()) {
            Files.writeString(Path.of(out), "-- centres\n" + FeeDayQuery.sql(false) + "\n\n-- institute itself\n"
                    + FeeDayQuery.sql(true) + "\n");
        }
    }

    @BeforeEach
    void outsideServices() throws Exception {
        when(authService.getUsersFromAuthServiceByUserIds(anyList())).thenAnswer(call -> {
            List<String> ids = call.getArgument(0);
            List<UserDTO> users = new ArrayList<>();
            for (String userId : ids) {
                users.add(user(userId));
            }
            return users;
        });
        when(authService.createUserFromAuthService(any(), any(), anyBoolean())).thenAnswer(call -> call.getArgument(0));
        when(authService.createUserFromAuthServiceForLearnerEnrollment(any(), any(), anyBoolean(), any()))
                .thenAnswer(call -> {
                    UserDTO asked = call.getArgument(0);
                    return user(asked.getUsername());
                });
        when(mediaService.uploadFileV2(any())).thenAnswer(call -> {
            MultipartFile file = call.getArgument(0);
            FileDetailsDTO stored = new FileDetailsDTO();
            stored.setId("file-" + UUID.randomUUID());
            return stored;
        });
        // The institute admin's role, as the role service would answer it.
        when(instituteRoleUserClient.findRolesOfUser(anyString(), anyString())).thenReturn(Optional.of(Set.of("ADMIN")));
    }

    private static UserDTO user(String userId) {
        UserDTO user = new UserDTO();
        user.setId(userId);
        user.setUsername(userId);
        user.setFullName("Learner " + userId);
        user.setEmail(userId + "@example.test");
        user.setRoles(new ArrayList<>(List.of("STUDENT")));
        return user;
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

    /** A fee plan of one fee head, 3000 in three instalments of 1000. */
    private String feePlan(String institute) {
        String cpoId = id();
        String feeType = id();
        String value = id();
        db.update("INSERT INTO complex_payment_option (id, name, institute_id, status) VALUES (?, 'Tuition', ?, 'ACTIVE')", cpoId, institute);
        db.update("INSERT INTO fee_type (id, name, code, cpo_id, status) VALUES (?, 'Tuition', 'TUITION', ?, 'ACTIVE')", feeType, cpoId);
        db.update("INSERT INTO assigned_fee_value (id, fee_type_id, amount, no_of_installments, has_installment, status) "
                + "VALUES (?, ?, 3000, 3, true, 'ACTIVE')", value, feeType);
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
        db.update("INSERT INTO payment_plan (id, name, status, validity_in_days, actual_price, elevated_price, currency, "
                + "payment_option_id) VALUES (?, 'Fee plan', 'ACTIVE', 365, 3000, 3000, 'INR', ?)", id(), option);
        return option;
    }

    private String invite(String institute, String centre, String tag, String option, String cpoId, String... batchIds) {
        String invite = id();
        db.update("INSERT INTO enroll_invite (id, name, institute_id, status, currency, tag, sub_org_id) "
                + "VALUES (?, 'Admission', ?, 'ACTIVE', 'INR', ?, ?)", invite, institute, tag, centre);
        for (String batch : batchIds) {
            db.update("INSERT INTO package_session_learner_invitation_to_payment_option (id, enroll_invite_id, package_session_id, "
                    + "payment_option_id, status, cpo_id) VALUES (?, ?, ?, ?, 'ACTIVE', ?)", id(), invite, batch, option, cpoId);
        }
        return invite;
    }

    /** A learner on the fee plan in a batch (and centre), with the three bills the real generator writes. */
    private void learner(String userId, String institute, String batch, String invite, String option, String cpoId,
            String centre) {
        String plan = id();
        db.update("INSERT INTO user_plan (id, user_id, status, enroll_invite_id, payment_option_id, source, sub_org_id, quantity) "
                        + "VALUES (?, ?, 'ACTIVE', ?, ?, ?, ?, 1)",
                plan, userId, invite, option, centre == null ? "USER" : "SUB_ORG", centre);
        db.update("INSERT INTO student (id, user_id, username, full_name, email) VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING",
                id(), userId, userId, "Learner " + userId, userId + "@example.test");
        db.update("INSERT INTO student_session_institute_group_mapping (id, user_id, package_session_id, institute_id, status, "
                        + "type, enrolled_date, user_plan_id, sub_org_id, comma_separated_org_roles) "
                        + "VALUES (?, ?, ?, ?, 'ACTIVE', 'PACKAGE_SESSION', now(), ?, ?, ?)",
                id(), userId, batch, institute, plan, centre, centre == null ? null : "LEARNER");
        billGeneration.generateFeeBills(plan, cpoId, userId, institute);
        planOf.put(userId, plan);
    }

    // ------------------------------------------------------------------ the routes that record a payment

    private static Date date(LocalDate day) {
        return java.sql.Date.valueOf(day);
    }

    private static OfflinePaymentDetailsDTO details(String mode, LocalDate day) {
        return OfflinePaymentDetailsDTO.builder().mode(mode).paymentDate(day).build();
    }

    private String openBill(String learner) {
        return db.queryForObject("SELECT id FROM student_fee_payment WHERE user_plan_id = ? AND status <> 'PAID' "
                + "ORDER BY due_date LIMIT 1", String.class, planOf.get(learner));
    }

    private Map<String, Object> lastPayment(String learner) {
        return db.queryForMap("SELECT id, date, payment_status, vendor, payment_mode, payment_reference, "
                + "recorded_by_user_id, sub_org_id, payment_amount FROM payment_log WHERE user_id = ? "
                + "ORDER BY created_at DESC, id DESC LIMIT 1", learner);
    }

    private int payments(String learner) {
        return db.queryForObject("SELECT COUNT(*) FROM payment_log WHERE user_id = ?", Integer.class, learner);
    }

    private static LocalDate dayOf(Map<String, Object> payment) {
        return ((java.sql.Date) payment.get("date")).toLocalDate();
    }

    /** Route 1: an offline payment on a learner's plan, from the plan's side view. */
    private void sideViewPayment(String institute, String learner, double amount, LocalDate day, String mode,
            CustomUserDetails by) {
        RecordOfflinePaymentRequestDTO request = new RecordOfflinePaymentRequestDTO();
        request.setAmount(amount);
        request.setCurrency("INR");
        request.setPaymentDate(day == null ? null : date(day));
        if (mode != null) {
            request.setPaymentDetails(OfflinePaymentDetailsDTO.builder().mode(mode).build());
        }
        as(institute);
        sideView.recordOfflinePayment(planOf.get(learner), request, by);
    }

    /** Route 2: a payment allocated across a learner's dues; {@code jsonBody} is the optional request body. */
    private void allocate(String institute, String learner, String amount, String jsonBody) {
        if (jsonBody == null) {
            as(institute);
        } else {
            asWithJsonBody(institute, jsonBody);
        }
        assertEquals(HttpStatus.NO_CONTENT,
                feeController.allocatePaymentForUser(learner, new BigDecimal(amount), institute, "ALL_DUES", admin).getStatusCode());
    }

    /** Route 3: a payment against chosen instalments. */
    private void allocateSelected(String institute, String learner, String amount, LocalDate day, String mode) {
        SelectiveAllocationRequest request = new SelectiveAllocationRequest();
        request.setInstituteId(institute);
        request.setStudentFeePaymentIds(List.of(openBill(learner)));
        request.setAmount(new BigDecimal(amount));
        request.setPaymentDetails(details(mode, day));
        as(institute);
        assertTrue(feeController.allocatePaymentForSelectedInstallments(learner, request, admin).getStatusCode().is2xxSuccessful());
    }

    /** Route 4: a learner added to centre A with an offline payment. Returns the learner. */
    private String addMember(LocalDate day) {
        String learner = "l-add" + (++fresh) + "-" + run;
        SubOrgEnrollRequestDTO add = new SubOrgEnrollRequestDTO();
        add.setUser(user(learner));
        add.setPackageSessionIds(List.of(batchA));
        add.setSubOrgId(centreA);
        add.setInstituteId(inst);
        add.setCommaSeparatedOrgRoles("LEARNER");
        add.setPaymentMode("OFFLINE");
        add.setOfflinePaymentAmount(250.0);
        add.setOfflinePaymentCurrency("INR");
        add.setOfflinePaymentDate(date(day));
        as(inst);
        try {
            subOrgLearnerService.enrollLearnerToSubOrg(add, admin);
        } catch (RuntimeException e) {
            throw new RefusedFor(learner, e);
        }
        return learner;
    }

    /** Carries the learner an add-member call was for, so a refusal can be checked to have left nothing. */
    private static final class RefusedFor extends RuntimeException {
        private final String learner;

        RefusedFor(String learner, RuntimeException cause) {
            super(cause.getMessage(), cause);
            this.learner = learner;
        }
    }

    /**
     * Route 5: new learners assigned to the institute's own batch on the fee plan, each with an
     * offline payment dated by its own row. Returns the result rows in the order given.
     */
    private List<BulkAssignResultItemDTO> bulkAssign(LocalDate... days) {
        List<NewUserDTO> users = new ArrayList<>();
        for (LocalDate day : days) {
            String learner = "l-bulk" + (++fresh) + "-" + run;
            users.add(NewUserDTO.builder().username(learner).email(learner + "@example.test")
                    .fullName("Learner " + learner).paymentDate(day.toString()).build());
        }
        AssignmentItemDTO assignment = new AssignmentItemDTO();
        assignment.setPackageSessionId(batchHo);
        assignment.setEnrollInviteId(inviteHo);
        assignment.setCpoPaymentMode("OFFLINE");
        assignment.setCpoPaymentAmount(300.0);
        BulkAssignRequestDTO request = BulkAssignRequestDTO.builder()
                .instituteId(inst)
                .newUsers(users)
                .assignments(List.of(assignment))
                .options(BulkAssignOptionsDTO.builder().build())
                .build();
        as(inst);
        BulkAssignResponseDTO response = bulkAssignmentService.bulkAssign(request, admin.getUserId());
        List<BulkAssignResultItemDTO> rows = new ArrayList<>();
        for (NewUserDTO user : users) {
            rows.add(response.getResults().stream().filter(r -> user.getUsername().equals(r.getUserId()))
                    .findFirst().orElseThrow());
        }
        return rows;
    }

    /** Route 6: an invoice raised for the learner and marked paid by hand. Returns the invoice. */
    private String invoicePaid(String learner, LocalDate day) {
        String invoice = raiseInvoice(learner);
        ManualInvoicePaymentRequestDTO pay = new ManualInvoicePaymentRequestDTO();
        pay.setPaymentDetails(details("CASH", day));
        as(inst);
        try {
            invoiceController.markInvoicePaidManually(invoice, pay, admin);
        } finally {
            lastInvoice = invoice;
        }
        return invoice;
    }

    /** An invoice raised for the learner through the real admin-invoice service, waiting to be paid. */
    private String raiseInvoice(String learner) {
        AdminInvoiceLineItemRequestDTO line = new AdminInvoiceLineItemRequestDTO();
        line.setDescription("Uniform");
        line.setQuantity(1);
        line.setUnitPrice(new BigDecimal("500"));
        AdminCreateInvoiceRequestDTO create = new AdminCreateInvoiceRequestDTO();
        create.setInstituteId(inst);
        create.setUserIds(List.of(learner));
        create.setLineItems(List.of(line));
        create.setCurrency("INR");
        create.setDueDate(LocalDateTime.now().plusDays(7));
        as(inst);
        return invoiceService.createAdminInvoices(create, admin.getUserId(), false).get(0).getInvoiceId();
    }

    private String lastInvoice;

    /** Route 7: a renewal the learner paid for offline. */
    private void renew(String learner, LocalDate day) {
        ManualRenewalRequestDTO request = new ManualRenewalRequestDTO();
        request.setAmount(200.0);
        request.setCurrency("INR");
        request.setPaymentDate(date(day));
        request.setNewEndDate(date(today.plusDays(400)));
        request.setRemarks("paid at the desk");
        as(inst);
        renewalService.renew(planOf.get(learner), inst, request, admin);
    }

    private void voidPayment(String paymentId) {
        as(inst);
        voidService.voidPayment(paymentId, inst, "entered twice", admin.getUserId());
    }

    private void deletePayment(String paymentId) {
        as(inst);
        deletionService.deletePayment(paymentId, inst, admin.getUserId());
    }

    private void feeControlSetting(Map<String, Object> values) {
        as(inst);
        instituteSettingManager.saveGenericSetting(admin, inst, "FEE_CONTROL_SETTING",
                new GenericSettingRequest("Fee controls", values));
    }

    private void centreSetting(Map<String, Object> values) {
        as(inst);
        instituteSettingManager.saveGenericSetting(admin, inst, "CENTRE_SETTING", new GenericSettingRequest("Centres", values));
    }

    private static VacademyException refused(org.junit.jupiter.api.function.Executable call) {
        VacademyException e = assertThrows(VacademyException.class, call);
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus(), e.getMessage());
        return e;
    }

    // ------------------------------------------------------------------ 1. nothing configured

    @Test
    @Order(1)
    void withNothingSetEveryRouteRecordsVoidsAndDeletesAsBefore() {
        // Deleting a payment is an institute's own switch, unrelated to the rules proved here.
        as(inst);
        instituteSettingManager.saveGenericSetting(admin, inst, "ADMIN_DISPLAY_SETTINGS",
                new GenericSettingRequest("Admin display", Map.of("learnerManagement", Map.of("allowDeletePayments", true))));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM fee_period_lock WHERE institute_id = ?", Integer.class, inst));
        assertFalse(db.queryForObject("SELECT COALESCE(setting_json, '') FROM institutes WHERE id = ?", String.class, inst)
                .contains("FEE_CONTROL_SETTING"));

        LocalDate longAgo = today.minusDays(400);
        LocalDate ahead = today.plusDays(1);

        // 1. the side view: a date long ago, a date ahead, and no date at all
        sideViewPayment(inst, a(1), 100, longAgo, "CASH", admin);
        Map<String, Object> first = lastPayment(a(1));
        assertEquals(longAgo, dayOf(first));
        assertEquals("PAID", first.get("payment_status"));
        assertEquals(centreA, first.get("sub_org_id"));
        assertEquals(admin.getUserId(), first.get("recorded_by_user_id"));
        sideViewPayment(inst, a(1), 100, ahead, null, admin);
        assertEquals(ahead, dayOf(lastPayment(a(1))));
        sideViewPayment(inst, a(1), 100, null, null, admin);
        assertEquals(today, dayOf(lastPayment(a(1))));

        // 2. allocate with no body: today's date, no mode, as before; the collector is now stored
        allocate(inst, h(1), "500", null);
        Map<String, Object> allocated = lastPayment(h(1));
        assertEquals(today, dayOf(allocated));
        assertEquals("OFFLINE", allocated.get("vendor"));
        assertNull(allocated.get("payment_mode"));
        assertNull(allocated.get("payment_reference"));
        assertEquals(admin.getUserId(), allocated.get("recorded_by_user_id"));
        // an empty JSON body, and one that names something else, change nothing
        allocate(inst, h(1), "100", "{}");
        assertNull(lastPayment(h(1)).get("payment_mode"));
        allocate(inst, h(1), "100", "{\"remarks\":\"desk\"}");
        assertNull(lastPayment(h(1)).get("payment_mode"));
        // with payment details: the mode, the reference and the date are stored
        allocate(inst, h(1), "100", "{\"payment_details\":{\"mode\":\"UPI\",\"reference\":\"UTR-" + run
                + "\",\"payment_date\":\"" + longAgo + "\"}}");
        Map<String, Object> withDetails = lastPayment(h(1));
        assertEquals("UPI", withDetails.get("payment_mode"));
        assertEquals("UTR-" + run, withDetails.get("payment_reference"));
        assertEquals(longAgo, dayOf(withDetails));
        // a mode the institute does not have is refused before anything is written
        int before = payments(h(1));
        asWithJsonBody(inst, "{\"payment_details\":{\"mode\":\"BARTER\"}}");
        assertThrows(VacademyException.class,
                () -> feeController.allocatePaymentForUser(h(1), new BigDecimal("100"), inst, "ALL_DUES", admin));
        assertEquals(before, payments(h(1)));

        // 3. allocate-selected
        allocateSelected(inst, b(1), "100", longAgo, "CASH");
        assertEquals(longAgo, dayOf(lastPayment(b(1))));
        assertEquals(centreB, lastPayment(b(1)).get("sub_org_id"));

        // 4. add-member with an offline payment
        String added = addMember(longAgo);
        assertEquals(longAgo, dayOf(lastPayment(added)));
        assertEquals(centreA, lastPayment(added).get("sub_org_id"));

        // 5. bulk assign, each row with its own payment date
        List<BulkAssignResultItemDTO> rows = bulkAssign(longAgo, ahead);
        for (BulkAssignResultItemDTO row : rows) {
            assertEquals("SUCCESS", row.getStatus(), row.getMessage());
        }
        assertEquals(longAgo, dayOf(lastPayment(rows.get(0).getUserId())));
        assertEquals(ahead, dayOf(lastPayment(rows.get(1).getUserId())));

        // 6. an invoice marked paid by hand
        invoicePaid(a(2), longAgo);
        assertEquals("PAID", db.queryForObject("SELECT status FROM invoice WHERE id = ?", String.class, lastInvoice));
        assertEquals(longAgo, dayOf(lastPayment(a(2))));

        // 7. a manual renewal
        renew(a(3), longAgo);
        assertEquals(longAgo, dayOf(lastPayment(a(3))));

        // void, then delete, a payment dated long ago; and delete one that is still paid
        String paymentId = (String) first.get("id");
        voidPayment(paymentId);
        assertEquals("VOIDED", db.queryForObject("SELECT payment_status FROM payment_log WHERE id = ?", String.class, paymentId));
        deletePayment(paymentId);
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM payment_log WHERE id = ?", Integer.class, paymentId));
        String stillPaid = (String) lastPayment(a(3)).get("id");
        deletePayment(stillPaid);
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM payment_log WHERE id = ?", Integer.class, stillPaid));

        // No lock to read, and day close answers that it is not enabled.
        as(inst);
        PeriodLockStateDTO state = periodLock.get(inst, admin).getBody();
        assertNull(state.getLockedThrough());
        assertNull(state.getCurrent());
        assertTrue(state.getHistory().isEmpty());
        as(inst);
        assertEquals("Day close is not enabled for this institute.",
                refused(() -> dayClose.preview(inst, centreA, today, admin)).getMessage());
        as(inst);
        assertEquals("Day close is not enabled for this institute.",
                refused(() -> dayClose.list(inst, null, null, null, admin)).getMessage());
        as(inst);
        CloseDayRequestDTO close = CloseDayRequestDTO.builder().instituteId(inst).subOrgId(centreA).businessDate(today).build();
        assertEquals("Day close is not enabled for this institute.", refused(() -> dayClose.close(close, admin)).getMessage());
    }

    // ------------------------------------------------------------------ 2. who may set the lock and the setting

    @Test
    @Order(2)
    void onlyAnInstituteAdminSetsAndReleasesTheLockAndSavesTheSetting() {
        SetPeriodLockRequestDTO lock = new SetPeriodLockRequestDTO(inst, today.minusDays(20), "October books");
        as(inst);
        assertThrows(ForbiddenException.class, () -> periodLock.set(lock, centreStaff));
        as(inst);
        assertThrows(ForbiddenException.class, () -> periodLock.get(inst, centreStaff));
        // The root flag grants nothing.
        as(inst);
        assertThrows(ForbiddenException.class, () -> periodLock.set(lock, rootLearner));
        as(inst);
        assertThrows(ForbiddenException.class, () -> periodLock.release(new ReleasePeriodLockRequestDTO(inst), rootLearner));
        // An admin of another institute, on that institute's own session.
        as(otherInst);
        assertThrows(ForbiddenException.class, () -> periodLock.set(lock, otherAdmin));
        as(otherInst);
        assertThrows(ForbiddenException.class, () -> periodLock.get(inst, otherAdmin));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM fee_period_lock WHERE institute_id = ?", Integer.class, inst));

        // The setting itself: an institute admin only.
        as(inst);
        assertThrows(ForbiddenException.class, () -> settingAccessGuard.requireCanWrite(centreStaff, inst, "FEE_CONTROL_SETTING"));
        as(inst);
        assertThrows(ForbiddenException.class, () -> settingAccessGuard.requireCanWrite(rootLearner, inst, "FEE_CONTROL_SETTING"));
        as(inst);
        settingAccessGuard.requireCanWrite(admin, inst, "FEE_CONTROL_SETTING");

        // Today is never locked, nor a day to come.
        as(inst);
        refused(() -> periodLock.set(new SetPeriodLockRequestDTO(inst, today, null), admin));
        as(inst);
        refused(() -> periodLock.set(new SetPeriodLockRequestDTO(inst, null, null), admin));

        as(inst);
        PeriodLockStateDTO set = periodLock.set(lock, admin).getBody();
        assertEquals(today.minusDays(20), set.getLockedThrough());
        assertEquals("October books", set.getCurrent().getNote());
        assertEquals(admin.getUserId(), set.getCurrent().getLockedByUserId());
        assertEquals(1, set.getHistory().size());

        // Forward only.
        as(inst);
        VacademyException back = refused(() -> periodLock.set(new SetPeriodLockRequestDTO(inst, today.minusDays(25), null), admin));
        assertTrue(back.getMessage().contains("can only move forward"), back.getMessage());
        as(inst);
        refused(() -> periodLock.set(new SetPeriodLockRequestDTO(inst, today.minusDays(20), null), admin));
        as(inst);
        PeriodLockStateDTO moved = periodLock.set(new SetPeriodLockRequestDTO(inst, today.minusDays(15), null), admin).getBody();
        assertEquals(today.minusDays(15), moved.getLockedThrough());
        assertEquals(2, moved.getHistory().size());
        assertTrue(moved.getHistory().get(0).isInForce());
        assertFalse(moved.getHistory().get(1).isInForce());

        // Set and release are written to the activity log.
        assertTrue(db.queryForObject("SELECT COUNT(*) FROM admin_activity_log WHERE entity_type = 'FEE_PERIOD_LOCK' "
                + "AND institute_id = ?", Integer.class, inst) >= 2);
    }

    // ------------------------------------------------------------------ 3. the lock

    @Test
    @Order(3)
    void aLockRefusesEveryRecordingRouteVoidAndDeleteInsideItAndAcceptsAnOpenDate() {
        LocalDate locked = today.minusDays(15);
        LocalDate open = today.minusDays(14);
        String message = "Payments dated on or before " + DAY.format(locked) + " are locked.";

        // 1. side view
        int before = payments(a(4));
        assertEquals(message, refused(() -> sideViewPayment(inst, a(4), 100, locked, null, admin)).getMessage());
        assertEquals(message, refused(() -> sideViewPayment(inst, a(4), 100, today.minusDays(300), null, admin)).getMessage());
        assertEquals(before, payments(a(4)));
        sideViewPayment(inst, a(4), 100, open, null, admin);
        assertEquals(before + 1, payments(a(4)));
        assertEquals(open, dayOf(lastPayment(a(4))));

        // 2. allocate
        before = payments(h(2));
        asWithJsonBody(inst, "{\"payment_details\":{\"mode\":\"CASH\",\"payment_date\":\"" + locked + "\"}}");
        assertEquals(message, refused(() -> feeController.allocatePaymentForUser(h(2), new BigDecimal("100"), inst,
                "ALL_DUES", admin)).getMessage());
        assertEquals(before, payments(h(2)));
        allocate(inst, h(2), "100", "{\"payment_details\":{\"mode\":\"CASH\",\"payment_date\":\"" + open + "\"}}");
        allocate(inst, h(2), "100", null); // today
        assertEquals(before + 2, payments(h(2)));

        // 3. allocate-selected
        before = payments(b(2));
        assertEquals(message, refused(() -> allocateSelected(inst, b(2), "100", locked, "CASH")).getMessage());
        assertEquals(before, payments(b(2)));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM student_fee_payment WHERE user_plan_id = ? "
                + "AND COALESCE(amount_paid, 0) > 0", Integer.class, planOf.get(b(2))), "no bill was touched");
        allocateSelected(inst, b(2), "100", open, "CASH");
        assertEquals(before + 1, payments(b(2)));

        // 4. add-member: refused before the learner is created
        RefusedFor notAdded = assertThrows(RefusedFor.class, () -> addMember(locked));
        assertEquals(message, notAdded.getMessage());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM student_session_institute_group_mapping WHERE user_id = ?",
                Integer.class, notAdded.learner));
        assertEquals(0, payments(notAdded.learner));
        String added = addMember(open);
        assertEquals(open, dayOf(lastPayment(added)));

        // 5. bulk assign: the locked row fails, the other row of the same request goes through
        List<BulkAssignResultItemDTO> rows = bulkAssign(locked, open);
        assertEquals("FAILED", rows.get(0).getStatus());
        assertEquals(message, rows.get(0).getMessage());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM student_session_institute_group_mapping WHERE user_id = ?",
                Integer.class, rows.get(0).getUserId()), "the refused row enrolled nobody");
        assertEquals(0, payments(rows.get(0).getUserId()));
        assertEquals("SUCCESS", rows.get(1).getStatus(), rows.get(1).getMessage());
        assertEquals(open, dayOf(lastPayment(rows.get(1).getUserId())));

        // 6. invoice marked paid
        before = payments(a(5));
        assertEquals(message, refused(() -> invoicePaid(a(5), locked)).getMessage());
        assertEquals(before, payments(a(5)));
        assertEquals("PENDING_PAYMENT", db.queryForObject("SELECT status FROM invoice WHERE id = ?", String.class, lastInvoice));
        invoicePaid(a(5), open);
        assertEquals("PAID", db.queryForObject("SELECT status FROM invoice WHERE id = ?", String.class, lastInvoice));

        // 7. manual renewal
        before = payments(a(6));
        Object endBefore = db.queryForObject("SELECT end_date FROM user_plan WHERE id = ?", Object.class, planOf.get(a(6)));
        assertEquals(message, refused(() -> renew(a(6), locked)).getMessage());
        assertEquals(before, payments(a(6)));
        assertEquals(endBefore, db.queryForObject("SELECT end_date FROM user_plan WHERE id = ?", Object.class, planOf.get(a(6))));
        renew(a(6), open);
        assertEquals(before + 1, payments(a(6)));

        // Void and delete: a payment recorded before the lock was set, dated inside it.
        String inside = (String) db.queryForMap("SELECT id FROM payment_log WHERE user_id = ? AND date = ?",
                h(1), date(today.minusDays(400))).get("id");
        assertEquals(message, refused(() -> voidPayment(inside)).getMessage());
        assertEquals(message, refused(() -> deletePayment(inside)).getMessage());
        assertEquals("PAID", db.queryForObject("SELECT payment_status FROM payment_log WHERE id = ?", String.class, inside));
        // One dated after the lock is voided and deleted as before.
        String outside = (String) lastPayment(a(4)).get("id");
        voidPayment(outside);
        deletePayment(outside);
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM payment_log WHERE id = ?", Integer.class, outside));

        // Another institute is not touched by this institute's lock.
        sideViewPayment(otherInst, o(1), 100, today.minusDays(300), null, otherAdmin);
        assertEquals(today.minusDays(300), dayOf(lastPayment(o(1))));

        // An institute admin is bound by the lock until it is released; then the date is open again.
        as(inst);
        assertThrows(ForbiddenException.class, () -> periodLock.release(new ReleasePeriodLockRequestDTO(inst), centreStaff));
        as(inst);
        PeriodLockStateDTO released = periodLock.release(new ReleasePeriodLockRequestDTO(inst), admin).getBody();
        assertNull(released.getLockedThrough());
        assertEquals(2, released.getHistory().size());
        assertEquals(admin.getUserId(), released.getHistory().get(0).getReleasedByUserId());
        sideViewPayment(inst, a(4), 100, locked, null, admin);
        assertEquals(locked, dayOf(lastPayment(a(4))));
        voidPayment(inside);
        as(inst);
        refused(() -> periodLock.release(new ReleasePeriodLockRequestDTO(inst), admin));
        // After a release an earlier date can be locked.
        as(inst);
        assertEquals(today.minusDays(60),
                periodLock.set(new SetPeriodLockRequestDTO(inst, today.minusDays(60), null), admin).getBody().getLockedThrough());
        as(inst);
        periodLock.release(new ReleasePeriodLockRequestDTO(inst), admin);
    }

    // ------------------------------------------------------------------ 4. date limits

    @Test
    @Order(4)
    void theBackdateLimitAndTheFutureDateRuleBindNewPaymentsOnly() {
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("maxBackdateDays", 3);
        limits.put("allowFutureDatedPayments", false);
        feeControlSetting(limits);

        int before = payments(a(7));
        assertEquals("A payment can be dated at most 3 days back (earliest " + DAY.format(today.minusDays(3)) + ").",
                refused(() -> sideViewPayment(inst, a(7), 100, today.minusDays(4), null, admin)).getMessage());
        assertEquals("A payment cannot be dated after today (" + DAY.format(today) + ").",
                refused(() -> sideViewPayment(inst, a(7), 100, today.plusDays(1), null, admin)).getMessage());
        assertEquals(before, payments(a(7)));
        sideViewPayment(inst, a(7), 100, today.minusDays(3), null, admin);
        sideViewPayment(inst, a(7), 100, today, null, admin);
        sideViewPayment(inst, a(7), 100, null, null, admin);
        assertEquals(before + 3, payments(a(7)));

        // The other routes read the same rule.
        refused(() -> allocateSelected(inst, b(3), "100", today.plusDays(1), "CASH"));
        refused(() -> allocateSelected(inst, b(3), "100", today.minusDays(4), "CASH"));
        allocateSelected(inst, b(3), "100", today.minusDays(3), "CASH");
        asWithJsonBody(inst, "{\"payment_details\":{\"payment_date\":\"" + today.plusDays(1) + "\"}}");
        refused(() -> feeController.allocatePaymentForUser(h(3), new BigDecimal("100"), inst, "ALL_DUES", admin));
        allocate(inst, h(3), "100", null);
        assertThrows(RefusedFor.class, () -> addMember(today.minusDays(4)));
        List<BulkAssignResultItemDTO> rows = bulkAssign(today.plusDays(1), today.minusDays(4), today.minusDays(1));
        assertEquals("FAILED", rows.get(0).getStatus());
        assertEquals("FAILED", rows.get(1).getStatus());
        assertEquals("SUCCESS", rows.get(2).getStatus(), rows.get(2).getMessage());
        refused(() -> invoicePaid(a(7), today.minusDays(4)));
        refused(() -> renew(a(7), today.plusDays(1)));

        // The limits are about the date of a new payment: an older payment is still voided.
        String old = (String) db.queryForMap("SELECT id FROM payment_log WHERE user_id = ? AND date = ?",
                b(1), date(today.minusDays(400))).get("id");
        voidPayment(old);

        // Another institute has no limits.
        sideViewPayment(otherInst, o(1), 100, today.plusDays(1), null, otherAdmin);

        // With the keys taken out again nothing is limited.
        feeControlSetting(Map.of("dayClose", false));
        sideViewPayment(inst, a(7), 100, today.minusDays(4), null, admin);
        sideViewPayment(inst, a(7), 100, today.plusDays(1), null, admin);
    }

    // ------------------------------------------------------------------ 5. what a day holds

    @Test
    @Order(5)
    void theDayPreviewIsTheSumOfThatDaysPaymentsPerMode() {
        feeControlSetting(Map.of("dayClose", true));

        // Centre A on the day: cash 1000 + 250, UPI 500, one payment with no mode, and one voided.
        sideViewPayment(inst, a(8), 1000, closedDay, "CASH", admin);
        allocateSelected(inst, a(8), "250", closedDay, "CASH");
        allocateSelected(inst, a(8), "500", closedDay, "UPI");
        sideViewPayment(inst, a(8), 300, closedDay, null, admin);
        sideViewPayment(inst, a(8), 75, closedDay, "CASH", admin);
        String voided = (String) lastPayment(a(8)).get("id");
        voidPayment(voided);
        // The same centre on other days, another centre and the institute itself on the same day.
        sideViewPayment(inst, a(8), 40, closedDay.minusDays(1), "CASH", admin);
        sideViewPayment(inst, a(8), 60, closedDay.plusDays(1), "CASH", admin);
        sideViewPayment(inst, b(4), 700, closedDay, "CASH", admin);
        allocate(inst, h(4), "400", "{\"payment_details\":{\"mode\":\"CASH\",\"payment_date\":\"" + closedDay + "\"}}");
        sideViewPayment(inst, h(4), 150, closedDay, "UPI", admin);
        // Another institute's payment on that day belongs to neither.
        sideViewPayment(otherInst, o(2), 999, closedDay, "CASH", otherAdmin);

        as(inst);
        DayPreviewDTO a = dayClose.preview(inst, centreA, closedDay, admin).getBody();
        assertFalse(a.isClosed());
        assertEquals("Asia/Kolkata", a.getTimeZone());
        assertEquals(Map.of("CASH", "1250.00/2", "UPI", "500.00/1", "NOT_SET", "300.00/1"), totals(a));
        assertEquals(new BigDecimal("2050.00"), a.getExpected().getTotalAmount());
        assertEquals(new BigDecimal("1250.00"), a.getExpected().getExpectedCash());
        assertEquals(4, a.getExpected().getPaymentCount());
        assertEquals(4, a.getPayments().size());
        assertEquals(1, a.getVoided().size());
        assertEquals(voided, a.getVoided().get(0).getPaymentLogId());
        assertEquals("entered twice", a.getVoided().get(0).getVoidReason());
        assertEquals("Learner " + a(8), a.getPayments().get(0).getLearnerName());
        assertEquals(admin.getUserId(), a.getPayments().get(0).getRecordedByUserId());
        // The same figure straight from the table.
        BigDecimal direct = db.queryForObject("SELECT COALESCE(SUM(payment_amount), 0) FROM payment_log "
                + "WHERE sub_org_id = ? AND date = ? AND payment_status = 'PAID'", BigDecimal.class, centreA, date(closedDay));
        assertEquals(0, direct.compareTo(a.getExpected().getTotalAmount()));

        as(inst);
        DayPreviewDTO b = dayClose.preview(inst, centreB, closedDay, admin).getBody();
        assertEquals(Map.of("CASH", "700.00/1"), totals(b));

        // The institute itself: payments with no centre, with a plan and without one.
        as(inst);
        DayPreviewDTO own = dayClose.preview(inst, null, closedDay, admin).getBody();
        assertEquals(Map.of("CASH", "400.00/1", "UPI", "150.00/1"), totals(own));
        assertNull(own.getSubOrgId());
        as(inst);
        assertEquals(totals(own), totals(dayClose.preview(inst, "NONE", closedDay, admin).getBody()));

        // A day with nothing.
        as(inst);
        DayPreviewDTO empty = dayClose.preview(inst, centreB, today.minusDays(200), admin).getBody();
        assertTrue(empty.getPayments().isEmpty());
        assertEquals(new BigDecimal("0.00"), empty.getExpected().getTotalAmount());

        // A centre of no institute, or of another one, is not found.
        as(inst);
        refused(() -> dayClose.preview(inst, otherInst, closedDay, admin));
    }

    private static Map<String, String> totals(DayPreviewDTO preview) {
        Map<String, String> out = new LinkedHashMap<>();
        for (ModeTotalDTO total : preview.getExpected().getTotals()) {
            out.put(total.getMode(), total.getAmount() + "/" + total.getCount());
        }
        return out;
    }

    // ------------------------------------------------------------------ 6. who may use day close

    @Test
    @Order(6)
    void aCentresCollectingStaffUseDayCloseForTheirOwnCentreOnly() {
        // The institute has not let its centres collect: the centre's staff are refused.
        as(inst);
        assertThrows(ForbiddenException.class, () -> dayClose.preview(inst, centreA, closedDay, centreStaff));
        as(inst);
        assertThrows(ForbiddenException.class, () -> dayClose.list(inst, null, null, null, centreStaff));

        centreSetting(Map.of("centreCollection", true));
        as(inst);
        assertEquals(new BigDecimal("2050.00"),
                dayClose.preview(inst, centreA, closedDay, centreStaff).getBody().getExpected().getTotalAmount());
        // Another centre, and the institute itself, are not theirs.
        as(inst);
        assertThrows(ForbiddenException.class, () -> dayClose.preview(inst, centreB, closedDay, centreStaff));
        as(inst);
        assertThrows(ForbiddenException.class, () -> dayClose.preview(inst, null, closedDay, centreStaff));
        CloseDayRequestDTO otherCentre = CloseDayRequestDTO.builder().instituteId(inst).subOrgId(centreB)
                .businessDate(closedDay).countedCash(new BigDecimal("700")).build();
        as(inst);
        assertThrows(ForbiddenException.class, () -> dayClose.close(otherCentre, centreStaff));
        CloseDayRequestDTO institute = CloseDayRequestDTO.builder().instituteId(inst).businessDate(closedDay).build();
        as(inst);
        assertThrows(ForbiddenException.class, () -> dayClose.close(institute, centreStaff));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM fee_day_close WHERE institute_id = ?", Integer.class, inst));

        // The root flag grants nothing; nor does being an admin somewhere else.
        as(inst);
        assertThrows(ForbiddenException.class, () -> dayClose.preview(inst, centreA, closedDay, rootLearner));
        as(otherInst);
        assertThrows(ForbiddenException.class, () -> dayClose.preview(inst, centreA, closedDay, otherAdmin));
        // The other institute has not turned day close on.
        as(otherInst);
        assertEquals("Day close is not enabled for this institute.",
                refused(() -> dayClose.preview(otherInst, null, closedDay, otherAdmin)).getMessage());
    }

    // ------------------------------------------------------------------ 7. closing and reopening

    @Test
    @Order(7)
    void aClosedDayTakesNoPaymentVoidOrDeleteForThatCentreUntilAnAdminReopensIt() {
        String message = DAY.format(closedDay) + " is closed for this centre.";
        String aPaymentOfTheDay = (String) db.queryForMap("SELECT id FROM payment_log WHERE user_id = ? AND date = ? "
                + "AND payment_status = 'PAID' AND payment_amount = 300", a(8), date(closedDay)).get("id");

        // A day to come cannot be closed.
        as(inst);
        refused(() -> dayClose.close(CloseDayRequestDTO.builder().instituteId(inst).subOrgId(centreA)
                .businessDate(today.plusDays(1)).build(), admin));

        // The centre's own staff close the day; what was expected comes from the server.
        CloseDayRequestDTO request = CloseDayRequestDTO.builder().instituteId(inst).subOrgId(centreA)
                .businessDate(closedDay).countedCash(new BigDecimal("1200")).depositAmount(new BigDecimal("1200"))
                .depositReference("SLIP-" + run).note("fifty short").build();
        as(inst);
        DayCloseDTO closed = dayClose.close(request, centreStaff).getBody();
        closeOfA = closed.getId();
        assertEquals("CLOSED", closed.getStatus());
        assertEquals(new BigDecimal("1250.00"), closed.getExpectedCash());
        assertEquals(new BigDecimal("-50.00"), closed.getVariance());
        assertEquals(new BigDecimal("2050.00"), closed.getExpected().getTotalAmount());
        assertEquals(4, closed.getExpected().getPaymentCount());
        assertEquals(centreStaff.getUserId(), closed.getClosedByUserId());
        assertTrue(db.queryForObject("SELECT expected_json FROM fee_day_close WHERE id = ?", String.class, closeOfA)
                .contains("\"NOT_SET\""));

        // A second close of the same day is refused, by anyone.
        as(inst);
        assertEquals(DAY.format(closedDay) + " is already closed.", refused(() -> dayClose.close(request, centreStaff)).getMessage());
        as(inst);
        refused(() -> dayClose.close(request, admin));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM fee_day_close WHERE institute_id = ?", Integer.class, inst));
        as(inst);
        assertTrue(dayClose.preview(inst, centreA, closedDay, admin).getBody().isClosed());

        // New payments of that day for that centre are refused on every route that can reach it...
        int before = payments(a(8));
        assertEquals(message, refused(() -> sideViewPayment(inst, a(8), 100, closedDay, "CASH", admin)).getMessage());
        assertEquals(message, refused(() -> sideViewPayment(inst, a(8), 100, closedDay, "CASH", centreStaff)).getMessage());
        assertEquals(message, refused(() -> allocateSelected(inst, a(8), "100", closedDay, "CASH")).getMessage());
        asWithJsonBody(inst, "{\"payment_details\":{\"payment_date\":\"" + closedDay + "\"}}");
        assertEquals(message, refused(() -> feeController.allocatePaymentForUser(a(8), new BigDecimal("100"), inst,
                "ALL_DUES", admin)).getMessage());
        assertEquals(message, refused(() -> invoicePaid(a(8), closedDay)).getMessage());
        assertEquals(message, refused(() -> renew(a(8), closedDay)).getMessage());
        assertEquals(message, assertThrows(RefusedFor.class, () -> addMember(closedDay)).getMessage());
        assertEquals(before, payments(a(8)));
        // ...and so are a void and a delete of one of its payments.
        assertEquals(message, refused(() -> voidPayment(aPaymentOfTheDay)).getMessage());
        assertEquals(message, refused(() -> deletePayment(aPaymentOfTheDay)).getMessage());
        assertEquals("PAID", db.queryForObject("SELECT payment_status FROM payment_log WHERE id = ?", String.class, aPaymentOfTheDay));

        // The next day and the day before for that centre, and the same day elsewhere, are open.
        sideViewPayment(inst, a(8), 100, closedDay.plusDays(1), "CASH", admin);
        sideViewPayment(inst, a(8), 100, closedDay.minusDays(1), "CASH", admin);
        sideViewPayment(inst, b(4), 100, closedDay, "CASH", admin);
        sideViewPayment(inst, h(4), 100, closedDay, "CASH", admin);
        List<BulkAssignResultItemDTO> rows = bulkAssign(closedDay);
        assertEquals("SUCCESS", rows.get(0).getStatus(), rows.get(0).getMessage());
        voidPayment((String) lastPayment(b(4)).get("id"));
        sideViewPayment(otherInst, o(2), 100, closedDay, "CASH", otherAdmin);

        // The institute's own day, closed by an admin: payments with no centre are refused, a bulk row included.
        as(inst);
        DayCloseDTO own = dayClose.close(CloseDayRequestDTO.builder().instituteId(inst).businessDate(closedDay).build(), admin).getBody();
        assertNull(own.getSubOrgId());
        assertNull(own.getVariance(), "no cash was counted");
        assertEquals(new BigDecimal("950.00"), own.getExpected().getTotalAmount());
        String ownMessage = DAY.format(closedDay) + " is closed.";
        assertEquals(ownMessage, refused(() -> sideViewPayment(inst, h(4), 100, closedDay, "CASH", admin)).getMessage());
        rows = bulkAssign(closedDay, closedDay.plusDays(1));
        assertEquals("FAILED", rows.get(0).getStatus());
        assertEquals(ownMessage, rows.get(0).getMessage());
        assertEquals("SUCCESS", rows.get(1).getStatus(), rows.get(1).getMessage());
        sideViewPayment(inst, b(4), 100, closedDay, "CASH", admin);

        // The list: both closes, and the days that took payments and are not closed.
        as(inst);
        DayCloseListDTO list = dayClose.list(inst, null, today.minusDays(10), today, admin).getBody();
        assertEquals(2, list.getCloses().size());
        assertTrue(list.getNotClosed().stream().anyMatch(d -> centreB.equals(d.getSubOrgId()) && closedDay.equals(d.getBusinessDate())));
        assertTrue(list.getNotClosed().stream().anyMatch(d -> centreA.equals(d.getSubOrgId())
                && closedDay.plusDays(1).equals(d.getBusinessDate())));
        assertTrue(list.getNotClosed().stream().noneMatch(d -> centreA.equals(d.getSubOrgId()) && closedDay.equals(d.getBusinessDate())));
        assertTrue(list.getNotClosed().stream().noneMatch(d -> d.getSubOrgId() == null && closedDay.equals(d.getBusinessDate())));
        // A filter, and what the centre's staff see: their own centre only.
        as(inst);
        DayCloseListDTO onlyB = dayClose.list(inst, List.of(centreB), today.minusDays(10), today, admin).getBody();
        assertTrue(onlyB.getCloses().isEmpty());
        assertTrue(onlyB.getNotClosed().stream().allMatch(d -> centreB.equals(d.getSubOrgId())));
        as(inst);
        DayCloseListDTO staffView = dayClose.list(inst, null, today.minusDays(10), today, centreStaff).getBody();
        assertEquals(1, staffView.getCloses().size());
        assertEquals(centreA, staffView.getCloses().get(0).getSubOrgId());
        assertTrue(staffView.getNotClosed().stream().allMatch(d -> centreA.equals(d.getSubOrgId())));
        as(inst);
        DayCloseListDTO staffAskingForB = dayClose.list(inst, List.of(centreB, "NONE"), today.minusDays(10), today, centreStaff).getBody();
        assertTrue(staffAskingForB.getCloses().isEmpty());
        assertTrue(staffAskingForB.getNotClosed().isEmpty());
        as(inst);
        refused(() -> dayClose.list(inst, null, today.minusDays(200), today, admin));

        // Reopening: an institute admin only, with a reason.
        as(inst);
        assertThrows(ForbiddenException.class, () -> dayClose.reopen(closeOfA, new ReopenDayRequestDTO("late cheque"), centreStaff));
        as(inst);
        assertThrows(ForbiddenException.class, () -> dayClose.reopen(closeOfA, new ReopenDayRequestDTO("late cheque"), rootLearner));
        as(otherInst);
        assertThrows(ForbiddenException.class, () -> dayClose.reopen(closeOfA, new ReopenDayRequestDTO("late cheque"), otherAdmin));
        as(inst);
        refused(() -> dayClose.reopen(closeOfA, new ReopenDayRequestDTO(" "), admin));
        assertEquals(message, refused(() -> sideViewPayment(inst, a(8), 100, closedDay, "CASH", admin)).getMessage());
        as(inst);
        DayCloseDTO reopened = dayClose.reopen(closeOfA, new ReopenDayRequestDTO("late cheque"), admin).getBody();
        assertEquals("REOPENED", reopened.getStatus());
        assertEquals("late cheque", reopened.getReopenReason());
        assertEquals(admin.getUserId(), reopened.getReopenedByUserId());
        as(inst);
        refused(() -> dayClose.reopen(closeOfA, new ReopenDayRequestDTO("again"), admin));

        // The day takes payments again, and its payments can be voided.
        sideViewPayment(inst, a(8), 100, closedDay, "CASH", admin);
        voidPayment(aPaymentOfTheDay);
        // It can be closed again: a new close with the day as it now stands; the old one stays as history.
        as(inst);
        DayCloseDTO again = dayClose.close(request, admin).getBody();
        assertEquals(new BigDecimal("1350.00"), again.getExpectedCash());
        assertEquals(new BigDecimal("1850.00"), again.getExpected().getTotalAmount());
        assertEquals(new BigDecimal("-150.00"), again.getVariance());
        assertEquals(3, db.queryForObject("SELECT COUNT(*) FROM fee_day_close WHERE institute_id = ?", Integer.class, inst));
        assertEquals(message, refused(() -> sideViewPayment(inst, a(8), 100, closedDay, "CASH", admin)).getMessage());

        // Close and reopen are written to the activity log.
        assertTrue(db.queryForObject("SELECT COUNT(*) FROM admin_activity_log WHERE entity_type = 'FEE_DAY_CLOSE' "
                + "AND institute_id = ?", Integer.class, inst) >= 4);

        // With day close turned off again the closed days bind nothing.
        feeControlSetting(Map.of("dayClose", false));
        sideViewPayment(inst, a(8), 100, closedDay, "CASH", admin);
    }

    // ------------------------------------------------------------------ 8. an invoice settled along with a plan payment

    @Test
    @Order(8)
    void aPlanPaymentStillGoesThroughWhenTheInvoiceItWouldAlsoSettleFallsOnAClosedDay() {
        feeControlSetting(Map.of("dayClose", true));
        String learner = b(3);
        String invoice = raiseInvoice(learner);
        String invoiceCentre = db.queryForObject("SELECT sub_org_id FROM invoice WHERE id = ?", String.class, invoice);

        // Today is closed for the invoice's centre. A plan payment dated yesterday is recorded; the
        // invoice it would also have settled (a second payment, dated today) is left waiting.
        as(inst);
        DayCloseDTO closedToday = dayClose.close(CloseDayRequestDTO.builder().instituteId(inst).subOrgId(invoiceCentre)
                .businessDate(today).build(), admin).getBody();
        int before = payments(learner);
        sideViewPayment(inst, learner, 100, today.minusDays(1), "CASH", admin);
        assertEquals(before + 1, payments(learner));
        assertEquals(today.minusDays(1), dayOf(lastPayment(learner)));
        assertEquals("PENDING_PAYMENT", db.queryForObject("SELECT status FROM invoice WHERE id = ?", String.class, invoice));

        // Once the day is reopened the next plan payment settles it, and that payment names who recorded it.
        as(inst);
        dayClose.reopen(closedToday.getId(), new ReopenDayRequestDTO("more to enter"), admin);
        sideViewPayment(inst, learner, 100, today.minusDays(1), "CASH", admin);
        assertEquals("PAID", db.queryForObject("SELECT status FROM invoice WHERE id = ?", String.class, invoice));
        Map<String, Object> settled = db.queryForMap("SELECT pl.date, pl.recorded_by_user_id FROM invoice_payment_log_mapping m "
                + "JOIN payment_log pl ON pl.id = m.payment_log_id WHERE m.invoice_id = ?", invoice);
        assertEquals(today, ((java.sql.Date) settled.get("date")).toLocalDate());
        assertEquals(admin.getUserId(), settled.get("recorded_by_user_id"));

        feeControlSetting(Map.of("dayClose", false));
    }
}
