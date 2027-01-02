package vacademy.io.admin_core_service.features.applications.stages;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.entity.UserLeadProfile;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.admin_core_service.features.audience.repository.UserLeadProfileRepository;
import vacademy.io.admin_core_service.features.audience.service.LeadStatusService;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class StageFollowerTest {

    private final DueStages due = mock(DueStages.class);
    private final AudienceResponseRepository leads = mock(AudienceResponseRepository.class);
    private final LeadStatusRepository stages = mock(LeadStatusRepository.class);
    private final UserLeadProfileRepository profiles = mock(UserLeadProfileRepository.class);
    private final LeadStatusService statuses = mock(LeadStatusService.class);
    private final StageFollower follower = new StageFollower(due, leads, stages, profiles, statuses, mock(PlatformTransactionManager.class));
    private final AudienceResponse lead = new AudienceResponse();

    @BeforeEach
    void setUp() {
        stage("new", "LEAD", 0, null);
        stage("converted", "CONVERTED", 1, null);
        stage("lost", "LOST", 2, null);
        stage("lost-fees", "LOST", 0, "lost");
        stage("started", "APPLICATION_STARTED", 3, null);
        stage("offer", "OFFER_MADE", 5, null);
        lead.setId("lead");
        lead.setUserId("u");
        when(leads.findById("lead")).thenReturn(Optional.of(lead));
        when(due.leadOf("run")).thenReturn("lead");
        when(due.claim(any(), any())).thenReturn(true);
        when(profiles.findByUserIdAndInstituteId("u", "inst")).thenReturn(Optional.empty());
    }

    private void stage(String id, String group, int order, String parent) {
        LeadStatus s = new LeadStatus();
        s.setId(id);
        s.setStatusKey(id);
        s.setGroupKey(group);
        s.setDisplayOrder(order);
        s.setParentId(parent);
        s.setIsActive(true);
        when(stages.findById(id)).thenReturn(Optional.of(s));
    }

    private void follow(String from, StageMoment kind, String to) {
        lead.setLeadStatusId(from);
        follower.follow(new DueStages.Due("run", kind.name(), kind, to, "inst"));
    }

    private void expect(String to, String result) {
        verify(due).claim(any(), eq(result));
        if (to == null) verifyNoInteractions(statuses);
        else verify(statuses).changeLeadStatus("lead", to, null, "ADMISSION");
    }

    @Test
    void movesForward() {
        follow("new", StageMoment.STEP, "started");
        expect("started", "MOVED");
    }

    @Test
    void movesALeadThatHasNoStage() {
        follow(null, StageMoment.STEP, "started");
        expect("started", "MOVED");
    }

    @Test
    void neverBack() {
        follow("offer", StageMoment.STEP, "started");
        expect(null, "LEFT");
    }

    @Test
    void leavesAConvertedOrLostLead() {
        follow("lost-fees", StageMoment.OFFER, "offer");
        expect(null, "LEFT");
    }

    @Test
    void leavesAPersonConvertedWithoutAStageOnTheLead() {
        UserLeadProfile profile = new UserLeadProfile();
        profile.setConversionStatus("CONVERTED");
        when(profiles.findByUserIdAndInstituteId("u", "inst")).thenReturn(Optional.of(profile));
        follow(null, StageMoment.STEP, "started");
        expect(null, "LEFT");
    }

    @Test
    void aClosedApplicationCanLoseTheLead() {
        follow("offer", StageMoment.CLOSED, "lost-fees");
        expect("lost-fees", "MOVED");
    }

    @Test
    void doesNothingWhenAnotherRunWasFirst() {
        when(due.claim(any(), any())).thenReturn(false);
        follow("new", StageMoment.STEP, "started");
        expect(null, "MOVED");
    }

    @Test
    void remembersThatNobodyEnquired() {
        when(due.leadOf("run")).thenReturn(null);
        follow("new", StageMoment.STEP, "started");
        expect(null, "NO_LEAD");
    }
}
