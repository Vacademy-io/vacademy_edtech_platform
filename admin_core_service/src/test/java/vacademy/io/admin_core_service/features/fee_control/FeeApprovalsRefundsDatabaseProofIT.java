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
import vacademy.io.admin_core_service.features.fee_control.controller.FeeRefundController;
import vacademy.io.admin_core_service.features.fee_control.dto.BounceRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.FeeRefundDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.PendingApprovalsDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundBillDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundCompleteDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundDecisionDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundSummaryDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundablePaymentDTO;
import vacademy.io.admin_core_service.features.fee_control.service.FeeApprovals;
import vacademy.io.admin_core_service.features.fee_management.dto.ApplyCpoDiscountRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.CollectionDashboardRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.CollectionDashboardResponseDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.DiscountSpecDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.ModifyInstallmentRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.enums.AdjustmentStatus;
import vacademy.io.admin_core_service.features.fee_management.enums.AdjustmentType;
import vacademy.io.admin_core_service.features.fee_management.service.CpoEnrollmentConfigApplier;
import vacademy.io.admin_core_service.features.fee_management.service.FeeTrackingService;
import vacademy.io.admin_core_service.features.fee_management.service.StudentFeeAdjustmentService;
import vacademy.io.admin_core_service.features.learner_management.dto.CpoEnrollmentConfigDTO;
import vacademy.io.admin_core_service.features.learner_management.dto.InstallmentOverrideDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentDashboardRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentDashboardResponseDTO;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentDashboardService;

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
 * Database-backed proof of the discount approval path, refunds and returned payments, on the
 * real Spring context and a local Postgres whose schema came from the real Flyway chain. First
 * with nothing configured (every discount, concession and void route answers as before), then
 * with each setting on.
 *
 * <p>Same harness, database preparation and launch command as FeeControlsDatabaseProofIT:
 * skipped unless {@code COMMERCE_IT_PG_URL} names a database on this machine; nothing leaves
 * the machine. The tests run in order and build on each other. Run with
 * {@code -Duser.timezone=UTC}, the zone the service runs in.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(FeeApprovalsRefundsDatabaseProofIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = FeeApprovalsRefundsDatabaseProofIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FeeApprovalsRefundsDatabaseProofIT {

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
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("FeeApprovalsRefundsDatabaseProofIT")) continue;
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

        for (int n = 1; n <= 10; n++) learner(a(n), inst, batchA, inviteHo, paymentOption, cpo, centreA);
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

    // ------------------------------------------------------------------ this proof's beans, people and helpers

    @Autowired private FeeRefundController refunds;
    @Autowired private StudentFeeAdjustmentService adjustments;
    @Autowired private CpoEnrollmentConfigApplier enrolmentTerms;
    @Autowired private FeeApprovals feeApprovals;
    @Autowired private FeeTrackingService feeTracking;
    @Autowired private PaymentDashboardService paymentDashboard;

    private final CustomUserDetails teacher = principal("teacher-" + run, false, "TEACHER");
    private final CustomUserDetails teacherTwo = principal("teacher-two-" + run, false, "TEACHER");
    private final CustomUserDetails rootTeacher = principal("root-teacher-" + run, true, "TEACHER");
    private final CustomUserDetails secondAdmin = principal("second-admin-" + run, false, "ADMIN");
    private final CustomUserDetails approver = principal("approver-" + run, false, "TEACHER", "ACCOUNTS HEAD");
    private final CustomUserDetails centreApprover = principal("centre-a-approver-" + run, false, "TEACHER", "ACCOUNTS HEAD");

    /** A new request for this institute by this caller, as the security filter leaves it. */
    private static void as(String instituteId, CustomUserDetails who) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", instituteId);
        request.setAttribute("user", who);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private void setting(String key, String name, Map<String, Object> values) {
        as(inst, admin);
        instituteSettingManager.saveGenericSetting(admin, inst, key, new GenericSettingRequest(name, values));
    }

    private void feeControl(Map<String, Object> values) {
        setting("FEE_CONTROL_SETTING", "Fee controls", values);
    }

    private void approvalRoles(List<String> roles) {
        setting("FEE_ADJUSTMENT_SETTINGS", "Fee adjustments", Map.of("approvalRoles", roles));
    }

    private static VacademyException refused(org.junit.jupiter.api.function.Executable call) {
        VacademyException e = assertThrows(VacademyException.class, call);
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus(), e.getMessage());
        return e;
    }

    private static BigDecimal n(String value) {
        return new BigDecimal(value);
    }

    private static void same(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, n(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    private List<String> bills(String learner) {
        return db.queryForList("SELECT id FROM student_fee_payment WHERE user_plan_id = ? ORDER BY due_date, id",
                String.class, planOf.get(learner));
    }

    private Map<String, Object> bill(String billId) {
        return db.queryForMap("SELECT amount_expected, amount_paid, status FROM student_fee_payment WHERE id = ?", billId);
    }

    private BigDecimal planNet(String learner) {
        return db.queryForObject("SELECT COALESCE(SUM(amount_expected), 0) FROM student_fee_payment WHERE user_plan_id = ?",
                BigDecimal.class, planOf.get(learner));
    }

    private BigDecimal ledger(String learner, String eventType) {
        return db.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM user_account_ledger WHERE user_id = ? AND event_type = ?",
                BigDecimal.class, learner, eventType);
    }

    private Map<String, Object> payment(String paymentId) {
        return db.queryForMap("SELECT payment_status, status, unallocated_amount, sub_org_id, payment_amount FROM payment_log "
                + "WHERE id = ?", paymentId);
    }

    private String lastPaymentId(String learner) {
        return db.queryForObject("SELECT id FROM payment_log WHERE user_id = ? ORDER BY created_at DESC, id DESC LIMIT 1",
                String.class, learner);
    }

    private List<Map<String, Object>> allocations(String paymentId) {
        return db.queryForList("SELECT student_fee_payment_id, amount_allocated, transaction_type FROM "
                + "student_fee_allocation_ledger WHERE payment_log_id = ? ORDER BY created_at, id", paymentId);
    }

    private List<Map<String, Object>> receipts(String learner) {
        return db.queryForList("SELECT id, status, total_amount, invoice_data_json FROM invoice WHERE user_id = ? "
                + "AND source = 'STUDENT_FEE_PAYMENT' ORDER BY created_at, id", learner);
    }

    /** A payment against chosen instalments. Returns the payment. */
    private String pay(String learner, String amount, LocalDate day, String mode, CustomUserDetails by, List<String> billIds) {
        SelectiveAllocationRequest request = new SelectiveAllocationRequest();
        request.setInstituteId(inst);
        request.setStudentFeePaymentIds(billIds);
        request.setAmount(new BigDecimal(amount));
        request.setPaymentDetails(OfflinePaymentDetailsDTO.builder().mode(mode).paymentDate(day).build());
        as(inst, by);
        assertTrue(feeController.allocatePaymentForSelectedInstallments(learner, request, by).getStatusCode().is2xxSuccessful());
        return lastPaymentId(learner);
    }

    /** An offline payment on the learner's plan from its side view. Returns the payment. */
    private String planPayment(String learner, double amount, LocalDate day, String mode, CustomUserDetails by) {
        RecordOfflinePaymentRequestDTO request = new RecordOfflinePaymentRequestDTO();
        request.setAmount(amount);
        request.setCurrency("INR");
        request.setPaymentDate(day == null ? null : java.sql.Date.valueOf(day));
        request.setPaymentDetails(OfflinePaymentDetailsDTO.builder().mode(mode).build());
        as(inst, by);
        sideView.recordOfflinePayment(planOf.get(learner), request, by);
        return lastPaymentId(learner);
    }

    private void planDiscount(String learner, double percent, CustomUserDetails by) {
        ApplyCpoDiscountRequestDTO request = ApplyCpoDiscountRequestDTO.builder()
                .discount(DiscountSpecDTO.builder().type(DiscountSpecDTO.TYPE_PERCENTAGE).value(percent).reason("proof").build())
                .build();
        as(inst, by);
        sideView.setCpoDiscount(planOf.get(learner), request, by);
    }

    private void instalmentAmount(String billId, double amount, CustomUserDetails by) {
        as(inst, by);
        sideView.modifyInstallment(billId, ModifyInstallmentRequestDTO.builder().amount(amount).build(), by);
    }

    private void submitConcession(String learner, String billId, String amount, CustomUserDetails by) {
        as(inst, by);
        adjustments.submitAdjustment(billId, learner, n(amount), AdjustmentType.CONCESSION, "hardship", inst, by);
    }

    private void review(String billId, AdjustmentStatus action, CustomUserDetails by) {
        as(inst, by);
        adjustments.reviewAdjustment(billId, action, inst, by);
    }

    private String adjustmentStatus(String billId) {
        return db.queryForObject("SELECT h.resulting_status FROM student_fee_payment b JOIN student_fee_adjustment_history h "
                + "ON h.id = b.current_adjustment_history_id WHERE b.id = ?", String.class, billId);
    }

    private BigDecimal collectedOnBills() {
        CollectionDashboardRequestDTO request = new CollectionDashboardRequestDTO();
        request.setInstituteId(inst);
        as(inst, admin);
        return feeTracking.getCollectionDashboard(request).getCollectedToDate();
    }

    private CollectionDashboardResponseDTO collectionDashboard() {
        CollectionDashboardRequestDTO request = new CollectionDashboardRequestDTO();
        request.setInstituteId(inst);
        as(inst, admin);
        return feeTracking.getCollectionDashboard(request);
    }

    private PaymentDashboardResponseDTO.Kpis kpis() {
        as(inst, admin);
        return paymentDashboard.getDashboard(PaymentDashboardRequestDTO.builder().instituteId(inst).timeZone("Asia/Kolkata").build()).getKpis();
    }

    private BigDecimal modeTotal(String mode) {
        BigDecimal total = BigDecimal.ZERO;
        for (CollectionDashboardResponseDTO.PaymentModeBreakdownDTO row : collectionDashboard().getPaymentModeBreakdown()) {
            if (mode.equalsIgnoreCase(row.getVendor())) {
                total = total.add(row.getAmount());
            }
        }
        return total;
    }

    private BigDecimal paidInPaymentLog() {
        return db.queryForObject("SELECT COALESCE(SUM(pl.payment_amount), 0) FROM payment_log pl WHERE pl.payment_status = 'PAID' "
                + "AND pl.user_id LIKE ?", BigDecimal.class, "l-%-" + run);
    }

    private FeeRefundDTO requestRefund(String paymentId, String amount, CustomUserDetails by, RefundBillDTO... reopen) {
        RefundRequestDTO request = RefundRequestDTO.builder().instituteId(inst).paymentLogId(paymentId).amount(n(amount))
                .reason("left the course").reopenBills(reopen.length == 0 ? null : List.of(reopen)).build();
        as(inst, by);
        return refunds.request(request, by).getBody();
    }

    private FeeRefundDTO approve(String refundId, CustomUserDetails by) {
        as(inst, by);
        return refunds.approve(refundId, new RefundDecisionDTO("checked"), by).getBody();
    }

    private FeeRefundDTO complete(String refundId, String mode, LocalDate day, CustomUserDetails by) {
        as(inst, by);
        return refunds.complete(refundId, RefundCompleteDTO.builder().refundMode(mode).refundReference("R-1").refundDate(day).build(),
                by).getBody();
    }

    private FeeRefundDTO bounce(String paymentId, BigDecimal charge, CustomUserDetails by) {
        as(inst, by);
        return refunds.bounce(BounceRequestDTO.builder().instituteId(inst).paymentLogId(paymentId).reason("cheque returned")
                .chargeAmount(charge).build(), by).getBody();
    }

    private RefundablePaymentDTO describe(String paymentId) {
        as(inst, admin);
        return refunds.describe(paymentId, inst, admin).getBody();
    }

    // ------------------------------------------------------------------ 1. nothing configured

    @Test
    @Order(1)
    void withNothingSetDiscountsConcessionsAndVoidsAnswerAsBefore() {
        // Any staff member applies a plan discount and lowers an instalment, with no limit.
        planDiscount(a(1), 20, teacher);
        same("2400", planNet(a(1)));
        String lowered = bills(a(2)).get(0);
        instalmentAmount(lowered, 400, teacher);
        same("400", (BigDecimal) bill(lowered).get("amount_expected"));
        same("2400", planNet(a(2)));

        // A concession: the existing rule decides who approves (no roles configured: the root flag).
        String conceded = bills(a(3)).get(0);
        submitConcession(a(3), conceded, "200", teacher);
        assertEquals("PENDING_FOR_APPROVAL", adjustmentStatus(conceded));
        VacademyException notAllowed = assertThrows(VacademyException.class,
                () -> review(conceded, AdjustmentStatus.APPROVED, admin));
        assertTrue(notAllowed.getMessage().contains("do not have permission"), notAllowed.getMessage());
        review(conceded, AdjustmentStatus.APPROVED, rootTeacher);
        assertEquals("APPROVED", adjustmentStatus(conceded));
        same("200", ledger(a(3), "CREDIT_ADJUSTMENT"));
        // The person who raised it may approve it, as before.
        String own = bills(a(3)).get(1);
        submitConcession(a(3), own, "100", rootTeacher);
        review(own, AdjustmentStatus.APPROVED, rootTeacher);
        assertEquals("APPROVED", adjustmentStatus(own));
        // Retracting an approved concession posts nothing to the account ledger, as before.
        as(inst, teacher);
        adjustments.retractAdjustment(conceded, inst, teacher);
        assertEquals("RETRACTED", adjustmentStatus(conceded));
        same("0", ledger(a(3), "CREDIT_REVERSAL"));

        // A void leaves the receipt of the instalment route and the unallocated amount as they were.
        String first = bills(a(4)).get(0);
        String paid = pay(a(4), "1200", today, "CASH", admin, List.of(first));
        assertEquals(1, receipts(a(4)).size(), "the instalment route issued a receipt");
        assertEquals(200.0, ((Number) payment(paid).get("unallocated_amount")).doubleValue());
        as(inst, admin);
        voidService.voidPayment(paid, inst, "entered twice", admin.getUserId());
        assertEquals("VOIDED", payment(paid).get("payment_status"));
        assertEquals("GENERATED", receipts(a(4)).get(0).get("status"));
        assertEquals(200.0, ((Number) payment(paid).get("unallocated_amount")).doubleValue());
        assertEquals("VOIDED", allocations(paid).get(0).get("transaction_type"));
        same("0", (BigDecimal) bill(first).get("amount_paid"));

        // Refunds and returns are not there until the institute turns them on.
        String kept = pay(a(5), "1000", today, "CHEQUE", admin, List.of(bills(a(5)).get(0)));
        assertEquals("Refunds are not enabled for this institute.",
                refused(() -> requestRefund(kept, "100", admin)).getMessage());
        assertEquals("Refunds are not enabled for this institute.", refused(() -> bounce(kept, null, admin)).getMessage());
        assertEquals("Refunds are not enabled for this institute.", refused(() -> describe(kept)).getMessage());
        assertEquals("Refunds are not enabled for this institute.", refused(() -> {
            as(inst, admin);
            refunds.list(inst, null, null, null, admin);
        }).getMessage());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM fee_refund WHERE institute_id = ?", Integer.class, inst));

        // The reports carry no refunded figure.
        assertNull(collectionDashboard().getRefundedToDate());
        assertNull(kpis().getRefunded());

        // The approver roles are saved by an institute admin only.
        as(inst, teacher);
        assertThrows(ForbiddenException.class, () -> settingAccessGuard.requireCanWrite(teacher, inst, "FEE_ADJUSTMENT_SETTINGS"));
        as(inst, admin);
        settingAccessGuard.requireCanWrite(admin, inst, "FEE_ADJUSTMENT_SETTINGS");
    }

    // ------------------------------------------------------------------ 2. discount approval

    @Test
    @Order(2)
    void withApprovalOnDirectDiscountsStopAtTheFreeLimitAndRequestsAreDecidedByApprovers() {
        feeControl(Map.of("discountApproval", true, "discountAutoApprovePercent", 10));

        // Within the free limit: any staff member, as before.
        planDiscount(a(6), 10, teacher);
        same("2700", planNet(a(6)));
        // Above it: refused, and nothing is written (bills, plan discount, account ledger).
        BigDecimal reversalsBefore = ledger(a(7), "DEBIT_REVERSAL");
        String planJsonBefore = db.queryForObject("SELECT payment_option_json FROM user_plan WHERE id = ?", String.class,
                planOf.get(a(7)));
        VacademyException above = refused(() -> planDiscount(a(7), 15, teacher));
        assertTrue(above.getMessage().contains("concession request"), above.getMessage());
        same("3000", planNet(a(7)));
        assertEquals(0, reversalsBefore.compareTo(ledger(a(7), "DEBIT_REVERSAL")));
        assertEquals(planJsonBefore, db.queryForObject("SELECT payment_option_json FROM user_plan WHERE id = ?", String.class,
                planOf.get(a(7))));
        // Lowering an instalment counts the same way: 3% passes, a further cut past 10% does not.
        String instalment = bills(a(7)).get(0);
        instalmentAmount(instalment, 910, teacher);
        same("2910", planNet(a(7)));
        refused(() -> instalmentAmount(instalment, 500, teacher));
        same("2910", planNet(a(7)));
        // Raising an amount, or removing a discount, is never held back.
        instalmentAmount(instalment, 1000, teacher);
        same("3000", planNet(a(7)));
        // The institute admin decides (no roles configured), so is not limited.
        planDiscount(a(7), 15, admin);
        same("2550", planNet(a(7)));
        // The root flag gives nothing.
        refused(() -> planDiscount(a(8), 15, rootTeacher));

        // A percent discount named at enrolment is judged before anything is created.
        as(inst, teacher);
        refused(() -> feeApprovals.requireEnrolmentPercentAllowed(inst, null, n("20")));
        feeApprovals.requireEnrolmentPercentAllowed(inst, null, n("10"));
        as(inst, admin);
        feeApprovals.requireEnrolmentPercentAllowed(inst, null, n("20"));
        // Enrolment terms that move money between instalments are judged on what they come to.
        List<String> instalmentIds = db.queryForList("SELECT i_id FROM student_fee_payment WHERE user_plan_id = ? "
                + "ORDER BY due_date, id", String.class, planOf.get(a(8)));
        CpoEnrollmentConfigDTO moved = CpoEnrollmentConfigDTO.builder().installmentOverrides(List.of(
                InstallmentOverrideDTO.builder().aftInstallmentId(instalmentIds.get(0)).amount(400.0).build(),
                InstallmentOverrideDTO.builder().aftInstallmentId(instalmentIds.get(1)).amount(1600.0).build())).build();
        as(inst, teacher);
        enrolmentTerms.apply(planOf.get(a(8)), moved, teacher.getUserId());
        same("3000", planNet(a(8)));
        // Booked once in the account ledger: 600 off the first instalment, 600 onto the second.
        same("600", ledger(a(8), "DEBIT_REVERSAL"));
        same("3600", ledger(a(8), "DEBIT_ACCRUAL"));
        CpoEnrollmentConfigDTO cut = CpoEnrollmentConfigDTO.builder()
                .cpoDiscount(DiscountSpecDTO.builder().type(DiscountSpecDTO.TYPE_FLAT).value(600.0).reason("proof").build())
                .build();
        as(inst, teacher);
        refused(() -> enrolmentTerms.apply(planOf.get(b(1)), cut, teacher.getUserId()));
        same("3000", planNet(b(1)));
        same("0", ledger(b(1), "DEBIT_REVERSAL"));
        same("3000", ledger(b(1), "DEBIT_ACCRUAL"));
        // Allowed for someone who decides, and booked.
        as(inst, admin);
        enrolmentTerms.apply(planOf.get(b(1)), cut, admin.getUserId());
        same("2400", planNet(b(1)));
        same("600", ledger(b(1), "DEBIT_REVERSAL"));

        // The concession request is the way past the limit. No roles configured: the admin decides.
        String asked = bills(b(2)).get(0);
        submitConcession(b(2), asked, "300", teacher);
        assertThrows(ForbiddenException.class, () -> review(asked, AdjustmentStatus.APPROVED, teacherTwo));
        assertThrows(ForbiddenException.class, () -> review(asked, AdjustmentStatus.APPROVED, rootTeacher));
        assertThrows(ForbiddenException.class, () -> review(asked, AdjustmentStatus.APPROVED, rootLearner));
        assertEquals("PENDING_FOR_APPROVAL", adjustmentStatus(asked));
        review(asked, AdjustmentStatus.APPROVED, admin);
        assertEquals("APPROVED", adjustmentStatus(asked));
        same("300", ledger(b(2), "CREDIT_ADJUSTMENT"));
        // Nobody decides a request they raised.
        String ownRequest = bills(b(2)).get(1);
        submitConcession(b(2), ownRequest, "100", admin);
        VacademyException self = refused(() -> review(ownRequest, AdjustmentStatus.APPROVED, admin));
        assertTrue(self.getMessage().contains("raised it"), self.getMessage());
        refused(() -> review(ownRequest, AdjustmentStatus.REJECTED, admin));
        assertEquals("PENDING_FOR_APPROVAL", adjustmentStatus(ownRequest));

        // With roles configured the holders decide, and only they.
        approvalRoles(List.of("ACCOUNTS HEAD"));
        assertThrows(ForbiddenException.class, () -> review(ownRequest, AdjustmentStatus.APPROVED, teacher));
        String roleCase = bills(b(3)).get(0);
        submitConcession(b(3), roleCase, "250", teacher);
        assertThrows(ForbiddenException.class, () -> review(roleCase, AdjustmentStatus.APPROVED, admin));
        review(roleCase, AdjustmentStatus.APPROVED, approver);
        assertEquals("APPROVED", adjustmentStatus(roleCase));
        planDiscount(b(4), 30, approver);
        same("2100", planNet(b(4)));
        refused(() -> planDiscount(h(1), 30, admin));

        // The waiting list is for those who decide.
        as(inst, approver);
        PendingApprovalsDTO waiting = refunds.pending(inst, null, approver).getBody();
        assertTrue(waiting.getConcessions().stream().anyMatch(c -> ownRequest.equals(c.getStudentFeePaymentId()) && c.isCanDecide()));
        assertFalse(waiting.getConcessions().stream().anyMatch(c -> roleCase.equals(c.getStudentFeePaymentId())));
        as(inst, teacher);
        assertThrows(ForbiddenException.class, () -> refunds.pending(inst, null, teacher));
        as(inst, rootLearner);
        assertThrows(ForbiddenException.class, () -> refunds.pending(inst, null, rootLearner));
        as(otherInst, otherAdmin);
        assertThrows(ForbiddenException.class, () -> refunds.pending(inst, null, otherAdmin));

        // An approver limited to a centre decides for that centre only.
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                        + "user_type, access_type, access_id, linkage_type, suborg_id) "
                        + "VALUES (?, ?, ?, 'Centre accounts', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                id(), centreApprover.getUserId(), batchA, batchA, centreA);
        setting("CENTRE_SETTING", "Centres", Map.of("scopeFinanceToCentre", true, "centreCollection", true,
                "centreMaxDiscountPercent", 5));
        String ofA = bills(a(8)).get(2);
        String ofB = bills(b(3)).get(1);
        submitConcession(a(8), ofA, "50", teacher);
        submitConcession(b(3), ofB, "50", teacher);
        assertThrows(ForbiddenException.class, () -> review(ofB, AdjustmentStatus.APPROVED, centreApprover));
        assertEquals("PENDING_FOR_APPROVAL", adjustmentStatus(ofB));
        review(ofA, AdjustmentStatus.APPROVED, centreApprover);
        assertEquals("APPROVED", adjustmentStatus(ofA));
        as(inst, centreApprover);
        PendingApprovalsDTO ofCentre = refunds.pending(inst, null, centreApprover).getBody();
        assertFalse(ofCentre.getConcessions().stream().anyMatch(c -> ofB.equals(c.getStudentFeePaymentId())));
        as(inst, approver);
        assertTrue(refunds.pending(inst, null, approver).getBody().getConcessions().stream()
                .anyMatch(c -> ofB.equals(c.getStudentFeePaymentId())));
        // Centre staff are held to the lower of the two limits on a direct discount.
        planDiscount(a(9), 5, centreStaff);
        assertThrows(VacademyException.class, () -> planDiscount(a(10), 8, centreStaff));
        same("3000", planNet(a(10)));

        // Retracting an approved concession: the ledger credit goes back out once the institute asks for it.
        as(inst, teacher);
        adjustments.retractAdjustment(asked, inst, teacher);
        same("0", ledger(b(2), "CREDIT_REVERSAL"));
        feeControl(Map.of("discountApproval", true, "discountAutoApprovePercent", 10, "reverseLedgerOnRetract", true));
        as(inst, teacher);
        adjustments.retractAdjustment(roleCase, inst, teacher);
        same("250", ledger(b(3), "CREDIT_REVERSAL"));
        same("250", ledger(b(3), "CREDIT_ADJUSTMENT"));

        // Turned off again: the earlier rule is back.
        feeControl(Map.of("discountApproval", false));
        planDiscount(a(10), 40, teacher);
        same("1800", planNet(a(10)));
        setting("CENTRE_SETTING", "Centres", Map.of("scopeFinanceToCentre", false));
        approvalRoles(List.of());
    }

    // ------------------------------------------------------------------ 3. returned payments

    @Test
    @Order(3)
    void aReturnedPaymentMakesItsBillsDueAgainAndLeavesEveryCollectedTotal() {
        setting("ONE_OFF_DUE_SETTING", "One-off charges", Map.of("enabled", true));
        feeControl(Map.of("refunds", true, "dayClose", true));
        as(otherInst, otherAdmin);
        instituteSettingManager.saveGenericSetting(otherAdmin, otherInst, "FEE_CONTROL_SETTING",
                new GenericSettingRequest("Fee controls", Map.of("refunds", true)));

        BigDecimal billsBefore = collectedOnBills();
        Double kpiBefore = kpis().getCollected();
        BigDecimal chequeBefore = modeTotal("CHEQUE");
        BigDecimal logBefore = paidInPaymentLog();
        BigDecimal creditsBefore = ledger(h(1), "CREDIT_PAYMENT");

        // Two cheques: one against instalments (it gets a receipt and leaves 150 over), one on the plan.
        String firstBill = bills(h(1)).get(0);
        String cheque = pay(h(1), "1150", today.minusDays(1), "CHEQUE", teacher, List.of(firstBill));
        String planCheque = planPayment(h(2), 700, today.minusDays(1), "CHEQUE", teacher);
        assertEquals("PAID", bill(firstBill).get("status"));
        assertEquals(1, receipts(h(1)).size());
        same("1700", collectedOnBills().subtract(billsBefore));
        // The payments dashboard counts money by plan: the plan cheque is in it.
        assertEquals(kpiBefore + 700, kpis().getCollected(), 0.001);
        same("1700", modeTotal("CHEQUE").subtract(chequeBefore));
        same("700", ledger(h(2), "CREDIT_PAYMENT"));

        // Who may: staff who record payments for the learner. Not a learner, not another institute.
        as(inst, rootLearner);
        assertThrows(ForbiddenException.class, () -> refunds.bounce(BounceRequestDTO.builder().instituteId(inst)
                .paymentLogId(cheque).reason("x").build(), rootLearner));
        as(otherInst, otherAdmin);
        assertThrows(ForbiddenException.class, () -> refunds.bounce(BounceRequestDTO.builder().instituteId(inst)
                .paymentLogId(cheque).reason("x").build(), otherAdmin));
        as(otherInst, otherAdmin);
        assertThrows(ForbiddenException.class, () -> refunds.bounce(BounceRequestDTO.builder().instituteId(otherInst)
                .paymentLogId(cheque).reason("x").build(), otherAdmin));
        as(inst, teacher);
        refused(() -> refunds.bounce(BounceRequestDTO.builder().instituteId(inst).paymentLogId(cheque).build(), teacher));
        assertEquals("PAID", payment(cheque).get("payment_status"));

        // Marked as returned, with a charge.
        FeeRefundDTO returned = bounce(cheque, n("250"), teacher);
        assertEquals("BOUNCE", returned.getKind());
        assertEquals("COMPLETED", returned.getStatus());
        same("1150", returned.getAmount());
        assertNotNull(returned.getBounceChargeDueId());
        assertEquals("BOUNCED", payment(cheque).get("payment_status"));
        assertNull(payment(cheque).get("unallocated_amount"));
        assertEquals("BOUNCE_REVERSAL", allocations(cheque).get(0).get("transaction_type"));
        same("0", (BigDecimal) bill(firstBill).get("amount_paid"));
        assertFalse("PAID".equals(bill(firstBill).get("status")));
        assertEquals("REJECTED", receipts(h(1)).get(0).get("status"), "the receipt issued for the payment is marked");
        Map<String, Object> charge = db.queryForMap("SELECT amount, source_type, source_id, user_id FROM one_off_due WHERE id = ?",
                returned.getBounceChargeDueId());
        same("250", (BigDecimal) charge.get("amount"));
        assertEquals("PAYMENT_RETURN", charge.get("source_type"));
        assertEquals(returned.getId(), charge.get("source_id"));

        // The plan cheque: its ledger credit is reversed; no charge.
        FeeRefundDTO second = bounce(planCheque, null, admin);
        assertNull(second.getBounceChargeDueId());
        assertEquals("BOUNCED", payment(planCheque).get("payment_status"));
        same("700", ledger(h(2), "CREDIT_REVERSAL"));
        same("0", ledger(h(1), "CREDIT_REVERSAL"));
        assertEquals(0, creditsBefore.compareTo(ledger(h(1), "CREDIT_PAYMENT")), "no credit was booked, so none is reversed");

        // Out of every collected total, back to where they stood.
        assertEquals(0, billsBefore.compareTo(collectedOnBills()));
        assertEquals(kpiBefore, kpis().getCollected(), 0.001);
        assertEquals(0, chequeBefore.compareTo(modeTotal("CHEQUE")));
        assertEquals(0, logBefore.compareTo(paidInPaymentLog()));
        as(inst, admin);
        DayPreviewDTO day = dayClose.preview(inst, null, today.minusDays(1), admin).getBody();
        assertFalse(day.getPayments().stream().anyMatch(p -> cheque.equals(p.getPaymentLogId()) || planCheque.equals(p.getPaymentLogId())));
        assertTrue(day.getVoided().stream().anyMatch(p -> cheque.equals(p.getPaymentLogId()) && "BOUNCED".equals(p.getStatus())));
        assertFalse(day.getExpected().getTotals().stream().anyMatch(t -> "CHEQUE".equals(t.getMode())));
        // Still in the learner's payment history, shown as cancelled.
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM payment_log WHERE id = ?", Integer.class, cheque));

        // Once returned it is not returned again, voided, deleted or refunded.
        refused(() -> bounce(cheque, null, teacher));
        as(inst, admin);
        assertThrows(VacademyException.class, () -> voidService.voidPayment(cheque, inst, "x", admin.getUserId()));
        as(inst, admin);
        assertThrows(VacademyException.class, () -> deletionService.deletePayment(cheque, inst, admin.getUserId()));
        refused(() -> requestRefund(cheque, "100", teacher));
        assertEquals("BOUNCED", payment(cheque).get("payment_status"));
        // A gateway payment is not returned here.
        String online = id();
        db.update("INSERT INTO payment_log (id, status, payment_status, user_id, vendor, payment_amount, currency, date, "
                + "user_plan_id, created_at) VALUES (?, 'ACTIVE', 'PAID', ?, 'RAZORPAY', 500, 'INR', CURRENT_DATE, ?, now() - interval '2 days')", online, h(3), planOf.get(h(3)));
        assertTrue(refused(() -> bounce(online, null, admin)).getMessage().contains("recorded by hand"));

        // The list: returns and refunds, newest first.
        as(inst, teacher);
        List<FeeRefundDTO> listed = refunds.list(inst, null, "BOUNCE", null, teacher).getBody();
        assertEquals(2, listed.size());

        // A lock or a closed day of the payment's own day refuses the return.
        String locked = pay(h(4), "1000", today.minusDays(3), "CHEQUE", teacher, List.of(bills(h(4)).get(0)));
        as(inst, admin);
        periodLock.set(new SetPeriodLockRequestDTO(inst, today.minusDays(2), "books"), admin);
        assertTrue(refused(() -> bounce(locked, null, teacher)).getMessage().contains("locked"));
        assertEquals("PAID", payment(locked).get("payment_status"));
        as(inst, admin);
        periodLock.release(new ReleasePeriodLockRequestDTO(inst), admin);
        as(inst, admin);
        DayCloseDTO closed = dayClose.close(CloseDayRequestDTO.builder().instituteId(inst).businessDate(today.minusDays(3)).build(),
                admin).getBody();
        assertTrue(refused(() -> bounce(locked, null, teacher)).getMessage().contains("closed"));
        assertEquals("PAID", payment(locked).get("payment_status"));
        as(inst, admin);
        dayClose.reopen(closed.getId(), new ReopenDayRequestDTO("returned cheque"), admin);
        bounce(locked, null, teacher);
        assertEquals("BOUNCED", payment(locked).get("payment_status"));
    }

    // ------------------------------------------------------------------ 4. refunds

    @Test
    @Order(4)
    void aRefundIsRequestedApprovedByAnotherPersonAndCompletedPartlyOrInFull() {
        feeControl(Map.of("refunds", true, "dayClose", true));
        List<String> billIds = bills(h(5));
        String paid = pay(h(5), "2000", today, "CASH", teacher, List.of(billIds.get(0), billIds.get(1)));
        Double kpiCollected = kpis().getCollected();
        BigDecimal cashMode = modeTotal("CASH");

        RefundablePaymentDTO before = describe(paid);
        same("2000", before.getRefundableBalance());
        assertEquals(2, before.getBills().size());

        // Requested by staff; nothing moves yet.
        FeeRefundDTO first = requestRefund(paid, "500", teacher);
        assertEquals("REQUESTED", first.getStatus());
        same("2000", (BigDecimal) db.queryForObject("SELECT SUM(amount_paid) FROM student_fee_payment WHERE user_plan_id = ?",
                BigDecimal.class, planOf.get(h(5))));
        same("1500", describe(paid).getRefundableBalance());
        same("500", describe(paid).getPendingAmount());
        assertTrue(refused(() -> requestRefund(paid, "1500.01", teacher)).getMessage().contains("1500.00"));
        refused(() -> requestRefund(paid, "0", teacher));
        as(inst, teacher);
        refused(() -> refunds.request(RefundRequestDTO.builder().instituteId(inst).paymentLogId(paid).amount(n("10")).build(), teacher));

        // Decided by someone who decides, and not by the requester. Not completed before that.
        refused(() -> complete(first.getId(), "CASH", today, teacher));
        assertThrows(ForbiddenException.class, () -> approve(first.getId(), teacherTwo));
        assertThrows(ForbiddenException.class, () -> approve(first.getId(), teacher));
        assertThrows(ForbiddenException.class, () -> approve(first.getId(), rootLearner));
        as(otherInst, otherAdmin);
        assertThrows(ForbiddenException.class, () -> refunds.approve(first.getId(), null, otherAdmin));
        FeeRefundDTO ownAsk = requestRefund(paid, "100", admin);
        assertTrue(refused(() -> approve(ownAsk.getId(), admin)).getMessage().contains("raised it"));
        as(inst, secondAdmin);
        assertEquals("REJECTED", refunds.reject(ownAsk.getId(), new RefundDecisionDTO("not needed"), secondAdmin).getBody().getStatus());
        assertEquals("APPROVED", approve(first.getId(), admin).getStatus());
        refused(() -> approve(first.getId(), admin));

        // Completed: the latest-due bill is due again by the amount, the payment stays PAID.
        as(inst, teacher);
        refused(() -> refunds.complete(first.getId(), RefundCompleteDTO.builder().refundDate(today).build(), teacher));
        refused(() -> complete(first.getId(), "CASH", today.minusDays(5), teacher));
        FeeRefundDTO done = complete(first.getId(), "cash", today, teacher);
        assertEquals("COMPLETED", done.getStatus());
        assertEquals("CASH", done.getRefundMode());
        assertEquals(today, done.getRefundDate());
        assertEquals("PAID", payment(paid).get("payment_status"));
        same("1000", (BigDecimal) bill(billIds.get(0)).get("amount_paid"));
        same("500", (BigDecimal) bill(billIds.get(1)).get("amount_paid"));
        assertEquals("PARTIAL_PAID", bill(billIds.get(1)).get("status"));
        Map<String, Object> refundRow = allocations(paid).stream().filter(r -> "REFUND".equals(r.get("transaction_type")))
                .findFirst().orElseThrow();
        same("-500", (BigDecimal) refundRow.get("amount_allocated"));
        assertEquals(billIds.get(1), refundRow.get("student_fee_payment_id"));
        refused(() -> complete(first.getId(), "CASH", today, teacher));
        // This route booked no ledger credit for the payment, so none is reversed.
        same("0", ledger(h(5), "CREDIT_REVERSAL"));

        // Reports: collected is what it was; refunded stands beside it.
        assertEquals(kpiCollected, kpis().getCollected(), 0.001);
        assertEquals(500.0, kpis().getRefunded(), 0.001);
        assertEquals(0, cashMode.compareTo(modeTotal("CASH")));
        same("500", collectionDashboard().getRefundedToDate());
        as(inst, admin);
        RefundSummaryDTO summary = refunds.summary(inst, null, today, today, admin).getBody();
        same("500", summary.getRefunded());
        assertEquals(1, summary.getCount());
        assertEquals(1, summary.getRows().size());
        assertEquals("CASH", summary.getRows().get(0).getRefundMode());
        assertNull(summary.getRows().get(0).getSubOrgId());
        // The day's cash: what was collected less what was paid back out.
        as(inst, admin);
        DayPreviewDTO day = dayClose.preview(inst, null, today, admin).getBody();
        same("500", day.getExpected().getCashRefunded());
        same(day.getExpected().getCashCollected().subtract(n("500")).toPlainString(), day.getExpected().getExpectedCash());
        assertTrue(day.getExpected().getCashCollected().compareTo(n("2000")) >= 0);
        // A day with no cash refund shows the figures as before.
        as(inst, admin);
        assertNull(dayClose.preview(inst, null, today.minusDays(1), admin).getBody().getExpected().getCashRefunded());

        // The rest, on chosen bills: a full refund in two parts. Then nothing is left.
        refused(() -> requestRefund(paid, "1500", teacher, RefundBillDTO.builder().studentFeePaymentId(billIds.get(1))
                .amount(n("600")).build(), RefundBillDTO.builder().studentFeePaymentId(billIds.get(0)).amount(n("900")).build()));
        refused(() -> requestRefund(paid, "1500", teacher, RefundBillDTO.builder().studentFeePaymentId(billIds.get(0))
                .amount(n("1000")).build()));
        FeeRefundDTO rest = requestRefund(paid, "1500", teacher,
                RefundBillDTO.builder().studentFeePaymentId(billIds.get(0)).amount(n("1000")).build(),
                RefundBillDTO.builder().studentFeePaymentId(billIds.get(1)).amount(n("500")).build());
        approve(rest.getId(), admin);
        complete(rest.getId(), "UPI", today, admin);
        same("0", (BigDecimal) bill(billIds.get(0)).get("amount_paid"));
        same("0", (BigDecimal) bill(billIds.get(1)).get("amount_paid"));
        same("0", describe(paid).getRefundableBalance());
        same("2000", describe(paid).getRefundedAmount());
        assertTrue(refused(() -> requestRefund(paid, "1", teacher)).getMessage().contains("Nothing is left"));
        assertEquals("PAID", payment(paid).get("payment_status"));
        assertEquals(2000.0, kpis().getRefunded(), 0.001);
        // A refunded payment is not voided, deleted or returned.
        as(inst, admin);
        assertTrue(refused(() -> voidService.voidPayment(paid, inst, "x", admin.getUserId())).getMessage().contains("refund"));
        as(inst, admin);
        assertThrows(VacademyException.class, () -> deletionService.deletePayment(paid, inst, admin.getUserId()));
        refused(() -> bounce(paid, null, teacher));

        // A plan payment had a ledger credit: the refund takes its amount back out, once.
        String planPaid = planPayment(h(6), 900, today, "UPI", teacher);
        same("900", ledger(h(6), "CREDIT_PAYMENT"));
        FeeRefundDTO part = requestRefund(planPaid, "300", teacher);
        approve(part.getId(), admin);
        complete(part.getId(), "UPI", today, teacher);
        same("300", ledger(h(6), "CREDIT_REVERSAL"));
        same("600", describe(planPaid).getRefundableBalance());
        FeeRefundDTO more = requestRefund(planPaid, "600", teacher);
        approve(more.getId(), admin);
        complete(more.getId(), "UPI", today, teacher);
        same("900", ledger(h(6), "CREDIT_REVERSAL"));

        // A voided payment is not refunded.
        String mistaken = pay(h(3), "400", today, "CASH", admin, List.of(bills(h(3)).get(0)));
        as(inst, admin);
        voidService.voidPayment(mistaken, inst, "entered twice", admin.getUserId());
        assertTrue(refused(() -> requestRefund(mistaken, "100", teacher)).getMessage().contains("paid payment"));

        // The refund date passes the period lock and a closed day.
        String later = pay(h(3), "600", today, "CASH", admin, List.of(bills(h(3)).get(0)));
        FeeRefundDTO held = requestRefund(later, "200", teacher);
        approve(held.getId(), admin);
        feeControl(Map.of("refunds", true, "dayClose", true, "allowFutureDatedPayments", false));
        assertTrue(refused(() -> complete(held.getId(), "CASH", today.plusDays(1), teacher)).getMessage().contains("after today"));
        feeControl(Map.of("refunds", true, "dayClose", true));
        as(inst, admin);
        DayCloseDTO closedToday = dayClose.close(CloseDayRequestDTO.builder().instituteId(inst).businessDate(today).build(), admin).getBody();
        // The stored close carries the cash paid back out.
        same(day.getExpected().getCashRefunded().toPlainString(), closedToday.getExpected().getCashRefunded());
        assertTrue(refused(() -> complete(held.getId(), "CASH", today, teacher)).getMessage().contains("closed"));
        assertEquals("APPROVED", db.queryForObject("SELECT status FROM fee_refund WHERE id = ?", String.class, held.getId()));
        same("600", (BigDecimal) db.queryForObject("SELECT amount_paid FROM student_fee_payment WHERE id = ?", BigDecimal.class,
                bills(h(3)).get(0)));
        as(inst, admin);
        dayClose.reopen(closedToday.getId(), new ReopenDayRequestDTO("refund to pay"), admin);
        assertEquals("COMPLETED", complete(held.getId(), "CASH", today, teacher).getStatus());

        // Centre staff: their own centre's payments only.
        setting("CENTRE_SETTING", "Centres", Map.of("scopeFinanceToCentre", true, "centreCollection", true));
        String ofCentreA = pay(a(5), "300", today, "CASH", admin, List.of(bills(a(5)).get(1)));
        String ofCentreB = pay(b(4), "300", today, "CASH", admin, List.of(bills(b(4)).get(0)));
        assertEquals(centreA, payment(ofCentreA).get("sub_org_id"));
        assertThrows(ForbiddenException.class, () -> requestRefund(ofCentreB, "100", centreStaff));
        assertThrows(ForbiddenException.class, () -> bounce(ofCentreB, null, centreStaff));
        as(inst, centreStaff);
        assertThrows(ForbiddenException.class, () -> refunds.describe(ofCentreB, inst, centreStaff));
        assertThrows(ForbiddenException.class, () -> requestRefund(paid, "1", centreStaff));
        FeeRefundDTO centreAsk = requestRefund(ofCentreA, "100", centreStaff);
        assertEquals(centreA, centreAsk.getSubOrgId());
        requestRefund(ofCentreB, "100", teacher);
        as(inst, centreStaff);
        List<FeeRefundDTO> seen = refunds.list(inst, null, null, null, centreStaff).getBody();
        assertFalse(seen.isEmpty());
        assertTrue(seen.stream().allMatch(r -> centreA.equals(r.getSubOrgId())));
        // A centre's staff do not decide (they hold no approver role here).
        assertThrows(ForbiddenException.class, () -> approve(centreAsk.getId(), centreStaff));
        approve(centreAsk.getId(), admin);
        complete(centreAsk.getId(), "CASH", today, centreStaff);
        as(inst, admin);
        RefundSummaryDTO byCentre = refunds.summary(inst, List.of(centreA), today, today, admin).getBody();
        same("100", byCentre.getRefunded());
        assertEquals(centreA, byCentre.getByCentre().get(0).getSubOrgId());
        as(inst, admin);
        DayPreviewDTO centreDay = dayClose.preview(inst, centreA, today, admin).getBody();
        same("100", centreDay.getExpected().getCashRefunded());
        setting("CENTRE_SETTING", "Centres", Map.of("scopeFinanceToCentre", false));

        // A gateway payment: the refund is a record (the money goes back outside), same steps.
        String online = id();
        db.update("INSERT INTO payment_log (id, status, payment_status, user_id, vendor, payment_amount, currency, date, "
                + "user_plan_id, created_at) VALUES (?, 'ACTIVE', 'PAID', ?, 'RAZORPAY', 800, 'INR', CURRENT_DATE, ?, now())",
                online, h(4), planOf.get(h(4)));
        FeeRefundDTO onlineAsk = requestRefund(online, "800", teacher);
        approve(onlineAsk.getId(), admin);
        assertEquals("COMPLETED", complete(onlineAsk.getId(), "GATEWAY", today, teacher).getStatus());
        assertEquals("PAID", payment(online).get("payment_status"));
        same("0", describe(online).getRefundableBalance());

        // Access: staff of the institute only.
        as(inst, rootLearner);
        assertThrows(ForbiddenException.class, () -> refunds.list(inst, null, null, null, rootLearner));
        as(otherInst, otherAdmin);
        assertThrows(ForbiddenException.class, () -> refunds.list(inst, null, null, null, otherAdmin));
        as(otherInst, otherAdmin);
        assertThrows(ForbiddenException.class, () -> refunds.request(RefundRequestDTO.builder().instituteId(otherInst)
                .paymentLogId(later).amount(n("1")).reason("x").build(), otherAdmin));
    }

    // ------------------------------------------------------------------ 5. the complete void

    @Test
    @Order(5)
    void aVoidAlsoMarksTheReceiptAndClearsTheLeftoverOnceTheInstituteAsksForIt() {
        feeControl(Map.of("fullVoidUnwind", true));
        String billId = bills(a(4)).get(1);
        String paid = pay(a(4), "1300", today, "CASH", admin, List.of(billId));
        List<Map<String, Object>> issued = receipts(a(4));
        assertEquals(2, issued.size());
        assertEquals(300.0, ((Number) payment(paid).get("unallocated_amount")).doubleValue());
        as(inst, admin);
        voidService.voidPayment(paid, inst, "entered twice", admin.getUserId());
        assertEquals("VOIDED", payment(paid).get("payment_status"));
        assertNull(payment(paid).get("unallocated_amount"));
        List<Map<String, Object>> after = receipts(a(4));
        assertEquals("GENERATED", after.get(0).get("status"), "the earlier payment's receipt is not touched");
        assertEquals("REJECTED", after.get(1).get("status"));

        // A receipt issued before the payment id was kept with it is still found, by what it covers.
        String older = pay(a(4), "500", today, "CASH", admin, List.of(billId));
        String olderReceipt = (String) receipts(a(4)).get(2).get("id");
        db.update("UPDATE invoice SET invoice_data_json = REPLACE(invoice_data_json, '\"payment_log_id\"', '\"was\"') WHERE id = ?",
                olderReceipt);
        as(inst, admin);
        voidService.voidPayment(older, inst, "entered twice", admin.getUserId());
        assertEquals("REJECTED", db.queryForObject("SELECT status FROM invoice WHERE id = ?", String.class, olderReceipt));
        feeControl(Map.of());
    }

    // ------------------------------------------------------------------ 6. enrolments that record a payment today

    @Autowired private vacademy.io.admin_core_service.features.admission.service.SchoolEnrollService schoolEnrol;
    @Autowired private vacademy.io.admin_core_service.features.institute_learner.service.AdminDirectEnrollService adminEnrol;

    private static boolean saysClosed(Throwable e) {
        return e.getMessage() != null && e.getMessage().contains("is closed");
    }

    @Test
    @Order(6)
    void anEnrolmentThatRecordsAPaymentIsRefusedBeforeAnythingIsCreatedWhenTodayIsClosed() {
        feeControl(Map.of("dayClose", true));
        as(inst, admin);
        DayCloseDTO closed = dayClose.close(CloseDayRequestDTO.builder().instituteId(inst).businessDate(today).build(), admin).getBody();

        // School enrolment with an offline payment.
        String schoolLearner = "l-school-" + run;
        vacademy.io.admin_core_service.features.admission.dto.SchoolEnrollRequestDTO school =
                new vacademy.io.admin_core_service.features.admission.dto.SchoolEnrollRequestDTO();
        school.setUser(user(schoolLearner));
        school.setInstituteId(inst);
        school.setPackageSessionId(batchHo);
        school.setEnrollInviteId(inviteHo);
        school.setPaymentOptionId(paymentOption);
        school.setCpoId(cpo);
        vacademy.io.admin_core_service.features.admission.dto.SchoolPaymentDTO offline =
                new vacademy.io.admin_core_service.features.admission.dto.SchoolPaymentDTO();
        offline.setPaymentMode("OFFLINE");
        offline.setAmount(n("500"));
        school.setSchoolPayment(offline);
        as(inst, admin);
        assertTrue(saysClosed(refused(() -> schoolEnrol.enrollStudent(school))));

        // Admin enrolment with a payment recorded by hand.
        String directLearner = "l-direct-" + run;
        vacademy.io.common.auth.dto.learner.LearnerPackageSessionsEnrollDTO enrol =
                new vacademy.io.common.auth.dto.learner.LearnerPackageSessionsEnrollDTO();
        enrol.setPackageSessionIds(List.of(batchHo));
        enrol.setEnrollInviteId(inviteHo);
        enrol.setPaymentOptionId(paymentOption);
        vacademy.io.common.payment.dto.PaymentInitiationRequestDTO byHand = new vacademy.io.common.payment.dto.PaymentInitiationRequestDTO();
        byHand.setManualRequest(new vacademy.io.common.payment.dto.ManualPaymentDTO());
        enrol.setPaymentInitiationRequest(byHand);
        vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO direct = new vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO();
        direct.setUser(user(directLearner));
        direct.setInstituteId(inst);
        direct.setLearnerPackageSessionEnroll(enrol);
        as(inst, admin);
        assertTrue(saysClosed(refused(() -> adminEnrol.adminEnrollLearner(direct, admin))));

        // Refused before the account, the plan or the enrolment existed.
        org.mockito.Mockito.verify(authService, org.mockito.Mockito.never()).createUserFromAuthService(any(), any(), anyBoolean());
        for (String learner : List.of(schoolLearner, directLearner)) {
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM user_plan WHERE user_id = ?", Integer.class, learner));
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM student_session_institute_group_mapping WHERE user_id = ?",
                    Integer.class, learner));
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM payment_log WHERE user_id = ?", Integer.class, learner));
        }

        // The same enrolment without a payment is not held back by the closed day ...
        school.setSchoolPayment(null);
        as(inst, admin);
        try {
            schoolEnrol.enrollStudent(school);
        } catch (RuntimeException e) {
            assertFalse(saysClosed(e), e.getMessage());
        }
        // ... and with the day reopened, or the setting gone, the payment is not held back either.
        as(inst, admin);
        dayClose.reopen(closed.getId(), new ReopenDayRequestDTO("more to record"), admin);
        as(inst, admin);
        try {
            adminEnrol.adminEnrollLearner(direct, admin);
        } catch (RuntimeException e) {
            assertFalse(saysClosed(e), e.getMessage());
        }
        feeControl(Map.of());
    }

    // ------------------------------------------------------------------ 7. rights, withdrawals, the summary, both ways of recording

    @Autowired private vacademy.io.admin_core_service.features.fee_control.controller.FeeControlMeController whatMayIDo;

    private vacademy.io.admin_core_service.features.fee_control.dto.FeeControlMeDTO me(CustomUserDetails who) {
        as(inst, who);
        vacademy.io.admin_core_service.features.fee_control.dto.FeeControlMeDTO answer = whatMayIDo.me(inst, who).getBody();
        assertNotNull(answer);
        return answer;
    }

    private static void nothingAllowed(vacademy.io.admin_core_service.features.fee_control.dto.FeeControlMeDTO me) {
        assertFalse(me.isCanDecide());
        assertFalse(me.isCanManageLock());
        assertFalse(me.isCanReopenDay());
        assertFalse(me.isCanCloseInstituteLevel());
        assertFalse(me.isCanViewRefunds());
        assertFalse(me.isCanRequestRefund());
        assertTrue(me.getCloseCentres().isEmpty());
    }

    private RefundSummaryDTO summaryOf(LocalDate day, List<String> centres, CustomUserDetails who) {
        as(inst, who);
        return refunds.summary(inst, centres, day, day, who).getBody();
    }

    private static String codeOf(VacademyException refusal) {
        return refusal instanceof vacademy.io.admin_core_service.features.fee_control.service.FeeControlRefusal coded
                ? coded.getCode() : null;
    }

    @Test
    @Order(7)
    void rightsAreAnsweredOnceWithdrawalsFreeTheBalanceAndTheSummaryStandsOnTheDayCloseFooting() {
        learner(a(20), inst, batchA, inviteHo, paymentOption, cpo, centreA);
        learner(b(20), inst, batchB, inviteHo, paymentOption, cpo, centreB);
        learner(h(20), inst, batchHo, inviteHo, paymentOption, cpo, null);
        learner(h(21), inst, batchHo, inviteHo, paymentOption, cpo, null);
        setting("CENTRE_SETTING", "Centres", Map.of("scopeFinanceToCentre", false, "centreCollection", false));
        approvalRoles(List.of());

        // ---- What may I do, with every switch off: answered, never refused.
        feeControl(Map.of());
        var adminOff = me(admin);
        assertTrue(adminOff.isCanManageLock());
        assertTrue(adminOff.isCanDecide());
        assertFalse(adminOff.isCanReopenDay());
        assertFalse(adminOff.isCanCloseInstituteLevel());
        assertFalse(adminOff.isCanViewRefunds());
        assertFalse(adminOff.isCanRequestRefund());
        assertTrue(adminOff.getCloseCentres().isEmpty());
        nothingAllowed(me(teacher));
        nothingAllowed(me(centreStaff));
        nothingAllowed(me(rootLearner));
        nothingAllowed(me(rootTeacher));
        as(otherInst, otherAdmin);
        nothingAllowed(whatMayIDo.me(inst, otherAdmin).getBody());
        as(inst, admin);
        nothingAllowed(whatMayIDo.me(null, admin).getBody());
        as(inst, admin);
        nothingAllowed(whatMayIDo.me(inst, null).getBody());

        // ---- With refunds and day close on.
        feeControl(Map.of("refunds", true, "dayClose", true));
        var adminOn = me(admin);
        assertTrue(adminOn.isCanReopenDay());
        assertTrue(adminOn.isCanCloseInstituteLevel());
        assertTrue(adminOn.isCanViewRefunds());
        assertTrue(adminOn.isCanRequestRefund());
        assertEquals(Set.of(centreA, centreB),
                adminOn.getCloseCentres().stream().map(c -> c.getId()).collect(java.util.stream.Collectors.toSet()));
        assertTrue(adminOn.getCloseCentres().stream().anyMatch(c -> ("Centre A " + run).equals(c.getName())));
        // Head-office staff with no centre: may record (so may ask for a refund), reads no lists, closes nothing.
        var teacherOn = me(teacher);
        assertFalse(teacherOn.isCanDecide());
        assertFalse(teacherOn.isCanManageLock());
        assertFalse(teacherOn.isCanViewRefunds());
        assertTrue(teacherOn.isCanRequestRefund());
        assertTrue(teacherOn.getCloseCentres().isEmpty());
        assertFalse(teacherOn.isCanCloseInstituteLevel());
        // The root flag gives nothing.
        assertFalse(me(rootTeacher).isCanDecide());
        assertFalse(me(rootTeacher).isCanViewRefunds());
        nothingAllowed(me(rootLearner));
        // A centre's staff while the institute does not let centres collect: nothing.
        nothingAllowed(me(centreStaff));

        LocalDate day = today.minusDays(7);
        String centrePaid = pay(a(20), "1000", day, "CASH", admin, List.of(bills(a(20)).get(0)));
        String centreReceipt = (String) receipts(a(20)).get(0).get("id");

        // ---- Reading refunds: the same people who collect or close for the centre, or who decide.
        as(inst, centreStaff);
        assertThrows(ForbiddenException.class, () -> refunds.list(inst, null, null, null, centreStaff));
        as(inst, centreStaff);
        assertThrows(ForbiddenException.class, () -> refunds.summary(inst, null, day, day, centreStaff));
        as(inst, centreStaff);
        assertThrows(ForbiddenException.class, () -> refunds.describe(centrePaid, inst, centreStaff));
        as(inst, centreStaff);
        assertTrue(refunds.standing(new vacademy.io.admin_core_service.features.fee_control.dto.PaymentStandingRequestDTO(inst,
                List.of(centrePaid)), centreStaff).getBody().isEmpty());
        as(inst, teacher);
        assertThrows(ForbiddenException.class, () -> refunds.list(inst, null, null, null, teacher));
        as(inst, teacher);
        assertThrows(ForbiddenException.class, () -> refunds.summary(inst, null, day, day, teacher));
        as(inst, rootTeacher);
        assertThrows(ForbiddenException.class, () -> refunds.list(inst, null, null, null, rootTeacher));
        // Someone who decides reads them.
        approvalRoles(List.of("ACCOUNTS HEAD"));
        as(inst, approver);
        assertNotNull(refunds.list(inst, null, null, null, approver).getBody());
        assertTrue(me(approver).isCanViewRefunds());
        assertTrue(me(approver).isCanDecide());
        assertFalse(me(admin).isCanDecide(), "with roles configured the admin decides only when the list names ADMIN");
        approvalRoles(List.of());
        // Once the institute lets its centres collect, the centre's staff read and close their own centre.
        setting("CENTRE_SETTING", "Centres", Map.of("scopeFinanceToCentre", false, "centreCollection", true));
        var centreOn = me(centreStaff);
        assertTrue(centreOn.isCanViewRefunds());
        assertTrue(centreOn.isCanRequestRefund());
        assertFalse(centreOn.isCanCloseInstituteLevel());
        assertFalse(centreOn.isCanReopenDay());
        assertFalse(centreOn.isCanDecide());
        assertEquals(List.of(centreA), centreOn.getCloseCentres().stream().map(c -> c.getId()).toList());
        as(inst, centreStaff);
        assertNotNull(refunds.describe(centrePaid, inst, centreStaff).getBody());
        as(inst, centreStaff);
        assertNotNull(dayClose.preview(inst, centreA, day, centreStaff).getBody());
        as(inst, centreStaff);
        assertThrows(ForbiddenException.class, () -> dayClose.preview(inst, centreB, day, centreStaff));

        // ---- The summary: collected, refunded and net on the footing of day close.
        String planPaid = planPayment(a(20), 500, day, "UPI", admin);
        pay(b(20), "700", day, "CHEQUE", admin, List.of(bills(b(20)).get(0)));
        String headOfficePaid = pay(h(20), "400", day, "CASH", admin, List.of(bills(h(20)).get(0)));
        String returnedCheque = pay(h(20), "300", day, "CHEQUE", admin, List.of(bills(h(20)).get(1)));
        bounce(returnedCheque, null, admin);
        String mistaken = pay(a(20), "200", day, "CASH", admin, List.of(bills(a(20)).get(1)));
        as(inst, admin);
        voidService.voidPayment(mistaken, inst, "entered twice", admin.getUserId());
        String online = id();
        db.update("INSERT INTO payment_log (id, status, payment_status, user_id, vendor, payment_amount, currency, date, "
                + "user_plan_id, created_at) VALUES (?, 'ACTIVE', 'PAID', ?, 'RAZORPAY', 250, 'INR', ?, ?, now())",
                online, h(20), java.sql.Date.valueOf(day), planOf.get(h(20)));
        FeeRefundDTO ofCentre = requestRefund(centrePaid, "150", admin);
        approve(ofCentre.getId(), secondAdmin);
        complete(ofCentre.getId(), "CASH", day, admin);
        FeeRefundDTO ofOnline = requestRefund(online, "100", admin);
        approve(ofOnline.getId(), secondAdmin);
        complete(ofOnline.getId(), "GATEWAY", day, admin);

        RefundSummaryDTO all = summaryOf(day, null, admin);
        same("2600", all.getCollected());
        assertEquals(4, all.getCollectedCount());
        same("300", all.getReturned());
        assertEquals(1, all.getReturnedCount());
        same("250", all.getRefunded());
        assertEquals(2, all.getRefundedCount());
        assertEquals(2, all.getCount());
        same("100", all.getRefundedOutsideCollected());
        same("2450", all.getNet());
        assertEquals("Asia/Kolkata", all.getTimeZone());
        // The same payments, the same day and the same centres as the day previews.
        BigDecimal previews = BigDecimal.ZERO;
        for (String centre : java.util.Arrays.asList(centreA, centreB, null)) {
            as(inst, admin);
            previews = previews.add(dayClose.preview(inst, centre, day, admin).getBody().getExpected().getTotalAmount());
        }
        same(previews.toPlainString(), all.getCollected());
        // Both ways of recording are in it.
        as(inst, admin);
        List<String> previewed = dayClose.preview(inst, centreA, day, admin).getBody().getPayments().stream()
                .map(p -> p.getPaymentLogId()).toList();
        assertTrue(previewed.contains(centrePaid) && previewed.contains(planPaid));

        RefundSummaryDTO ofA = summaryOf(day, List.of(centreA), admin);
        same("1500", ofA.getCollected());
        same("150", ofA.getRefunded());
        same("1350", ofA.getNet());
        same("0", ofA.getReturned());
        RefundSummaryDTO ofB = summaryOf(day, List.of(centreB), admin);
        same("700", ofB.getCollected());
        same("0", ofB.getRefunded());
        same("700", ofB.getNet());
        RefundSummaryDTO ofHeadOffice = summaryOf(day,
                List.of(vacademy.io.admin_core_service.features.centre.service.CentreFilter.NO_CENTRE), admin);
        same("400", ofHeadOffice.getCollected());
        same("300", ofHeadOffice.getReturned());
        same("100", ofHeadOffice.getRefunded());
        same("100", ofHeadOffice.getRefundedOutsideCollected());
        same("400", ofHeadOffice.getNet());
        // A branch at a time adds up to no branch picked.
        same(all.getCollected().toPlainString(), ofA.getCollected().add(ofB.getCollected()).add(ofHeadOffice.getCollected()));
        same(all.getRefunded().toPlainString(), ofA.getRefunded().add(ofB.getRefunded()).add(ofHeadOffice.getRefunded()));
        same(all.getNet().toPlainString(), ofA.getNet().add(ofB.getNet()).add(ofHeadOffice.getNet()));
        same(all.getReturned().toPlainString(), ofA.getReturned().add(ofB.getReturned()).add(ofHeadOffice.getReturned()));
        // Per centre inside the one answer.
        assertEquals(3, all.getByCentre().size());
        var rowOfA = all.getByCentre().stream().filter(r -> centreA.equals(r.getSubOrgId())).findFirst().orElseThrow();
        same("1500", rowOfA.getCollected());
        same("150", rowOfA.getRefunded());
        same("1350", rowOfA.getNet());
        assertEquals(2, rowOfA.getCollectedCount());
        // The centre's own staff get their centre whatever they ask for.
        same("1500", summaryOf(day, null, centreStaff).getCollected());
        same("0", summaryOf(day, List.of(centreB), centreStaff).getCollected());
        same("0", summaryOf(day, List.of(centreB), centreStaff).getRefunded());
        // A day with nothing.
        RefundSummaryDTO empty = summaryOf(today.minusDays(30), null, admin);
        same("0", empty.getCollected());
        same("0", empty.getNet());
        assertEquals(0, empty.getCollectedCount());

        // ---- A payment recorded against instalments is reached by its own id and by its receipt's.
        as(inst, admin);
        RefundablePaymentDTO byReceipt = refunds.describe(centreReceipt, inst, admin).getBody();
        assertEquals(centrePaid, byReceipt.getPaymentLogId());
        same("850", byReceipt.getRefundableBalance());
        // A payment of another institute is never answered about.
        String elsewhere = id();
        db.update("INSERT INTO payment_log (id, status, payment_status, user_id, vendor, payment_amount, currency, date, "
                + "user_plan_id, created_at) VALUES (?, 'ACTIVE', 'PAID', ?, 'OFFLINE', 900, 'INR', CURRENT_DATE, ?, now())",
                elsewhere, o(1), planOf.get(o(1)));
        as(inst, admin);
        var standings = refunds.standing(new vacademy.io.admin_core_service.features.fee_control.dto.PaymentStandingRequestDTO(inst,
                List.of(centrePaid, centreReceipt, planPaid, returnedCheque, mistaken, online, "no-such-id", elsewhere)),
                admin).getBody();
        Map<String, vacademy.io.admin_core_service.features.fee_control.dto.PaymentStandingDTO> standing = new LinkedHashMap<>();
        standings.forEach(row -> standing.put(row.getId(), row));
        assertEquals(Set.of(centrePaid, centreReceipt, planPaid, returnedCheque, mistaken, online), standing.keySet());
        assertEquals(centrePaid, standing.get(centreReceipt).getPaymentLogId());
        assertEquals("PARTLY_REFUNDED", standing.get(centrePaid).getRefundState());
        same("150", standing.get(centrePaid).getRefundedAmount());
        assertEquals(List.of(ofCentre.getId()), standing.get(centrePaid).getCompletedRefundIds());
        assertTrue(standing.get(planPaid).getCompletedRefundIds().isEmpty());
        same("850", standing.get(centrePaid).getNetAmount());
        assertTrue(standing.get(centrePaid).isRefundOnRecord());
        assertTrue(standing.get(centrePaid).isCanRequestRefund());
        assertFalse(standing.get(centrePaid).isCanMarkReturned());
        assertFalse(standing.get(centrePaid).isInAccountHistory());
        assertTrue(standing.get(centrePaid).isHandRecorded());
        assertEquals("NONE", standing.get(planPaid).getRefundState());
        assertTrue(standing.get(planPaid).isInAccountHistory());
        assertTrue(standing.get(planPaid).isCanRequestRefund());
        assertTrue(standing.get(planPaid).isCanMarkReturned());
        assertEquals("RETURNED", standing.get(returnedCheque).getRefundState());
        same("0", standing.get(returnedCheque).getNetAmount());
        assertFalse(standing.get(returnedCheque).isCanRequestRefund());
        assertFalse(standing.get(returnedCheque).isCanMarkReturned());
        assertFalse(standing.get(mistaken).isCanRequestRefund());
        assertFalse(standing.get(online).isHandRecorded());
        assertFalse(standing.get(online).isCanMarkReturned());
        // The learner's payments, both ways of recording, the voided one left out.
        as(inst, admin);
        List<String> ofLearner = refunds.standingOfLearner(inst, a(20), admin).getBody().stream()
                .map(row -> row.getPaymentLogId()).toList();
        assertEquals(Set.of(centrePaid, planPaid), Set.copyOf(ofLearner));
        as(otherInst, otherAdmin);
        assertThrows(ForbiddenException.class, () -> refunds.standingOfLearner(inst, a(20), otherAdmin));
        // A refund asked for by the receipt's id lands on the payment.
        FeeRefundDTO viaReceipt = requestRefund(centreReceipt, "50", teacher);
        assertEquals(centrePaid, viaReceipt.getPaymentLogId());
        // A receipt issued before it carried its payment's id is found by what it covers.
        String olderPaid = pay(b(20), "300", today, "CASH", admin, List.of(bills(b(20)).get(1)));
        String olderReceipt = (String) receipts(b(20)).get(1).get("id");
        db.update("UPDATE invoice SET invoice_data_json = REPLACE(invoice_data_json, '\"payment_log_id\"', '\"was\"') WHERE id = ?",
                olderReceipt);
        as(inst, admin);
        assertEquals(olderPaid, refunds.describe(olderReceipt, inst, admin).getBody().getPaymentLogId());
        // Marked returned by the receipt's id.
        as(inst, admin);
        FeeRefundDTO returnedViaReceipt = refunds.bounce(BounceRequestDTO.builder().instituteId(inst).paymentLogId(olderReceipt)
                .reason("cheque returned").build(), admin).getBody();
        assertEquals(olderPaid, returnedViaReceipt.getPaymentLogId());
        assertEquals("BOUNCED", payment(olderPaid).get("payment_status"));
        // An id that is neither is still "not found"; another institute's receipt is not resolved.
        as(inst, admin);
        assertEquals("NOT_FOUND", codeOf(refused(() -> refunds.describe("no-such-id", inst, admin))));

        // ---- Withdrawing a request.
        same("800", describe(centrePaid).getRefundableBalance());
        as(inst, teacherTwo);
        assertThrows(ForbiddenException.class, () -> refunds.withdraw(viaReceipt.getId(), null, teacherTwo));
        as(inst, teacher);
        FeeRefundDTO withdrawn = refunds.withdraw(viaReceipt.getId(), new RefundDecisionDTO("asked for the wrong amount"), teacher).getBody();
        assertEquals("REJECTED", withdrawn.getStatus());
        assertTrue(withdrawn.isWithdrawn());
        assertEquals("WITHDRAWN: asked for the wrong amount", withdrawn.getDecisionNote());
        assertEquals(teacher.getUserId(), withdrawn.getDecidedBy());
        same("850", describe(centrePaid).getRefundableBalance());
        same("0", describe(centrePaid).getPendingAmount());
        as(inst, teacher);
        assertEquals("WRONG_STATUS", codeOf(refused(() -> refunds.withdraw(viaReceipt.getId(), null, teacher))));
        // The only decider raised one: it cannot be decided by them, and can now be taken back.
        FeeRefundDTO ownAsk = requestRefund(headOfficePaid, "400", admin);
        assertEquals("OWN_REQUEST", codeOf(refused(() -> approve(ownAsk.getId(), admin))));
        same("0", describe(headOfficePaid).getRefundableBalance());
        as(inst, admin);
        FeeRefundDTO takenBack = refunds.withdraw(ownAsk.getId(), null, admin).getBody();
        assertTrue(takenBack.isWithdrawn());
        assertEquals("WITHDRAWN", takenBack.getDecisionNote());
        same("400", describe(headOfficePaid).getRefundableBalance());
        // A withdrawn request no longer blocks a void or a return of the payment.
        as(inst, admin);
        assertFalse(refunds.standing(new vacademy.io.admin_core_service.features.fee_control.dto.PaymentStandingRequestDTO(inst,
                List.of(headOfficePaid)), admin).getBody().get(0).isRefundOnRecord());
        // An admin takes back someone else's waiting request; an ordinary rejection is not "withdrawn".
        FeeRefundDTO byTeacher = requestRefund(headOfficePaid, "100", teacher);
        as(inst, admin);
        assertTrue(refunds.withdraw(byTeacher.getId(), null, admin).getBody().isWithdrawn());
        FeeRefundDTO rejected = requestRefund(headOfficePaid, "100", teacher);
        as(inst, admin);
        assertFalse(refunds.reject(rejected.getId(), new RefundDecisionDTO("not due"), admin).getBody().isWithdrawn());
        // Once approved it is no longer the requester's to take back.
        FeeRefundDTO approved = requestRefund(headOfficePaid, "100", teacher);
        approve(approved.getId(), admin);
        as(inst, teacher);
        assertEquals("WRONG_STATUS", codeOf(refused(() -> refunds.withdraw(approved.getId(), null, teacher))));

        // ---- Refusals carry their code.
        as(inst, admin);
        assertEquals("REFUND_ON_RECORD", codeOf(refused(() -> voidService.voidPayment(centrePaid, inst, "x", admin.getUserId()))));
        assertEquals("AMOUNT_NOT_REFUNDABLE", codeOf(refused(() -> requestRefund(centrePaid, "5000", teacher))));
        as(inst, admin);
        DayCloseDTO closed = dayClose.close(CloseDayRequestDTO.builder().instituteId(inst).subOrgId(centreA).businessDate(day).build(),
                admin).getBody();
        as(inst, admin);
        assertEquals("DAY_CLOSED", codeOf(refused(() -> dayClose.close(CloseDayRequestDTO.builder().instituteId(inst)
                .subOrgId(centreA).businessDate(day).build(), admin))));
        assertEquals("DAY_CLOSED", codeOf(refused(() -> pay(a(20), "100", day, "CASH", admin, List.of(bills(a(20)).get(2))))));
        as(inst, admin);
        dayClose.reopen(closed.getId(), new ReopenDayRequestDTO("more to record"), admin);
        as(inst, admin);
        periodLock.set(new SetPeriodLockRequestDTO(inst, day, "books"), admin);
        assertEquals("PERIOD_LOCKED", codeOf(refused(() -> pay(a(20), "100", day, "CASH", admin, List.of(bills(a(20)).get(2))))));
        as(inst, admin);
        periodLock.release(new ReleasePeriodLockRequestDTO(inst), admin);
        feeControl(Map.of("refunds", true, "dayClose", true, "maxBackdateDays", 1, "allowFutureDatedPayments", false));
        assertEquals("BACKDATE_LIMIT", codeOf(refused(() -> pay(a(20), "100", day, "CASH", admin, List.of(bills(a(20)).get(2))))));
        assertEquals("FUTURE_DATE", codeOf(refused(() -> pay(a(20), "100", today.plusDays(1), "CASH", admin,
                List.of(bills(a(20)).get(2))))));
        feeControl(Map.of("dayClose", true));
        as(inst, admin);
        assertEquals("NOT_ENABLED", codeOf(refused(() -> refunds.list(inst, null, null, null, admin))));

        setting("CENTRE_SETTING", "Centres", Map.of("scopeFinanceToCentre", false));
        feeControl(Map.of());
    }

    // ------------------------------------------------------------------ 8. the receipt of a later payment on a part-paid bill

    @Test
    @Order(8)
    void theReceiptOfALaterPaymentShowsThatPaymentsModeAndReference() {
        feeControl(Map.of());
        String bill = bills(h(21)).get(0);
        vacademy.io.admin_core_service.features.fee_management.dto.ReceiptDetailsDTO first = payWithRemarks(h(21), bill, "400",
                "CASH", "Mode: Cash | Txn ID: FIRST-1");
        assertEquals("Cash", first.getPaymentMode());
        assertEquals("FIRST-1", first.getTransactionId());
        vacademy.io.admin_core_service.features.fee_management.dto.ReceiptDetailsDTO second = payWithRemarks(h(21), bill, "300",
                "CHEQUE", "Mode: Cheque | Txn ID: CHQ-2");
        assertEquals("Cheque", second.getPaymentMode());
        assertEquals("CHQ-2", second.getTransactionId());
        same("300", second.getAmountPaidNow());
        // The earlier receipt still reads its own payment.
        String firstReceipt = (String) receipts(h(21)).get(0).get("id");
        assertEquals("FIRST-1", feeTracking.buildReceiptDetails(firstReceipt).getTransactionId());
        // A receipt issued before it carried its payment's id reads the bill's first payment, as before.
        String secondReceipt = (String) receipts(h(21)).get(1).get("id");
        db.update("UPDATE invoice SET invoice_data_json = REPLACE(invoice_data_json, '\"payment_log_id\"', '\"was\"') WHERE id = ?",
                secondReceipt);
        assertEquals("FIRST-1", feeTracking.buildReceiptDetails(secondReceipt).getTransactionId());
    }

    private vacademy.io.admin_core_service.features.fee_management.dto.ReceiptDetailsDTO payWithRemarks(String learner, String bill,
            String amount, String mode, String remarks) {
        SelectiveAllocationRequest request = new SelectiveAllocationRequest();
        request.setInstituteId(inst);
        request.setStudentFeePaymentIds(List.of(bill));
        request.setAmount(new BigDecimal(amount));
        request.setRemarks(remarks);
        request.setPaymentDetails(OfflinePaymentDetailsDTO.builder().mode(mode).paymentDate(today).build());
        as(inst, admin);
        Object body = feeController.allocatePaymentForSelectedInstallments(learner, request, admin).getBody();
        return (vacademy.io.admin_core_service.features.fee_management.dto.ReceiptDetailsDTO) body;
    }
}
