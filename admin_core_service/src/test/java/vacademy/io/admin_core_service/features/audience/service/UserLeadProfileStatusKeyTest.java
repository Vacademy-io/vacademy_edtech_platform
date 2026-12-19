package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * A conversion status given as a label or in another spelling is stored as the institute's status
 * key, so reports do not show "Call Back" and "CALL_BACK" as two stages.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserLeadProfileStatusKeyTest {

    private static final String INST = "inst-1";

    @Mock private LeadStatusRepository leadStatusRepository;
    @InjectMocks private UserLeadProfileService service;

    private void catalog(LeadStatus... statuses) {
        when(leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(INST)).thenReturn(List.of(statuses));
    }

    private static LeadStatus status(String key, String label) {
        return LeadStatus.builder().statusKey(key).label(label).instituteId(INST).build();
    }

    @Test
    void keysLabelsAndOtherSpellingsBecomeTheKey() {
        catalog(status("CALL_BACK", "Call Back"), status("CONVERTED", "Admission Taken"),
                status("FOLLOW-UP_REQUIRED", "Follow-up Required"));
        assertThat(service.canonicalStatusKey(INST, "CALL_BACK")).isEqualTo("CALL_BACK");
        assertThat(service.canonicalStatusKey(INST, "Call Back")).isEqualTo("CALL_BACK");
        assertThat(service.canonicalStatusKey(INST, " call-back ")).isEqualTo("CALL_BACK");
        assertThat(service.canonicalStatusKey(INST, "Admission Taken")).isEqualTo("CONVERTED");
        assertThat(service.canonicalStatusKey(INST, "follow up required")).isEqualTo("FOLLOW-UP_REQUIRED");
    }

    @Test
    void unknownValuesAreKeptAndCoreKeysAreUpperCased() {
        catalog(status("CALL_BACK", "Call Back"));
        assertThat(service.canonicalStatusKey(INST, "Something Else")).isEqualTo("Something Else");
        assertThat(service.canonicalStatusKey(INST, "converted")).isEqualTo("CONVERTED");
        assertThat(service.canonicalStatusKey(INST, null)).isNull();
    }

    // ── a student who enquires again ─────────────────────────────────────────

    @Mock private vacademy.io.admin_core_service.features.audience.repository.UserLeadProfileRepository profiles;
    @Mock private vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository responses;

    private vacademy.io.admin_core_service.features.audience.entity.UserLeadProfile student(String status, boolean enquiredAgain) {
        UserLeadProfileService spied = org.mockito.Mockito.spy(service);
        org.springframework.test.util.ReflectionTestUtils.setField(spied, "userLeadProfileRepository", profiles);
        org.springframework.test.util.ReflectionTestUtils.setField(spied, "audienceResponseRepository", responses);
        var profile = new vacademy.io.admin_core_service.features.audience.entity.UserLeadProfile();
        profile.setUserId("u1");
        profile.setInstituteId(INST);
        profile.setConversionStatus(status);
        when(profiles.findByUserIdAndInstituteId("u1", INST)).thenReturn(java.util.Optional.of(profile));
        when(responses.enquiredAfterLatestEnrolment("u1", INST)).thenReturn(enquiredAgain);
        org.mockito.Mockito.doReturn(true).when(spied).hasConvertingEnrollment("u1", INST);
        spied.mirrorConversionStatusFromLead("u1", INST, "CALL_BACK");
        return profile;
    }

    @Test
    void aStudentWorkedForAnotherCourseTakesThePickedStatus() {
        assertThat(student("NEW", true).getConversionStatus()).isEqualTo("CALL_BACK");
    }

    @Test
    void anEnrolledStudentWithoutANewEnquiryStaysConverted() {
        assertThat(student("CONVERTED", true).getConversionStatus()).isEqualTo("CONVERTED");
        assertThat(student("NEW", false).getConversionStatus()).isEqualTo("CONVERTED");
    }
}
