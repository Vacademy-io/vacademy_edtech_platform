package vacademy.io.admin_core_service.features.invoice.controller;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.centre.service.CentreResolver;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeeAllocationLedger;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeePayment;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeeAllocationLedgerRepository;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeePaymentRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceDTO;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.entity.InvoicePaymentLogMapping;
import vacademy.io.admin_core_service.features.invoice.repository.InvoicePaymentLogMappingRepository;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.invoice.service.LearnerInvoiceList;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.institute.entity.Institute;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The per-learner list for staff limited to centres: the real list service, the real route, the
 * real centre rule and the real centre lookups, over a simulated store. With
 * security.invoice-pdf.mode=enforce the list is made of the records the caller may open one by
 * one; in log mode, and for callers who are not limited, it is the list the service builds.
 */
class InvoiceListWithinCentresTest {

    private static final String INSTITUTE = "inst-1";
    private static final String LEARNER = "learner-1";
    private static final String SCOPED = "{\"institute_id\":\"inst-1\",\"setting\":{\"CENTRE_SETTING\":{\"key\":"
            + "\"CENTRE_SETTING\",\"name\":\"Centre\",\"data\":{\"scopeFinanceToCentre\":true}}}}";
    private static final String FILES = "https://files.example.com/";

    // ---- the simulated store
    private final Map<String, Object[]> invoiceTable = new LinkedHashMap<>(); // id -> {id, sub_org_id, user_id}
    private final Map<String, Object[]> billTable = new LinkedHashMap<>();    // id -> {id, sub_org_id, user_plan_id, user_id}
    private final Map<String, List<String>> staffCentres = new HashMap<>();   // staff user -> assigned centres
    private final Map<String, String> planCentre = new HashMap<>();           // plan -> the centre it resolves to now
    private final Map<String, Set<String>> enrolledIn = new HashMap<>();      // learner -> centres of live enrolments
    private String settingsText = SCOPED;
    private String failing;                                                   // a statement of this kind fails
    private final List<String> statements = new ArrayList<>();                // the kind of every statement asked
    private final List<Integer> idCounts = new ArrayList<>();                 // ids in each IN list of the two batch lookups

    private final List<Invoice> invoicesNewestFirst = new ArrayList<>();
    private final List<StudentFeePayment> bills = new ArrayList<>();
    private final List<StudentFeeAllocationLedger> ledgerNewestFirst = new ArrayList<>();
    private final List<InvoicePaymentLogMapping> mappings = new ArrayList<>();

    private InvoiceService service;
    private MediaService media;
    private List<Object> stores;
    private InvoiceController controller;
    private CentreScopeGuard guard;
    private ListAppender<ILoggingEvent> logs;

    private final CustomUserDetails admin = principal("admin-1", "ADMIN");
    private final CustomUserDetails staffA = principal("staff-a", "TEACHER");
    private final CustomUserDetails staffB = principal("staff-b", "TEACHER");
    private final CustomUserDetails staffOfBoth = principal("staff-ab", "TEACHER");

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private static void newRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", INSTITUTE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        service = mock(InvoiceService.class, CALLS_REAL_METHODS);
        InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
        StudentFeePaymentRepository billRepository = mock(StudentFeePaymentRepository.class);
        StudentFeeAllocationLedgerRepository ledgerRepository = mock(StudentFeeAllocationLedgerRepository.class);
        InvoicePaymentLogMappingRepository mappingRepository = mock(InvoicePaymentLogMappingRepository.class);
        UserPlanRepository planRepository = mock(UserPlanRepository.class);
        media = mock(MediaService.class);
        when(invoiceRepository.findByUserIdAndInstituteIdOrderByCreatedAtDesc(LEARNER, INSTITUTE))
                .thenAnswer(call -> new ArrayList<>(invoicesNewestFirst));
        when(billRepository.findByUserId(LEARNER)).thenAnswer(call -> new ArrayList<>(bills));
        when(ledgerRepository.findByStudentFeePaymentIdInOrderByCreatedAtDesc(any()))
                .thenAnswer(call -> new ArrayList<>(ledgerNewestFirst));
        when(mappingRepository.findAllByPaymentLogIdIn(any())).thenAnswer(call -> new ArrayList<>(mappings));
        when(planRepository.findPlanCurrencyByUserPlanIds(any())).thenReturn(new ArrayList<Object[]>());
        when(media.getFilePublicUrlById(anyString())).thenAnswer(call -> FILES + call.getArgument(0) + ".pdf");
        ReflectionTestUtils.setField(service, "invoiceRepository", invoiceRepository);
        ReflectionTestUtils.setField(service, "studentFeePaymentRepository", billRepository);
        ReflectionTestUtils.setField(service, "studentFeeAllocationLedgerRepository", ledgerRepository);
        ReflectionTestUtils.setField(service, "invoicePaymentLogMappingRepository", mappingRepository);
        ReflectionTestUtils.setField(service, "userPlanRepository", planRepository);
        ReflectionTestUtils.setField(service, "mediaService", media);
        stores = List.of(invoiceRepository, billRepository, ledgerRepository, mappingRepository, planRepository, media);

        EntityManager em = mock(EntityManager.class);
        when(em.createNativeQuery(anyString())).thenAnswer(call -> {
            String sql = call.getArgument(0);
            Map<String, Object> params = new HashMap<>();
            Query query = mock(Query.class);
            when(query.setParameter(anyString(), any())).thenAnswer(set -> {
                params.put(set.getArgument(0), set.getArgument(1));
                return query;
            });
            when(query.getResultList()).thenAnswer(run -> answer(sql, params));
            return query;
        });
        CentreResolver resolver = new CentreResolver();
        ReflectionTestUtils.setField(resolver, "entityManager", em);
        InstituteSettingService settings = mock(InstituteSettingService.class);
        when(settings.getSettingData(any(), anyString())).thenCallRealMethod();
        when(settings.getSpecificSetting(any(Institute.class), anyString())).thenCallRealMethod();
        when(settings.getAllSettings(any(Institute.class))).thenCallRealMethod();
        ObjectProvider<InstituteSettingService> settingsProvider = mock(ObjectProvider.class);
        when(settingsProvider.getObject()).thenReturn(settings);
        InstituteAccessValidator guardValidator = mock(InstituteAccessValidator.class);
        when(guardValidator.isStaffPrincipal(any())).thenReturn(true);
        when(guardValidator.clientInstituteId()).thenReturn(INSTITUTE);
        BranchScope branchScope = mock(BranchScope.class);
        when(branchScope.isAdminIn(any(), any())).thenAnswer(call -> {
            CustomUserDetails user = call.getArgument(0);
            return user != null && user.getAuthorities().stream().anyMatch(a -> "ADMIN".equals(a.getAuthority()));
        });
        guard = new CentreScopeGuard(branchScope, guardValidator, resolver, settingsProvider,
                mock(ObjectProvider.class), new ObjectMapper());
        ReflectionTestUtils.setField(guard, "entityManager", em);

        controller = new InvoiceController();
        ReflectionTestUtils.setField(controller, "invoiceService", service);
        ReflectionTestUtils.setField(controller, "instituteAccessValidator", new InstituteAccessValidator());
        ReflectionTestUtils.setField(controller, "centreScopeGuard", guard);
        mode("enforce");

        staffCentres.put("staff-a", List.of("A"));
        staffCentres.put("staff-b", List.of("B"));
        staffCentres.put("staff-ab", List.of("A", "B"));
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(InvoiceController.class)).addAppender(logs);
        newRequest();
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(InvoiceController.class)).detachAppender(logs);
        RequestContextHolder.resetRequestAttributes();
    }

    /** What the simulated store answers to a statement of the centre rule. Anything else is an error. */
    @SuppressWarnings("unchecked")
    private List<?> answer(String sql, Map<String, Object> params) {
        String kind;
        List<Object> out = new ArrayList<>();
        if (sql.equals("SELECT CAST(i.setting_json AS text) FROM institutes i WHERE i.id = :id AND i.setting_json LIKE :mark")) {
            kind = "setting";
            String mark = String.valueOf(params.get("mark")).replace("%", "");
            if (INSTITUTE.equals(params.get("id")) && settingsText != null && settingsText.contains(mark)) {
                out.add(settingsText);
            }
        } else if (sql.contains("FROM faculty_subject_package_session_mapping f")) {
            kind = "assigned";
            out.addAll(staffCentres.getOrDefault(String.valueOf(params.get("userId")), List.of()));
        } else if (sql.equals("SELECT i.id, i.sub_org_id, i.user_id FROM invoice i WHERE i.id IN (:ids)")) {
            kind = "invoices";
            Collection<String> ids = (Collection<String>) params.get("ids");
            idCounts.add(ids.size());
            new LinkedHashSet<>(ids).stream().filter(invoiceTable::containsKey).forEach(id -> out.add(invoiceTable.get(id)));
        } else if (sql.equals("SELECT b.id, b.sub_org_id, b.user_plan_id, b.user_id FROM student_fee_payment b WHERE b.id IN (:ids)")) {
            kind = "bills";
            Collection<String> ids = (Collection<String>) params.get("ids");
            idCounts.add(ids.size());
            new LinkedHashSet<>(ids).stream().filter(billTable::containsKey).forEach(id -> out.add(billTable.get(id)));
        } else if (sql.equals("SELECT i.sub_org_id, i.user_id FROM invoice i WHERE i.id = :id")) {
            kind = "one invoice";
            Object[] row = invoiceTable.get(params.get("id"));
            if (row != null) {
                out.add(new Object[] {row[1], row[2]});
            }
        } else if (sql.equals("SELECT b.sub_org_id, b.user_plan_id, b.user_id FROM student_fee_payment b WHERE b.id IN (:ids)")) {
            kind = "named bills";
            for (String id : new LinkedHashSet<>((Collection<String>) params.get("ids"))) {
                Object[] row = billTable.get(id);
                if (row != null) {
                    out.add(new Object[] {row[1], row[2], row[3]});
                }
            }
        } else if (sql.startsWith("SELECT up.id, ") && sql.contains("FROM user_plan up")) {
            kind = "plans";
            for (String plan : (Collection<String>) params.get("ids")) {
                out.add(new Object[] {plan, planCentre.get(plan)});
            }
        } else if (sql.contains("FROM student_session_institute_group_mapping m") && sql.contains("LIMIT 1")) {
            kind = "learner";
            Collection<String> centres = (Collection<String>) params.get("centres");
            if (enrolledIn.getOrDefault(String.valueOf(params.get("userId")), Set.of()).stream().anyMatch(centres::contains)) {
                out.add(1);
            }
        } else {
            throw new IllegalStateException("unexpected statement: " + sql);
        }
        statements.add(kind);
        if (kind.equals(failing)) {
            throw new IllegalStateException("store");
        }
        return out;
    }

    // ---- stored records

    /** An invoice of the learner: number N-id, a PDF file, stamped with a centre or with none. */
    private Invoice invoice(String id, String centre, String total) {
        Invoice i = invoiceOf(LEARNER, id, centre, total);
        invoicesNewestFirst.add(0, i);
        return i;
    }

    /** An invoice of some learner; one of another learner is not among this learner's invoices. */
    private Invoice invoiceOf(String learner, String id, String centre, String total) {
        Invoice i = new Invoice();
        i.setId(id);
        i.setUserId(learner);
        i.setInstituteId(INSTITUTE);
        i.setSubOrgId(centre);
        i.setInvoiceNumber("N-" + id);
        i.setSubtotal(new BigDecimal(total));
        i.setTotalAmount(new BigDecimal(total));
        i.setCurrency("INR");
        i.setStatus("PAID");
        i.setPdfFileId("file-" + id);
        i.setCreatedAt(LocalDateTime.of(2030, 1, 1, 0, 0).plusMinutes(invoiceTable.size()));
        invoiceTable.put(id, new Object[] {id, centre, learner});
        return i;
    }

    private StudentFeePayment bill(String id, String centre, String plan, String status, String expected, String paid) {
        StudentFeePayment b = new StudentFeePayment();
        b.setId(id);
        b.setUserId(LEARNER);
        b.setUserPlanId(plan);
        b.setInstituteId(INSTITUTE);
        b.setSubOrgId(centre);
        b.setStatus(status);
        b.setAmountExpected(new BigDecimal(expected));
        b.setAmountPaid(new BigDecimal(paid));
        b.setCreatedAt(LocalDateTime.of(2029, 1, 1, 0, 0).plusMinutes(bills.size()));
        bills.add(b);
        billTable.put(id, new Object[] {id, centre, plan, LEARNER});
        return b;
    }

    /** A payment allocated to a bill, newest last, with the receipt issued for that payment (or none). */
    private void paid(String billId, String paymentId, Invoice receipt) {
        StudentFeeAllocationLedger ledger = new StudentFeeAllocationLedger();
        ledger.setStudentFeePaymentId(billId);
        ledger.setPaymentLogId(paymentId);
        ledgerNewestFirst.add(0, ledger);
        if (receipt != null && mappings.stream().noneMatch(m -> m.getPaymentLog().getId().equals(paymentId))) {
            PaymentLog payment = new PaymentLog();
            payment.setId(paymentId);
            InvoicePaymentLogMapping mapping = new InvoicePaymentLogMapping();
            mapping.setInvoice(receipt);
            mapping.setPaymentLog(payment);
            mappings.add(mapping);
        }
    }

    private void mode(String mode) {
        ReflectionTestUtils.setField(controller, "invoicePdfMode", mode);
    }

    // ---- asking

    private List<InvoiceDTO> listFor(CustomUserDetails user) {
        newRequest();
        return controller.getInvoicesByUser(LEARNER, INSTITUTE, user).getBody();
    }

    /** A row as the screen reads it: id, number, amount, then the receipt, the amount paid and the PDF it carries. */
    private static String shape(InvoiceDTO row) {
        StringBuilder s = new StringBuilder().append(row.getId()).append(' ').append(row.getInvoiceNumber()).append(' ')
                .append(row.getTotalAmount() == null ? null : row.getTotalAmount().toPlainString());
        if (row.getReceiptNumber() != null) {
            s.append(" receipt=").append(row.getReceiptNumber());
        }
        if (row.getAmountPaid() != null) {
            s.append(" paid=").append(row.getAmountPaid().toPlainString());
        }
        if (row.getPdfFileId() != null || row.getPdfUrl() != null) {
            s.append(" file=").append(row.getPdfFileId()).append(" link=").append(row.getPdfUrl());
        }
        return s.toString();
    }

    private static String pdf(String invoiceId) {
        return " file=file-" + invoiceId + " link=" + FILES + "file-" + invoiceId + ".pdf";
    }

    private Set<String> shapesFor(CustomUserDetails user) {
        List<InvoiceDTO> rows = listFor(user);
        Set<String> shapes = new TreeSet<>();
        rows.forEach(row -> shapes.add(shape(row)));
        assertEquals(rows.size(), shapes.size(), "two rows read the same");
        return shapes;
    }

    private static Set<String> rows(String... shapes) {
        return new TreeSet<>(List.of(shapes));
    }

    /** What the routes that open one record answer for this caller. */
    private boolean mayOpenInvoice(CustomUserDetails user, String id) {
        return allowed(() -> guard.requireInvoice(user, INSTITUTE, id));
    }

    private boolean mayOpenBill(CustomUserDetails user, String id) {
        return allowed(() -> guard.requireBills(user, INSTITUTE, List.of(id)));
    }

    private static boolean allowed(Runnable rule) {
        newRequest();
        try {
            rule.run();
            return true;
        } catch (ForbiddenException e) {
            return false;
        }
    }

    /** True when anything of this record is in the rows: its id, or a number, file or link that carries it. */
    private static boolean mentions(List<InvoiceDTO> rows, String id) {
        Pattern token = Pattern.compile("(?<![A-Za-z0-9])" + Pattern.quote(id) + "(?![A-Za-z0-9])");
        return rows.stream().anyMatch(row -> token.matcher(row.toString()).find());
    }

    private long lines(String start) {
        return logs.list.stream().filter(e -> e.getFormattedMessage().startsWith(start)).count();
    }

    private int asked() {
        return stores.stream().mapToInt(store -> Mockito.mockingDetails(store).getInvocations().size()).sum();
    }

    // ------------------------------------------------------------------ records of two centres behind one row

    @Test
    void anInstallmentPaidByReceiptsOfTwoCentresIsSplitIntoWhatEachCallerMayOpen() {
        Invoice first = invoice("r1", "A", "400.07");
        Invoice second = invoice("r2", "B", "600.07");
        bill("bill-x", "A", "plan-1", "PAID", "1000", "1000"); // keeps the centre it had when first paid
        paid("bill-x", "p1", first);
        paid("bill-x", "p2", second);
        planCentre.put("plan-1", "B");
        enrolledIn.put(LEARNER, Set.of("B"));

        // Everyone not limited: the installment under its newest receipt, the earlier receipt not listed.
        assertEquals(rows("r2 N-r2 1000" + pdf("r2")), shapesFor(admin));
        // Centre A may open the installment and the earlier receipt, not the newest one.
        assertTrue(mayOpenBill(staffA, "bill-x") && mayOpenInvoice(staffA, "r1") && !mayOpenInvoice(staffA, "r2"));
        List<InvoiceDTO> forA = listFor(staffA);
        assertEquals(List.of("sfp:bill-x PAID-bill-x 1000"), forA.stream().map(InvoiceListWithinCentresTest::shape).toList());
        assertFalse(mentions(forA, "r2"));
        assertEquals("INR", forA.get(0).getCurrency());
        assertEquals("PAID", forA.get(0).getStatus());
        // Centre B may open the newest receipt, not the installment: the receipt is an invoice of its own.
        assertTrue(!mayOpenBill(staffB, "bill-x") && mayOpenInvoice(staffB, "r2") && !mayOpenInvoice(staffB, "r1"));
        List<InvoiceDTO> forB = listFor(staffB);
        assertEquals(List.of("r2 N-r2 600.07" + pdf("r2")), forB.stream().map(InvoiceListWithinCentresTest::shape).toList());
        assertFalse(mentions(forB, "bill-x") || mentions(forB, "r1"));
        // Staff of both centres get the list as it is.
        assertEquals(rows("r2 N-r2 1000" + pdf("r2")), shapesFor(staffOfBoth));
        assertEquals(2, lines("INVOICE_LIST_NARROWED reason=outside_centre user="));
        assertEquals(1, lines("INVOICE_LIST_NARROWED reason=outside_centre user=staff-a institute=inst-1 learner=learner-1 rows=1 of=1"));
        assertEquals(1, lines("INVOICE_LIST_NARROWED reason=outside_centre user=staff-b institute=inst-1 learner=learner-1 rows=1 of=1"));
    }

    @Test
    void aPartPaidInstallmentAfterACentreChangeKeepsItsBalanceAndLosesOnlyAReceiptOfTheOtherCentre() {
        Invoice first = invoice("r1", "A", "400.07");
        StudentFeePayment installment = bill("bill-x", "A", "plan-1", "PARTIAL_PAID", "1000", "400");
        paid("bill-x", "p1", first);
        planCentre.put("plan-1", "B");
        enrolledIn.put(LEARNER, Set.of("B"));

        // Paid in part at A only: A sees the installment with its receipt, B nothing.
        String partPaidAtA = "r1 PARTIAL-bill-x 600 receipt=N-r1 paid=400" + pdf("r1");
        assertEquals(rows(partPaidAtA), shapesFor(admin));
        assertEquals(rows(partPaidAtA), shapesFor(staffA));
        assertEquals(rows(), shapesFor(staffB));

        // A second part is paid at B: the installment stays A's, the new receipt is B's.
        installment.setAmountPaid(new BigDecimal("700"));
        paid("bill-x", "p2", invoice("r2", "B", "300.07"));
        assertEquals(rows("r2 PARTIAL-bill-x 300 receipt=N-r2 paid=700" + pdf("r2")), shapesFor(admin));
        assertEquals(rows("sfp:bill-x PARTIAL-bill-x 300 paid=700"), shapesFor(staffA));
        assertEquals(rows("r2 N-r2 300.07" + pdf("r2")), shapesFor(staffB));
        assertTrue(mayOpenBill(staffA, "bill-x") && !mayOpenInvoice(staffA, "r2"));
        assertTrue(!mayOpenBill(staffB, "bill-x") && mayOpenInvoice(staffB, "r2"));
    }

    @Test
    void aReceiptForInstallmentsOfDifferentCentresShowsEachCallerTheInstallmentsTheyMayOpen() {
        // One receipt of centre A settles an installment of A and one of B, and part-pays another of B.
        Invoice receipt = invoice("r", "A", "1000.07");
        bill("bill-x", "A", "plan-1", "PAID", "300", "300");
        bill("bill-y", "B", "plan-1", "PAID", "600", "600");
        bill("bill-z", "B", "plan-1", "PARTIAL_PAID", "500", "100");
        for (String id : List.of("bill-x", "bill-y", "bill-z")) {
            paid(id, "p1", receipt);
        }
        enrolledIn.put(LEARNER, Set.of("B"));

        // As it is: the two settled installments as one row for what the receipt was issued for.
        Set<String> asItIs = rows("r N-r 1000.07" + pdf("r"), "r PARTIAL-bill-z 400 receipt=N-r paid=100" + pdf("r"));
        assertEquals(asItIs, shapesFor(admin));
        assertEquals(asItIs, shapesFor(staffOfBoth));
        // A: the receipt with A's installment only, and not the receipt's own total.
        List<InvoiceDTO> forA = listFor(staffA);
        assertEquals(List.of("r N-r 300" + pdf("r")), forA.stream().map(InvoiceListWithinCentresTest::shape).toList());
        assertEquals(new BigDecimal("300"), forA.get(0).getSubtotal());
        // B: its two installments, each as an installment without a receipt.
        List<InvoiceDTO> forB = listFor(staffB);
        assertEquals(rows("sfp:bill-y PAID-bill-y 600", "sfp:bill-z PARTIAL-bill-z 400 paid=100"), shapesFor(staffB));
        assertFalse(mentions(forB, "r") || mentions(forB, "bill-x"));
        assertEquals(1, lines("INVOICE_LIST_NARROWED reason=outside_centre user=staff-a institute=inst-1 learner=learner-1 rows=2 of=2"));
    }

    @Test
    void settledInstallmentsOfOneCentreStayOneRowUnderTheirReceipt() {
        // Two installments of A and one of B settled by one receipt of A, which the caller of A may open.
        Invoice receipt = invoice("r", "A", "900.07");
        bill("bill-x", "A", "plan-1", "PAID", "100", "100");
        bill("bill-y", "B", "plan-1", "PAID", "600", "600");
        bill("bill-w", "A", "plan-1", "PAID", "200", "200");
        for (String id : List.of("bill-x", "bill-y", "bill-w")) {
            paid(id, "p1", receipt);
        }
        assertEquals(rows("r N-r 900.07" + pdf("r")), shapesFor(admin));
        assertEquals(rows("r N-r 300" + pdf("r")), shapesFor(staffA));
        assertEquals(rows("sfp:bill-y PAID-bill-y 600"), shapesFor(staffB));
    }

    @Test
    void aReceiptAndItsInstallmentOfOneCentreGoTogether() {
        // A receipt issued at A for an installment of A, for a learner who is now enrolled in B only.
        Invoice issuedAtA = invoice("ra", "A", "500.07");
        bill("bill-a", "A", "plan-1", "PAID", "500", "500");
        paid("bill-a", "pa", issuedAtA);
        // A receipt issued at B for an installment of B.
        Invoice issuedAtB = invoice("rb", "B", "700.07");
        bill("bill-b", "B", "plan-2", "PAID", "700", "700");
        paid("bill-b", "pb", issuedAtB);
        // Unpaid installments: one of each centre, one with no centre whose plan is B's, one with neither.
        bill("due-a", "A", "plan-1", "PENDING", "100", "0");
        bill("due-b", "B", "plan-2", "PENDING", "110", "0");
        bill("due-plan-b", null, "plan-2", "PENDING", "120", "0");
        bill("due-learner", null, "plan-3", "PENDING", "130", "0");
        planCentre.put("plan-1", "B");
        planCentre.put("plan-2", "B");
        enrolledIn.put(LEARNER, Set.of("B"));

        assertEquals(rows("ra N-ra 500" + pdf("ra"), "sfp:due-a DUE-due-a 100"), shapesFor(staffA));
        assertEquals(rows("rb N-rb 700" + pdf("rb"), "sfp:due-b DUE-due-b 110", "sfp:due-plan-b DUE-due-plan-b 120",
                "sfp:due-learner DUE-due-learner 130"), shapesFor(staffB));
        for (CustomUserDetails staff : List.of(staffA, staffB)) {
            List<InvoiceDTO> answered = listFor(staff);
            for (String id : List.of("ra", "rb")) {
                assertEquals(mayOpenInvoice(staff, id), mentions(answered, id), staff.getUserId() + " " + id);
            }
            for (String id : List.of("bill-a", "bill-b", "due-a", "due-b", "due-plan-b", "due-learner")) {
                // A settled installment is listed under its receipt, which goes with it here.
                boolean listed = mentions(answered, id) || mentions(answered, id.equals("bill-a") ? "ra" : id.equals("bill-b") ? "rb" : id);
                assertEquals(mayOpenBill(staff, id), listed, staff.getUserId() + " " + id);
            }
        }
    }

    @Test
    void aReceiptOfAnotherCentreIsNotListedForStaffOfTheCentreTheLearnerIsIn() {
        // The learner is enrolled in A. A receipt is issued at B for an installment of B.
        Invoice issuedAtB = invoice("rb", "B", "700.07");
        bill("bill-b", "B", "plan-2", "PAID", "700", "700");
        paid("bill-b", "pb", issuedAtB);
        invoice("hand-b", "B", "20.07");
        bill("due-a", "A", "plan-1", "PENDING", "100", "0");
        planCentre.put("plan-1", "A");
        planCentre.put("plan-2", "B");
        enrolledIn.put(LEARNER, Set.of("A"));

        assertEquals(rows("rb N-rb 700" + pdf("rb"), "hand-b N-hand-b 20.07" + pdf("hand-b"), "sfp:due-a DUE-due-a 100"),
                shapesFor(admin));
        assertFalse(mayOpenInvoice(staffA, "rb") || mayOpenInvoice(staffA, "hand-b") || mayOpenBill(staffA, "bill-b"));
        List<InvoiceDTO> forA = listFor(staffA);
        assertEquals(List.of("sfp:due-a DUE-due-a 100"), forA.stream().map(InvoiceListWithinCentresTest::shape).toList());
        assertFalse(mentions(forA, "rb") || mentions(forA, "hand-b") || mentions(forA, "bill-b"));
        assertEquals(1, lines("INVOICE_LIST_NARROWED reason=outside_centre user=staff-a institute=inst-1 learner=learner-1 rows=2 of=3"));
    }

    @Test
    void aReceiptOfTheCallersCentreIsListedWhenTheLearnerHasLeftThatCentre() {
        // A receipt is issued at A for an installment of A. The learner has no live enrolment in A.
        Invoice issuedAtA = invoice("ra", "A", "500.07");
        bill("bill-a", "A", "plan-1", "PAID", "500", "500");
        paid("bill-a", "pa", issuedAtA);
        invoice("hand-a", "A", "10.07");
        planCentre.put("plan-1", "B");
        for (Set<String> enrolments : List.of(Set.of("B"), Set.<String>of())) {
            enrolledIn.put(LEARNER, enrolments);
            assertTrue(mayOpenInvoice(staffA, "ra") && mayOpenInvoice(staffA, "hand-a") && mayOpenBill(staffA, "bill-a"));
            assertEquals(rows("ra N-ra 500" + pdf("ra"), "hand-a N-hand-a 10.07" + pdf("hand-a")), shapesFor(staffA));
            assertEquals(rows(), shapesFor(staffB));
        }
        assertEquals(0, lines("INVOICE_LIST_NARROWED reason=outside_centre user=staff-a"));
    }

    @Test
    void aReceiptListedOnItsOwnIsTheRowThatInvoiceHasWithNoInstallmentUnderIt() {
        Invoice receipt = invoice("r", "B", "600.07");
        receipt.setInvoiceDataJson("{\"notes\":\"paid at the counter\"}");
        bill("bill-x", "A", "plan-1", "PAID", "600", "600");
        // With no payment on the installment the invoice is a row of its own.
        InvoiceDTO onItsOwn = listFor(admin).stream().filter(row -> "r".equals(row.getId())).findFirst().orElseThrow();
        assertEquals("paid at the counter", onItsOwn.getNotes());

        paid("bill-x", "p1", receipt);
        int before = asked();
        assertEquals(rows("r N-r 600" + pdf("r")), shapesFor(admin));
        int listReads = asked() - before;
        before = asked();
        List<InvoiceDTO> forB = listFor(staffB);
        assertEquals(List.of(onItsOwn.toString()), forB.stream().map(InvoiceDTO::toString).toList());
        // The row is the one the list already built: nothing more is read for it.
        assertEquals(listReads, asked() - before);
        assertEquals(rows("sfp:bill-x PAID-bill-x 600"), shapesFor(staffA));
    }

    @Test
    void aReceiptWithoutAnIdIsNotCarriedForACallerLimitedToCentres() {
        // A receipt with no id cannot be asked about, so it counts as not open.
        Invoice unnamed = invoiceOf("learner-2", " ", "A", "500.07");
        bill("bill-x", "A", "plan-1", "PAID", "500", "500");
        paid("bill-x", "p1", unnamed);

        assertEquals(rows("sfp:bill-x N-  500" + pdf(" ")), shapesFor(admin));
        assertEquals(rows("sfp:bill-x PAID-bill-x 500"), shapesFor(staffA));
        assertEquals(rows(), shapesFor(staffB));
        assertEquals(1, lines("INVOICE_LIST_NARROWED reason=outside_centre user=staff-a institute=inst-1 learner=learner-1 rows=1 of=1"));
        assertEquals(1, lines("INVOICE_LIST_NARROWED reason=outside_centre user=staff-b institute=inst-1 learner=learner-1 rows=1 of=1"));
    }

    @Test
    void anInstallmentWithABlankCentreGoesByItsLearnerLikeTheRouteThatOpensIt() {
        bill("blank", " ", "plan-1", "PENDING", "100", "0");
        planCentre.put("plan-1", "A");
        enrolledIn.put(LEARNER, Set.of("B"));
        assertTrue(mayOpenBill(staffB, "blank") && !mayOpenBill(staffA, "blank"));
        assertEquals(rows("sfp:blank DUE-blank 100"), shapesFor(staffB));
        assertEquals(rows(), shapesFor(staffA));
    }

    @Test
    void aReceiptOfAnotherLearnerThatAnInstallmentCarriesIsListedOnItsOwnWhenOnlyItIsOpen() {
        // One payment for two learners: the receipt is the other learner's, at centre A.
        Invoice shared = invoiceOf("learner-2", "rs", "A", "900.07");
        shared.setInvoiceDate(LocalDateTime.of(2030, 2, 1, 0, 0));
        shared.setDueDate(LocalDateTime.of(2030, 2, 8, 0, 0));
        shared.setDiscountAmount(new BigDecimal("10.07"));
        shared.setTaxAmount(new BigDecimal("20.07"));
        shared.setTaxIncluded(Boolean.TRUE);
        shared.setSource("ADMIN_MANUAL");
        shared.setSourceId("order-1");
        shared.setUpdatedAt(LocalDateTime.of(2030, 2, 2, 0, 0));
        shared.setInvoiceDataJson("{\"proforma\":true,\"notes\":\"paid at the counter\"}");
        bill("bill-x", "B", "plan-1", "PAID", "500", "500");
        paid("bill-x", "p1", shared);

        int before = asked();
        assertEquals(rows("rs N-rs 500" + pdf("rs")), shapesFor(admin));
        int listReads = asked() - before;
        assertEquals(rows("sfp:bill-x PAID-bill-x 500"), shapesFor(staffB));
        before = asked();
        List<InvoiceDTO> forA = listFor(staffA);
        // The row is built from what the list already holds: nothing more is read for it.
        assertEquals(listReads, asked() - before);
        assertEquals(List.of("rs N-rs 900.07" + pdf("rs")), forA.stream().map(InvoiceListWithinCentresTest::shape).toList());
        // Every value is the receipt's own; no line items, payment details or notes, and nothing of the installment.
        InvoiceDTO expected = InvoiceDTO.builder().id("rs").invoiceNumber("N-rs").proforma(true).userId("learner-2")
                .instituteId(INSTITUTE).invoiceDate(LocalDateTime.of(2030, 2, 1, 0, 0))
                .dueDate(LocalDateTime.of(2030, 2, 8, 0, 0)).subtotal(new BigDecimal("900.07"))
                .discountAmount(new BigDecimal("10.07")).taxAmount(new BigDecimal("20.07"))
                .totalAmount(new BigDecimal("900.07")).currency("INR").status("PAID").pdfFileId("file-rs")
                .pdfUrl(FILES + "file-rs.pdf").taxIncluded(true).source("ADMIN_MANUAL").sourceId("order-1").subOrgId("A")
                .createdAt(shared.getCreatedAt()).updatedAt(LocalDateTime.of(2030, 2, 2, 0, 0)).lineItems(List.of()).build();
        assertEquals(expected.toString(), forA.get(0).toString());
        assertEquals(expected, forA.get(0));
        assertFalse(mentions(forA, "bill-x"));
    }

    @Test
    void aReceiptOfAnotherInstituteIsNotListedOnItsOwn() {
        // The receipt an installment here carries is filed under another institute and names no centre.
        Invoice elsewhere = invoiceOf(LEARNER, "re", null, "700.07");
        elsewhere.setInstituteId("inst-2");
        bill("bill-y", "B", "plan-1", "PAID", "500", "500");
        paid("bill-y", "p1", elsewhere);
        enrolledIn.put(LEARNER, Set.of("A"));

        assertEquals(rows("re N-re 500" + pdf("re")), shapesFor(admin));
        assertTrue(mayOpenInvoice(staffA, "re") && !mayOpenBill(staffA, "bill-y"));
        assertEquals(rows(), shapesFor(staffA), "the list is one institute's");
        assertTrue(mayOpenBill(staffB, "bill-y") && !mayOpenInvoice(staffB, "re"));
        assertEquals(rows("sfp:bill-y PAID-bill-y 500"), shapesFor(staffB));
    }

    @Test
    void invoicesWithNoInstallmentGoByTheirOwnCentreElseTheirLearner() {
        invoice("hand-a", "A", "10.07");
        invoice("hand-b", "B", "20.07");
        invoice("hand-none", null, "30.07");
        enrolledIn.put(LEARNER, Set.of("B"));
        assertEquals(rows("hand-a N-hand-a 10.07" + pdf("hand-a")), shapesFor(staffA));
        assertEquals(rows("hand-b N-hand-b 20.07" + pdf("hand-b"), "hand-none N-hand-none 30.07" + pdf("hand-none")),
                shapesFor(staffB));
        assertEquals(1, lines("INVOICE_LIST_NARROWED reason=outside_centre user=staff-a institute=inst-1 learner=learner-1 rows=2 of=3"));
    }

    @Test
    void theNarrowedListKeepsTheOrderOfTheList() {
        Date soon = Date.from(LocalDateTime.of(2031, 1, 1, 0, 0).atZone(ZoneId.systemDefault()).toInstant());
        Date later = Date.from(LocalDateTime.of(2031, 2, 1, 0, 0).atZone(ZoneId.systemDefault()).toInstant());
        Date last = Date.from(LocalDateTime.of(2031, 3, 1, 0, 0).atZone(ZoneId.systemDefault()).toInstant());
        Invoice receipt = invoice("r", "B", "300.07");
        bill("third", "A", "plan-1", "PAID", "300", "300").setDueDate(last);
        paid("third", "p1", receipt);
        bill("second", "A", "plan-1", "PENDING", "200", "0").setDueDate(later);
        bill("other", "B", "plan-1", "PENDING", "250", "0").setDueDate(later);
        bill("first", "A", "plan-1", "PENDING", "100", "0").setDueDate(soon);
        invoice("hand-a", "A", "10.07");
        invoice("hand-a-newer", "A", "11.07");

        assertEquals(List.of("sfp:first", "sfp:second", "sfp:other", "r", "hand-a-newer", "hand-a"),
                listFor(admin).stream().map(InvoiceDTO::getId).toList());
        assertEquals(List.of("sfp:first", "sfp:second", "sfp:third", "hand-a-newer", "hand-a"),
                listFor(staffA).stream().map(InvoiceDTO::getId).toList());
        // The receipt, listed on its own for B, has no due date and sorts with the invoices.
        assertEquals(List.of("sfp:other", "r"), listFor(staffB).stream().map(InvoiceDTO::getId).toList());
    }

    @Test
    void installmentsWithoutAnInstituteStayOutForALearnerEnrolledElsewhereAndAreNotAskedAbout() {
        Invoice receipt = invoice("r", "A", "100.07");
        bill("legacy", "A", "plan-1", "PAID", "100", "100").setInstituteId(null);
        paid("legacy", "p1", receipt);
        bill("ours", "A", "plan-1", "PENDING", "50", "0");
        RecordInstituteResolver enrolments = mock(RecordInstituteResolver.class);
        when(enrolments.ofLearner(LEARNER)).thenReturn(List.of("inst-2"));
        ReflectionTestUtils.setField(controller, "recordInstituteResolver", enrolments);

        assertEquals(rows("sfp:ours DUE-ours 50"), shapesFor(admin));
        statements.clear();
        idCounts.clear();
        assertEquals(rows("sfp:ours DUE-ours 50"), shapesFor(staffA));
        assertEquals(List.of("setting", "assigned", "bills"), statements);
        assertEquals(List.of(1), idCounts);
        assertEquals(rows(), shapesFor(staffB));
    }

    // ------------------------------------------------------------------ log mode, and callers who are not limited

    @Test
    void logModeAnswersWithTheListTheServiceBuiltAndSaysWhatEnforcingWouldChange() {
        Invoice first = invoice("r1", "A", "400.07");
        Invoice second = invoice("r2", "B", "600.07");
        bill("bill-x", "A", "plan-1", "PAID", "1000", "1000");
        paid("bill-x", "p1", first);
        paid("bill-x", "p2", second);
        invoice("hand-b", "B", "20.07");
        bill("due-a", "A", "plan-1", "PENDING", "100", "0");
        enrolledIn.put(LEARNER, Set.of("B"));
        LearnerInvoiceList[] built = new LearnerInvoiceList[1];
        List<String> asBuilt = new ArrayList<>();
        doAnswer(call -> {
            built[0] = (LearnerInvoiceList) call.callRealMethod();
            asBuilt.clear();
            built[0].rows().forEach(row -> asBuilt.add(row.toString()));
            return built[0];
        }).when(service).learnerInvoices(LEARNER, INSTITUTE);
        List<String> unrestricted = service.getInvoicesByUserId(LEARNER, INSTITUTE).stream().map(InvoiceDTO::toString).toList();
        assertEquals(3, unrestricted.size());

        for (String mode : new String[] {"log", null, "", "something else"}) {
            mode(mode);
            logs.list.clear();
            for (CustomUserDetails caller : List.of(staffA, staffB, staffOfBoth, admin)) {
                List<InvoiceDTO> answered = listFor(caller);
                assertSame(built[0].rows(), answered, caller.getUserId());
                assertEquals(unrestricted, answered.stream().map(InvoiceDTO::toString).toList(), caller.getUserId());
                assertEquals(asBuilt, answered.stream().map(InvoiceDTO::toString).toList(), caller.getUserId());
            }
            // A: the installment row loses its receipt, the invoice of B goes. B: the installment row and the due one go.
            assertEquals(1, lines("INVOICE_LIST_WOULD_NARROW reason=outside_centre user=staff-a institute=inst-1 learner=learner-1 rows=2 of=3"));
            assertEquals(1, lines("INVOICE_LIST_WOULD_NARROW reason=outside_centre user=staff-b institute=inst-1 learner=learner-1 rows=2 of=3"));
            assertEquals(2, lines("INVOICE_LIST_"));
        }
        // The line counts what enforcing changes: the same numbers, and the answers they describe.
        mode("enforce");
        logs.list.clear();
        assertEquals(rows("sfp:bill-x PAID-bill-x 1000", "sfp:due-a DUE-due-a 100"), shapesFor(staffA));
        assertEquals(rows("r2 N-r2 600.07" + pdf("r2"), "hand-b N-hand-b 20.07" + pdf("hand-b")), shapesFor(staffB));
        assertEquals(1, lines("INVOICE_LIST_NARROWED reason=outside_centre user=staff-a institute=inst-1 learner=learner-1 rows=2 of=3"));
        assertEquals(1, lines("INVOICE_LIST_NARROWED reason=outside_centre user=staff-b institute=inst-1 learner=learner-1 rows=2 of=3"));
    }

    @Test
    void aCallerWhoMayOpenEveryRecordGetsTheSameListAndNoLine() {
        Invoice receipt = invoice("r", "A", "300.07");
        bill("bill-x", "A", "plan-1", "PAID", "300", "300");
        paid("bill-x", "p1", receipt);
        bill("due-a", null, "plan-1", "PENDING", "100", "0");
        planCentre.put("plan-1", "A");
        LearnerInvoiceList[] built = new LearnerInvoiceList[1];
        doAnswer(call -> built[0] = (LearnerInvoiceList) call.callRealMethod()).when(service).learnerInvoices(LEARNER, INSTITUTE);
        for (String mode : List.of("enforce", "log")) {
            mode(mode);
            assertSame(listFor(staffA), built[0].rows());
            assertEquals(2, built[0].rows().size());
        }
        assertEquals(0, lines("INVOICE_LIST_"));
    }

    @Test
    void callersWhoAreNotLimitedGetTheListTheServiceBuiltInEveryMode() {
        Invoice first = invoice("r1", "A", "400.07");
        Invoice second = invoice("r2", "B", "600.07");
        bill("bill-x", "A", "plan-1", "PAID", "1000", "1000");
        paid("bill-x", "p1", first);
        paid("bill-x", "p2", second);
        invoice("hand-b", "B", "20.07");
        bill("due-a", "A", "plan-1", "PENDING", "100", "0");
        enrolledIn.put(LEARNER, Set.of("B"));
        List<String> unrestricted = service.getInvoicesByUserId(LEARNER, INSTITUTE).stream().map(InvoiceDTO::toString).toList();
        assertEquals(3, unrestricted.size());
        LearnerInvoiceList[] built = new LearnerInvoiceList[1];
        doAnswer(call -> built[0] = (LearnerInvoiceList) call.callRealMethod()).when(service).learnerInvoices(LEARNER, INSTITUTE);
        CustomUserDetails unassigned = principal("staff-none", "TEACHER");

        for (String mode : List.of("enforce", "log", "off")) {
            mode(mode);
            // An admin, and staff with no centre assignment.
            for (CustomUserDetails caller : List.of(admin, unassigned)) {
                List<InvoiceDTO> answered = listFor(caller);
                assertSame(built[0].rows(), answered, mode + " " + caller.getUserId());
                assertEquals(unrestricted, answered.stream().map(InvoiceDTO::toString).toList(), mode + " " + caller.getUserId());
            }
            // Staff of one centre in an institute that does not limit its staff to centres.
            settingsText = "{\"institute_id\":\"inst-1\",\"setting\":{}}";
            List<InvoiceDTO> answered = listFor(staffA);
            assertSame(built[0].rows(), answered, mode);
            assertEquals(unrestricted, answered.stream().map(InvoiceDTO::toString).toList(), mode);
            settingsText = SCOPED;
        }
        // With the rule switched off the same holds for staff of one centre.
        List<InvoiceDTO> answered = listFor(staffA);
        assertSame(built[0].rows(), answered);
        assertEquals(unrestricted, answered.stream().map(InvoiceDTO::toString).toList());
        assertEquals(0, lines("INVOICE_LIST_"));
    }

    /** Several hundred rows of every kind, for centre A; some records are B's or go by a learner who is not in A. */
    private void aLongList(int scale) {
        for (int n = 0; n < 12 * scale; n++) { // settled, each under its own receipt
            bill("paid-" + n, "A", "plan-1", "PAID", "100", "100");
            paid("paid-" + n, "pay-" + n, invoice("rcpt-" + n, n % 4 == 0 ? "B" : "A", "100.07"));
        }
        for (int n = 0; n < 3 * scale; n++) { // settled, neither the installment nor its receipt carries a centre
            bill("old-" + n, null, "plan-old-" + (n % 5), "PAID", "100", "100");
            paid("old-" + n, "oldpay-" + n, invoice("oldrcpt-" + n, null, "100.07"));
        }
        Invoice shared = invoice("shared", "A", "300.07"); // one payment part-paying three installments
        for (int n = 0; n < 3; n++) {
            bill("part-" + n, n == 0 ? "B" : "A", "plan-1", "PARTIAL_PAID", "500", "100");
            paid("part-" + n, "pay-shared", shared);
        }
        for (int n = 0; n < 10 * scale; n++) { // due, stamped
            bill("due-" + n, n % 3 == 0 ? "B" : "A", "plan-1", "PENDING", "100", "0");
        }
        for (int n = 0; n < 5 * scale; n++) { // due, no centre: the plan decides
            bill("plain-" + n, null, "plan-x-" + (n % 25), "PENDING", "100", "0");
        }
        for (int n = 0; n < 2 * scale; n++) { // invoices with no installment
            invoice("hand-" + n, n % 2 == 0 ? "A" : null, "50.07");
        }
        for (int n = 0; n < 25; n += 2) {
            planCentre.put("plan-x-" + n, "A");
        }
        enrolledIn.put(LEARNER, Set.of("A"));
    }

    @Test
    void theRuleAsksAFixedNumberOfStatementsWhateverTheNumberOfRows() {
        List<String> limited = List.of("setting", "assigned", "invoices", "learner", "bills", "plans", "learner");
        Map<Integer, Integer> narrowedRows = new HashMap<>();
        for (int scale : new int[] {1, 10}) {
            invoicesNewestFirst.clear();
            bills.clear();
            ledgerNewestFirst.clear();
            mappings.clear();
            invoiceTable.clear();
            billTable.clear();
            aLongList(scale);
            int rows = service.getInvoicesByUserId(LEARNER, INSTITUTE).size();
            assertEquals(scale == 1 ? 35 : 323, rows);
            int listAsks = 0;
            for (String who : List.of("off", "admin", "unassigned", "scoping-off", "limited/log", "limited/enforce")) {
                CustomUserDetails caller = who.equals("admin") ? admin
                        : who.equals("unassigned") ? principal("staff-none", "TEACHER") : staffA;
                settingsText = who.equals("scoping-off") ? "{\"institute_id\":\"inst-1\",\"setting\":{}}" : SCOPED;
                mode(who.equals("off") ? "off" : who.endsWith("enforce") ? "enforce" : "log");
                statements.clear();
                idCounts.clear();
                int before = asked();
                List<InvoiceDTO> answered = listFor(caller);
                // The list itself is read once for everyone, the limited caller included.
                if (who.equals("off")) {
                    listAsks = asked() - before;
                }
                assertEquals(listAsks, asked() - before, who);
                assertEquals(switch (who) {
                    case "off" -> List.of();
                    case "admin", "scoping-off" -> List.of("setting");
                    case "unassigned" -> List.of("setting", "assigned");
                    default -> limited;
                }, statements, who + " at " + rows + " rows");
                if (who.startsWith("limited")) {
                    // Every invoice the rows show and every installment behind them, each asked about once.
                    assertEquals(List.of(17 * scale + 1, 30 * scale + 3), idCounts, who);
                }
                if (who.equals("limited/enforce")) {
                    narrowedRows.put(scale, answered.size());
                } else {
                    assertEquals(rows, answered.size(), who);
                }
            }
        }
        assertTrue(narrowedRows.get(1) < 35 && narrowedRows.get(10) < 323 && narrowedRows.get(10) > narrowedRows.get(1));
    }

    @Test
    void aRuleThatCannotBeAskedChangesNothingInLogModeAndFailsTheRequestWhenEnforced() {
        Invoice receipt = invoice("r", "B", "300.07");
        bill("bill-x", "A", "plan-1", "PAID", "300", "300");
        paid("bill-x", "p1", receipt);
        LearnerInvoiceList[] built = new LearnerInvoiceList[1];
        doAnswer(call -> built[0] = (LearnerInvoiceList) call.callRealMethod()).when(service).learnerInvoices(LEARNER, INSTITUTE);
        int failures = 0;
        for (String kind : List.of("assigned", "invoices", "bills", "plans", "learner")) {
            if (kind.equals("plans") || kind.equals("learner")) { // asked only for a record with no centre
                billTable.put("bill-x", new Object[] {"bill-x", null, "plan-1", LEARNER});
            }
            failing = kind;
            mode("log");
            assertSame(listFor(staffA), built[0].rows(), kind);
            assertEquals(++failures, lines("INVOICE_LIST_CHECK_FAILED error=IllegalStateException"), kind);
            mode("enforce");
            assertThrows(IllegalStateException.class, () -> listFor(staffA), kind);
        }
        assertEquals(0, lines("INVOICE_LIST_NARROWED") + lines("INVOICE_LIST_WOULD_NARROW"));
    }

    // ------------------------------------------------------------------ any learner

    /**
     * Generated learners. Every listed installment shows a different power of two, so the
     * installments a row adds up can be read from its amount; every invoice has an amount below
     * one, so a row that is an invoice of its own can be told from an installment row.
     */
    @Test
    void forAnyLearnerTheEnforcedListIsMadeOfExactlyTheOpenRecordsTheListShows() {
        int narrowed = 0;
        int splitOrStripped = 0;
        int listedOnTheirOwn = 0;
        for (int seed = 0; seed < 400; seed++) {
            Random random = new Random(seed);
            invoicesNewestFirst.clear();
            bills.clear();
            ledgerNewestFirst.clear();
            mappings.clear();
            invoiceTable.clear();
            billTable.clear();
            planCentre.clear();
            String[] centres = {"A", "B", null};
            String[] billCentres = {"A", "B", null, null, " "};
            String[] plans = {"plan-1", "plan-2", null};
            String[] statuses = {"PAID", "PAID", "PAID", "PARTIAL_PAID", "PENDING", "OVERDUE", "CANCELLED", "DELETED"};
            enrolledIn.put(LEARNER, new Set[] {Set.of("A"), Set.of("B"), Set.of("A", "B"), Set.of()}[random.nextInt(4)]);
            enrolledIn.put("learner-2", random.nextBoolean() ? Set.of("A") : Set.of("B"));
            for (String plan : List.of("plan-1", "plan-2")) {
                String centre = centres[random.nextInt(3)];
                if (centre != null) {
                    planCentre.put(plan, centre);
                }
            }
            List<Invoice> receipts = new ArrayList<>();
            int invoiceCount = random.nextInt(6);
            for (int k = 0; k < invoiceCount; k++) {
                receipts.add(invoice("inv" + k, centres[random.nextInt(3)], "0." + (37 + k)));
            }
            if (random.nextInt(3) == 0) { // a receipt that is another learner's
                receipts.add(invoiceOf("learner-2", "inv-other", centres[random.nextInt(3)], "0.99"));
            }
            Map<String, Integer> amountOf = new HashMap<>();
            int billCount = random.nextInt(8);
            for (int k = 0; k < billCount; k++) {
                String status = statuses[random.nextInt(statuses.length)];
                int shown = 1 << k;
                int alreadyPaid = status.equals("PARTIAL_PAID") ? 1000 : status.equals("OVERDUE") ? 1000 * random.nextInt(2) : 0;
                boolean cancelledUnpaid = status.equals("CANCELLED") && random.nextBoolean();
                String expected = String.valueOf(shown + alreadyPaid);
                String paid = status.equals("PAID") || (status.equals("CANCELLED") && !cancelledUnpaid) ? String.valueOf(shown)
                        : String.valueOf(alreadyPaid);
                StudentFeePayment b = bill("bill" + k, billCentres[random.nextInt(billCentres.length)],
                        plans[random.nextInt(3)], status, expected, paid);
                if (random.nextInt(10) == 0) {
                    b.setInstituteId(random.nextBoolean() ? "inst-2" : null);
                }
                amountOf.put("bill" + k, shown);
                int payments = random.nextInt(3);
                for (int p = 0; p < payments; p++) {
                    paid("bill" + k, "pay" + random.nextInt(5), null);
                }
            }
            for (int p = 0; p < 5; p++) { // which payments have a receipt
                if (!receipts.isEmpty() && random.nextInt(4) != 0) {
                    PaymentLog payment = new PaymentLog();
                    payment.setId("pay" + p);
                    InvoicePaymentLogMapping mapping = new InvoicePaymentLogMapping();
                    mapping.setInvoice(receipts.get(random.nextInt(receipts.size())));
                    mapping.setPaymentLog(payment);
                    mappings.add(mapping);
                }
            }

            mode("enforce");
            List<InvoiceDTO> asItIs = listFor(admin);
            Set<String> listedInstallments = installmentsIn(asItIs, amountOf, "seed " + seed);
            for (CustomUserDetails caller : List.of(staffA, staffB, staffOfBoth)) {
                String at = "seed " + seed + " " + caller.getUserId();
                List<InvoiceDTO> answered = listFor(caller);
                Set<String> answeredInstallments = installmentsIn(answered, amountOf, at);
                boolean everythingOpen = true;
                for (String id : invoiceTable.keySet()) {
                    boolean open = mayOpenInvoice(caller, id);
                    boolean listed = mentions(asItIs, id);
                    // Nothing of an invoice the caller may not open; every listed invoice the caller may open.
                    assertEquals(open && listed, mentions(answered, id), at + " invoice " + id);
                    everythingOpen &= open || !listed;
                }
                for (String id : billTable.keySet()) {
                    boolean open = mayOpenBill(caller, id);
                    boolean listed = listedInstallments.contains(id);
                    // The same for installments, read from the amounts the rows add up.
                    assertEquals(open && listed, answeredInstallments.contains(id), at + " installment " + id);
                    if (!open) {
                        assertFalse(mentions(answered, id), at + " installment " + id + " is named");
                    }
                    everythingOpen &= open || !listed;
                }
                for (InvoiceDTO row : answered) {
                    if (row.getId().startsWith("sfp:")) { // an installment row without a receipt carries nothing of one
                        assertNull(row.getPdfUrl(), at);
                        assertNull(row.getPdfFileId(), at);
                        assertNull(row.getReceiptNumber(), at);
                    }
                }
                List<String> asItIsText = asItIs.stream().map(InvoiceDTO::toString).toList();
                List<String> answeredText = answered.stream().map(InvoiceDTO::toString).toList();
                if (everythingOpen) {
                    assertEquals(asItIsText, answeredText, at);
                } else {
                    narrowed++;
                    assertFalse(asItIsText.equals(answeredText), at);
                    if (answered.stream().anyMatch(row -> !asItIsText.contains(row.toString()) && row.getTotalAmount().scale() == 0)) {
                        splitOrStripped++;
                    }
                    if (answered.stream().anyMatch(row -> !asItIsText.contains(row.toString()) && row.getTotalAmount().scale() > 0)) {
                        listedOnTheirOwn++;
                    }
                }
                // In log mode the same caller gets the list as it is.
                mode("log");
                assertEquals(asItIsText, listFor(caller).stream().map(InvoiceDTO::toString).toList(), at);
                mode("enforce");
            }
        }
        // The generated learners do exercise every way the list changes.
        assertTrue(narrowed > 300 && splitOrStripped > 100 && listedOnTheirOwn > 50,
                narrowed + " narrowed, " + splitOrStripped + " with a changed installment row, " + listedOnTheirOwn
                        + " with a receipt listed on its own");
    }

    /** The installments the rows add up, read from their amounts; no installment is in two rows. */
    private static Set<String> installmentsIn(List<InvoiceDTO> rows, Map<String, Integer> amountOf, String at) {
        Set<String> found = new LinkedHashSet<>();
        for (InvoiceDTO row : rows) {
            if (row.getTotalAmount().scale() > 0) {
                continue; // an invoice of its own
            }
            int amount = row.getTotalAmount().intValueExact();
            assertTrue(amount > 0, at + ": an installment row for nothing");
            for (Map.Entry<String, Integer> installment : amountOf.entrySet()) {
                if ((amount & installment.getValue()) != 0) {
                    assertTrue(found.add(installment.getKey()), at + ": " + installment.getKey() + " is in two rows");
                    amount -= installment.getValue();
                }
            }
            assertEquals(0, amount, at + ": a row adds up more than the installments");
        }
        return found;
    }
}
