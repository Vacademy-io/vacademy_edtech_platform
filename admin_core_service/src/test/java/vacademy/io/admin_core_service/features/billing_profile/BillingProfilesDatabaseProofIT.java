package vacademy.io.admin_core_service.features.billing_profile;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.LoggerFactory;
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
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.admin_core_service.AdminCoreServiceApplication;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.auth_service.service.AsyncEnrollmentEmailService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.billing_profile.controller.BillingProfileController;
import vacademy.io.admin_core_service.features.billing_profile.dto.BillingProfileDTO;
import vacademy.io.admin_core_service.features.billing_profile.dto.BillingProfileSnapshot;
import vacademy.io.admin_core_service.features.fee_management.controller.CpoSideViewController;
import vacademy.io.admin_core_service.features.fee_management.controller.FeeTrackingAdminController;
import vacademy.io.admin_core_service.features.fee_management.dto.ApplyCpoDiscountRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.DiscountSpecDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.ModifyInstallmentRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.RecordOfflinePaymentRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.SelectiveAllocationRequest;
import vacademy.io.admin_core_service.features.fee_management.dto.SplitInstallmentRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.service.FeeLedgerAllocationService;
import vacademy.io.admin_core_service.features.fee_management.service.StudentFeePaymentGenerationService;
import vacademy.io.admin_core_service.features.institute.dto.settings.GenericSettingRequest;
import vacademy.io.admin_core_service.features.institute.manager.InstituteSettingManager;
import vacademy.io.admin_core_service.features.invoice.dto.AdminCreateInvoiceRequestDTO;
import vacademy.io.admin_core_service.features.invoice.dto.AdminInvoiceLineItemRequestDTO;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.learner.dto.SubOrgEnrollRequestDTO;
import vacademy.io.admin_core_service.features.learner.service.SubOrgLearnerService;
import vacademy.io.admin_core_service.features.learner_management.dto.CpoEnrollmentConfigDTO;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification_service.service.PaymentNotificatonService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.media.dto.FileDetailsDTO;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

/**
 * Database-backed proof of billing profiles, collection rights and centre enrolment on a fee
 * plan: the real Spring context on a local Postgres whose schema came from the real Flyway
 * chain. Receipts and invoices are issued by the real services (the PDFs are read back as
 * text), with no profile, with an institute default profile, and with a centre's own profile;
 * concurrent issuing; a profile edit after issue; the collection rule through the controllers
 * with the setting off and on; and add-member with a fee plan.
 *
 * <p>Same harness, database preparation and launch command as ClassBoardDatabaseProofIT /
 * CentreOnRecordsDatabaseProofIT: skipped unless {@code COMMERCE_IT_PG_URL} names a database on
 * this machine; nothing leaves the machine. The tests run in order and build on each other.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(BillingProfilesDatabaseProofIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = BillingProfilesDatabaseProofIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BillingProfilesDatabaseProofIT {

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
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("BillingProfilesDatabaseProofIT")) continue;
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
        // Several documents are issued at once below; each issuer holds a connection while it waits.
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "24");
    }

    @Autowired private JdbcTemplate db;
    @Autowired private StudentFeePaymentGenerationService billGeneration;
    @Autowired private FeeLedgerAllocationService allocation;
    @Autowired private InvoiceService invoiceService;
    @Autowired private InstituteSettingManager instituteSettingManager;
    @Autowired private BillingProfileController profiles;
    @Autowired private CpoSideViewController sideView;
    @Autowired private FeeTrackingAdminController feeController;
    @Autowired private SubOrgLearnerService subOrgLearnerService;
    @Autowired private vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService paymentLogService;
    @Autowired private vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository userPlanRepository;

    @MockBean private AuthService authService;
    @MockBean private WorkflowTriggerService workflowTriggerService;
    @MockBean private PaymentNotificatonService paymentNotificatonService;
    @MockBean private DynamicNotificationService dynamicNotificationService;
    @MockBean private AsyncEnrollmentEmailService asyncEnrollmentEmailService;
    @MockBean private MediaService mediaService;

    private static final String TODAY = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String inst = id();
    private final String centreA = id();
    private final String centreB = id();
    private final String plainInst = id();
    private final String batchA = id();
    private final String batchB = id();
    private final String batchHo = id();
    private final String plainBatch = id();
    private String cpo, plainCpo, paymentOption, plainPaymentOption, inviteHo, plainInvite, freeInviteA;

    private final CustomUserDetails admin = principal("admin-" + run, false, "ADMIN");
    private final CustomUserDetails plainAdmin = principal("plain-admin-" + run, false, "ADMIN");
    private final CustomUserDetails centreStaff = principal("centre-a-staff-" + run, false, "CENTRE MANAGER");
    private final CustomUserDetails rootLearner = principal("root-learner-" + run, true, "STUDENT");

    /** learner -> plan */
    private final Map<String, String> planOf = new ConcurrentHashMap<>();
    /** uploaded PDFs, by the file id handed back */
    private final Map<String, byte[]> uploads = new ConcurrentHashMap<>();

    private String defaultProfileId, centreAProfileId;
    private String receiptUnderA, invoiceUnderA;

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

    private static void as(String instituteId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", instituteId);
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
    private String p(int n) { return "l-p" + n + "-" + run; }

    @BeforeAll
    void seed() {
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO client_secret_key (client_name, secret_key) VALUES ('admin_core_service', 'local-only') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO institutes (id, name, address_line, city) VALUES (?, ?, '1 Main Road', 'Delhi')", inst, "Proof Institute " + run);
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", centreA, "Centre A " + run);
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", centreB, "Centre B " + run);
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", plainInst, "Plain Institute " + run);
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
        inviteHo = invite(inst, null, "DEFAULT", paymentOption, cpo, batchA, batchB, batchHo);
        plainInvite = invite(plainInst, null, "DEFAULT", plainPaymentOption, plainCpo, plainBatch);
        // Centre A's seat invite with its free plan, as the partner flow has it.
        String freeOption = id();
        db.update("INSERT INTO payment_option (id, name, status, type) VALUES (?, 'Free seat', 'ACTIVE', 'FREE')", freeOption);
        freeInviteA = invite(inst, centreA, "SUB_ORG", freeOption, null, batchA);

        // Centre A's staff member: a custom role with a centre assignment, not an institute admin.
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                        + "user_type, access_type, access_id, linkage_type, suborg_id) "
                        + "VALUES (?, ?, ?, 'Centre staff', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                id(), centreStaff.getUserId(), batchA, batchA, centreA);

        for (int n = 1; n <= 14; n++) learner(a(n), inst, batchA, inviteHo, paymentOption, cpo, centreA);
        for (int n = 1; n <= 4; n++) learner(b(n), inst, batchB, inviteHo, paymentOption, cpo, centreB);
        for (int n = 1; n <= 4; n++) learner(h(n), inst, batchHo, inviteHo, paymentOption, cpo, null);
        for (int n = 1; n <= 3; n++) learner(p(n), plainInst, plainBatch, plainInvite, plainPaymentOption, plainCpo, null);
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
        when(mediaService.uploadFileV2(any())).thenAnswer(call -> {
            MultipartFile file = call.getArgument(0);
            FileDetailsDTO stored = new FileDetailsDTO();
            stored.setId("file-" + UUID.randomUUID());
            uploads.put(stored.getId(), file.getBytes());
            return stored;
        });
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

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> invoiceRow(String invoiceId) {
        return db.queryForMap("SELECT invoice_number, seq_no, seq_scope_key, billing_profile_id, sub_org_id, "
                + "invoice_data_json, pdf_file_id, status, total_amount FROM invoice WHERE id = ?", invoiceId);
    }

    private long highestSeq(String institute, String scopeKey) {
        return db.queryForObject("SELECT COALESCE(MAX(seq_no), 0) FROM invoice WHERE institute_id = ? AND seq_scope_key = ?",
                Long.class, institute, scopeKey);
    }

    private String nextUnpaidBill(String learner) {
        return db.queryForObject("SELECT id FROM student_fee_payment WHERE user_plan_id = ? AND COALESCE(amount_paid, 0) = 0 "
                + "ORDER BY due_date LIMIT 1", String.class, planOf.get(learner));
    }

    /** Pays the learner's next instalment offline through the real allocation service; returns the receipt's id. */
    private String receipt(String institute, String learner) {
        String id = allocation.allocatePaymentForSelectedInstallments(learner, institute, List.of(nextUnpaidBill(learner)),
                new BigDecimal("1000"), "proof");
        assertNotNull(id, "a receipt was issued for " + learner);
        return id;
    }

    /** Raises an invoice for the learner through the real admin-invoice service; returns its id. */
    private String adminInvoice(String institute, String learner, CustomUserDetails by) {
        AdminInvoiceLineItemRequestDTO line = new AdminInvoiceLineItemRequestDTO();
        line.setDescription("Uniform");
        line.setQuantity(1);
        line.setUnitPrice(new BigDecimal("500"));
        AdminCreateInvoiceRequestDTO request = new AdminCreateInvoiceRequestDTO();
        request.setInstituteId(institute);
        request.setUserIds(List.of(learner));
        request.setLineItems(List.of(line));
        request.setCurrency("INR");
        request.setDueDate(LocalDateTime.now().plusDays(7));
        return invoiceService.createAdminInvoices(request, by.getUserId(), false).get(0).getInvoiceId();
    }

    private String pdfText(String invoiceId) {
        String fileId = (String) invoiceRow(invoiceId).get("pdf_file_id");
        assertNotNull(fileId, "the document has a PDF");
        byte[] bytes = uploads.get(fileId);
        assertNotNull(bytes, "the PDF was uploaded");
        try (PDDocument document = PDDocument.load(bytes)) {
            return new PDFTextStripper().getText(document).replaceAll("\\s+", " ");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String number(String prefix, String docType, long seq) {
        return prefix + docType + "-" + TODAY + "-" + String.format("%04d", seq);
    }

    private void assertIssuedTheOldWay(String institute, String invoiceId, String docType, long expectedSeq) {
        Map<String, Object> row = invoiceRow(invoiceId);
        assertEquals(number("", docType, expectedSeq), row.get("invoice_number"));
        assertEquals(expectedSeq, ((Number) row.get("seq_no")).longValue());
        assertEquals(TODAY, row.get("seq_scope_key"), "the institute's own counter, no series of its own");
        assertNull(row.get("billing_profile_id"));
        String json = (String) row.get("invoice_data_json");
        assertFalse(json != null && json.contains(BillingProfileSnapshot.JSON_KEY), "no seller details are stored");
    }

    private void centreSetting(Map<String, Object> values) {
        as(inst);
        instituteSettingManager.saveGenericSetting(admin, inst, "CENTRE_SETTING", new GenericSettingRequest("Centres", values));
    }

    private BillingProfileDTO profileRequest(String name, String prefix, String legalName, String taxId, boolean isDefault) {
        return BillingProfileDTO.builder()
                .name(name).isDefault(isDefault).numberPrefix(prefix)
                .legalName(legalName).taxIdLabel("GSTIN").taxId(taxId)
                .addressLine("9 Lake View").city("Pune").state("Maharashtra").pinCode("411001").country("India")
                .contactPhone("9000000001").contactEmail("accounts@example.test")
                .termsText("Fees once paid are not refundable.")
                .bankDetails("Proof Bank, account 000111222")
                .offlinePaymentModes(null)
                .build();
    }

    // ------------------------------------------------------------------ 1. nothing configured

    @Test
    @Order(1)
    void withNoProfileAndDefaultSettingsDocumentsAreIssuedTheOldWay() {
        as(plainInst);
        assertTrue(profiles.list(plainInst, plainAdmin).getBody().isEmpty());
        assertNull(profiles.resolve(plainInst, null, plainAdmin).getBody());

        // An institute with no centres at all.
        long seq = highestSeq(plainInst, TODAY);
        String r1 = receipt(plainInst, p(1));
        assertIssuedTheOldWay(plainInst, r1, "RCT", seq + 1);
        String i1 = adminInvoice(plainInst, p(2), plainAdmin);
        assertIssuedTheOldWay(plainInst, i1, "INV", seq + 2);
        String r2 = receipt(plainInst, p(1));
        assertIssuedTheOldWay(plainInst, r2, "RCT", seq + 3);
        assertTrue(pdfText(r1).contains("Plain Institute " + run));
        assertTrue(pdfText(i1).contains("Plain Institute " + run));

        // An institute with centres but no profile: head office and both centres alike.
        as(inst);
        long s = highestSeq(inst, TODAY);
        assertIssuedTheOldWay(inst, receipt(inst, h(1)), "RCT", s + 1);
        String ra = receipt(inst, a(1));
        assertIssuedTheOldWay(inst, ra, "RCT", s + 2);
        assertEquals(centreA, invoiceRow(ra).get("sub_org_id"));
        assertIssuedTheOldWay(inst, receipt(inst, b(1)), "RCT", s + 3);
        String ia = adminInvoice(inst, a(1), admin);
        assertIssuedTheOldWay(inst, ia, "INV", s + 4);
        assertTrue(pdfText(ia).contains("Proof Institute " + run));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM invoice WHERE billing_profile_id IS NOT NULL", Integer.class));
    }

    // ------------------------------------------------------------------ 2. who may manage profiles

    @Test
    @Order(2)
    void onlyAnInstituteAdminOfThatInstituteManagesProfiles() {
        BillingProfileDTO request = profileRequest("Head office", "HO/", "Proof Institute Pvt Ltd", "07AAAAA0000A1Z5", true);

        as(inst);
        assertThrows(ForbiddenException.class, () -> profiles.create(inst, request, centreStaff), "centre staff");
        assertThrows(ForbiddenException.class, () -> profiles.list(inst, centreStaff));
        assertThrows(ForbiddenException.class, () -> profiles.create(inst, request, rootLearner), "the root flag grants nothing");
        assertThrows(ForbiddenException.class, () -> profiles.resolve(inst, centreA, rootLearner));
        // an admin, but of another institute: the header names their own institute
        as(plainInst);
        assertThrows(ForbiddenException.class, () -> profiles.create(inst, request, plainAdmin));
        assertThrows(ForbiddenException.class, () -> profiles.list(inst, plainAdmin));
        // an admin whose header names another institute than the one asked for
        assertThrows(ForbiddenException.class, () -> profiles.create(inst, request, admin));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM billing_profile WHERE institute_id = ?", Integer.class, inst));
    }

    // ------------------------------------------------------------------ 3. institute default profile

    @Test
    @Order(3)
    void anInstituteDefaultProfileNumbersAndNamesEveryDocumentOfTheInstitute() {
        as(inst);
        long ownSeriesBefore = highestSeq(inst, TODAY);
        BillingProfileDTO created = profiles.create(inst,
                profileRequest("Head office", "HO/", "Proof Institute Pvt Ltd", "07AAAAA0000A1Z5", true), admin).getBody();
        defaultProfileId = created.getId();
        assertEquals(8, created.getSeriesKey().length());
        String scope = "BP" + created.getSeriesKey() + ":" + TODAY;
        assertEquals(defaultProfileId, profiles.resolve(inst, null, admin).getBody().getProfileId());
        assertEquals(defaultProfileId, profiles.resolve(inst, centreA, admin).getBody().getProfileId());

        String rh = receipt(inst, h(1));
        String rb = receipt(inst, b(1));
        String ra = receipt(inst, a(1));
        String ih = adminInvoice(inst, h(2), admin);
        int n = 1;
        for (String id : List.of(rh, rb, ra, ih)) {
            Map<String, Object> row = invoiceRow(id);
            assertEquals(number("HO/", id.equals(ih) ? "INV" : "RCT", n), row.get("invoice_number"));
            assertEquals((long) n, ((Number) row.get("seq_no")).longValue());
            assertEquals(scope, row.get("seq_scope_key"));
            assertEquals(defaultProfileId, row.get("billing_profile_id"));
            assertTrue(((String) row.get("invoice_data_json")).contains("Proof Institute Pvt Ltd"), "seller details stored");
            n++;
        }
        assertEquals(centreA, invoiceRow(ra).get("sub_org_id"), "the centre stamp is unchanged");
        assertNull(invoiceRow(rh).get("sub_org_id"));
        assertEquals(ownSeriesBefore, highestSeq(inst, TODAY), "the institute's own series did not move");

        String receiptText = pdfText(ra);
        assertTrue(receiptText.contains("Proof Institute Pvt Ltd"), receiptText);
        assertTrue(receiptText.contains("9 Lake View"));
        assertTrue(receiptText.contains(number("HO/", "RCT", 3)));
        String invoiceText = pdfText(ih);
        assertTrue(invoiceText.contains("Proof Institute Pvt Ltd"), invoiceText);
        assertTrue(invoiceText.contains("07AAAAA0000A1Z5"), "the profile's tax id");
        assertTrue(invoiceText.contains("Fees once paid are not refundable."), "the profile's terms");
        assertTrue(invoiceText.contains(number("HO/", "INV", 4)));

        // The other institute is untouched by any of this.
        as(plainInst);
        long seq = highestSeq(plainInst, TODAY);
        assertIssuedTheOldWay(plainInst, receipt(plainInst, p(3)), "RCT", seq + 1);
    }

    // ------------------------------------------------------------------ 4. a centre's own profile

    @Test
    @Order(4)
    void aCentreWithItsOwnProfileHasItsOwnSeriesAndTheOtherCentreKeepsTheDefault() {
        as(inst);
        BillingProfileDTO created = profiles.create(inst,
                profileRequest("Centre A franchise", "CA/", "Centre A Learning LLP", "27BBBBB1111B1Z6", false), admin).getBody();
        centreAProfileId = created.getId();
        // before it is assigned, centre A still uses the default
        assertEquals(defaultProfileId, profiles.resolve(inst, centreA, admin).getBody().getProfileId());
        BillingProfileDTO assigned = profiles.assignCentre(centreAProfileId, centreA, inst, admin).getBody();
        assertEquals(List.of(centreA), assigned.getCentreIds());
        assertEquals(centreAProfileId, profiles.resolve(inst, centreA, admin).getBody().getProfileId());
        assertEquals(defaultProfileId, profiles.resolve(inst, centreB, admin).getBody().getProfileId());
        assertEquals(defaultProfileId, profiles.resolve(inst, null, admin).getBody().getProfileId());

        // what cannot be done
        assertThrows(VacademyException.class, () -> profiles.assignCentre(centreAProfileId, plainInst, inst, admin),
                "not a centre of this institute");
        assertThrows(VacademyException.class, () -> profiles.create(inst,
                profileRequest("Clash", "ca/", "X", null, false), admin), "a prefix is used by one series only");
        assertThrows(VacademyException.class, () -> profiles.create(inst,
                profileRequest("Bad", "C A{{seq}}", "X", null, false), admin), "a prefix holds no tokens or spaces");

        String scopeA = "BP" + created.getSeriesKey() + ":" + TODAY;
        long defaultSeq = db.queryForObject("SELECT COALESCE(MAX(seq_no), 0) FROM invoice WHERE billing_profile_id = ?",
                Long.class, defaultProfileId);

        receiptUnderA = receipt(inst, a(2));
        Map<String, Object> ra = invoiceRow(receiptUnderA);
        assertEquals(number("CA/", "RCT", 1), ra.get("invoice_number"));
        assertEquals(scopeA, ra.get("seq_scope_key"));
        assertEquals(centreAProfileId, ra.get("billing_profile_id"));
        assertEquals(centreA, ra.get("sub_org_id"));

        Map<String, Object> rb = invoiceRow(receipt(inst, b(2)));
        assertEquals(number("HO/", "RCT", defaultSeq + 1), rb.get("invoice_number"), "centre B: the default's series goes on");
        assertEquals(defaultProfileId, rb.get("billing_profile_id"));

        invoiceUnderA = adminInvoice(inst, a(2), admin);
        Map<String, Object> ia = invoiceRow(invoiceUnderA);
        assertEquals(number("CA/", "INV", 2), ia.get("invoice_number"));
        assertEquals(centreAProfileId, ia.get("billing_profile_id"));

        Map<String, Object> rh = invoiceRow(receipt(inst, h(2)));
        assertEquals(number("HO/", "RCT", defaultSeq + 2), rh.get("invoice_number"));

        String text = pdfText(receiptUnderA);
        assertTrue(text.contains("Centre A Learning LLP"), text);
        assertFalse(text.contains("Proof Institute Pvt Ltd"));
        String invoiceText = pdfText(invoiceUnderA);
        assertTrue(invoiceText.contains("Centre A Learning LLP"), invoiceText);
        assertTrue(invoiceText.contains("27BBBBB1111B1Z6"));
        assertFalse(invoiceText.contains("07AAAAA0000A1Z5"));
    }

    // ------------------------------------------------------------------ 5. a centre without a profile, no default

    @Test
    @Order(5)
    void withNoDefaultACentreWithoutAProfileIsBackOnTheInstitutesOwnSeries() {
        as(inst);
        BillingProfileDTO current = profiles.get(defaultProfileId, inst, admin).getBody();
        current.setStatus("INACTIVE");
        profiles.update(defaultProfileId, inst, current, admin);
        assertNull(profiles.resolve(inst, centreB, admin).getBody());
        assertNull(profiles.resolve(inst, null, admin).getBody());
        assertEquals(centreAProfileId, profiles.resolve(inst, centreA, admin).getBody().getProfileId());

        // Head office and centre B continue the institute's own series exactly where test 1 left it.
        long s = highestSeq(inst, TODAY);
        assertEquals(4, s, "nothing was issued in the institute's own series since test 1");
        assertIssuedTheOldWay(inst, receipt(inst, b(3)), "RCT", s + 1);
        String ih = adminInvoice(inst, h(3), admin);
        assertIssuedTheOldWay(inst, ih, "INV", s + 2);
        String text = pdfText(ih);
        assertTrue(text.contains("Proof Institute " + run));
        assertFalse(text.contains("Proof Institute Pvt Ltd"));

        // Centre A is unaffected by the default going away.
        assertEquals(number("CA/", "RCT", 3), invoiceRow(receipt(inst, a(3))).get("invoice_number"));
    }

    // ------------------------------------------------------------------ 6. concurrent issuing

    @Test
    @Order(6)
    void documentsIssuedAtTheSameTimeGetConsecutiveNumbersWithNoDuplicateAndNoGap() throws Exception {
        long before = db.queryForObject("SELECT COALESCE(MAX(seq_no), 0) FROM invoice WHERE billing_profile_id = ?",
                Long.class, centreAProfileId);
        List<Callable<String>> work = new ArrayList<>();
        // eight receipts and four invoices of centre A, all at once
        for (int n = 4; n <= 11; n++) {
            String learner = a(n);
            work.add(() -> receipt(inst, learner));
        }
        for (int n = 4; n <= 7; n++) {
            String learner = a(n);
            work.add(() -> adminInvoice(inst, learner, admin));
        }
        List<String> issued = runTogether(work);
        assertEquals(12, issued.size());

        List<Long> positions = db.queryForList("SELECT seq_no FROM invoice WHERE billing_profile_id = ? AND seq_no > ? ORDER BY seq_no",
                Long.class, centreAProfileId, before);
        List<Long> expected = new ArrayList<>();
        for (long k = before + 1; k <= before + 12; k++) expected.add(k);
        assertEquals(expected, positions, "consecutive positions: no duplicate, no gap");
        assertEquals(12, new TreeSet<>(db.queryForList(
                "SELECT invoice_number FROM invoice WHERE billing_profile_id = ? AND seq_no > ?", String.class,
                centreAProfileId, before)).size());
        // every one of them carries the profile's prefix and the centre
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM invoice WHERE billing_profile_id = ? "
                + "AND (invoice_number NOT LIKE 'CA/%' OR sub_org_id IS DISTINCT FROM ?)", Integer.class, centreAProfileId, centreA));
    }

    private List<String> runTogether(List<Callable<String>> work) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(work.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (Callable<String> task : work) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<String> results = new ArrayList<>();
            for (Future<String> future : futures) {
                results.add(future.get(120, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    // ------------------------------------------------------------------ 7. editing a profile

    @Test
    @Order(7)
    void editingAProfileNeverChangesADocumentAlreadyIssued() {
        as(inst);
        Map<String, Object> receiptBefore = invoiceRow(receiptUnderA);
        Map<String, Object> invoiceBefore = invoiceRow(invoiceUnderA);

        BillingProfileDTO edited = profiles.get(centreAProfileId, inst, admin).getBody();
        assertTrue(edited.getDocumentsIssued() >= 14);
        edited.setLegalName("Renamed Franchise Ltd");
        edited.setTaxId("27CCCCC2222C1Z7");
        edited.setAddressLine("77 New Street");
        profiles.update(centreAProfileId, inst, edited, admin);

        // the number series of a profile in use cannot be re-pointed
        BillingProfileDTO reprefixed = profiles.get(centreAProfileId, inst, admin).getBody();
        reprefixed.setNumberPrefix("ZZ/");
        assertThrows(VacademyException.class, () -> profiles.update(centreAProfileId, inst, reprefixed, admin));

        // the rows are as they were
        for (String id : List.of(receiptUnderA, invoiceUnderA)) {
            Map<String, Object> before = id.equals(receiptUnderA) ? receiptBefore : invoiceBefore;
            Map<String, Object> after = invoiceRow(id);
            assertEquals(before.get("invoice_number"), after.get("invoice_number"));
            assertEquals(before.get("invoice_data_json"), after.get("invoice_data_json"));
            assertEquals(before.get("pdf_file_id"), after.get("pdf_file_id"));
        }

        // and a re-render (the stored file gone) still names the seller as issued
        for (String id : List.of(receiptUnderA, invoiceUnderA)) {
            db.update("UPDATE invoice SET pdf_file_id = NULL WHERE id = ?", id);
            invoiceService.resolveOrRegeneratePdfUrl(id);
            String text = pdfText(id);
            assertTrue(text.contains("Centre A Learning LLP"), text);
            assertFalse(text.contains("Renamed Franchise Ltd"), text);
            assertTrue(text.contains((String) invoiceRow(id).get("invoice_number")));
        }
        String rerenderedInvoice = pdfText(invoiceUnderA);
        assertTrue(rerenderedInvoice.contains("27BBBBB1111B1Z6"));
        assertFalse(rerenderedInvoice.contains("27CCCCC2222C1Z7"));

        // a document issued after the edit carries the new details, in the same series
        long before = db.queryForObject("SELECT MAX(seq_no) FROM invoice WHERE billing_profile_id = ?", Long.class, centreAProfileId);
        String fresh = adminInvoice(inst, a(8), admin);
        assertEquals(number("CA/", "INV", before + 1), invoiceRow(fresh).get("invoice_number"));
        String freshText = pdfText(fresh);
        assertTrue(freshText.contains("Renamed Franchise Ltd"), freshText);
        assertTrue(freshText.contains("27CCCCC2222C1Z7"));
        assertTrue(freshText.contains("77 New Street"));

        // a document issued before any profile existed re-renders from the institute, as always
        String old = db.queryForObject("SELECT id FROM invoice WHERE institute_id = ? AND billing_profile_id IS NULL "
                + "AND invoice_number LIKE 'INV-%' ORDER BY created_at LIMIT 1", String.class, inst);
        db.update("UPDATE invoice SET pdf_file_id = NULL WHERE id = ?", old);
        invoiceService.resolveOrRegeneratePdfUrl(old);
        String oldText = pdfText(old);
        assertTrue(oldText.contains("Proof Institute " + run), oldText);
        assertFalse(oldText.contains("Renamed Franchise Ltd"));
        assertFalse(oldText.contains("Centre A Learning LLP"));
    }

    // ------------------------------------------------------------------ 8. collection rights: default

    private RecordOfflinePaymentRequestDTO payment(double amount) {
        RecordOfflinePaymentRequestDTO request = new RecordOfflinePaymentRequestDTO();
        request.setAmount(amount);
        request.setReference("CASH-" + run);
        request.setCurrency("INR");
        request.setGenerateInvoice(false);
        return request;
    }

    private ApplyCpoDiscountRequestDTO discount(String type, double value) {
        return ApplyCpoDiscountRequestDTO.builder()
                .discount(DiscountSpecDTO.builder().type(type).value(value).reason("proof").build()).build();
    }

    private BigDecimal planNet(String learner) {
        return db.queryForObject("SELECT SUM(amount_expected) FROM student_fee_payment WHERE user_plan_id = ?",
                BigDecimal.class, planOf.get(learner));
    }

    private int payments(String learner) {
        return db.queryForObject("SELECT COUNT(*) FROM payment_log WHERE user_id = ?", Integer.class, learner);
    }

    private void assertRefusedAsBefore(String what, org.junit.jupiter.api.function.Executable call) {
        VacademyException refused = assertThrows(VacademyException.class, call);
        assertEquals("Only the parent institute admin can " + what + " on a CPO ledger.", refused.getMessage());
    }

    @Test
    @Order(8)
    void byDefaultCentreStaffAreRefusedExactlyAsBeforeAndTheAdminIsNot() {
        as(inst);
        String own = planOf.get(a(12));
        String bill = nextUnpaidBill(a(12));
        int before = payments(a(12));
        assertRefusedAsBefore("record offline payment", () -> sideView.recordOfflinePayment(own, payment(1000), centreStaff));
        assertRefusedAsBefore("apply CPO discount", () -> sideView.setCpoDiscount(own, discount("PERCENTAGE", 5), centreStaff));
        assertRefusedAsBefore("modify installment", () -> sideView.modifyInstallment(bill,
                ModifyInstallmentRequestDTO.builder().dueDate(LocalDate.now().plusDays(3)).build(), centreStaff));
        assertRefusedAsBefore("split an installment", () -> sideView.splitInstallment(bill,
                SplitInstallmentRequestDTO.builder().amount(100.0).dueDate(LocalDate.now().plusDays(9)).build(), centreStaff));
        assertEquals(before, payments(a(12)));
        assertEquals(0, new BigDecimal("3000").compareTo(planNet(a(12))));

        // the institute admin, on the same learner and on a head-office learner
        sideView.recordOfflinePayment(own, payment(1000), admin);
        assertEquals(before + 1, payments(a(12)));
        sideView.setCpoDiscount(planOf.get(h(4)), discount("PERCENTAGE", 50), admin);
        assertEquals(0, new BigDecimal("1500").compareTo(planNet(h(4))));
    }

    // ------------------------------------------------------------------ 9. collection rights: on

    @Test
    @Order(9)
    void withCentreCollectionOnCentreStaffCollectAndDiscountWithinTheLimitForTheirOwnCentreOnly() {
        centreSetting(Map.of("centreCollection", true, "centreMaxDiscountPercent", 10));
        as(inst);
        String own = planOf.get(a(13));

        // a payment for an own-centre learner, filed under the centre
        int before = payments(a(13));
        sideView.recordOfflinePayment(own, payment(1000), centreStaff);
        assertEquals(before + 1, payments(a(13)));
        assertEquals(centreA, db.queryForObject("SELECT sub_org_id FROM payment_log WHERE user_id = ? ORDER BY created_at DESC LIMIT 1",
                String.class, a(13)));

        // a discount up to the limit, as a percent and as an amount
        sideView.setCpoDiscount(own, discount("PERCENTAGE", 10), centreStaff);
        assertEquals(0, new BigDecimal("2700").compareTo(planNet(a(13))));
        VacademyException above = assertThrows(VacademyException.class,
                () -> sideView.setCpoDiscount(own, discount("PERCENTAGE", 10.5), centreStaff));
        assertTrue(above.getMessage().contains("above the limit of 10%"), above.getMessage());
        assertThrows(VacademyException.class, () -> sideView.setCpoDiscount(own, discount("FLAT", 301), centreStaff));
        assertEquals(0, new BigDecimal("2700").compareTo(planNet(a(13))), "a refused discount changes nothing");
        sideView.setCpoDiscount(own, discount("FLAT", 300), centreStaff);
        assertEquals(0, new BigDecimal("2700").compareTo(planNet(a(13))));
        sideView.setCpoDiscount(own, ApplyCpoDiscountRequestDTO.builder().remove(true).build(), centreStaff);
        assertEquals(0, new BigDecimal("3000").compareTo(planNet(a(13))));

        // another centre's learner and a head-office learner
        for (String other : List.of(b(4), h(3))) {
            String plan = planOf.get(other);
            int paid = payments(other);
            assertThrows(ForbiddenException.class, () -> sideView.recordOfflinePayment(plan, payment(1000), centreStaff));
            assertThrows(ForbiddenException.class, () -> sideView.setCpoDiscount(plan, discount("PERCENTAGE", 5), centreStaff));
            assertEquals(paid, payments(other));
        }

        // what stays with the institute even now
        String bill = nextUnpaidBill(a(13));
        assertRefusedAsBefore("modify installment", () -> sideView.modifyInstallment(bill,
                ModifyInstallmentRequestDTO.builder().dueDate(LocalDate.now().plusDays(3)).build(), centreStaff));
        assertRefusedAsBefore("split an installment", () -> sideView.splitInstallment(bill,
                SplitInstallmentRequestDTO.builder().amount(100.0).dueDate(LocalDate.now().plusDays(9)).build(), centreStaff));

        // the institute admin is not limited: any centre, any discount
        sideView.setCpoDiscount(planOf.get(b(4)), discount("PERCENTAGE", 40), admin);
        assertEquals(0, new BigDecimal("1800").compareTo(planNet(b(4))));
        sideView.recordOfflinePayment(planOf.get(b(4)), payment(500), admin);
        sideView.setCpoDiscount(own, discount("PERCENTAGE", 25), admin);
        assertEquals(0, new BigDecimal("2250").compareTo(planNet(a(13))));
    }

    @Test
    @Order(10)
    void turningTheSettingOffRestoresTheRefusal() {
        centreSetting(Map.of("centreCollection", false, "centreMaxDiscountPercent", 10));
        as(inst);
        String own = planOf.get(a(13));
        assertRefusedAsBefore("record offline payment", () -> sideView.recordOfflinePayment(own, payment(100), centreStaff));
        assertRefusedAsBefore("apply CPO discount", () -> sideView.setCpoDiscount(own, discount("PERCENTAGE", 1), centreStaff));
        // the settings key removed altogether: the same
        centreSetting(Map.of("scopeFinanceToCentre", false));
        assertRefusedAsBefore("record offline payment", () -> sideView.recordOfflinePayment(own, payment(100), centreStaff));
    }

    // ------------------------------------------------------------------ 11. watch-only routes

    @Test
    @Order(11)
    void theOtherPaymentRoutesOnlyLogWhenTheRuleWouldRefuse() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(InstituteAccessValidator.class);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        logger.addAppender(lines);
        try {
            as(inst);
            // setting off: centre staff recording a payment through the instalment route still succeeds
            SelectiveAllocationRequest request = new SelectiveAllocationRequest();
            request.setInstituteId(inst);
            request.setStudentFeePaymentIds(List.of(nextUnpaidBill(a(14))));
            request.setAmount(new BigDecimal("1000"));
            int before = payments(a(14));
            assertTrue(feeController.allocatePaymentForSelectedInstallments(a(14), request, centreStaff)
                    .getStatusCode().is2xxSuccessful());
            assertEquals(before + 1, payments(a(14)), "nobody is refused on this route");
            assertEquals(1, lines.list.stream().map(ILoggingEvent::getFormattedMessage)
                    .filter(m -> m.contains("INSTITUTE_GUARD_WOULD_REFUSE") && m.contains("route=collection.feeTracking.allocateSelected")
                            && m.contains("reason=centre_collection_off") && m.contains("previous=allow"))
                    .count());

            // the admin leaves no such line
            lines.list.clear();
            as(inst);
            request.setStudentFeePaymentIds(List.of(nextUnpaidBill(a(14))));
            assertTrue(feeController.allocatePaymentForSelectedInstallments(a(14), request, admin)
                    .getStatusCode().is2xxSuccessful());
            assertEquals(0, lines.list.stream().filter(e -> e.getFormattedMessage().contains("route=collection.")).count());

            // setting on, own centre: the rule allows, so nothing is logged for centre staff either
            centreSetting(Map.of("centreCollection", true, "centreMaxDiscountPercent", 10));
            lines.list.clear();
            as(inst);
            request.setStudentFeePaymentIds(List.of(nextUnpaidBill(a(14))));
            assertTrue(feeController.allocatePaymentForSelectedInstallments(a(14), request, centreStaff)
                    .getStatusCode().is2xxSuccessful());
            assertEquals(0, lines.list.stream().filter(e -> e.getFormattedMessage().contains("route=collection.")).count());
        } finally {
            logger.detachAppender(lines);
        }
    }

    // ------------------------------------------------------------------ 12. centre enrolment on a fee plan

    private SubOrgEnrollRequestDTO addMember(String learner, String optionId) {
        SubOrgEnrollRequestDTO add = new SubOrgEnrollRequestDTO();
        add.setUser(user(learner));
        add.setPackageSessionIds(List.of(batchA));
        add.setSubOrgId(centreA);
        add.setInstituteId(inst);
        add.setCommaSeparatedOrgRoles("LEARNER");
        add.setPaymentOptionId(optionId);
        return add;
    }

    private Map<String, Object> enrolment(String learner) {
        List<Map<String, Object>> rows = db.queryForList("SELECT m.status, m.sub_org_id, m.user_plan_id, up.enroll_invite_id, "
                + "up.payment_option_id, up.source, up.sub_org_id AS plan_centre, up.status AS plan_status "
                + "FROM student_session_institute_group_mapping m LEFT JOIN user_plan up ON up.id = m.user_plan_id "
                + "WHERE m.user_id = ? AND m.package_session_id = ?", learner, batchA);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Test
    @Order(12)
    void aCentreEnrolmentOnAFeePlanCreatesBillsOfTheCentre() {
        // collection is on from the previous test, and fee-plan enrolment follows it
        as(inst);
        String learner = "l-new-" + run;
        SubOrgEnrollRequestDTO add = addMember(learner, cpo);
        add.setPaymentMode("OFFLINE");
        add.setOfflinePaymentAmount(1000.0);
        add.setOfflinePaymentCurrency("INR");
        subOrgLearnerService.enrollLearnerToSubOrg(add, centreStaff);

        Map<String, Object> row = enrolment(learner);
        assertEquals("ACTIVE", row.get("status"));
        assertEquals(centreA, row.get("sub_org_id"));
        assertEquals(inviteHo, row.get("enroll_invite_id"), "the invite that offers the fee plan for the batch");
        assertEquals(paymentOption, row.get("payment_option_id"));
        assertEquals("SUB_ORG", row.get("source"));
        assertEquals(centreA, row.get("plan_centre"));
        String plan = (String) row.get("user_plan_id");
        planOf.put(learner, plan);

        List<Map<String, Object>> bills = db.queryForList(
                "SELECT sub_org_id, amount_expected, institute_id FROM student_fee_payment WHERE user_plan_id = ? ORDER BY due_date", plan);
        assertEquals(3, bills.size());
        for (Map<String, Object> bill : bills) {
            assertEquals(centreA, bill.get("sub_org_id"));
            assertEquals(inst, bill.get("institute_id"));
            assertEquals(0, new BigDecimal("1000").compareTo((BigDecimal) bill.get("amount_expected")));
        }
        // the payment made while enrolling is the centre's too, and reached the first bill
        assertEquals(centreA, db.queryForObject("SELECT sub_org_id FROM payment_log WHERE user_id = ? ORDER BY created_at DESC LIMIT 1",
                String.class, learner));
        assertEquals(0, new BigDecimal("1000").compareTo(db.queryForObject(
                "SELECT SUM(amount_paid) FROM student_fee_payment WHERE user_plan_id = ?", BigDecimal.class, plan)));
        // a receipt for the next instalment is issued by the centre's billing profile
        Map<String, Object> receipt = invoiceRow(receipt(inst, learner));
        assertEquals(centreAProfileId, receipt.get("billing_profile_id"));
        assertEquals(centreA, receipt.get("sub_org_id"));
        assertTrue(((String) receipt.get("invoice_number")).startsWith("CA/RCT-"));

        // a plan the institute does not offer for the batch is refused before anything is created
        String refused = "l-refused-" + run;
        VacademyException notOffered = assertThrows(VacademyException.class,
                () -> subOrgLearnerService.enrollLearnerToSubOrg(addMember(refused, plainCpo), centreStaff));
        assertEquals("This fee plan is not offered for the selected batch.", notOffered.getMessage());
        assertNull(enrolment(refused));

        // a discount with the enrolment: held to the limit for centre staff, not for the admin
        SubOrgEnrollRequestDTO half = addMember(refused, cpo);
        half.setCpoConfig(CpoEnrollmentConfigDTO.builder()
                .cpoDiscount(DiscountSpecDTO.builder().type("PERCENTAGE").value(50.0).build()).build());
        assertThrows(VacademyException.class, () -> subOrgLearnerService.enrollLearnerToSubOrg(half, centreStaff));
        assertNull(enrolment(refused));
        SubOrgEnrollRequestDTO flat = addMember(refused, cpo);
        flat.setCpoConfig(CpoEnrollmentConfigDTO.builder()
                .cpoDiscount(DiscountSpecDTO.builder().type("FLAT").value(2000.0).build()).build());
        assertThrows(VacademyException.class, () -> subOrgLearnerService.enrollLearnerToSubOrg(flat, centreStaff));
        assertNull(enrolment(refused), "nothing is left behind by a refused enrolment");

        SubOrgEnrollRequestDTO within = addMember(refused, cpo);
        within.setCpoConfig(CpoEnrollmentConfigDTO.builder()
                .cpoDiscount(DiscountSpecDTO.builder().type("PERCENTAGE").value(10.0).build()).build());
        subOrgLearnerService.enrollLearnerToSubOrg(within, centreStaff);
        assertEquals(0, new BigDecimal("2700").compareTo(db.queryForObject(
                "SELECT SUM(amount_expected) FROM student_fee_payment WHERE user_plan_id = ?", BigDecimal.class,
                enrolment(refused).get("user_plan_id"))));

        String byAdmin = "l-admin-enrolled-" + run;
        SubOrgEnrollRequestDTO adminHalf = addMember(byAdmin, cpo);
        adminHalf.setCpoConfig(CpoEnrollmentConfigDTO.builder()
                .cpoDiscount(DiscountSpecDTO.builder().type("PERCENTAGE").value(50.0).build()).build());
        subOrgLearnerService.enrollLearnerToSubOrg(adminHalf, admin);
        assertEquals(centreA, enrolment(byAdmin).get("sub_org_id"));
        assertEquals(0, new BigDecimal("1500").compareTo(db.queryForObject(
                "SELECT SUM(amount_expected) FROM student_fee_payment WHERE user_plan_id = ?", BigDecimal.class,
                enrolment(byAdmin).get("user_plan_id"))));
    }

    // ------------------------------------------------------------------ 14. invoices for gateway payments

    /** A paid gateway payment on the learner's plan, as the webhook leaves it; returns the payment log id. */
    private String gatewayPayment(String learner) {
        String plan = planOf.get(learner);
        String payment = paymentLogService.createPaymentLog(learner, 1000d, "RAZORPAY", "rzp", "INR",
                userPlanRepository.findById(plan).orElseThrow());
        db.update("UPDATE payment_log SET payment_status = 'PAID', status = 'SUCCESS' WHERE id = ?", payment);
        allocation.allocatePayment(payment, new BigDecimal("1000"), plan);
        return payment;
    }

    private String invoiceOfPayment(String paymentLogId) {
        return db.queryForObject("SELECT invoice_id FROM invoice_payment_log_mapping WHERE payment_log_id = ?",
                String.class, paymentLogId);
    }

    @Test
    @Order(14)
    void theInvoiceForAGatewayPaymentFollowsTheSameRule() throws Exception {
        as(inst);
        // head office has no profile now: the institute's own series
        long own = highestSeq(inst, TODAY);
        String hoPayment = gatewayPayment(h(4));
        invoiceService.generateInvoiceForCommittedPayment(hoPayment, inst);
        assertIssuedTheOldWay(inst, invoiceOfPayment(hoPayment), "INV", own + 1);
        assertTrue(pdfText(invoiceOfPayment(hoPayment)).contains("Proof Institute " + run));

        // centre A: its profile's series and identity, stored with the invoice
        long before = db.queryForObject("SELECT MAX(seq_no) FROM invoice WHERE billing_profile_id = ?", Long.class, centreAProfileId);
        String payment = gatewayPayment(a(4));
        invoiceService.generateInvoiceForCommittedPayment(payment, inst);
        String invoice = invoiceOfPayment(payment);
        Map<String, Object> row = invoiceRow(invoice);
        assertEquals(number("CA/", "INV", before + 1), row.get("invoice_number"));
        assertEquals(centreAProfileId, row.get("billing_profile_id"));
        assertEquals(centreA, row.get("sub_org_id"));
        assertTrue(((String) row.get("invoice_data_json")).contains(BillingProfileSnapshot.JSON_KEY));
        String text = pdfText(invoice);
        assertTrue(text.contains("Renamed Franchise Ltd"), text);
        assertTrue(text.contains("27CCCCC2222C1Z7"));

        // several at once: consecutive, none lost
        List<String> payments = new ArrayList<>();
        for (int n : List.of(5, 6, 9, 10, 11)) payments.add(gatewayPayment(a(n)));
        List<Callable<String>> work = new ArrayList<>();
        for (String paymentLogId : payments) {
            work.add(() -> {
                invoiceService.generateInvoiceForCommittedPayment(paymentLogId, inst);
                return paymentLogId;
            });
        }
        runTogether(work);
        List<Long> positions = db.queryForList("SELECT seq_no FROM invoice WHERE billing_profile_id = ? AND seq_no > ? ORDER BY seq_no",
                Long.class, centreAProfileId, before + 1);
        assertEquals(List.of(before + 2, before + 3, before + 4, before + 5, before + 6), positions);
        for (String paymentLogId : payments) {
            assertNotNull(invoiceOfPayment(paymentLogId));
        }

        // a re-render after another profile edit keeps the seller as issued
        BillingProfileDTO edited = profiles.get(centreAProfileId, inst, admin).getBody();
        edited.setLegalName("Third Name Ltd");
        profiles.update(centreAProfileId, inst, edited, admin);
        db.update("UPDATE invoice SET pdf_file_id = NULL WHERE id = ?", invoice);
        invoiceService.resolveOrRegeneratePdfUrl(invoice);
        String again = pdfText(invoice);
        assertTrue(again.contains("Renamed Franchise Ltd"), again);
        assertFalse(again.contains("Third Name Ltd"));
        assertTrue(again.contains(number("CA/", "INV", before + 1)));
    }

    // ------------------------------------------------------------------ 15-17. the other document paths

    private AdminCreateInvoiceRequestDTO invoiceRequest(String learner) {
        AdminInvoiceLineItemRequestDTO line = new AdminInvoiceLineItemRequestDTO();
        line.setDescription("Uniform");
        line.setQuantity(1);
        line.setUnitPrice(new BigDecimal("500"));
        AdminCreateInvoiceRequestDTO request = new AdminCreateInvoiceRequestDTO();
        request.setInstituteId(inst);
        request.setUserIds(List.of(learner));
        request.setLineItems(List.of(line));
        request.setCurrency("INR");
        request.setDueDate(LocalDateTime.now().plusDays(7));
        return request;
    }

    @Test
    @Order(15)
    void thePreviewShowsWhatWillBeIssuedAndTypedIdentityDoesNotReplaceTheProfiles() {
        as(inst);
        long before = db.queryForObject("SELECT MAX(seq_no) FROM invoice WHERE billing_profile_id = ?", Long.class, centreAProfileId);
        AdminCreateInvoiceRequestDTO request = invoiceRequest(a(9));
        // what a create screen sends back: identity fields typed over, as it does for an institute
        request.setOverrides(new java.util.HashMap<>(Map.of("institute_name", "Typed Over Name",
                "tax_registration_number", "TYPED-TAX-ID", "user_name", "Billed Person")));
        String html = invoiceService.previewAdminInvoice(request).getHtml();
        assertTrue(html.contains(number("CA/", "INV", before + 1)), "the number that will be issued");
        assertTrue(html.contains("Third Name Ltd"), "the profile's current name");
        assertFalse(html.contains("Typed Over Name"));
        assertEquals(before, db.queryForObject("SELECT MAX(seq_no) FROM invoice WHERE billing_profile_id = ?", Long.class,
                centreAProfileId), "a preview consumes no number");

        String issued = invoiceService.createAdminInvoices(request, admin.getUserId(), false).get(0).getInvoiceId();
        assertEquals(number("CA/", "INV", before + 1), invoiceRow(issued).get("invoice_number"));
        String text = pdfText(issued);
        assertTrue(text.contains("Third Name Ltd"), text);
        assertFalse(text.contains("Typed Over Name"));
        assertFalse(text.contains("TYPED-TAX-ID"));
        assertTrue(text.contains("Billed Person"), "what is typed about the buyer still applies");
        // and nothing of the centre's identity was remembered as the institute's own
        String instituteSettings = db.queryForObject("SELECT setting_json FROM institutes WHERE id = ?", String.class, inst);
        assertFalse(instituteSettings != null && instituteSettings.contains("Typed Over Name"));

        // head office (no profile): typing over the name works as it always has
        AdminCreateInvoiceRequestDTO headOffice = invoiceRequest(h(1));
        headOffice.setOverrides(new java.util.HashMap<>(Map.of("institute_name", "Typed Over Name")));
        String ho = invoiceService.createAdminInvoices(headOffice, admin.getUserId(), false).get(0).getInvoiceId();
        assertTrue(pdfText(ho).contains("Typed Over Name"));
        assertNull(invoiceRow(ho).get("billing_profile_id"));
    }

    @Test
    @Order(16)
    void editingAPendingInvoiceKeepsTheSellerItWasRaisedUnder() {
        as(inst);
        String invoice = invoiceService.createAdminInvoices(invoiceRequest(a(10)), admin.getUserId(), false).get(0).getInvoiceId();
        String numberBefore = (String) invoiceRow(invoice).get("invoice_number");
        assertTrue(pdfText(invoice).contains("Third Name Ltd"));

        BillingProfileDTO edited = profiles.get(centreAProfileId, inst, admin).getBody();
        edited.setLegalName("Fourth Name Ltd");
        profiles.update(centreAProfileId, inst, edited, admin);

        vacademy.io.admin_core_service.features.invoice.dto.AdminUpdateInvoiceRequestDTO update =
                new vacademy.io.admin_core_service.features.invoice.dto.AdminUpdateInvoiceRequestDTO();
        AdminInvoiceLineItemRequestDTO line = new AdminInvoiceLineItemRequestDTO();
        line.setDescription("Uniform and bag");
        line.setQuantity(1);
        line.setUnitPrice(new BigDecimal("800"));
        update.setLineItems(List.of(line));
        update.setCurrency("INR");
        update.setDueDate(LocalDateTime.now().plusDays(10));
        invoiceService.updateAdminInvoice(invoice, inst, update, admin);

        Map<String, Object> row = invoiceRow(invoice);
        assertEquals(numberBefore, row.get("invoice_number"));
        assertEquals(0, new BigDecimal("800").compareTo((BigDecimal) row.get("total_amount")));
        String text = pdfText(invoice);
        assertTrue(text.contains("Uniform and bag"), text);
        assertTrue(text.contains("Third Name Ltd"), "the seller as it was when the invoice was raised");
        assertFalse(text.contains("Fourth Name Ltd"));
    }

    @Test
    @Order(17)
    void aProvisionalInvoiceOfAProfileTakesItsRealNumberFromTheProfilesSeriesWhenPaid() {
        as(inst);
        instituteSettingManager.saveGenericSetting(admin, inst, "INVOICE_SETTING",
                new GenericSettingRequest("Invoice Setting", Map.of("proformaEnabled", true)));
        try {
            long realBefore = db.queryForObject("SELECT MAX(seq_no) FROM invoice WHERE billing_profile_id = ? "
                    + "AND seq_scope_key NOT LIKE 'PRO%'", Long.class, centreAProfileId);
            String invoice = invoiceService.createAdminInvoices(invoiceRequest(a(11)), admin.getUserId(), false).get(0).getInvoiceId();
            Map<String, Object> provisional = invoiceRow(invoice);
            assertEquals(number("CA/PRO-", "INV", 1), provisional.get("invoice_number"));
            assertTrue(((String) provisional.get("seq_scope_key")).startsWith("PRO.BP"), "its own provisional counter");
            assertEquals(centreAProfileId, provisional.get("billing_profile_id"));
            assertEquals(realBefore, db.queryForObject("SELECT MAX(seq_no) FROM invoice WHERE billing_profile_id = ? "
                    + "AND seq_scope_key NOT LIKE 'PRO%'", Long.class, centreAProfileId), "the real series did not move");

            invoiceService.markInvoicePaidManually(invoice,
                    new vacademy.io.admin_core_service.features.invoice.dto.ManualInvoicePaymentRequestDTO(), admin);
            Map<String, Object> paid = invoiceRow(invoice);
            assertEquals(number("CA/", "INV", realBefore + 1), paid.get("invoice_number"));
            assertEquals(realBefore + 1, ((Number) paid.get("seq_no")).longValue());
            assertFalse(((String) paid.get("seq_scope_key")).startsWith("PRO"));
            assertEquals("PAID", paid.get("status"));
            assertTrue(((String) paid.get("invoice_data_json")).contains(BillingProfileSnapshot.JSON_KEY));

            // head office, no profile: the institute's provisional series, exactly as before
            String ho = invoiceService.createAdminInvoices(invoiceRequest(h(2)), admin.getUserId(), false).get(0).getInvoiceId();
            Map<String, Object> hoRow = invoiceRow(ho);
            assertTrue(((String) hoRow.get("invoice_number")).startsWith("PRO-INV-" + TODAY + "-"));
            assertEquals("PRO:" + TODAY, hoRow.get("seq_scope_key"));
            assertNull(hoRow.get("billing_profile_id"));
        } finally {
            instituteSettingManager.saveGenericSetting(admin, inst, "INVOICE_SETTING",
                    new GenericSettingRequest("Invoice Setting", Map.of("proformaEnabled", false)));
        }
    }

    @Test
    @Order(18)
    void aProfileThatListsItsPaymentModesRefusesTheOthers() {
        as(inst);
        BillingProfileDTO modes = profiles.get(centreAProfileId, inst, admin).getBody();
        modes.setOfflinePaymentModes(List.of("cash"));
        profiles.update(centreAProfileId, inst, modes, admin);
        String own = planOf.get(a(12));

        RecordOfflinePaymentRequestDTO upi = payment(100);
        vacademy.io.admin_core_service.features.offline_payment.dto.OfflinePaymentDetailsDTO how =
                new vacademy.io.admin_core_service.features.offline_payment.dto.OfflinePaymentDetailsDTO();
        how.setMode("UPI");
        upi.setPaymentDetails(how);
        int before = payments(a(12));
        VacademyException refused = assertThrows(VacademyException.class, () -> sideView.recordOfflinePayment(own, upi, admin));
        assertEquals("This payment mode is not accepted for this learner's centre.", refused.getMessage());
        assertEquals(before, payments(a(12)));

        RecordOfflinePaymentRequestDTO cash = payment(100);
        vacademy.io.admin_core_service.features.offline_payment.dto.OfflinePaymentDetailsDTO cashHow =
                new vacademy.io.admin_core_service.features.offline_payment.dto.OfflinePaymentDetailsDTO();
        cashHow.setMode("CASH");
        cash.setPaymentDetails(cashHow);
        sideView.recordOfflinePayment(own, cash, admin);
        assertEquals(before + 1, payments(a(12)));

        // a centre with no profile takes any mode the institute has (the same call also settles
        // the learner's pending invoice, so more than one payment may appear)
        int hoBefore = payments(h(3));
        sideView.recordOfflinePayment(planOf.get(h(3)), upi, admin);
        assertTrue(payments(h(3)) > hoBefore);
    }

    @Test
    @Order(13)
    void withTheSettingOffAddMemberKeepsItsSeatFlow() {
        centreSetting(Map.of("scopeFinanceToCentre", false));
        as(inst);
        // no payment option: the centre's free seat plan, as always
        String seat = "l-seat-" + run;
        subOrgLearnerService.enrollLearnerToSubOrg(addMember(seat, null), centreStaff);
        Map<String, Object> row = enrolment(seat);
        assertEquals(centreA, row.get("sub_org_id"));
        assertEquals(freeInviteA, row.get("enroll_invite_id"), "the centre's seat invite");
        assertEquals("ACTIVE", row.get("plan_status"));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM student_fee_payment WHERE user_plan_id = ?", Integer.class,
                row.get("user_plan_id")));

        // a payment option with the setting off: the existing handling, on the seat invite's plan
        String legacy = "l-legacy-" + run;
        subOrgLearnerService.enrollLearnerToSubOrg(addMember(legacy, cpo), centreStaff);
        Map<String, Object> legacyRow = enrolment(legacy);
        assertEquals(freeInviteA, legacyRow.get("enroll_invite_id"), "the plan stays on the seat invite, as before");

        // and with only fee-plan enrolment on (collection off) the new path applies again
        centreSetting(Map.of("centreFeePlanEnrolment", true));
        as(inst);
        String only = "l-enrol-only-" + run;
        subOrgLearnerService.enrollLearnerToSubOrg(addMember(only, cpo), centreStaff);
        assertEquals(inviteHo, enrolment(only).get("enroll_invite_id"));
        assertRefusedAsBefore("record offline payment",
                () -> sideView.recordOfflinePayment((String) enrolment(only).get("user_plan_id"), payment(100), centreStaff));
    }
}
