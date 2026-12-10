package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.audience.dto.LeadStatusDTO;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Starter packs and the "X - Y" group suggestions. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LeadStatusStarterServiceTest {

    private static final String INST = "inst-1";

    @Mock LeadStatusRepository leadStatusRepository;
    @Mock LeadStatusService leadStatusService;
    @InjectMocks LeadStatusStarterService service;

    private static LeadStatus row(String id, String key, String label, String parentId, String group, boolean system) {
        return LeadStatus.builder().id(id).instituteId(INST).statusKey(key).label(label)
                .parentId(parentId).groupKey(group).isActive(true).isSystem(system).displayOrder(1).build();
    }

    private final LeadStatus lost = row("st-lost", "LOST", "Lost", null, "LOST", true);

    private static final List<String> LOSS_REASONS = List.of(
            "Fees too high", "Joined another institute", "Timing or location does not suit", "Not eligible",
            "Parent or family not convinced", "Wrong number or fake enquiry", "Not reachable", "Other");

    @BeforeEach
    void setUp() {
        when(leadStatusRepository.findByInstituteIdAndStatusKey(eq(INST), anyString())).thenReturn(Optional.empty());
        when(leadStatusRepository.findByInstituteIdAndStatusKey(INST, "LOST")).thenReturn(Optional.of(lost));
        when(leadStatusService.create(eq(INST), any(), any())).thenAnswer(inv -> {
            LeadStatusDTO dto = inv.getArgument(1);
            return LeadStatus.builder().id("new-" + (dto.getStatusKey() != null ? dto.getStatusKey() : dto.getLabel()))
                    .instituteId(INST).statusKey(dto.getStatusKey()).label(dto.getLabel())
                    .parentId(dto.getParentId()).isActive(true).build();
        });
    }

    // ── applyPack ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("applying a pack that is already in place creates nothing")
    void applyPackIdempotent() {
        List<LeadStatus> catalog = new ArrayList<>(List.of(lost));
        int i = 0;
        for (String label : LOSS_REASONS) {
            catalog.add(row("r-" + i++, "LOST_" + label.toUpperCase().replace(' ', '_'), label, "st-lost", "LOST", false));
        }
        when(leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(INST)).thenReturn(catalog);

        LeadStatusStarterService.PackResult result = service.applyPack(INST, "LOSS_REASONS", "admin-1");

        assertThat(result.getCreated()).isZero();
        assertThat(result.getSkipped()).isEqualTo(LOSS_REASONS.size());
        verify(leadStatusService, never()).create(any(), any(), any());
    }

    @Test
    @DisplayName("existing labels under the stage and taken keys are skipped, the rest created under Lost")
    void applyPackSkipsExisting() {
        when(leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(INST)).thenReturn(List.of(
                lost,
                row("r-fees", "FEES", "fees  too HIGH", "st-lost", "LOST", false),   // same label, other spacing/case
                row("r-other", "LOST_OTHER", "Something else", null, "LOST_OTHER", false))); // key collision

        LeadStatusStarterService.PackResult result = service.applyPack(INST, "LOSS_REASONS", "admin-1");

        assertThat(result.getCreated()).isEqualTo(LOSS_REASONS.size() - 2);
        assertThat(result.getSkipped()).isEqualTo(2);
        ArgumentCaptor<LeadStatusDTO> dtos = ArgumentCaptor.forClass(LeadStatusDTO.class);
        verify(leadStatusService, times(LOSS_REASONS.size() - 2)).create(eq(INST), dtos.capture(), eq("admin-1"));
        assertThat(dtos.getAllValues()).allSatisfy(d -> assertThat(d.getParentId()).isEqualTo("st-lost"));
        assertThat(dtos.getAllValues()).extracting(LeadStatusDTO::getLabel)
                .doesNotContain("Fees too high", "Other");
    }

    @Test
    @DisplayName("the Call back pack creates its CALL_BACK stage when the institute has none")
    void applyPackCreatesStage() {
        when(leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(INST)).thenReturn(List.of(lost));

        LeadStatusStarterService.PackResult result = service.applyPack(INST, "CALL_BACK_REASONS", "admin-1");

        ArgumentCaptor<LeadStatusDTO> dtos = ArgumentCaptor.forClass(LeadStatusDTO.class);
        verify(leadStatusService, times(5)).create(eq(INST), dtos.capture(), eq("admin-1"));
        LeadStatusDTO stage = dtos.getAllValues().get(0);
        assertThat(stage.getStatusKey()).isEqualTo("CALL_BACK");
        assertThat(stage.getParentId()).isNull();
        assertThat(dtos.getAllValues().subList(1, 5))
                .allSatisfy(d -> assertThat(d.getParentId()).isEqualTo("new-CALL_BACK"));
        assertThat(result.getCreated()).isEqualTo(4);
    }

    // ── suggestGroups ───────────────────────────────────────────────────────

    @Test
    @DisplayName("labels sharing a prefix are suggested as one new stage")
    void sharedPrefix() {
        when(leadStatusRepository.findByInstituteIdAndIsActiveTrueOrderByDisplayOrderAsc(INST)).thenReturn(List.of(
                lost,
                row("s1", "NI_FEES", "Not Interested - Fees", null, "NI_FEES", false),
                row("s2", "NI_LOC", "Not Interested - Location", null, "NI_LOC", false)));

        List<LeadStatusStarterService.GroupSuggestion> out = service.suggestGroups(INST);

        assertThat(out).hasSize(1);
        assertThat(out.get(0).getStageLabel()).isEqualTo("Not Interested");
        assertThat(out.get(0).getExistingStageId()).isNull();
        assertThat(out.get(0).getChildren()).extracting(LeadStatusStarterService.SuggestedChild::getSuggestedLabel)
                .containsExactly("Fees", "Location");
    }

    @Test
    @DisplayName("a single child is suggested when a stage with that label already exists")
    void singleChildExistingStage() {
        when(leadStatusRepository.findByInstituteIdAndIsActiveTrueOrderByDisplayOrderAsc(INST)).thenReturn(List.of(
                row("cb", "CALL_BACK", "Call back", null, "CALL_BACK", false),
                row("s1", "CB_EXAMS", "Call back: after exams", null, "CB_EXAMS", false)));

        List<LeadStatusStarterService.GroupSuggestion> out = service.suggestGroups(INST);

        assertThat(out).hasSize(1);
        assertThat(out.get(0).getExistingStageId()).isEqualTo("cb");
        assertThat(out.get(0).getStageLabel()).isEqualTo("Call back");
        assertThat(out.get(0).getChildren()).extracting(LeadStatusStarterService.SuggestedChild::getId)
                .containsExactly("s1");
    }

    @Test
    @DisplayName("system rows, rows with sub-statuses and existing sub-statuses are never suggested")
    void skipsSystemAndParents() {
        when(leadStatusRepository.findByInstituteIdAndIsActiveTrueOrderByDisplayOrderAsc(INST)).thenReturn(List.of(
                row("sys", "JUNK_A", "Junk - A", null, "JUNK_A", true),
                row("j2", "JUNK_B", "Junk - B", null, "JUNK_B", false),
                row("h1", "HOT_LEAD", "Hot - Lead", null, "HOT_LEAD", false),
                row("h1c", "HOT_LEAD_X", "Hot - Kid", "h1", "HOT_LEAD", false),
                row("h2", "HOT_OTHER", "Hot - Other", null, "HOT_OTHER", false)));

        assertThat(service.suggestGroups(INST)).isEmpty();
    }

    @Test
    @DisplayName("split() reads the usual separators and leaves plain or hyphenated labels alone")
    void splitPatterns() {
        assertThat(LeadStatusStarterService.split("Not Interested - Fees")).containsExactly("Not Interested", "Fees");
        assertThat(LeadStatusStarterService.split("Lost – Distance")).containsExactly("Lost", "Distance");
        assertThat(LeadStatusStarterService.split("Lost — Distance")).containsExactly("Lost", "Distance");
        assertThat(LeadStatusStarterService.split("Call back: after exams")).containsExactly("Call back", "after exams");
        assertThat(LeadStatusStarterService.split("Lost | Fees")).containsExactly("Lost", "Fees");
        assertThat(LeadStatusStarterService.split("Not Interested (Fees)")).containsExactly("Not Interested", "Fees");
        assertThat(LeadStatusStarterService.split("Follow-up")).isNull();
        assertThat(LeadStatusStarterService.split("Interested")).isNull();
    }
}
