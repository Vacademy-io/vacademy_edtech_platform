package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RecordRouteGuardTest {

    private static final String ID = "0b5c1f0e-0000-4000-8000-000000000001";

    private final NamedInstituteGuard members = mock(NamedInstituteGuard.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final CustomUserDetails user = mock(CustomUserDetails.class);

    @BeforeEach
    void setUp() {
        when(user.getUserId()).thenReturn("u-1");
        when(members.isMember(any(), eq("inst-a"))).thenReturn(true);
    }

    private void get(String mode, String path, String... params) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin-core-service" + path);
        request.setAttribute("user", user);
        for (int i = 0; i < params.length; i += 2) {
            request.setParameter(params[i], params[i + 1]);
        }
        new RecordRouteGuard(members, records, mode).preHandle(request, new MockHttpServletResponse(), new Object());
    }

    /** A request with its full path written as the client sent it. */
    private MockHttpServletRequest sent(String uri, String... params) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setAttribute("user", user);
        for (int i = 0; i < params.length; i += 2) {
            request.setParameter(params[i], params[i + 1]);
        }
        return request;
    }

    private void send(String mode, String uri) {
        new RecordRouteGuard(members, records, mode).preHandle(sent(uri), new MockHttpServletResponse(), new Object());
    }

    /** Stand-ins for two routes, which answer with the record they were given. */
    @RestController
    static class Routes {
        @GetMapping("/admin-core-service/v1/invoices/{invoiceId}/download")
        String invoice(@PathVariable("invoiceId") String invoiceId) {
            return invoiceId;
        }

        @GetMapping("/admin-core-service/timeline/v1/student/{studentUserId}")
        String timeline(@PathVariable("studentUserId") String studentUserId) {
            return studentUserId;
        }

        @ExceptionHandler(ForbiddenException.class)
        @ResponseStatus(HttpStatus.FORBIDDEN)
        String refused() {
            return "refused";
        }
    }

    /** Through real path matching; the address is a URI, so it arrives exactly as it is written here. */
    private MockHttpServletResponse through(MockMvc mvc, String uri) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(URI.create(uri)).requestAttr("user", user)).andReturn().getResponse();
    }

    @Test
    void aRecordOfAnotherInstituteIsRefused() {
        when(records.ofAudienceResponse(ID)).thenReturn(List.of("inst-b"));
        when(records.ofInvoice(ID)).thenReturn(List.of("inst-b"));
        when(records.ofPerson(ID)).thenReturn(List.of("inst-b"));
        for (String path : List.of("/v1/audience/lead/" + ID, "/v1/audience/lead/" + ID + "/score",
                "/v1/lead-followup/" + ID, "/v1/invoices/" + ID + "/download", "/timeline/v1/student/" + ID,
                "/timeline/v1/student/" + ID + "/journey", "/v1/applicant/parent/" + ID)) {
            assertThrows(ForbiddenException.class, () -> get("enforce", path), path);
            assertDoesNotThrow(() -> get("log", path), path);
        }
        // A route is matched by its path, whatever parameters come with it.
        assertThrows(ForbiddenException.class, () -> get("enforce", "/v1/invoices/" + ID + "/download", "as", "link"));
        assertThrows(ForbiddenException.class, () -> get("enforce", "/timeline/v1/events", "type", "AUDIENCE_RESPONSE", "typeId", ID));
        assertThrows(ForbiddenException.class, () -> get("enforce", "/timeline/v1/journey", "type", "LEAD", "typeId", ID));
    }

    @Test
    void theirOwnInstituteOrAnUnknownRecordPasses() {
        when(records.ofAudienceResponse(ID)).thenReturn(List.of("inst-b", "inst-a"));
        assertDoesNotThrow(() -> get("enforce", "/v1/audience/lead/" + ID));
        assertDoesNotThrow(() -> get("enforce", "/v1/invoices/" + ID + "/download"));
        when(records.ofInvoice(ID)).thenThrow(new IllegalStateException("down"));
        assertDoesNotThrow(() -> get("enforce", "/v1/invoices/" + ID + "/download"));
    }

    @Test
    void routesThatNameNoRecordAreNotLookedUp() {
        assertDoesNotThrow(() -> get("enforce", "/v1/audience/lead/submit"));
        assertDoesNotThrow(() -> get("enforce", "/v1/lead-followup/my-pending"));
        assertDoesNotThrow(() -> get("enforce", "/timeline/v1/student/u-1"));
        assertDoesNotThrow(() -> get("enforce", "/timeline/v1/events", "type", "SOMETHING_ELSE", "typeId", ID));
        verifyNoInteractions(records);
    }

    @Test
    void aPathWrittenWithEscapesGetsTheAnswerOfThePlainOne() {
        when(records.ofInvoice(ID)).thenReturn(List.of("inst-b"));
        when(records.ofPerson(ID)).thenReturn(List.of("inst-b"));
        for (String uri : List.of(
                "/admin-core-service/v1/invoices/" + ID + "/download",
                // one character of the id, of the service prefix, of the route; hex digits in either case
                "/admin-core-service/v1/invoices/" + ID.replaceFirst("5", "%35") + "/download",
                "/%61dmin-core-service/v1/invoices/" + ID + "/download",
                "/admin-core-service/v1/invoices/" + ID.replaceFirst("-", "%2d") + "/download",
                "/admin-core-service/v1/invoices/" + ID.replaceFirst("-", "%2D") + "/download",
                "/admin-core-service/v1/inv%6fices/" + ID + "/download",
                "/admin-core-service/v1/inv%6Fices/" + ID + "/download",
                "/admin-core-service/timeline/v1/student/" + ID.replaceFirst("5", "%35") + "/journey",
                "/admin-core-service/timeline/v1/stud%65nt/" + ID,
                "/admin-core-service/v1/applicant/p%61rent/" + ID.replaceFirst("-", "%2D"))) {
            assertThrows(ForbiddenException.class, () -> send("enforce", uri), uri);
            assertDoesNotThrow(() -> send("log", uri), uri);
        }
    }

    @Test
    void aTimelineOrClassWrittenWithEscapesIsLookedUpLikeThePlainOne() {
        when(records.ofAudienceResponse(ID)).thenReturn(List.of("inst-b"));
        when(records.ofLiveSessionSchedule(ID)).thenReturn(List.of("inst-b"));
        for (String uri : List.of("/admin-core-service/timeline/v1/events", "/admin-core-service/timeline/v1/ev%65nts",
                "/admin-core-service/timeline/v1/journe%79", "/%61dmin-core-service/timeline/v1/journey")) {
            assertThrows(ForbiddenException.class, () -> new RecordRouteGuard(members, records, "enforce").preHandle(
                    sent(uri, "type", "AUDIENCE_RESPONSE", "typeId", ID), new MockHttpServletResponse(), new Object()), uri);
        }
        for (String uri : List.of("/admin-core-service/live-sessions/provider/meeting/join",
                "/admin-core-service/live-sessions/provider/m%65eting/join",
                "/admin-core-service/live-sessions/pr%6Fvider/meeting/join")) {
            assertThrows(ForbiddenException.class, () -> new RecordRouteGuard(members, records, "enforce").preHandle(
                    sent(uri, "scheduleId", ID), new MockHttpServletResponse(), new Object()), uri);
        }
    }

    @Test
    void anEscapedPathThatNamesNoRecordIsStillNotLookedUp() {
        assertDoesNotThrow(() -> send("enforce", "/%61dmin-core-service/v1/audience/lead/submit"));
        assertDoesNotThrow(() -> send("enforce", "/admin-core-service/v1/lead-followup/my-p%65nding"));
        assertDoesNotThrow(() -> send("enforce", "/admin-core-service/packages/v1/" + ID.replaceFirst("5", "%35")));
        // The person themself, with a character of their own id escaped.
        assertDoesNotThrow(() -> send("enforce", "/admin-core-service/timeline/v1/student/u%2D1"));
        assertDoesNotThrow(() -> send("enforce", "/admin-core-service/timeline/v1/student/u%2d1/journey"));
        verifyNoInteractions(records);
    }

    @Test
    void anEscapeIsReadOnceAndAPathThatCannotBeReadIsNotPassed() {
        // "%2535" reads as the text "%35": the record asked for is the one the route itself is given.
        assertDoesNotThrow(() -> send("enforce", "/admin-core-service/timeline/v1/student/" + ID.replaceFirst("5", "%2535")));
        verify(records).ofPerson(ID.replaceFirst("5", "%35"));
        verify(records, never()).ofPerson(ID);
        assertThrows(ForbiddenException.class, () -> send("enforce", "/admin-core-service/v1/invoices/%zz/download"));
        assertThrows(ForbiddenException.class, () -> send("enforce", "/admin-core-service/packages/v1/x%4"));
        assertDoesNotThrow(() -> send("log", "/admin-core-service/v1/invoices/%zz/download"));
        assertDoesNotThrow(() -> send("off", "/admin-core-service/v1/invoices/%zz/download"));
    }

    @Test
    void theRuleReadsTheRecordTheRouteIsGiven() throws Exception {
        String own = "0b5c1f0e-0000-4000-8000-000000000002";
        when(records.ofInvoice(ID)).thenReturn(List.of("inst-b"));
        when(records.ofPerson(ID)).thenReturn(List.of("inst-b"));
        when(records.ofInvoice(own)).thenReturn(List.of("inst-a"));
        when(records.ofPerson(own)).thenReturn(List.of("inst-a"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new Routes()).addMappedInterceptors(
                new String[] {"/admin-core-service/**"}, new RecordRouteGuard(members, records, "enforce")).build();
        for (String id : List.of(ID, own)) {
            for (String uri : List.of(
                    "/admin-core-service/v1/invoices/" + id + "/download",
                    "/admin-core-service/v1/invoices/" + id.replaceFirst("5", "%35") + "/download",
                    "/%61dmin-core-service/v1/invoices/" + id + "/download",
                    "/admin-core-service/v1/inv%6fices/" + id.replaceFirst("-", "%2D") + "/download",
                    "/admin-core-service/v%31/invoices/" + id.replaceFirst("b", "%62") + "/downloa%64",
                    // a ";name=value" part of a segment is no part of the route or of the record's id
                    "/admin-core-service/v1/invoices/" + id + ";x=y/download",
                    "/admin-core-service;x=y/v1/invoices;x=y/" + id + "/download",
                    "/admin-core-service/timeline/v1/student/" + id,
                    "/admin-core-service/timeline/v1/student/" + id.replaceFirst("5", "%35"),
                    "/admin-core-service/timeline/v1/stud%65nt/" + id.replaceFirst("f", "%66"),
                    "/admin-core-service/timeline/v1/student/" + id + ";x=y")) {
                MockHttpServletResponse response = through(mvc, uri);
                // Every form reaches the same route with the same record, and gets the same answer.
                assertEquals(id.equals(own) ? 200 : 403, response.getStatus(), uri);
                assertEquals(id.equals(own) ? own : "refused", response.getContentAsString(), uri);
            }
        }
    }

    @Test
    void anAnswerIsRememberedForTheKindOfRecordItWasAskedFor() {
        when(records.ofAudienceResponse(ID)).thenReturn(List.of("inst-b"));
        RecordRouteGuard guard = new RecordRouteGuard(members, records, "enforce");
        // As an applicant the id names nothing; that says nothing about the lead with the same id.
        assertDoesNotThrow(() -> guard.preHandle(sent("/admin-core-service/timeline/v1/events", "type", "APPLICANT",
                "typeId", ID), new MockHttpServletResponse(), new Object()));
        assertThrows(ForbiddenException.class, () -> guard.preHandle(sent("/admin-core-service/timeline/v1/events",
                "type", "AUDIENCE_RESPONSE", "typeId", ID), new MockHttpServletResponse(), new Object()));
        assertThrows(ForbiddenException.class, () -> guard.preHandle(sent("/admin-core-service/timeline/v1/journey",
                "type", "audience_response", "typeId", ID), new MockHttpServletResponse(), new Object()));
    }
}
