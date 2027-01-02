package vacademy.io.admin_core_service.features.audience;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.GeneratedIdTable;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.audience.controller.AudienceController;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.common.service.InstituteCustomFiledService;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code POST /v1/audience/campaign} adds a list. An id in the body is left out: the list that has
 * it stays as it is, and the new list gets an id of its own.
 */
class LeadListCreateIdTest {

    private static final SignedInCaller STAFF = SignedInCaller.of("staff-1").with("inst-1", "ADMIN").selecting("inst-1");

    private final GeneratedIdTable<Audience> lists = new GeneratedIdTable<>(Audience::getId, Audience::setId);
    private final InstituteCustomFiledService customFields = mock(InstituteCustomFiledService.class);
    private final AudienceController controller = new AudienceController();
    private final Audience stored = new Audience();
    private LogLines log;

    @BeforeEach
    void setUp() {
        stored.setId("list-1");
        stored.setInstituteId("inst-2");
        stored.setCampaignName("Stored");
        lists.holds(stored);
        AudienceRepository repository = mock(AudienceRepository.class);
        when(repository.saveAndFlush(any(Audience.class))).thenAnswer(call -> lists.save(call.getArgument(0)));
        AudienceService service = new AudienceService();
        ReflectionTestUtils.setField(service, "audienceRepository", repository);
        ReflectionTestUtils.setField(service, "instituteCustomFiledService", customFields);
        ReflectionTestUtils.setField(controller, "audienceService", service);
        ReflectionTestUtils.setField(controller, "instituteAccessValidator", new ValidatorWithRoleLookup());
        log = LogLines.of(AudienceService.class);
    }

    @AfterEach
    void tearDown() {
        log.close();
    }

    /** The answer to a create whose body carries this id; null for a body without one. */
    private String create(String id) throws Exception {
        Map<String, String> body = new HashMap<>(Map.of("institute_id", "inst-1", "campaign_name", "New"));
        if (id != null) {
            body.put("id", id);
        }
        MockHttpServletResponse response = MockMvcBuilders.standaloneSetup(controller).build()
                .perform(STAFF.send(MockMvcRequestBuilders.post("/admin-core-service/v1/audience/campaign")
                        .contentType(MediaType.APPLICATION_JSON).content(new ObjectMapper().writeValueAsString(body))))
                .andReturn().getResponse();
        assertEquals(200, response.getStatus());
        return response.getContentAsString();
    }

    private void assertAdded(String answer) {
        assertEquals("generated-1", answer);
        assertEquals(List.of("list-1", "generated-1"), lists.ids());
        assertEquals("New", lists.row("generated-1").getCampaignName());
        assertEquals("inst-1", lists.row("generated-1").getInstituteId());
        assertSame(stored, lists.row("list-1"));
        assertEquals("Stored", stored.getCampaignName());
        assertEquals("inst-2", stored.getInstituteId());
        verify(customFields).syncFeatureCustomFields("inst-1", "AUDIENCE_FORM", "generated-1", null);
        verifyNoMoreInteractions(customFields);
    }

    @Test
    @DisplayName("an id of a stored list: that list stays, a new one is added and one line is written")
    void theIdOfAStoredList() throws Exception {
        assertAdded(create("list-1"));
        assertEquals(List.of("INFO LEAD_LIST_CREATE_ID_LEFT_OUT user=staff-1 institute=inst-1"), log.with("ID_LEFT_OUT"));
    }

    @Test
    @DisplayName("an id no list has: a new list with an id of its own, and the line")
    void anIdNoListHas() throws Exception {
        assertAdded(create("list-of-nobody"));
        assertEquals(List.of("INFO LEAD_LIST_CREATE_ID_LEFT_OUT user=staff-1 institute=inst-1"), log.with("ID_LEFT_OUT"));
    }

    @Test
    @DisplayName("no id: a new list and no line")
    void noId() throws Exception {
        assertAdded(create(null));
        assertEquals(List.of(), log.with("ID_LEFT_OUT"));
    }

    @Test
    @DisplayName("a blank id is no id")
    void aBlankId() throws Exception {
        assertAdded(create(""));
        assertEquals(List.of(), log.with("ID_LEFT_OUT"));
    }
}
