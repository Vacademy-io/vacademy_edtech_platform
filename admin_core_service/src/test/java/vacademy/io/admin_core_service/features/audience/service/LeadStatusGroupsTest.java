package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Filter expansion and group lookups for the stage › sub-status hierarchy. */
class LeadStatusGroupsTest {

    private static final String INST = "inst-1";

    private LeadStatusRepository repo;
    private LeadStatusGroups groups;

    @BeforeEach
    void setUp() {
        repo = mock(LeadStatusRepository.class);
        groups = new LeadStatusGroups(repo);
    }

    private static LeadStatus status(String id, String key, String parentId, String groupKey, boolean active) {
        return LeadStatus.builder().id(id).instituteId(INST).statusKey(key).label(key)
                .parentId(parentId).groupKey(groupKey).isActive(active).build();
    }

    private void hierarchy() {
        when(repo.findByInstituteIdOrderByDisplayOrderAsc(INST)).thenReturn(List.of(
                status("st-new", "NEW", null, "NEW", true),
                status("st-lost", "LOST", null, "LOST", true),
                status("st-fees", "LOST_FEES", "st-lost", "LOST", true),
                status("st-old", "LOST_OLD", "st-lost", "LOST", false),
                status("st-conv", "CONVERTED", null, "CONVERTED", true)));
    }

    @Test
    @DisplayName("a stage key expands to the stage plus every sub-status, deactivated ones included")
    void stageExpands() {
        hierarchy();
        assertThat(groups.expandStatusCsv(INST, "LOST")).isEqualTo("LOST,LOST_FEES,LOST_OLD");
    }

    @Test
    @DisplayName("a sub-status key passes through on its own")
    void leafPassesThrough() {
        hierarchy();
        assertThat(groups.expandStatusCsv(INST, "LOST_FEES")).isEqualTo("LOST_FEES");
    }

    @Test
    @DisplayName("unknown keys and the no-status sentinel pass through")
    void unknownPassesThrough() {
        hierarchy();
        assertThat(groups.expandStatusCsv(INST, "MYSTERY,__NO_STATUS__")).isEqualTo("MYSTERY,__NO_STATUS__");
    }

    @Test
    @DisplayName("null or blank in is the same value out (no filter stays no filter)")
    void nullAndBlankUnchanged() {
        hierarchy();
        assertThat(groups.expandStatusCsv(INST, null)).isNull();
        assertThat(groups.expandStatusCsv(INST, "")).isEmpty();
        assertThat(groups.expandStatusCsv(INST, "   ")).isEqualTo("   ");
        assertThat(groups.expandStatusCsv(null, "LOST")).isEqualTo("LOST");
    }

    @Test
    @DisplayName("an institute without any sub-status gets its input back untouched")
    void noHierarchyUnchanged() {
        when(repo.findByInstituteIdOrderByDisplayOrderAsc(INST)).thenReturn(List.of(
                status("st-new", "NEW", null, "NEW", true),
                status("st-lost", "LOST", null, "LOST", true)));
        String csv = "NEW, LOST,NEW";
        assertThat(groups.expandStatusCsv(INST, csv)).isSameAs(csv);
    }

    @Test
    @DisplayName("duplicates are dropped and the first-seen order is kept")
    void dedupAndOrder() {
        hierarchy();
        assertThat(groups.expandStatusCsv(INST, "LOST_FEES, NEW,LOST,NEW"))
                .isEqualTo("LOST_FEES,NEW,LOST,LOST_OLD");
    }

    @Test
    @DisplayName("expandStatusKeys is the list form of the same expansion")
    void expandKeys() {
        hierarchy();
        assertThat(groups.expandStatusKeys(INST, List.of("LOST", "NEW")))
                .containsExactly("LOST", "LOST_FEES", "LOST_OLD", "NEW");
        assertThat(groups.expandStatusKeys(INST, null)).isNull();
    }

    @Test
    @DisplayName("group lookups: a sub-status resolves to its stage, an unknown key to itself")
    void groupLookups() {
        hierarchy();
        assertThat(groups.groupOfKey(INST, "LOST_FEES")).isEqualTo("LOST");
        assertThat(groups.groupOfKey(INST, "NEW")).isEqualTo("NEW");
        assertThat(groups.groupOfKey(INST, "MYSTERY")).isEqualTo("MYSTERY");
        assertThat(groups.isClosedKey(INST, "LOST_OLD")).isTrue();
        assertThat(groups.isClosedKey(INST, "NEW")).isFalse();
    }

    @Test
    @DisplayName("a row saved before the hierarchy migration (no group key) is its own group, and the profile key follows the stage")
    void staticHelpers() {
        LeadStatus legacy = LeadStatus.builder().id("x").statusKey("INTERESTED").build();
        assertThat(LeadStatusGroups.groupOf(legacy)).isEqualTo("INTERESTED");
        assertThat(LeadStatusGroups.profileKeyFor(status("st-fees", "LOST_FEES", "st-lost", "LOST", true)))
                .isEqualTo("LOST");
        // Every stage, not just Converted / Lost: open-lead counts read LEAD off the profile and the
        // Admissions report reads CALL_BACK.
        assertThat(LeadStatusGroups.profileKeyFor(status("st-fresh", "LEAD_FRESH", "st-new", "LEAD", true)))
                .isEqualTo("LEAD");
        assertThat(LeadStatusGroups.profileKeyFor(status("st-busy", "CALL_BACK_BUSY", "st-cb", "CALL_BACK", true)))
                .isEqualTo("CALL_BACK");
    }
}
