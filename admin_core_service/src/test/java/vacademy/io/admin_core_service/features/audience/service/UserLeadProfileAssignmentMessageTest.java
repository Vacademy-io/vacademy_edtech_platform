package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.entity.UserLeadProfile;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.repository.UserLeadProfileRepository;
import vacademy.io.admin_core_service.features.counselor_pool.service.CounsellorAssignmentMessenger;

import java.sql.Timestamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Every change of counsellor is reported, with who had the lead before and the right list. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserLeadProfileAssignmentMessageTest {

    @Mock private UserLeadProfileRepository userLeadProfileRepository;
    @Mock private AudienceResponseRepository audienceResponseRepository;
    @Mock private AudienceRepository audienceRepository;
    @Mock private LeadTriggerContextBuilder leadTriggerContextBuilder;
    @InjectMocks private UserLeadProfileService service;

    private final CounsellorAssignmentMessenger messenger = mock(CounsellorAssignmentMessenger.class);
    private UserLeadProfile profile;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "assignmentMessenger", messenger);
        profile = UserLeadProfile.builder().userId("u").instituteId("i").assignedCounselorId("c0").build();
        when(userLeadProfileRepository.findByUserIdAndInstituteId("u", "i")).thenReturn(Optional.of(profile));
        when(userLeadProfileRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(userLeadProfileRepository.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        when(leadTriggerContextBuilder.forUser(any(), any(), any(), any())).thenAnswer(i ->
                new HashMap<>(Map.of("audienceId", "old-list", "poolId", "old-pool", "campaignName", "Old")));
        doCallRealMethod().when(leadTriggerContextBuilder).put(any(), any(), any());
        when(leadTriggerContextBuilder.resolvePoolId("new-list")).thenReturn("new-pool");
        Audience list = new Audience();
        list.setCampaignName("New");
        when(audienceRepository.findById("new-list")).thenReturn(Optional.of(list));
    }

    private static AudienceResponse enquiry(String list, String status, String created) {
        AudienceResponse r = new AudienceResponse();
        r.setAudienceId(list);
        r.setAudienceStatus(status);
        ReflectionTestUtils.setField(r, "createdAt", created == null ? null : Timestamp.valueOf(created));
        return r;
    }

    private CounsellorAssignmentMessenger.Change reported() {
        ArgumentCaptor<CounsellorAssignmentMessenger.Change> c =
                ArgumentCaptor.forClass(CounsellorAssignmentMessenger.Change.class);
        verify(messenger).changed(c.capture());
        return c.getValue();
    }

    @Test
    void reportsWhoHadTheLeadAndTheNewestLiveList() {
        when(audienceResponseRepository.findAllByInstituteAndUserOrStudent("i", "u")).thenReturn(List.of(
                enquiry("old-list", "ACTIVE", "2026-01-01 00:00:00"),
                enquiry("deleted-list", "DELETED", "2026-12-01 00:00:00"),
                enquiry("new-list", "ACTIVE", null)));
        service.assignCounselor("u", "i", "c1", "Asha");
        CounsellorAssignmentMessenger.Change change = reported();
        assertThat(change.previousId()).isEqualTo("c0");
        assertThat(change.counsellorId()).isEqualTo("c1");
        assertThat(change.bellAfterCommit()).isFalse();
        assertThat(change.lead()).containsEntry("audienceId", "new-list").containsEntry("poolId", "new-pool")
                .containsEntry("campaignName", "New");
    }

    @Test
    void anAdminRemovingTheCounsellorIsReported() {
        service.reassignCounselor("u", "i", null, null);
        CounsellorAssignmentMessenger.Change change = reported();
        assertThat(change.previousId()).isEqualTo("c0");
        assertThat(change.counsellorId()).isNull();
        assertThat(change.bellAfterCommit()).isTrue();
    }

    @Test
    void aMessengerFailureNeverFailsTheAssignment() {
        doThrow(new RuntimeException("x")).when(messenger).changed(any());
        assertThatCode(() -> service.assignCounselor("u", "i", "c1", "Asha")).doesNotThrowAnyException();
        assertThat(profile.getAssignedCounselorId()).isEqualTo("c1");
    }
}
