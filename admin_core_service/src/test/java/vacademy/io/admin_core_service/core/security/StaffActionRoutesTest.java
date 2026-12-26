package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceLinkSigner;
import vacademy.io.admin_core_service.features.learner_access.controller.LearnerAccessController;
import vacademy.io.admin_core_service.features.learner_access.dto.LearnerAccessChangeResponseDTO;
import vacademy.io.admin_core_service.features.learner_access.service.LearnerAccessService;
import vacademy.io.admin_core_service.features.live_session.controller.BookingController;
import vacademy.io.admin_core_service.features.live_session.controller.LiveSessionBookingController;
import vacademy.io.admin_core_service.features.live_session.controller.LiveSessionController;
import vacademy.io.admin_core_service.features.live_session.controller.LiveSessionPaymentController;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.service.BookingManagementService;
import vacademy.io.admin_core_service.features.live_session.service.BulkLiveSessionService;
import vacademy.io.admin_core_service.features.live_session.service.GetLiveSessionService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionBookingService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionPaymentService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionVisibilityService;
import vacademy.io.admin_core_service.features.live_session.service.RescheduleClassService;
import vacademy.io.admin_core_service.features.live_session.service.Step1Service;
import vacademy.io.admin_core_service.features.live_session.service.Step2Service;
import vacademy.io.admin_core_service.features.notification.controller.CommunicationResendController;
import vacademy.io.admin_core_service.features.notification.service.CommunicationResendService;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Live classes, bookings, a learner's access and a message sent again: the real controllers behind the
 * real rules, asked by people of institute a and of institute b. Every record here belongs to a.
 */
class StaffActionRoutesTest {

    /** Method, path and body of requests about a record; none of them names an institute. */
    private static final List<String[]> ABOUT_A_RECORD = List.of(
            new String[] {"POST", "/live-sessions/v1/create/step1", "{\"session_id\":\"class-1\"}"},
            new String[] {"POST", "/live-sessions/v1/create/step1", "{\"updated_schedules\":[{\"id\":\"date-1\"}]}"},
            new String[] {"POST", "/live-sessions/v1/create/step1", "{\"deleted_schedule_ids\":[\"date-1\"]}"},
            new String[] {"POST", "/live-sessions/v1/create/step2", "{\"session_id\":\"class-1\"}"},
            new String[] {"POST", "/live-sessions/v1/create/step2", "{\"deleted_notification_action_ids\":[\"reminder-1\"]}"},
            new String[] {"POST", "/live-sessions/v1/create/step2", "{\"package_session_ids\":[\"batch-1\"]}"},
            new String[] {"POST", "/live-sessions/v1/create/bulk", "{\"sessions\":[{\"title\":\"x\"},{\"session_id\":\"class-1\"}]}"},
            new String[] {"POST", "/live-sessions/v1/reschedule-date", "{\"schedule_id\":\"date-1\"}"},
            new String[] {"POST", "/live-sessions/v1/reschedule-cancelled", "{\"schedule_id\":\"date-1\"}"},
            new String[] {"POST", "/live-sessions/v1/delete", "{\"type\":\"session\",\"ids\":[\"class-1\"]}"},
            new String[] {"POST", "/live-sessions/v1/delete", "{\"type\":\"schedule\",\"ids\":[\"date-1\"]}"},
            new String[] {"POST", "/booking/v1/cancel", "{\"session_id\":\"class-1\"}"},
            new String[] {"POST", "/booking/v1/reschedule", "{\"schedule_id\":\"date-1\"}"},
            new String[] {"POST", "/booking/v1/link-users", "{\"session_id\":\"class-1\",\"user_ids\":[\"u\"]}"},
            new String[] {"PATCH", "/booking/v1/class-1/status", "{\"status\":\"x\"}"});

    /** Requests that name institute a in the body. */
    private static final List<String[]> NAMING_THE_INSTITUTE = List.of(
            new String[] {"POST", "/live-sessions/v1/create/step1", "{\"institute_id\":\"a\",\"title\":\"x\"}"},
            new String[] {"POST", "/live-sessions/v1/booking/create", "{\"institute_id\":\"a\"}"},
            new String[] {"POST", "/booking/v1/create", "{\"institute_id\":\"a\"}"},
            new String[] {"POST", "/v1/learner-access/change", "{\"institute_id\":\"a\",\"dry_run\":true}"},
            new String[] {"POST", "/v1/communication/resend", "{\"instituteId\":\"a\"}"});

    private final Step1Service step1 = mock(Step1Service.class);
    private final Step2Service step2 = mock(Step2Service.class);
    private final GetLiveSessionService classes = mock(GetLiveSessionService.class);
    private final BulkLiveSessionService bulk = mock(BulkLiveSessionService.class);
    private final RescheduleClassService dates = mock(RescheduleClassService.class);
    private final LiveSessionBookingService bookings = mock(LiveSessionBookingService.class);
    private final BookingManagementService bookingManagement = mock(BookingManagementService.class);
    private final LiveSessionPaymentService payments = mock(LiveSessionPaymentService.class);
    private final LearnerAccessService access = mock(LearnerAccessService.class);
    private final CommunicationResendService resend = mock(CommunicationResendService.class);
    private final Object[] services = {step1, step2, classes, bulk, dates, bookings, bookingManagement, payments, access, resend};

    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private MockMvc mvc;

    private final SignedInCaller teacher = SignedInCaller.of("teacher").with("a", "TEACHER").selecting("a");
    private final SignedInCaller learner = SignedInCaller.of("learner").with("a", "STUDENT").selecting("a");
    private final SignedInCaller adminOfB = SignedInCaller.of("admin-b").with("b", "ADMIN").selecting("b");
    /** Works in b and learns in a. */
    private final SignedInCaller both = SignedInCaller.of("both").with("b", "ADMIN").with("a", "STUDENT").selecting("b");

    @BeforeEach
    void setUp() {
        RecordInstituteResolver records = mock(RecordInstituteResolver.class);
        when(records.institutesOf(any(), anyCollection())).thenAnswer(call -> {
            Map<String, Set<String>> answer = new HashMap<>();
            call.<Collection<String>>getArgument(1).forEach(id -> answer.put(id, Set.of("a")));
            return answer;
        });
        CallerRouteRules rules = new CallerRouteRules(validator, records, mock(GuardianAccessGuard.class), "enforce");
        rules.setChangesMode("enforce");
        OwnRecordsGuard own = new OwnRecordsGuard(validator, rules, records, "enforce");
        InstituteStaffCheck staff = new InstituteStaffCheck(validator,
                new AudienceRoleAccessService(mock(InstituteSettingService.class), mock(CounselorPoolRepository.class)));
        LiveSessionPaymentController payment = new LiveSessionPaymentController();
        ReflectionTestUtils.setField(payment, "liveSessionPaymentService", payments);
        ReflectionTestUtils.setField(payment, "invoiceLinkSigner", mock(InvoiceLinkSigner.class));
        String[] everywhere = {"/admin-core-service/**"};
        mvc = MockMvcBuilders.standaloneSetup(
                        new LiveSessionController(step1, step2, classes, bulk, mock(LiveSessionVisibilityService.class), dates),
                        new LiveSessionBookingController(bookings), payment,
                        new BookingController(bookingManagement, bookings, mock(ReadRule.class), mock(ReadTestsB2.class)),
                        new LearnerAccessController(access, staff), new CommunicationResendController(resend, staff))
                .setControllerAdvice(own, new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .addMappedInterceptors(everywhere, rules).addMappedInterceptors(everywhere, own).build();
        answers();
    }

    private void answers() {
        when(dates.reschedule(any(), any())).thenReturn(new SessionSchedule());
        when(dates.rescheduleCancelled(any(), any())).thenReturn(new SessionSchedule());
        when(access.changeAccess(any(), any())).thenReturn(LearnerAccessChangeResponseDTO.builder()
                .summary(new LearnerAccessChangeResponseDTO.SummaryDTO()).build());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private MockHttpServletResponse send(SignedInCaller caller, String[] request) throws Exception {
        validator.knows(caller);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(caller.principal(), null));
        return mvc.perform(caller.send(MockMvcRequestBuilders.request(HttpMethod.valueOf(request[0]), "/admin-core-service" + request[1])
                .contentType(MediaType.APPLICATION_JSON).content(request[2]))).andReturn().getResponse();
    }

    private void refused(SignedInCaller caller, String[] request, String words) throws Exception {
        Mockito.clearInvocations(services);
        MockHttpServletResponse response = send(caller, request);
        String what = caller.userId() + " " + String.join(" ", request);
        assertEquals(403, response.getStatus(), what);
        assertTrue(response.getContentAsString().contains(words), what + " -> " + response.getContentAsString());
        verifyNoInteractions(services);
    }

    private static List<String[]> all() {
        return java.util.stream.Stream.concat(ABOUT_A_RECORD.stream(), NAMING_THE_INSTITUTE.stream()).toList();
    }

    @Test
    @DisplayName("staff of the institute do all of it")
    void staff() throws Exception {
        for (String[] request : all()) {
            Mockito.clearInvocations(services);
            assertEquals(200, send(teacher, request).getStatus(), String.join(" ", request));
            assertFalse(java.util.Arrays.stream(services).allMatch(service -> Mockito.mockingDetails(service).getInvocations().isEmpty()),
                    String.join(" ", request));
        }
    }

    @Test
    @DisplayName("a learner of the institute does none of it, with or without the institute selected")
    void learners() throws Exception {
        for (String[] request : all()) {
            refused(learner, request, "Only staff of this institute can do this");
            refused(learner.selecting(null), request, "Only staff of this institute can do this");
        }
    }

    @Test
    @DisplayName("staff of another institute do none of it, also when they are learners here")
    void staffOfAnother() throws Exception {
        for (SignedInCaller caller : List.of(adminOfB, both, adminOfB.selecting(null), both.selecting(null))) {
            for (String[] request : ABOUT_A_RECORD) {
                refused(caller, request, "this record belongs to another institute");
            }
            for (String[] request : NAMING_THE_INSTITUTE) {
                refused(caller, request, request[1].startsWith("/v1/") ? "Only staff of this institute can do this"
                        : "this record belongs to another institute");
            }
        }
    }

    @Test
    @DisplayName("a learner still pays for a class")
    void paying() throws Exception {
        String[] pay = {"POST", "/live-sessions/v1/payment/register-and-pay?sessionId=class-1", ""};
        assertEquals(200, send(learner, pay).getStatus());
        Mockito.verify(payments).registerAndInitiateForUser("class-1", "learner");
        assertEquals(200, send(learner, new String[] {"GET", "/live-sessions/v1/payment/status?sessionId=class-1", ""}).getStatus());
        Mockito.verify(payments).getPaymentStatusForUser("class-1", "learner");
    }
}
