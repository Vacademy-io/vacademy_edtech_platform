package vacademy.io.admin_core_service.features.live_session.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import vacademy.io.admin_core_service.features.live_session.dto.SessionSearchRequest;
import vacademy.io.admin_core_service.features.live_session.service.GetLiveSessionService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** assigned_to_me narrows /search to the classes the logged-in user teaches. */
class SessionSearchAssignedToMeTest {

    private final ObjectMapper webMapper = Jackson2ObjectMapperBuilder.json().build();

    private SessionSearchRequest search(String body) throws Exception {
        GetLiveSessionService service = mock(GetLiveSessionService.class);
        GetSessionsListController controller = new GetSessionsListController(service, null, null, null, null, null, null, null);
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn("teacher-1");

        SessionSearchRequest request = webMapper.readValue(body, SessionSearchRequest.class);
        controller.searchSessions(request, user);
        verify(service).searchSessions(request, user);
        return request;
    }

    @Test
    void filtersToTheCallerAndIgnoresIdsFromTheBody() throws Exception {
        SessionSearchRequest request = search("""
                {"institute_id": "inst-a", "assigned_to_me": true, "instructor_user_ids": ["someone"]}""");
        assertEquals(List.of("teacher-1"), request.getInstructorUserIds());
    }

    @Test
    void leavesTheSearchAloneWithoutTheFlag() throws Exception {
        assertNull(search("""
                {"institute_id": "inst-a"}""").getInstructorUserIds());
    }
}
