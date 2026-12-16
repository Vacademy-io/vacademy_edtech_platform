package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
}
