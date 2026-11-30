package vacademy.io.admin_core_service.features.centre;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.admin_core_service.AdminCoreServiceApplication;
import vacademy.io.admin_core_service.features.auth_service.service.AsyncEnrollmentEmailService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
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
import vacademy.io.admin_core_service.features.invoice.controller.InvoiceController;
import vacademy.io.admin_core_service.features.invoice.dto.AdminCreateInvoiceRequestDTO;
import vacademy.io.admin_core_service.features.invoice.dto.AdminInvoiceLineItemRequestDTO;
import vacademy.io.admin_core_service.features.invoice.dto.ManualInvoicePaymentRequestDTO;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.learner.dto.SubOrgEnrollRequestDTO;
import vacademy.io.admin_core_service.features.learner.service.SubOrgLearnerService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification_service.service.PaymentNotificatonService;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.media.dto.FileDetailsDTO;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

/**
 * Writes down, for institutes that have configured nothing, what the fee and invoice services
 * produce: the documents issued (rows, stored data, PDF text, numbers), what a centre's staff
 * and the institute admin are allowed on the fee-plan routes, and what add-member leaves
 * behind. Run once on a build and once on another, each against a fresh database, and the two
 * files must be identical: the check that a build changes nothing for such institutes.
 *
 * <p>Uses only long-standing services and fixed ids, so the same file compiles and runs on
 * either build. Generated ids and times are replaced by placeholders in the output.
 *
 * <p>Same harness as the database proofs: skipped unless {@code COMMERCE_IT_PG_URL} names a
 * database on this machine, and unless {@code BEHAVIOUR_CAPTURE_OUT} names the file to write.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(DefaultBehaviourCaptureIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = DefaultBehaviourCaptureIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@EnabledIfEnvironmentVariable(named = "BEHAVIOUR_CAPTURE_OUT", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DefaultBehaviourCaptureIT {

    private static final String COMMERCE_PROOF = "vacademy.io.admin_core_service.features.commerce.CommerceM1DatabaseProofIT";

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
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("DefaultBehaviourCaptureIT")) continue;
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
    @Autowired private FeeLedgerAllocationService allocation;
    @Autowired private InvoiceService invoiceService;
    @Autowired private CpoSideViewController sideView;
    @Autowired private FeeTrackingAdminController feeController;
    @Autowired private InvoiceController invoiceController;
    @Autowired private SubOrgLearnerService subOrgLearnerService;
    @Autowired private PaymentLogService paymentLogService;
    @Autowired private UserPlanRepository userPlanRepository;
    @Autowired private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @MockBean private AuthService authService;
    @MockBean private WorkflowTriggerService workflowTriggerService;
    @MockBean private PaymentNotificatonService paymentNotificatonService;
    @MockBean private DynamicNotificationService dynamicNotificationService;
    @MockBean private AsyncEnrollmentEmailService asyncEnrollmentEmailService;
    @MockBean private MediaService mediaService;

    // Fixed ids: the two runs must produce the same rows.
    private static final String PLAIN = "cap-plain-institute";
    private static final String INST = "cap-centres-institute";
    private static final String CENTRE_A = "cap-centre-a";
    private static final String CENTRE_B = "cap-centre-b";
    private static final String BATCH_PLAIN = "cap-batch-plain";
    private static final String BATCH_A = "cap-batch-a";
    private static final String BATCH_B = "cap-batch-b";
    private static final String BATCH_HO = "cap-batch-ho";

    private final CustomUserDetails plainAdmin = principal("cap-plain-admin", "ADMIN");
    private final CustomUserDetails admin = principal("cap-admin", "ADMIN");
    private final CustomUserDetails centreStaff = principal("cap-centre-a-staff", "CENTRE MANAGER");

    private final Map<String, byte[]> uploads = new ConcurrentHashMap<>();
    private final Map<String, Object> out = new LinkedHashMap<>();
    private final ObjectMapper json = new ObjectMapper()
            .findAndRegisterModules()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Capture User");
        dto.setRootUser(false);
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

    // ------------------------------------------------------------------ seed

    private void seed() {
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO client_secret_key (client_name, secret_key) VALUES ('admin_core_service', 'local-only') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO institutes (id, name, address_line, city) VALUES (?, 'Capture Plain Institute', '5 Hill Road', 'Jaipur')", PLAIN);
        db.update("INSERT INTO institutes (id, name, address_line, city) VALUES (?, 'Capture Centres Institute', '1 Main Road', 'Delhi')", INST);
        db.update("INSERT INTO institutes (id, name) VALUES (?, 'Capture Centre A')", CENTRE_A);
        db.update("INSERT INTO institutes (id, name) VALUES (?, 'Capture Centre B')", CENTRE_B);
        db.update("INSERT INTO institute_suborg (id, institute_id, suborg_id, name, status) VALUES ('cap-link-a', ?, ?, 'Centre', 'ACTIVE')", INST, CENTRE_A);
        db.update("INSERT INTO institute_suborg (id, institute_id, suborg_id, name, status) VALUES ('cap-link-b', ?, ?, 'Centre', 'ACTIVE')", INST, CENTRE_B);
        batches(PLAIN, "cap-pkg-plain", BATCH_PLAIN);
        batches(INST, "cap-pkg-inst", BATCH_A, BATCH_B, BATCH_HO);
        feePlan(PLAIN, "cap-cpo-plain");
        feePlan(INST, "cap-cpo-inst");
        db.update("INSERT INTO payment_option (id, name, status, type, complex_payment_option_id) VALUES ('cap-option-plain', 'Fee plan', 'ACTIVE', 'CPO', 'cap-cpo-plain')");
        db.update("INSERT INTO payment_option (id, name, status, type, complex_payment_option_id) VALUES ('cap-option-inst', 'Fee plan', 'ACTIVE', 'CPO', 'cap-cpo-inst')");
        db.update("INSERT INTO payment_option (id, name, status, type) VALUES ('cap-option-free', 'Free seat', 'ACTIVE', 'FREE')");
        invite("cap-invite-plain", PLAIN, null, "DEFAULT", "cap-option-plain", "cap-cpo-plain", BATCH_PLAIN);
        invite("cap-invite-inst", INST, null, "DEFAULT", "cap-option-inst", "cap-cpo-inst", BATCH_A, BATCH_B, BATCH_HO);
        invite("cap-invite-seat-a", INST, CENTRE_A, "SUB_ORG", "cap-option-free", null, BATCH_A);
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                        + "user_type, access_type, access_id, linkage_type, suborg_id) "
                        + "VALUES ('cap-staff-link', ?, ?, 'Centre staff', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                centreStaff.getUserId(), BATCH_A, BATCH_A, CENTRE_A);

        for (String learner : List.of("cap-x1", "cap-x2", "cap-x3")) {
            learner(learner, PLAIN, BATCH_PLAIN, "cap-invite-plain", "cap-option-plain", "cap-cpo-plain", null);
        }
        for (String learner : List.of("cap-a1", "cap-a2", "cap-a3")) {
            learner(learner, INST, BATCH_A, "cap-invite-inst", "cap-option-inst", "cap-cpo-inst", CENTRE_A);
        }
        learner("cap-b1", INST, BATCH_B, "cap-invite-inst", "cap-option-inst", "cap-cpo-inst", CENTRE_B);
        learner("cap-h1", INST, BATCH_HO, "cap-invite-inst", "cap-option-inst", "cap-cpo-inst", null);
    }

    private void batches(String institute, String pkg, String... batchIds) {
        db.update("INSERT INTO package (id, status, package_name) VALUES (?, 'ACTIVE', 'Capture Course')", pkg);
        db.update("INSERT INTO package_institute (id, package_id, institute_id) VALUES (?, ?, ?)", pkg + "-link", pkg, institute);
        for (String batch : batchIds) {
            db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status) "
                    + "VALUES (?, ?, 'DEFAULT', 'DEFAULT', 'ACTIVE')", batch, pkg);
        }
    }

    private void feePlan(String institute, String cpoId) {
        db.update("INSERT INTO complex_payment_option (id, name, institute_id, status) VALUES (?, 'Tuition', ?, 'ACTIVE')", cpoId, institute);
        db.update("INSERT INTO fee_type (id, name, code, cpo_id, status) VALUES (?, 'Tuition', 'TUITION', ?, 'ACTIVE')", cpoId + "-fee", cpoId);
        db.update("INSERT INTO assigned_fee_value (id, fee_type_id, amount, no_of_installments, has_installment, status) "
                + "VALUES (?, ?, 3000, 3, true, 'ACTIVE')", cpoId + "-value", cpoId + "-fee");
        LocalDate today = LocalDate.now();
        int n = 1;
        for (LocalDate due : List.of(today.minusDays(40), today.minusDays(10), today.plusDays(20))) {
            db.update("INSERT INTO aft_installments (id, assigned_fee_value_id, installment_number, amount, due_date, status) "
                    + "VALUES (?, ?, ?, 1000, ?, 'ACTIVE')", cpoId + "-inst-" + n, cpoId + "-value", n, java.sql.Date.valueOf(due));
            n++;
        }
    }

    private void invite(String invite, String institute, String centre, String tag, String option, String cpoId,
            String... batchIds) {
        db.update("INSERT INTO enroll_invite (id, name, institute_id, status, currency, tag, sub_org_id) "
                + "VALUES (?, 'Admission', ?, 'ACTIVE', 'INR', ?, ?)", invite, institute, tag, centre);
        for (String batch : batchIds) {
            db.update("INSERT INTO package_session_learner_invitation_to_payment_option (id, enroll_invite_id, package_session_id, "
                    + "payment_option_id, status, cpo_id) VALUES (?, ?, ?, ?, 'ACTIVE', ?)", invite + "-" + batch, invite, batch, option, cpoId);
        }
    }

    private void learner(String userId, String institute, String batch, String invite, String option, String cpoId,
            String centre) {
        String plan = "plan-" + userId;
        db.update("INSERT INTO user_plan (id, user_id, status, enroll_invite_id, payment_option_id, source, sub_org_id, quantity) "
                        + "VALUES (?, ?, 'ACTIVE', ?, ?, ?, ?, 1)",
                plan, userId, invite, option, centre == null ? "USER" : "SUB_ORG", centre);
        db.update("INSERT INTO student (id, user_id, username, full_name, email) VALUES (?, ?, ?, ?, ?)",
                "student-" + userId, userId, userId, "Learner " + userId, userId + "@example.test");
        db.update("INSERT INTO student_session_institute_group_mapping (id, user_id, package_session_id, institute_id, status, "
                        + "type, enrolled_date, user_plan_id, sub_org_id, comma_separated_org_roles) "
                        + "VALUES (?, ?, ?, ?, 'ACTIVE', 'PACKAGE_SESSION', now(), ?, ?, ?)",
                "enrol-" + userId, userId, batch, institute, plan, centre, centre == null ? null : "LEARNER");
        billGeneration.generateFeeBills(plan, cpoId, userId, institute);
    }

    // ------------------------------------------------------------------ what is written down

    private String nextUnpaidBill(String learner) {
        return db.queryForObject("SELECT id FROM student_fee_payment WHERE user_plan_id = ? AND COALESCE(amount_paid, 0) = 0 "
                + "ORDER BY due_date LIMIT 1", String.class, "plan-" + learner);
    }

    private String receipt(String institute, String learner) {
        return allocation.allocatePaymentForSelectedInstallments(learner, institute, List.of(nextUnpaidBill(learner)),
                new BigDecimal("1000"), "capture");
    }

    private AdminCreateInvoiceRequestDTO invoiceRequest(String institute, String learner) {
        AdminInvoiceLineItemRequestDTO line = new AdminInvoiceLineItemRequestDTO();
        line.setDescription("Uniform");
        line.setQuantity(2);
        line.setUnitPrice(new BigDecimal("250"));
        AdminCreateInvoiceRequestDTO request = new AdminCreateInvoiceRequestDTO();
        request.setInstituteId(institute);
        request.setUserIds(List.of(learner));
        request.setLineItems(List.of(line));
        request.setCurrency("INR");
        request.setDueDate(LocalDate.now().plusDays(7).atStartOfDay());
        request.setInvoiceDate(LocalDate.now().atTime(10, 0));
        return request;
    }

    private String adminInvoice(String institute, String learner, CustomUserDetails by) {
        return invoiceService.createAdminInvoices(invoiceRequest(institute, learner), by.getUserId(), false).get(0).getInvoiceId();
    }

    private String gatewayInvoice(String institute, String learner) {
        String plan = "plan-" + learner;
        String payment = paymentLogService.createPaymentLog(learner, 1000d, "RAZORPAY", "rzp", "INR",
                userPlanRepository.findById(plan).orElseThrow());
        db.update("UPDATE payment_log SET payment_status = 'PAID', status = 'SUCCESS' WHERE id = ?", payment);
        allocation.allocatePayment(payment, new BigDecimal("1000"), plan);
        invoiceService.generateInvoiceForCommittedPayment(payment, institute);
        return db.queryForObject("SELECT invoice_id FROM invoice_payment_log_mapping WHERE payment_log_id = ?", String.class, payment);
    }

    private String pdfText(String invoiceId) {
        String fileId = db.queryForObject("SELECT pdf_file_id FROM invoice WHERE id = ?", String.class, invoiceId);
        byte[] bytes = fileId == null ? null : uploads.get(fileId);
        if (bytes == null) {
            return "(no pdf)";
        }
        try (PDDocument document = PDDocument.load(bytes)) {
            return new PDFTextStripper().getText(document).replaceAll("\\s+", " ").trim();
        } catch (Exception e) {
            return "(unreadable pdf: " + e.getClass().getSimpleName() + ")";
        }
    }

    /** Everything about one issued document. A column added by a later build is left out by name. */
    private Map<String, Object> document(String invoiceId) throws Exception {
        Map<String, Object> d = new LinkedHashMap<>();
        if (invoiceId == null) {
            d.put("issued", false);
            return d;
        }
        String row = db.queryForObject("SELECT (to_jsonb(i) - 'billing_profile_id' - 'invoice_data_json')::text FROM invoice i WHERE id = ?",
                String.class, invoiceId);
        d.put("row", json.readTree(row));
        String data = db.queryForObject("SELECT invoice_data_json FROM invoice WHERE id = ?", String.class, invoiceId);
        d.put("stored_data", data == null ? null : json.readTree(data));
        d.put("line_items", db.queryForList("SELECT item_type, description, quantity, unit_price, amount FROM invoice_line_item "
                + "WHERE invoice_id = ? ORDER BY description, amount", invoiceId));
        d.put("payments", db.queryForObject("SELECT COUNT(*) FROM invoice_payment_log_mapping WHERE invoice_id = ?", Integer.class, invoiceId));
        d.put("dto", new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                .execute(status -> json.valueToTree(invoiceService.getInvoiceById(invoiceId))));
        d.put("pdf_text", pdfText(invoiceId));
        return d;
    }

    /** The outcome of a call: what it returned, or the refusal exactly as the caller gets it. */
    private Object outcome(Callable<Object> call) {
        try {
            Object result = call.call();
            return result == null ? "ok" : json.valueToTree(result);
        } catch (Exception e) {
            return "refused: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    private RecordOfflinePaymentRequestDTO payment(double amount) {
        RecordOfflinePaymentRequestDTO request = new RecordOfflinePaymentRequestDTO();
        request.setAmount(amount);
        request.setReference("CASH-1");
        request.setCurrency("INR");
        request.setGenerateInvoice(false);
        return request;
    }

    private ApplyCpoDiscountRequestDTO discount(double percent) {
        return ApplyCpoDiscountRequestDTO.builder()
                .discount(DiscountSpecDTO.builder().type("PERCENTAGE").value(percent).reason("capture").build()).build();
    }

    private Object ledger(String learner) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("bills", db.queryForList("SELECT installment_number, original_amount, amount_expected, amount_paid, status, sub_org_id "
                + "FROM student_fee_payment WHERE user_id = ? ORDER BY due_date, id", learner));
        l.put("payments", db.queryForList("SELECT payment_amount, vendor, status, payment_status, sub_org_id, unallocated_amount, recorded_by_user_id "
                + "FROM payment_log WHERE user_id = ? ORDER BY created_at, id", learner));
        l.put("plans", db.queryForList("SELECT enroll_invite_id, payment_option_id, source, status, sub_org_id "
                + "FROM user_plan WHERE user_id = ? ORDER BY created_at, id", learner));
        l.put("enrolments", db.queryForList("SELECT package_session_id, status, sub_org_id, comma_separated_org_roles "
                + "FROM student_session_institute_group_mapping WHERE user_id = ? ORDER BY package_session_id", learner));
        return l;
    }

    private SubOrgEnrollRequestDTO addMember(String learner, String optionId) {
        SubOrgEnrollRequestDTO add = new SubOrgEnrollRequestDTO();
        add.setUser(user(learner));
        add.setPackageSessionIds(List.of(BATCH_A));
        add.setSubOrgId(CENTRE_A);
        add.setInstituteId(INST);
        add.setCommaSeparatedOrgRoles("LEARNER");
        add.setPaymentOptionId(optionId);
        return add;
    }

    @Test
    void writeDownWhatAnInstituteWithNothingConfiguredGets() throws Exception {
        seed();

        // ---- documents, an institute with no centres
        as(PLAIN);
        Map<String, Object> plain = new LinkedHashMap<>();
        plain.put("receipt_1", document(receipt(PLAIN, "cap-x1")));
        plain.put("admin_invoice_preview", outcome(() -> invoiceService.previewAdminInvoice(invoiceRequest(PLAIN, "cap-x2"))));
        String plainInvoice = adminInvoice(PLAIN, "cap-x2", plainAdmin);
        plain.put("admin_invoice", document(plainInvoice));
        plain.put("gateway_invoice", document(gatewayInvoice(PLAIN, "cap-x3")));
        plain.put("receipt_2", document(receipt(PLAIN, "cap-x1")));
        db.update("UPDATE invoice SET pdf_file_id = NULL WHERE id = ?", plainInvoice);
        invoiceService.resolveOrRegeneratePdfUrl(plainInvoice);
        plain.put("admin_invoice_rerendered_pdf_text", pdfText(plainInvoice));
        out.put("institute_without_centres", plain);

        // ---- documents, an institute with centres and nothing else configured
        as(INST);
        Map<String, Object> centres = new LinkedHashMap<>();
        centres.put("receipt_centre_a", document(receipt(INST, "cap-a1")));
        centres.put("receipt_head_office", document(receipt(INST, "cap-h1")));
        centres.put("admin_invoice_preview_centre_a", outcome(() -> invoiceService.previewAdminInvoice(invoiceRequest(INST, "cap-a1"))));
        String centreInvoice = adminInvoice(INST, "cap-a1", admin);
        centres.put("admin_invoice_centre_a", document(centreInvoice));
        centres.put("gateway_invoice_centre_b", document(gatewayInvoice(INST, "cap-b1")));
        centres.put("receipt_centre_a_second", document(receipt(INST, "cap-a1")));
        String receiptAgain = receipt(INST, "cap-b1");
        centres.put("receipt_centre_b", document(receiptAgain));
        db.update("UPDATE invoice SET pdf_file_id = NULL WHERE id = ?", receiptAgain);
        invoiceService.resolveOrRegeneratePdfUrl(receiptAgain);
        centres.put("receipt_centre_b_rerendered_pdf_text", pdfText(receiptAgain));
        out.put("institute_with_centres", centres);

        // ---- who may do what on a fee plan
        as(INST);
        Map<String, Object> rights = new LinkedHashMap<>();
        String plan = "plan-cap-a2";
        String bill = nextUnpaidBill("cap-a2");
        rights.put("centre_staff_record_payment", outcome(() -> sideView.recordOfflinePayment(plan, payment(1000), centreStaff).getBody()));
        rights.put("centre_staff_discount", outcome(() -> sideView.setCpoDiscount(plan, discount(5), centreStaff).getBody()));
        rights.put("centre_staff_modify_installment", outcome(() -> sideView.modifyInstallment(bill,
                ModifyInstallmentRequestDTO.builder().dueDate(LocalDate.now().plusDays(3)).build(), centreStaff).getBody()));
        rights.put("centre_staff_split_installment", outcome(() -> sideView.splitInstallment(bill,
                SplitInstallmentRequestDTO.builder().amount(100.0).dueDate(LocalDate.now().plusDays(9)).build(), centreStaff).getBody()));
        rights.put("centre_staff_read_installments", outcome(() -> sideView.list(plan, centreStaff).getBody()));
        rights.put("centre_staff_other_centre_record_payment",
                outcome(() -> sideView.recordOfflinePayment("plan-cap-b1", payment(1000), centreStaff).getBody()));
        SelectiveAllocationRequest selected = new SelectiveAllocationRequest();
        selected.setInstituteId(INST);
        selected.setStudentFeePaymentIds(List.of(bill));
        selected.setAmount(new BigDecimal("1000"));
        rights.put("centre_staff_pay_selected_instalment",
                outcome(() -> feeController.allocatePaymentForSelectedInstallments("cap-a2", selected, centreStaff).getStatusCode().value()));
        String payable = adminInvoice(INST, "cap-a2", admin);
        rights.put("centre_staff_mark_invoice_paid",
                outcome(() -> invoiceController.markInvoicePaidManually(payable, new ManualInvoicePaymentRequestDTO(), centreStaff).getBody()));
        rights.put("admin_record_payment", outcome(() -> sideView.recordOfflinePayment(plan, payment(500), admin).getBody()));
        rights.put("admin_discount", outcome(() -> sideView.setCpoDiscount(plan, discount(20), admin).getBody()));
        rights.put("admin_discount_head_office", outcome(() -> sideView.setCpoDiscount("plan-cap-h1", discount(50), admin).getBody()));
        rights.put("ledger_after", ledger("cap-a2"));
        rights.put("ledger_head_office_after", ledger("cap-h1"));
        rights.put("ledger_centre_b_after", ledger("cap-b1"));
        out.put("fee_plan_rights", rights);

        // ---- add-member
        as(INST);
        Map<String, Object> enrol = new LinkedHashMap<>();
        enrol.put("seat", outcome(() -> {
            subOrgLearnerService.enrollLearnerToSubOrg(addMember("cap-new-seat", null), centreStaff);
            return null;
        }));
        enrol.put("seat_after", ledger("cap-new-seat"));
        enrol.put("with_fee_plan", outcome(() -> {
            SubOrgEnrollRequestDTO add = addMember("cap-new-plan", "cap-cpo-inst");
            add.setPaymentMode("OFFLINE");
            add.setOfflinePaymentAmount(1000.0);
            add.setOfflinePaymentCurrency("INR");
            subOrgLearnerService.enrollLearnerToSubOrg(add, centreStaff);
            return null;
        }));
        enrol.put("with_fee_plan_after", ledger("cap-new-plan"));
        enrol.put("with_another_institutes_plan", outcome(() -> {
            subOrgLearnerService.enrollLearnerToSubOrg(addMember("cap-new-other", "cap-cpo-plain"), admin);
            return null;
        }));
        enrol.put("with_another_institutes_plan_after", ledger("cap-new-other"));
        out.put("add_member", enrol);

        // ---- the numbering state left behind
        out.put("series", db.queryForList("SELECT institute_id, seq_scope_key, COUNT(*) AS documents, MAX(seq_no) AS highest "
                + "FROM invoice GROUP BY 1, 2 ORDER BY 1, 2"));

        String text = normalise(json.writerWithDefaultPrettyPrinter().writeValueAsString(out));
        Path file = Path.of(System.getenv("BEHAVIOUR_CAPTURE_OUT"));
        Files.writeString(file, text, StandardCharsets.UTF_8);
        assertTrue(Files.size(file) > 1000);
    }

    private static final Pattern GENERATED_ID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern TIME = Pattern.compile("\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(:\\d{2}(\\.\\d+)?)?");

    /** A date-time written as its parts: [ 2026, 11, 30, 20, 27, 41, 490648000 ]. */
    private static final Pattern TIME_PARTS = Pattern.compile("\\[ \\d{4}, \\d{1,2}, \\d{1,2}, \\d{1,2}, \\d{1,2}(, \\d{1,2})?(, \\d+)? \\]");

    /** Generated ids become #1, #2, ... in order of first appearance; clock times become a placeholder. */
    private static String normalise(String text) {
        Map<String, String> names = new LinkedHashMap<>();
        Matcher ids = GENERATED_ID.matcher(text);
        StringBuilder withIds = new StringBuilder();
        while (ids.find()) {
            String name = names.computeIfAbsent(ids.group(), k -> "#" + (names.size() + 1));
            ids.appendReplacement(withIds, Matcher.quoteReplacement(name));
        }
        ids.appendTail(withIds);
        return TIME_PARTS.matcher(TIME.matcher(withIds).replaceAll("<time>")).replaceAll("\"<time>\"");
    }
}
