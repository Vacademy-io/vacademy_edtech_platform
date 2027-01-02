package vacademy.io.admin_core_service.features.invoice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.StaffRouteGuard;
import vacademy.io.admin_core_service.features.centre.service.CentreResolver;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.invoice.service.ManualReminderService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.institute.entity.Institute;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The two reminder routes, of an installment and of an invoice: who may send one, whether the
 * request reaches the service behind the route, and in which order the checks run. Spring wires
 * the controller, the staff check and the institute check as in the service, around the settings
 * of the property file. The centre rule is the real one over a simulated store; the invoice
 * lookup is the real one over a mocked repository; what sends the reminders is a mock.
 */
class InvoiceReminderRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROUTES = "/admin-core-service/v1/invoices";

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";

    /** The property file as it is, and with the one setting these checks are governed by turned off. */
    private static final Map<String, Object> AS_DEPLOYED = Map.of();
    private static final Map<String, Object> GUARDS_OFF = Map.of("SECURITY_INSTITUTE_GUARDS_ENFORCE", "false");

    private static final String NOT_STAFF = "Access denied: staff role required";
    private static final String NO_INSTITUTE = "Access denied: the institute of this record could not be resolved";
    private static final String OTHER_CENTRE = "Access denied: this record belongs to another centre";
    private static final String SENT = "{\"sent\":true}";

    private static final String CENTRES_ON = "{\"institute_id\":\"inst-here\",\"setting\":{\"CENTRE_SETTING\":{\"key\":"
            + "\"CENTRE_SETTING\",\"name\":\"Centre\",\"data\":{\"scopeFinanceToCentre\":true}}}}";

    private static final SignedInCaller ADMIN = SignedInCaller.of("admin-1").with(HERE, "ADMIN").selecting(HERE);
    /** Assigned to centre A of the institute. */
    private static final SignedInCaller STAFF_OF_A = SignedInCaller.of("staff-a").with(HERE, "TEACHER").selecting(HERE);
    private static final SignedInCaller CUSTOM_ROLE = SignedInCaller.of("staff-2").with(HERE, "ACCOUNTS OFFICE").selecting(HERE);
    private static final List<SignedInCaller> STAFF_HERE = List.of(ADMIN, STAFF_OF_A, CUSTOM_ROLE);

    /** Works in another institute, and has that one selected. */
    private static final List<SignedInCaller> STAFF_ELSEWHERE = List.of(
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            SignedInCaller.of("other-2").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(ELSEWHERE),
            ADMIN.with(ELSEWHERE, "TEACHER").selecting(ELSEWHERE));
    private static final SignedInCaller LEARNER = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);
    private static final SignedInCaller PLATFORM = SignedInCaller.of("platform-1").selecting(HERE);

    // ---- the simulated store
    private final Map<String, String> billInstitute = new HashMap<>();      // what the record lookup finds
    private final Map<String, Object[]> billTable = new LinkedHashMap<>();  // id -> {sub_org_id, user_plan_id, user_id}
    private final Map<String, Invoice> invoiceTable = new LinkedHashMap<>();
    private final Map<String, List<String>> staffCentres = new HashMap<>(); // staff user -> assigned centres
    private String settingsOfHere = CENTRES_ON;
    /** The kind of every statement the centre rule asked, in order. */
    private final List<String> statements = new ArrayList<>();

    private final InvoiceService invoices = mock(InvoiceService.class, CALLS_REAL_METHODS);
    private final InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
    private final Collaborators collaborators = Collaborators
            .of(InvoiceController.class, StaffRouteGuard.class, InstituteAccessValidator.class)
            .without(StaffRouteGuard.class, InstituteAccessValidator.class)
            .with(InvoiceService.class, invoices);
    private final ManualReminderService reminders = collaborators.get(ManualReminderService.class);
    private final RecordInstituteResolver records = collaborators.get(RecordInstituteResolver.class);
    private final LogLines guardLog = LogLines.of(InstituteAccessValidator.class);
    private final Map<Map<String, Object>, RuleDeployment> services = new HashMap<>();
    private final Map<Map<String, Object>, MockMvc> routes = new HashMap<>();

    @BeforeEach
    void setUp() {
        bill("bill-a", HERE, "A");
        bill("bill-b", HERE, "B");
        bill("bill-elsewhere", ELSEWHERE, "X");
        bill("bill-of-none", null, "A");
        invoice("inv-a", HERE, "A");
        invoice("inv-b", HERE, "B");
        invoice("inv-elsewhere", ELSEWHERE, "X");
        invoice("inv-of-none", null, "A");
        staffCentres.put(STAFF_OF_A.userId(), List.of("A"));

        when(records.ofBill(any())).thenAnswer(call -> {
            String institute = billInstitute.get(call.<String>getArgument(0));
            return institute == null ? List.of() : List.of(institute);
        });
        when(reminders.triggerReminderForSfp(any(), any())).thenReturn(Map.of("sent", true));

        when(invoiceRepository.findById(any()))
                .thenAnswer(call -> Optional.ofNullable(invoiceTable.get(call.<String>getArgument(0))));
        when(invoiceRepository.findInvoiceInstituteId(any())).thenAnswer(call -> {
            Invoice invoice = invoiceTable.get(call.<String>getArgument(0));
            return invoice == null ? List.of() : Collections.singletonList(invoice.getInstituteId());
        });
        ReflectionTestUtils.setField(invoices, "invoiceRepository", invoiceRepository);
        // The reminder of an invoice on record is a mock; of any other id it is the service's own code.
        for (String invoiceId : invoiceTable.keySet()) {
            doReturn(Map.of("sent", true)).when(invoices).sendInvoiceReminder(eq(invoiceId), any());
        }
        collaborators.with(CentreScopeGuard.class, centreRule());
    }

    @AfterEach
    void stop() {
        services.values().forEach(RuleDeployment::close);
        guardLog.close();
    }

    private void bill(String id, String institute, String centre) {
        billInstitute.put(id, institute);
        billTable.put(id, new Object[] {centre, "plan-of-" + id, "learner-of-" + id});
    }

    private void invoice(String id, String institute, String centre) {
        Invoice invoice = new Invoice();
        invoice.setId(id);
        invoice.setInstituteId(institute);
        invoice.setSubOrgId(centre);
        invoice.setUserId("learner-of-" + id);
        invoiceTable.put(id, invoice);
    }

    /** The centre rule of the service, reading the simulated store. */
    @SuppressWarnings("unchecked")
    private CentreScopeGuard centreRule() {
        EntityManager store = mock(EntityManager.class);
        when(store.createNativeQuery(anyString())).thenAnswer(call -> {
            String sql = call.getArgument(0);
            Map<String, Object> params = new HashMap<>();
            Query query = mock(Query.class);
            when(query.setParameter(anyString(), any())).thenAnswer(set -> {
                params.put(set.getArgument(0), set.getArgument(1));
                return query;
            });
            when(query.getResultList()).thenAnswer(run -> stored(sql, params));
            return query;
        });
        CentreResolver resolver = new CentreResolver();
        ReflectionTestUtils.setField(resolver, "entityManager", store);
        InstituteSettingService settings = mock(InstituteSettingService.class);
        when(settings.getSettingData(any(), anyString())).thenCallRealMethod();
        when(settings.getSpecificSetting(any(Institute.class), anyString())).thenCallRealMethod();
        when(settings.getAllSettings(any(Institute.class))).thenCallRealMethod();
        ObjectProvider<InstituteSettingService> settingsProvider = mock(ObjectProvider.class);
        when(settingsProvider.getObject()).thenReturn(settings);
        BranchScope branchScope = mock(BranchScope.class);
        when(branchScope.isAdminIn(any(), any())).thenAnswer(call -> {
            CustomUserDetails user = call.getArgument(0);
            return user != null && user.getAuthorities().stream().anyMatch(a -> "ADMIN".equals(a.getAuthority()));
        });
        CentreScopeGuard rule = new CentreScopeGuard(branchScope, new InstituteAccessValidator(), resolver,
                settingsProvider, mock(ObjectProvider.class), new ObjectMapper());
        ReflectionTestUtils.setField(rule, "entityManager", store);
        return rule;
    }

    /** What the simulated store answers to a statement of the centre rule. Anything else is an error. */
    @SuppressWarnings("unchecked")
    private List<?> stored(String sql, Map<String, Object> params) {
        List<Object> out = new ArrayList<>();
        if (sql.equals("SELECT CAST(i.setting_json AS text) FROM institutes i WHERE i.id = :id AND i.setting_json LIKE :mark")) {
            statements.add("setting");
            if (HERE.equals(params.get("id")) && settingsOfHere != null) {
                out.add(settingsOfHere);
            }
        } else if (sql.contains("FROM faculty_subject_package_session_mapping f")) {
            statements.add("assigned");
            out.addAll(staffCentres.getOrDefault(String.valueOf(params.get("userId")), List.of()));
        } else if (sql.equals("SELECT b.sub_org_id, b.user_plan_id, b.user_id FROM student_fee_payment b WHERE b.id IN (:ids)")) {
            statements.add("bill");
            for (String id : (Collection<String>) params.get("ids")) {
                if (billTable.containsKey(id)) {
                    out.add(billTable.get(id));
                }
            }
        } else if (sql.equals("SELECT i.sub_org_id, i.user_id FROM invoice i WHERE i.id = :id")) {
            statements.add("invoice");
            Invoice invoice = invoiceTable.get(String.valueOf(params.get("id")));
            if (invoice != null) {
                out.add(new Object[] {invoice.getSubOrgId(), invoice.getUserId()});
            }
        } else {
            throw new IllegalStateException("unexpected statement: " + sql);
        }
        return out;
    }

    // ── requests and answers ───────────────────────────────────────────────────────────────

    private record Answer(int status, String body) {
        String sentence() throws Exception {
            return JSON.readTree(body).get("ex").asText();
        }
    }

    private static MockHttpServletRequestBuilder installment(String billId) {
        return post(ROUTES + "/sfp/" + billId + "/send-reminder");
    }

    private static MockHttpServletRequestBuilder invoice(String invoiceId) {
        return post(ROUTES + "/" + invoiceId + "/send-reminder");
    }

    /** {@code request} as this caller sends it, to a service started with these environment variables. */
    private Answer send(Map<String, Object> environment, SignedInCaller caller, MockHttpServletRequestBuilder request)
            throws Exception {
        MockMvc service = routes.computeIfAbsent(environment, key -> services
                .computeIfAbsent(key, started -> collaborators.giveTo(RuleDeployment.with(started))
                        .start(InstituteAccessValidator.class, StaffRouteGuard.class, InvoiceController.class))
                .routes(InvoiceController.class));
        guardLog.clear();
        statements.clear();
        Mockito.clearInvocations(reminders, invoices, invoiceRepository);
        MockHttpServletResponse response =
                service.perform(caller == null ? request : caller.send(request)).andReturn().getResponse();
        return new Answer(response.getStatus(), response.getContentAsString());
    }

    /** The request is answered 403 with this sentence, and no reminder of either kind was sent for it. */
    private void assertRefused(String sentence, Answer answer, String who) throws Exception {
        assertEquals(403, answer.status(), who);
        assertEquals(sentence, answer.sentence(), who);
        assertNothingSent();
    }

    private void assertNothingSent() {
        verifyNoInteractions(reminders);
        verify(invoices, never()).sendInvoiceReminder(any(), any());
    }

    private static String notOf(String institute) {
        return "Access denied: user does not belong to institute " + institute;
    }

    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    // ── the reminder of an installment ─────────────────────────────────────────────────────

    @Test
    @DisplayName("installment: staff of its institute, with that institute selected, send the reminder")
    void installment_byStaffOfItsInstitute() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            assertEquals(new Answer(200, SENT), send(AS_DEPLOYED, staff, installment("bill-a")), staff.userId());
            verify(reminders).triggerReminderForSfp("bill-a", staff.userId());
        }
    }

    @Test
    @DisplayName("installment: staff of another institute, a learner and a request without a caller are refused, and nothing is sent")
    void installment_byAnyoneElse() throws Exception {
        for (SignedInCaller other : STAFF_ELSEWHERE) {
            assertRefused(notOf(HERE), send(AS_DEPLOYED, other, installment("bill-a")), other.toString());
            assertEquals(List.of(), statements, "the centre rule is asked after the staff check");
        }
        assertRefused(notOf(ELSEWHERE), send(AS_DEPLOYED, ADMIN, installment("bill-elsewhere")), "admin");
        assertEquals(List.of(), statements, "the centre rule is asked after the staff check");

        assertRefused(NOT_STAFF, send(AS_DEPLOYED, LEARNER, installment("bill-a")), "learner");
        assertRefused(NOT_STAFF, send(AS_DEPLOYED, ADMIN.selecting(null), installment("bill-a")), "no institute selected");
        assertRefused(NOT_STAFF, send(AS_DEPLOYED, null, installment("bill-a")), "no caller");
    }

    @Test
    @DisplayName("installment: one without an institute on record, or that nobody has, is for a platform super admin")
    void installment_withoutAnInstitute() throws Exception {
        for (String bill : List.of("bill-of-none", "bill-nobody-has")) {
            for (SignedInCaller staff : STAFF_HERE) {
                assertRefused(NO_INSTITUTE, send(AS_DEPLOYED, staff, installment(bill)), bill + " " + staff.userId());
            }
        }
        try (MockedStatic<SuperAdminAuthUtil> allowlist = allowlist(PLATFORM.userId())) {
            for (String bill : List.of("bill-of-none", "bill-nobody-has", "bill-a", "bill-elsewhere")) {
                assertEquals(new Answer(200, SENT), send(AS_DEPLOYED, PLATFORM, installment(bill)), bill);
                verify(reminders).triggerReminderForSfp(bill, PLATFORM.userId());
            }
            // The allowlist names one person: everyone else is judged as any other caller.
            assertRefused(notOf(HERE), send(AS_DEPLOYED, STAFF_ELSEWHERE.get(0), installment("bill-a")), "other");
        }
    }

    @Test
    @DisplayName("installment: staff limited to centres send it for installments of their centres only")
    void installment_withinTheCallersCentres() throws Exception {
        assertEquals(new Answer(200, SENT), send(AS_DEPLOYED, STAFF_OF_A, installment("bill-a")));
        assertEquals(List.of("setting", "assigned", "bill"), statements);

        assertRefused(OTHER_CENTRE, send(AS_DEPLOYED, STAFF_OF_A, installment("bill-b")), "centre B");

        // An admin is not limited to centres, and nobody is where the institute has not asked for it.
        assertEquals(new Answer(200, SENT), send(AS_DEPLOYED, ADMIN, installment("bill-b")));
        settingsOfHere = null;
        assertEquals(new Answer(200, SENT), send(AS_DEPLOYED, STAFF_OF_A, installment("bill-b")));
        verify(reminders).triggerReminderForSfp("bill-b", STAFF_OF_A.userId());
    }

    @Test
    @DisplayName("installment: with security.institute-guards.enforce off the record check writes its line and lets the caller on")
    void installment_withTheGuardsOff() throws Exception {
        SignedInCaller other = STAFF_ELSEWHERE.get(0);
        assertEquals(new Answer(200, SENT), send(GUARDS_OFF, other, installment("bill-a")));
        assertEquals(List.of("WARN INSTITUTE_GUARD_WOULD_REFUSE route=invoices.sendManualReminder user=other-1 "
                + "institute=inst-here reason=not_member previous=allow"), guardLog.all());
        verify(reminders).triggerReminderForSfp("bill-a", other.userId());

        assertEquals(new Answer(200, SENT), send(GUARDS_OFF, ADMIN, installment("bill-of-none")));
        assertEquals(List.of("WARN INSTITUTE_GUARD_WOULD_REFUSE route=invoices.sendManualReminder user=admin-1 "
                + "institute=null reason=institute_unresolved previous=allow"), guardLog.all());

        // Staff of the installment's institute are inside the rule: no line.
        assertEquals(new Answer(200, SENT), send(GUARDS_OFF, ADMIN, installment("bill-a")));
        assertEquals(List.of(), guardLog.all());
        // The centre rule is the institute's own setting and stays.
        assertRefused(OTHER_CENTRE, send(GUARDS_OFF, STAFF_OF_A, installment("bill-b")), "centre B");
        // security.institute-guards.staff-principal.enforce is a setting of its own and stays on.
        assertRefused(NOT_STAFF, send(GUARDS_OFF, LEARNER, installment("bill-a")), "learner");
    }

    // ── the reminder of an invoice ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("invoice: staff of its institute, with that institute selected, send the reminder")
    void invoice_byStaffOfItsInstitute() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            assertEquals(new Answer(200, SENT), send(AS_DEPLOYED, staff, invoice("inv-a")), staff.userId());
            verify(invoices).sendInvoiceReminder(eq("inv-a"), any());
        }
        try (MockedStatic<SuperAdminAuthUtil> allowlist = allowlist(PLATFORM.userId())) {
            assertEquals(new Answer(200, SENT), send(AS_DEPLOYED, PLATFORM, invoice("inv-elsewhere")));
            verify(invoices).sendInvoiceReminder(eq("inv-elsewhere"), any());
        }
    }

    @Test
    @DisplayName("invoice: a learner of its institute and staff of another institute are refused, and nothing is sent")
    void invoice_byAnyoneElse() throws Exception {
        assertRefused(NOT_STAFF, send(AS_DEPLOYED, LEARNER, invoice("inv-a")), "learner");

        for (SignedInCaller other : STAFF_ELSEWHERE) {
            assertRefused(notOf(HERE), send(AS_DEPLOYED, other, invoice("inv-a")), other.toString());
            assertEquals(List.of(), statements, "the centre rule is asked after the staff check");
        }
        assertRefused(notOf(ELSEWHERE), send(AS_DEPLOYED, ADMIN, invoice("inv-elsewhere")), "admin");
        assertRefused(notOf(HERE), send(AS_DEPLOYED, ADMIN.selecting(null), invoice("inv-a")), "no institute selected");

        assertEquals(510, send(AS_DEPLOYED, null, invoice("inv-a")).status(), "no caller");
        assertNothingSent();
    }

    @Test
    @DisplayName("invoice: an id that names no invoice is answered as the service answers it, for every caller")
    void invoice_ofAnUnknownId() throws Exception {
        List<SignedInCaller> callers = new ArrayList<>(STAFF_HERE);
        callers.addAll(STAFF_ELSEWHERE);
        callers.add(LEARNER);
        for (Map<String, Object> environment : List.of(AS_DEPLOYED, GUARDS_OFF)) {
            for (SignedInCaller caller : callers) {
                Answer answer = send(environment, caller, invoice("inv-nobody-has"));
                assertEquals(510, answer.status(), caller.toString());
                assertEquals("Invoice not found: inv-nobody-has", answer.sentence(), caller.toString());
                assertEquals(List.of(), guardLog.all(), caller.toString());
            }
        }
    }

    @Test
    @DisplayName("invoice: the staff check reads the institute as a plain value, and the invoice itself is read by the service only")
    void invoice_theInstituteIsReadAsAValue() throws Exception {
        assertEquals(new Answer(200, SENT), send(AS_DEPLOYED, ADMIN, invoice("inv-a")));
        verify(invoiceRepository).findInvoiceInstituteId("inv-a");
        verify(invoiceRepository, never()).findById(any());

        assertRefused(notOf(ELSEWHERE), send(AS_DEPLOYED, ADMIN, invoice("inv-elsewhere")), "another institute");
        verify(invoiceRepository).findInvoiceInstituteId("inv-elsewhere");
        verify(invoiceRepository, never()).findById(any());

        // An invoice without an institute on record is answered as an id that names no invoice.
        Answer answer = send(AS_DEPLOYED, ADMIN, invoice("inv-of-none"));
        assertEquals(510, answer.status());
        assertEquals("Invoice not found: inv-of-none", answer.sentence());
        assertNothingSent();
        verify(invoiceRepository, never()).findById(any());
    }

    @Test
    @DisplayName("invoice: staff limited to centres send it for invoices of their centres only, after the staff check")
    void invoice_withinTheCallersCentres() throws Exception {
        assertEquals(new Answer(200, SENT), send(AS_DEPLOYED, STAFF_OF_A, invoice("inv-a")));
        assertEquals(List.of("setting", "assigned", "invoice"), statements);

        assertRefused(OTHER_CENTRE, send(AS_DEPLOYED, STAFF_OF_A, invoice("inv-b")), "centre B");

        assertEquals(new Answer(200, SENT), send(AS_DEPLOYED, ADMIN, invoice("inv-b")));
        settingsOfHere = null;
        assertEquals(new Answer(200, SENT), send(AS_DEPLOYED, STAFF_OF_A, invoice("inv-b")));
    }

    @Test
    @DisplayName("invoice: with security.institute-guards.enforce off a member who is not staff is let on, and the line is written")
    void invoice_withTheGuardsOff() throws Exception {
        assertEquals(new Answer(200, SENT), send(GUARDS_OFF, LEARNER, invoice("inv-a")));
        assertEquals(List.of("WARN INSTITUTE_GUARD_WOULD_REFUSE route=invoices.sendInvoiceReminder user=learner-1 "
                + "institute=inst-here reason=not_staff previous=allow"), guardLog.all());
        verify(invoices).sendInvoiceReminder(eq("inv-a"), any());

        assertEquals(new Answer(200, SENT), send(GUARDS_OFF, ADMIN, invoice("inv-a")));
        assertEquals(List.of(), guardLog.all());
        assertRefused(OTHER_CENTRE, send(GUARDS_OFF, STAFF_OF_A, invoice("inv-b")), "centre B");
    }
}
