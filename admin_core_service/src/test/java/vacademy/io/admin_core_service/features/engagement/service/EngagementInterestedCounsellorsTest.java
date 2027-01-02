package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.service.AutoLeadListProvisioner;
import vacademy.io.admin_core_service.features.counselor_pool.dto.CounselorPoolDTO;
import vacademy.io.admin_core_service.features.counselor_pool.dto.CreatePoolRequest;
import vacademy.io.admin_core_service.features.counselor_pool.entity.CounselorPoolMember;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolMemberRepository;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.counselor_pool.service.CounselorPoolService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** "Give interested leads to: these counsellors": the engine's own list and round-robin pool. */
class EngagementInterestedCounsellorsTest {

    private final ObjectMapper json = new ObjectMapper();
    private AutoLeadListProvisioner lists;
    private CounselorPoolService pools;
    private CounselorPoolMemberRepository members;
    private CounselorPoolRepository poolRepo;
    private EngagementInterestedCounsellors service;
    private EngagementEngine engine;

    @BeforeEach
    void setUp() {
        lists = mock(AutoLeadListProvisioner.class);
        pools = mock(CounselorPoolService.class);
        members = mock(CounselorPoolMemberRepository.class);
        poolRepo = mock(CounselorPoolRepository.class);
        service = new EngagementInterestedCounsellors();
        ReflectionTestUtils.setField(service, "lists", lists);
        ReflectionTestUtils.setField(service, "pools", pools);
        ReflectionTestUtils.setField(service, "poolMembers", members);
        ReflectionTestUtils.setField(service, "poolRepository", poolRepo);
        engine = new EngagementEngine();
        engine.setId("engine-123456789");
        engine.setInstituteId("inst-1");
        engine.setName("Vacademy");
        when(lists.getOrCreateNamed(eq("inst-1"), anyString(), eq("engine-123456789"), anyString(), anyString()))
                .thenReturn(Audience.builder().id("list-1").campaignName("Interested - Vacademy").status("ACTIVE").build());
    }

    @Test
    void readsThePickedCounsellorsInOrderWithoutRepeatsOrBlanks() {
        assertEquals(List.of("a", "b"),
                EngagementInterestedCounsellors.ids("{\"interestedCounsellorIds\":[\"a\",\" \",\"b\",\"a\"]}"));
        assertTrue(EngagementInterestedCounsellors.ids("{\"interestedCounsellorIds\":\"a\"}").isEmpty());
        assertTrue(EngagementInterestedCounsellors.ids("{}").isEmpty());
        assertTrue(EngagementInterestedCounsellors.ids(null).isEmpty());
        assertTrue(EngagementInterestedCounsellors.ids("not json").isEmpty());
    }

    @Test
    void noCounsellorsLeavesTheChannelsAndCreatesNothing() {
        String channels = "{\"interestedListId\":\"their-own-list\"}";
        assertSame(channels, service.apply(engine, channels, "admin"));
        verifyNoInteractions(lists, pools);
    }

    @Test
    void firstPickCreatesARoundRobinPoolForTheEnginesListAndPointsTheEngineAtIt() throws Exception {
        when(pools.findPoolForAudience("list-1")).thenReturn(Optional.empty());

        String out = service.apply(engine, "{\"EMAIL\":{\"enabled\":true},\"interestedCounsellorIds\":[\"nikita\",\"shashank\"]}", "admin");

        ArgumentCaptor<CreatePoolRequest> req = ArgumentCaptor.forClass(CreatePoolRequest.class);
        verify(pools).createPool(req.capture(), eq("admin"));
        assertEquals("ROUND_ROBIN", req.getValue().getAssignmentMode());
        assertEquals(List.of("list-1"), req.getValue().getAudienceIds());
        assertEquals(List.of("nikita", "shashank"), req.getValue().getCounselorUserIds());
        assertEquals("Interested - Vacademy", req.getValue().getName());
        JsonNode n = json.readTree(out);
        assertEquals("list-1", n.path("interestedListId").asText());
        assertTrue(n.path("EMAIL").path("enabled").asBoolean(), "other settings are kept");
    }

    @Test
    void aPoolNameAlreadyTakenGetsTheEngineIdAdded() {
        when(pools.findPoolForAudience("list-1")).thenReturn(Optional.empty());
        when(poolRepo.existsByInstituteIdAndNameIgnoreCase("inst-1", "Interested - Vacademy")).thenReturn(true);

        service.apply(engine, "{\"interestedCounsellorIds\":[\"nikita\"]}", "admin");

        ArgumentCaptor<CreatePoolRequest> req = ArgumentCaptor.forClass(CreatePoolRequest.class);
        verify(pools).createPool(req.capture(), eq("admin"));
        assertEquals("Interested - Vacademy (engine-1)", req.getValue().getName());
    }

    @Test
    void changingThePickAddsTheNewAndRemovesTheDropped() {
        when(pools.findPoolForAudience("list-1")).thenReturn(Optional.of(CounselorPoolDTO.builder().id("pool-1").build()));
        when(members.findByPoolIdAndAudienceIdOrderByDisplayOrderAsc("pool-1", "list-1")).thenReturn(List.of(
                CounselorPoolMember.builder().counselorUserId("nikita").build(),
                CounselorPoolMember.builder().counselorUserId("shashank").build()));

        service.apply(engine, "{\"interestedCounsellorIds\":[\"shashank\",\"riya\"]}", "admin");

        verify(pools).addCounselorsToPool("pool-1", List.of("riya"), "admin");
        verify(pools).removeCounselorFromPool("pool-1", "nikita");
        verify(pools, never()).removeCounselorFromPool("pool-1", "shashank");
        verify(pools, never()).createPool(any(), any());
    }

    @Test
    void anArchivedListIsReportedInsteadOfSilentlyUsed() {
        when(lists.getOrCreateNamed(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(Audience.builder().id("list-1").campaignName("Interested - Vacademy").status("ARCHIVED").build());

        assertThrows(VacademyException.class,
                () -> service.apply(engine, "{\"interestedCounsellorIds\":[\"nikita\"]}", "admin"));
        verifyNoInteractions(pools);
    }
}
