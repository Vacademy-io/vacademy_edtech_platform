package vacademy.io.notification_service.features.announcements.client;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.notification_service.features.announcements.dto.CentralizedRecipientResolutionRequest;
import vacademy.io.notification_service.features.announcements.dto.CreateAnnouncementRequest;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Each lookup this service sends to admin_core_service carries its clientName and Signature. */
class AdminCoreLookupsAreSignedTest {

    private final RestTemplate restTemplate = new RestTemplate();
    private final MockRestServiceServer adminCore = MockRestServiceServer.createServer(restTemplate);
    private AdminCoreServiceClient client;

    @BeforeEach
    void setUp() {
        HmacUtils hmacUtils = mock(HmacUtils.class);
        when(hmacUtils.retrieveSecretKeyFromDatabase("notification_service")).thenReturn("signature");
        client = new AdminCoreServiceClient(restTemplate, mock(InternalClientUtils.class));
        ReflectionTestUtils.setField(client, "hmacUtils", hmacUtils);
        ReflectionTestUtils.setField(client, "adminCoreServiceBaseUrl", "http://admin-core");
        ReflectionTestUtils.setField(client, "clientName", "notification_service");
    }

    private void expectSigned(String path, String answer) {
        adminCore.expect(requestTo(containsString(path)))
                .andExpect(header("clientName", "notification_service"))
                .andExpect(header("Signature", "signature"))
                .andRespond(withSuccess(answer, MediaType.APPLICATION_JSON));
    }

    @Test
    void facultyOfBatches() {
        expectSigned("/v1/faculty/by-package-sessions", "[]");
        client.getFacultyByPackageSessions(List.of("p1"));
        adminCore.verify();
    }

    @Test
    void studentsOfBatches() {
        expectSigned("/v1/students/by-package-sessions", "[]");
        client.getStudentsByPackageSessions(List.of("p1"));
        adminCore.verify();
    }

    @Test
    void batchNames() {
        expectSigned("/v1/package-sessions/names", "{}");
        client.getBatchNames(List.of("p1"));
        adminCore.verify();
    }

    @Test
    void batchesOfOneTeacher() {
        expectSigned("/v1/faculty/package-sessions", "[]");
        client.getFacultyPackageSessions("u1", "i1");
        adminCore.verify();
    }

    @Test
    void batchSearch() {
        expectSigned("/v1/package-sessions/search", "[]");
        client.searchBatches("i1", "maths", List.of("p1"), 5);
        adminCore.verify();
    }

    @Test
    void peopleByCustomField() {
        CreateAnnouncementRequest.RecipientRequest.CustomFieldFilter filter =
                new CreateAnnouncementRequest.RecipientRequest.CustomFieldFilter();
        filter.setCustomFieldId("f1");
        filter.setFieldValue(List.of("Pune"));
        expectSigned("/v1/users/by-custom-field-filters", "{\"userIds\": [], \"hasNext\": false}");
        client.getUsersByCustomFieldFilters("i1", List.of(filter), List.of());
        adminCore.verify();
    }

    @Test
    void recipientsOfAnAnnouncement() {
        CentralizedRecipientResolutionRequest request = new CentralizedRecipientResolutionRequest();
        request.setInstituteId("i1");
        request.setRecipients(List.of(new CentralizedRecipientResolutionRequest.RecipientWithExclusions()));
        expectSigned("/v1/recipient-resolution/centralized", "{\"userIds\": []}");
        client.resolveRecipientsCentralized(request);
        adminCore.verify();
    }

    @Test
    void peopleWithTags() {
        expectSigned("/tags/users", "[]");
        client.getUsersByTags("i1", List.of("t1"));
        adminCore.verify();
    }
}
