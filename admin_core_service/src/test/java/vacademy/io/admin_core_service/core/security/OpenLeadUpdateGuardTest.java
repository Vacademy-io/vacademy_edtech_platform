package vacademy.io.admin_core_service.core.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.audience.controller.PublicAudienceController;
import vacademy.io.admin_core_service.features.audience.dto.UpdateLeadWithEnquiryRequestDTO;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Changing a lead that exists through the open lead routes: for whom, asked through the controller. */
class OpenLeadUpdateGuardTest {

    private static final String LEAD = "lead-1";
    private static final String INSTITUTE = "inst-1";

    private final AudienceService service = mock(AudienceService.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final CustomUserDetails staff = mock(CustomUserDetails.class);
    private final CustomUserDetails someoneElse = mock(CustomUserDetails.class);
    private final UpdateLeadWithEnquiryRequestDTO change = new UpdateLeadWithEnquiryRequestDTO();
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    private ListAppender<ILoggingEvent> lines;
    private Logger logger;
    private Level before;

    @BeforeEach
    void setUp() {
        when(records.ofAudienceResponse(LEAD)).thenReturn(List.of(INSTITUTE));
        when(validator.isStaffOfInstitute(staff, INSTITUTE)).thenReturn(true);
        logger = (Logger) LoggerFactory.getLogger(OpenRouteGuard.class);
        before = logger.getLevel();
        logger.setLevel(Level.INFO);
        lines = new ListAppender<>();
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(lines);
        logger.setLevel(before);
        SecurityContextHolder.clearContext();
    }

    private PublicAudienceController controller(String mode) {
        OpenRouteGuard openRoutes = new OpenRouteGuard(mode);
        ClientAuthenticationService clients = mock(ClientAuthenticationService.class);
        when(clients.validateClient("own_service", "good")).thenReturn(true);
        ReflectionTestUtils.setField(openRoutes, "clientAuthenticationService", clients);
        PublicAudienceController controller = new PublicAudienceController();
        ReflectionTestUtils.setField(controller, "audienceService", service);
        ReflectionTestUtils.setField(controller, "leadUpdateGuard",
                new OpenLeadUpdateGuard(openRoutes, validator, records));
        return controller;
    }

    private static void signIn(CustomUserDetails user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    private void refused(String mode, String line) {
        VacademyException e = assertThrows(VacademyException.class,
                () -> controller(mode).updateLeadWithEnquiry(LEAD, change, request));
        assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
        verify(service, never()).updateLeadWithEnquiry(anyString(), any());
        assertEquals(List.of(line), lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
    }

    @Test
    void withoutASignInNothingIsReadOrChanged() {
        refused("enforce", "OPEN_ROUTE_WOULD_REFUSE route=audience/lead/update-with-enquiry"
                + " reason=not_signed_in institute=-");
        verifyNoInteractions(records);
    }

    @Test
    void someoneWhoIsNotStaffOfTheLeadsInstituteIsRefused() {
        signIn(someoneElse);
        refused("enforce", "OPEN_ROUTE_WOULD_REFUSE route=audience/lead/update-with-enquiry"
                + " reason=not_staff_of_institute institute=inst-1");
    }

    @Test
    void aLeadWhoseInstituteIsNotKnownIsNotChanged() {
        signIn(staff);
        when(records.ofAudienceResponse(LEAD)).thenReturn(List.of());
        refused("enforce", "OPEN_ROUTE_WOULD_REFUSE route=audience/lead/update-with-enquiry"
                + " reason=institute_unresolved institute=-");
    }

    @Test
    void aFailedLookupIsNotALookupThatAllows() {
        signIn(staff);
        when(records.ofAudienceResponse(LEAD)).thenThrow(new IllegalStateException("no connection"));
        refused("enforce", "OPEN_ROUTE_WOULD_REFUSE route=audience/lead/update-with-enquiry"
                + " reason=institute_unresolved institute=-");
    }

    @Test
    void staffOfTheLeadsInstituteChangeIt() {
        signIn(staff);
        controller("enforce").updateLeadWithEnquiry(LEAD, change, request);
        verify(service).updateLeadWithEnquiry(LEAD, change);
        assertTrue(lines.list.isEmpty());
    }

    @Test
    void ourOwnServicesChangeIt() {
        request.addHeader("clientName", "own_service");
        request.addHeader("Signature", "good");
        controller("enforce").updateLeadWithEnquiry(LEAD, change, request);
        verify(service).updateLeadWithEnquiry(LEAD, change);
        verifyNoInteractions(records);
    }

    @Test
    void whileOnlyLoggedTheChangeGoesOnAndOneLineIsWritten() {
        controller("log").updateLeadWithEnquiry(LEAD, change, request);
        when(records.ofAudienceResponse(LEAD)).thenThrow(new IllegalStateException("no connection"));
        signIn(staff);
        controller("log").updateLeadWithEnquiry(LEAD, change, request);
        verify(service, org.mockito.Mockito.times(2)).updateLeadWithEnquiry(LEAD, change);
        assertEquals(2, lines.list.size());
    }
}
