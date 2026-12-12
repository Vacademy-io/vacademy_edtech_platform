package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.entity.UserLeadProfile;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.admin_core_service.features.audience.repository.UserLeadProfileRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Sub-statuses of the built-in New / Converted stages, set from the side view or by the system. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserLeadProfileSubStatusTest {

    private static final String INST = "inst-1";
    private static final String PERSON = "user-1";

    @Mock private LeadStatusRepository leadStatusRepository;
    @Mock private UserLeadProfileRepository userLeadProfileRepository;
    @Mock private LeadStatusMirrorService leadStatusMirrorService;
    @Mock private LeadTriggerContextBuilder leadTriggerContextBuilder;
    @InjectMocks private UserLeadProfileService service;

    private UserLeadProfile profile;

    @BeforeEach
    void setUp() {
        LeadStatus fresh = status("st-new", "LEAD", null, "LEAD", true);
        LeadStatus freshChild = status("st-fresh", "LEAD_FRESH", "st-new", "LEAD", false);
        LeadStatus converted = status("st-conv", "CONVERTED", null, "CONVERTED", false);
        LeadStatus emi = status("st-emi", "CONVERTED_EMI", "st-conv", "CONVERTED", false);
        List<LeadStatus> catalog = List.of(fresh, freshChild, converted, emi);
        when(leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(INST)).thenReturn(catalog);
        when(leadStatusRepository.findByInstituteIdAndStatusKey(anyString(), anyString())).thenAnswer(i ->
                catalog.stream().filter(s -> s.getStatusKey().equals(i.getArgument(1))).findFirst());
        when(leadStatusRepository.countByParentIdAndIsActiveTrue("st-new")).thenReturn(1L);
        profile = UserLeadProfile.builder().userId(PERSON).instituteId(INST).build();
        when(userLeadProfileRepository.findByUserIdAndInstituteId(PERSON, INST)).thenReturn(Optional.of(profile));
        when(userLeadProfileRepository.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        when(leadTriggerContextBuilder.forUser(any(), any(), any(), any())).thenReturn(mock(java.util.Map.class));
    }

    private static LeadStatus status(String id, String key, String parentId, String group, boolean requireChild) {
        return LeadStatus.builder().id(id).instituteId(INST).statusKey(key).label(key)
                .parentId(parentId).groupKey(group).requireChild(requireChild).isActive(true).build();
    }

    @Test
    @DisplayName("a sub-status of New keeps the profile on LEAD and puts the exact one on the enquiries")
    void subStatusOfNewStaysOpen() {
        service.updateConversionStatus(PERSON, INST, "LEAD_FRESH", "admin-1");
        assertThat(profile.getConversionStatus()).isEqualTo("LEAD");
        verify(leadStatusMirrorService).syncResponsesLeadStatus(PERSON, INST, "LEAD_FRESH", "admin-1");
    }

    @Test
    @DisplayName("a repeat enquiry is reset to New by the system even when New asks people for a sub-status")
    void systemResetIsNeverRefused() {
        profile.setConversionStatus("LOST");
        service.updateConversionStatus(PERSON, INST, "LEAD", "SYSTEM");
        assertThat(profile.getConversionStatus()).isEqualTo("LEAD");
        assertThatThrownBy(() -> service.updateConversionStatus(PERSON, INST, "LEAD", "admin-1"))
                .isInstanceOf(VacademyException.class);
    }

    @Test
    @DisplayName("switching between sub-statuses of Converted keeps the conversion date")
    void conversionDateSurvivesSubStatusChange() {
        Timestamp original = Timestamp.valueOf("2026-10-01 10:00:00");
        profile.setConversionStatus("CONVERTED");
        profile.setConvertedAt(original);
        service.updateConversionStatus(PERSON, INST, "CONVERTED_EMI", "admin-1");
        assertThat(profile.getConversionStatus()).isEqualTo("CONVERTED");
        assertThat(profile.getConvertedAt()).isEqualTo(original);
    }
}
