package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.audience.dto.LeadStatusDTO;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusHistoryRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Catalog rules and status changes for the stage › sub-status hierarchy. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LeadStatusServiceHierarchyTest {

    private static final String INST = "inst-1";
    private static final String PERSON = "user-1";

    @Mock LeadStatusRepository leadStatusRepository;
    @Mock LeadStatusHistoryRepository leadStatusHistoryRepository;
    @Mock AudienceResponseRepository audienceResponseRepository;
    @Mock AudienceRepository audienceRepository;
    @Mock WorkflowTriggerService workflowTriggerService;
    @Mock LeadTriggerContextBuilder leadTriggerContextBuilder;
    @Mock TimelineEventService timelineEventService;
    @InjectMocks LeadStatusService service;

    final UserLeadProfileService userLeadProfileService = mock(UserLeadProfileService.class);
    final PersonConversionCloseService closer = mock(PersonConversionCloseService.class);

    // Catalog: New, Converted (stage), Lost (stage requiring a reason) with one reason, plus a free status.
    final LeadStatus lead = row("st-lead", "LEAD", null, "LEAD", true, true);
    final LeadStatus converted = row("st-conv", "CONVERTED", null, "CONVERTED", true, true);
    final LeadStatus lost = row("st-lost", "LOST", null, "LOST", true, true);
    final LeadStatus lostFees = row("st-fees", "LOST_FEES_TOO_HIGH", "st-lost", "LOST", true, false);
    final LeadStatus paid = row("st-paid", "CONVERTED_PAID", "st-conv", "CONVERTED", true, false);
    final LeadStatus followUp = row("st-fu", "FOLLOW_UP", null, "FOLLOW_UP", true, false);

    static LeadStatus row(String id, String key, String parentId, String group, boolean active, boolean system) {
        return LeadStatus.builder().id(id).instituteId(INST).statusKey(key).label(key)
                .color("#ef4444").parentId(parentId).groupKey(group)
                .isActive(active).isSystem(system).displayOrder(1).build();
    }

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "userLeadProfileService", userLeadProfileService);
        ReflectionTestUtils.setField(service, "personConversionCloseService", closer);
        for (LeadStatus s : List.of(lead, converted, lost, lostFees, paid, followUp)) {
            when(leadStatusRepository.findById(s.getId())).thenReturn(Optional.of(s));
        }
        when(leadStatusRepository.findByInstituteIdAndStatusKey(eq(INST), anyString())).thenReturn(Optional.empty());
        when(leadStatusRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(INST)).thenReturn(List.of());
    }

    // ── Create ──────────────────────────────────────────────────────────────

    @Nested
    class Create {

        @Test
        @DisplayName("a sub-status is keyed under its stage, grouped on it and starts in its colour")
        void underStage() {
            lost.setRequireChild(true);
            LeadStatus saved = service.create(INST, LeadStatusDTO.builder()
                    .label("Fees too high").parentId("st-lost").requireChild(true).build(), "admin-1");

            assertThat(saved.getStatusKey()).isEqualTo("LOST_FEES_TOO_HIGH");
            assertThat(saved.getGroupKey()).isEqualTo("LOST");
            assertThat(saved.getParentId()).isEqualTo("st-lost");
            assertThat(saved.getColor()).isEqualTo("#ef4444");
            assertThat(saved.getRequireChild()).isFalse();
        }

        @Test
        @DisplayName("a top-level status is its own group")
        void topLevel() {
            LeadStatus saved = service.create(INST, LeadStatusDTO.builder().label("Demo booked").build(), "admin-1");
            assertThat(saved.getStatusKey()).isEqualTo("DEMO_BOOKED");
            assertThat(saved.getGroupKey()).isEqualTo("DEMO_BOOKED");
            assertThat(saved.getParentId()).isNull();
        }

        @Test
        @DisplayName("the parent must be of the same institute")
        void parentOtherInstitute() {
            LeadStatus foreign = row("st-x", "LOST", null, "LOST", true, true);
            foreign.setInstituteId("inst-2");
            when(leadStatusRepository.findById("st-x")).thenReturn(Optional.of(foreign));
            assertThatThrownBy(() -> service.create(INST,
                    LeadStatusDTO.builder().label("Other").parentId("st-x").build(), "admin-1"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("another institute");
        }

        @Test
        @DisplayName("the parent must be active")
        void parentInactive() {
            LeadStatus retired = row("st-r", "RETIRED", null, "RETIRED", false, false);
            when(leadStatusRepository.findById("st-r")).thenReturn(Optional.of(retired));
            assertThatThrownBy(() -> service.create(INST,
                    LeadStatusDTO.builder().label("Other").parentId("st-r").build(), "admin-1"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("deleted");
        }

        @Test
        @DisplayName("a sub-status cannot have sub-statuses (two levels only)")
        void parentIsSubStatus() {
            assertThatThrownBy(() -> service.create(INST,
                    LeadStatusDTO.builder().label("Too high").parentId("st-fees").build(), "admin-1"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("cannot have their own");
        }
    }

    // ── Move ────────────────────────────────────────────────────────────────

    @Nested
    class Move {

        @Test
        @DisplayName("a status cannot sit under itself")
        void self() {
            assertThatThrownBy(() -> service.update("st-fu", LeadStatusDTO.builder().parentId("st-fu").build(), "admin-1"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("under itself");
        }

        @Test
        @DisplayName("system statuses always stay top-level")
        void systemRefused() {
            assertThatThrownBy(() -> service.update("st-lost", LeadStatusDTO.builder().parentId("st-fu").build(), "admin-1"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("top-level");
        }

        @Test
        @DisplayName("a stage with live sub-statuses cannot become a sub-status")
        void stageWithChildrenRefused() {
            when(leadStatusRepository.countByParentIdAndIsActiveTrue("st-fu")).thenReturn(2L);
            assertThatThrownBy(() -> service.update("st-fu", LeadStatusDTO.builder().parentId("st-lost").build(), "admin-1"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("its own sub-statuses");
        }

        @Test
        @DisplayName("moving under Lost re-stamps the group and re-points the profile mirror into LOST")
        void intoLost() {
            followUp.setRequireChild(true);
            LeadStatus saved = service.update("st-fu", LeadStatusDTO.builder().parentId("st-lost").build(), "admin-1");

            assertThat(saved.getParentId()).isEqualTo("st-lost");
            assertThat(saved.getGroupKey()).isEqualTo("LOST");
            assertThat(saved.getRequireChild()).isFalse();
            verify(leadStatusRepository).repointProfileMirror(INST, "st-fu", "FOLLOW_UP", "LOST");
        }

        @Test
        @DisplayName("moving out of Converted re-stamps the group but leaves the CONVERTED profiles alone")
        void outOfConverted() {
            LeadStatus saved = service.update("st-paid", LeadStatusDTO.builder().parentId("").build(), "admin-1");

            assertThat(saved.getParentId()).isNull();
            assertThat(saved.getGroupKey()).isEqualTo("CONVERTED_PAID");
            verify(leadStatusRepository, never()).repointProfileMirror(any(), any(), any(), any());
        }
    }

    // ── Deactivate ──────────────────────────────────────────────────────────

    @Nested
    class Deactivate {

        @Test
        @DisplayName("DELETE refuses a system status")
        void deleteSystem() {
            assertThatThrownBy(() -> service.deactivate("st-lead", "admin-1"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("cannot be deleted");
        }

        @Test
        @DisplayName("DELETE refuses a stage with live sub-statuses")
        void deleteStageWithChildren() {
            when(leadStatusRepository.countByParentIdAndIsActiveTrue("st-fu")).thenReturn(1L);
            assertThatThrownBy(() -> service.deactivate("st-fu", "admin-1"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("sub-statuses");
        }

        @Test
        @DisplayName("is_active=false through update refuses a system status too")
        void updateSystem() {
            assertThatThrownBy(() -> service.update("st-conv", LeadStatusDTO.builder().isActive(false).build(), "admin-1"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("cannot be deleted");
        }

        @Test
        @DisplayName("is_active=false through update refuses a stage with live sub-statuses")
        void updateStageWithChildren() {
            when(leadStatusRepository.countByParentIdAndIsActiveTrue("st-fu")).thenReturn(3L);
            assertThatThrownBy(() -> service.update("st-fu", LeadStatusDTO.builder().isActive(false).build(), "admin-1"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("sub-statuses");
        }

        @Test
        @DisplayName("a plain sub-status can be deleted and keeps the delete trail")
        void deleteSubStatus() {
            service.deactivate("st-fees", "admin-1");
            assertThat(lostFees.getIsActive()).isFalse();
            assertThat(lostFees.getDeletedBy()).isEqualTo("admin-1");
        }
    }

    // ── changeLeadStatus ────────────────────────────────────────────────────

    @Nested
    class ChangeStatus {

        @BeforeEach
        void lead() {
            AudienceResponse ar = AudienceResponse.builder().id("ar-1").audienceId("list-1")
                    .userId(PERSON).leadStatusId("st-lead").build();
            when(audienceResponseRepository.findById("ar-1")).thenReturn(Optional.of(ar));
            when(audienceResponseRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            Audience list = new Audience();
            list.setId("list-1");
            list.setInstituteId(INST);
            when(audienceRepository.findById("list-1")).thenReturn(Optional.of(list));
            when(leadTriggerContextBuilder.forLead(any(), any(), any(), any(), any())).thenReturn(new HashMap<>());
        }

        @Test
        @DisplayName("a status of another institute is refused for a person; automation is logged, not failed")
        void otherInstitute() {
            LeadStatus foreign = row("st-x", "HOT", null, "HOT", true, false);
            foreign.setInstituteId("inst-2");
            when(leadStatusRepository.findById("st-x")).thenReturn(Optional.of(foreign));
            assertThatThrownBy(() -> service.changeLeadStatus("ar-1", "st-x", "admin-1", "MANUAL"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("another institute");
            verify(audienceResponseRepository, never()).save(any());
            service.changeLeadStatus("ar-1", "st-x", null, "AI_CALLING");
            verify(audienceResponseRepository).save(any());
        }

        @Test
        @DisplayName("a deleted status is refused for a person, still allowed for automation")
        void inactiveTarget() {
            LeadStatus retired = row("st-r", "RETIRED", null, "RETIRED", false, false);
            when(leadStatusRepository.findById("st-r")).thenReturn(Optional.of(retired));

            assertThatThrownBy(() -> service.changeLeadStatus("ar-1", "st-r", "admin-1", "MANUAL"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("deleted");

            AudienceResponse saved = service.changeLeadStatus("ar-1", "st-r", null, "AI_CALLING");
            assertThat(saved.getLeadStatusId()).isEqualTo("st-r");
        }

        @Test
        @DisplayName("a stage requiring a reason refuses MANUAL but takes AI_CALLING")
        void requireChild() {
            lost.setRequireChild(true);
            when(leadStatusRepository.countByParentIdAndIsActiveTrue("st-lost")).thenReturn(1L);

            assertThatThrownBy(() -> service.changeLeadStatus("ar-1", "st-lost", "admin-1", "MANUAL"))
                    .isInstanceOf(VacademyException.class).hasMessageContaining("Pick a reason");
            assertThatThrownBy(() -> service.changeLeadStatus("ar-1", "st-lost", "admin-1", "MANUAL_DISPOSITION"))
                    .isInstanceOf(VacademyException.class);

            AudienceResponse saved = service.changeLeadStatus("ar-1", "st-lost", null, "AI_CALLING");
            assertThat(saved.getLeadStatusId()).isEqualTo("st-lost");
        }

        @Test
        @DisplayName("a reason under Lost mirrors the LOST stage key onto the profile")
        void mirrorStageKey() {
            service.changeLeadStatus("ar-1", "st-fees", "admin-1", "MANUAL");
            verify(userLeadProfileService).mirrorConversionStatusFromLead(PERSON, INST, "LOST");
            verify(closer, never()).onPersonConverted(anyString(), anyString());
        }

        @Test
        @DisplayName("a free status mirrors its own key")
        void mirrorLeafKey() {
            service.changeLeadStatus("ar-1", "st-fu", "admin-1", "MANUAL");
            verify(userLeadProfileService).mirrorConversionStatusFromLead(PERSON, INST, "FOLLOW_UP");
        }

        @Test
        @DisplayName("a sub-status of Converted closes the person's other enquiries")
        void convertedSubStatusCloses() {
            service.changeLeadStatus("ar-1", "st-paid", "admin-1", "MANUAL");
            verify(userLeadProfileService).mirrorConversionStatusFromLead(PERSON, INST, "CONVERTED");
            verify(closer).onPersonConverted(PERSON, INST);
        }

        @Test
        @DisplayName("the LEAD_STATUS_CHANGED context carries the stage of each side")
        void contextCarriesGroups() {
            service.changeLeadStatus("ar-1", "st-fees", "admin-1", "MANUAL");
            verify(leadTriggerContextBuilder).put(any(), eq("newStatus"), eq("LOST_FEES_TOO_HIGH"));
            verify(leadTriggerContextBuilder).put(any(), eq("newStatusGroup"), eq("LOST"));
            verify(leadTriggerContextBuilder).put(any(), eq("oldStatusGroup"), eq("LEAD"));
        }
    }

    // ── Tree order ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("tree order: each stage then its children by order, an orphan child shown top-level")
    void treeOrder() {
        LeadStatus a = LeadStatus.builder().id("a").label("A").displayOrder(1).build();
        LeadStatus b = LeadStatus.builder().id("b").label("B").displayOrder(2).build();
        LeadStatus a1 = LeadStatus.builder().id("a1").label("A1").parentId("a").displayOrder(1).build();
        LeadStatus a2 = LeadStatus.builder().id("a2").label("A2").parentId("a").displayOrder(2).build();
        LeadStatus b1 = LeadStatus.builder().id("b1").label("B1").parentId("b").displayOrder(1).build();
        LeadStatus orphan = LeadStatus.builder().id("o").label("O").parentId("gone").displayOrder(0).build();

        List<LeadStatus> out = LeadStatusService.treeOrder(new ArrayList<>(List.of(b1, a2, b, orphan, a1, a)));

        assertThat(out).extracting(LeadStatus::getId).containsExactly("o", "a", "a1", "a2", "b", "b1");
    }

    @Test
    @DisplayName("an institute without any sub-status still gets its whole list, in order")
    void treeOrderWithoutSubStatuses() {
        LeadStatus fresh = LeadStatus.builder().id("n").label("New").displayOrder(1).build();
        LeadStatus converted = LeadStatus.builder().id("c").label("Converted").displayOrder(2).build();
        LeadStatus lost = LeadStatus.builder().id("l").label("Lost").displayOrder(3).build();

        assertThat(LeadStatusService.treeOrder(List.of(lost, fresh, converted)))
                .extracting(LeadStatus::getId).containsExactly("n", "c", "l");
        assertThat(LeadStatusService.treeOrder(List.of())).isEmpty();
    }

    @Test
    @DisplayName("manual sources are MANUAL, MANUAL_DISPOSITION and none")
    void manualSources() {
        assertThat(LeadStatusService.isManualSource(null)).isTrue();
        assertThat(LeadStatusService.isManualSource("MANUAL")).isTrue();
        assertThat(LeadStatusService.isManualSource("MANUAL_DISPOSITION")).isTrue();
        assertThat(LeadStatusService.isManualSource("AI_CALLING")).isFalse();
        assertThat(LeadStatusService.isManualSource("AI_WORKFLOW")).isFalse();
    }
}
