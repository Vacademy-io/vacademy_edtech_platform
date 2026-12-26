package vacademy.io.assessment_service.core.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentUserRegistrationRepository;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** The caller of the routes that save an attempt: built from one registration row, whose id it keeps. */
class AssessmentInternalUserDetailsServiceTest {

    private final AssessmentUserRegistrationRepository registrations = mock(AssessmentUserRegistrationRepository.class);

    private AssessmentInternalUserDetailsService service() {
        AssessmentInternalUserDetailsService service = new AssessmentInternalUserDetailsService();
        service.assessmentUserRegistrationRepository = registrations;
        return service;
    }

    private static AssessmentUserRegistration row(String id, String username, String userId) {
        AssessmentUserRegistration row = new AssessmentUserRegistration();
        row.setId(id);
        row.setUsername(username);
        row.setUserId(userId);
        return row;
    }

    @Test
    void theCallerCarriesTheUserOfTheRowAndTheIdOfTheRow() throws Exception {
        when(registrations.findTopByUserNameAndInstituteId("amy", "inst-1"))
                .thenReturn(Optional.of(row("reg-7", "amy", "u-7")));

        UserDetails found = service().loadUserByUsername("inst-1@amy");

        assertThat(found).isInstanceOf(RegistrationUserDetails.class);
        RegistrationUserDetails caller = (RegistrationUserDetails) found;
        assertThat(caller.getRegistrationId()).isEqualTo("reg-7");

        // Everything else is the user a row gives without that id.
        UserServiceDTO sameUser = new UserServiceDTO();
        sameUser.setUserId("u-7");
        sameUser.setUsername("amy");
        sameUser.setRoles(List.of("STUDENT"));
        CustomUserDetails plain = new CustomUserDetails(sameUser);
        assertThat(caller.getUserId()).isEqualTo("u-7").isEqualTo(plain.getUserId());
        assertThat(caller.getUsername()).isEqualTo("amy").isEqualTo(plain.getUsername());
        assertThat(caller.getAuthorities()).isEmpty();
        assertThat(caller.getAuthorities()).isEqualTo(plain.getAuthorities());
        assertThat(caller.isRootUser()).isEqualTo(plain.isRootUser());
        assertThat(caller.getLoginsValidAfter()).isNull();
        assertThat(caller.getEndedLogins()).isNull();
        // Written out, it is the same user: the id of the row is not part of it.
        ObjectMapper json = new ObjectMapper();
        assertThat(json.readTree(json.writeValueAsString(caller))).isEqualTo(json.readTree(json.writeValueAsString(plain)));

        verify(registrations).findTopByUserNameAndInstituteId("amy", "inst-1");
        verifyNoMoreInteractions(registrations);
    }

    @Test
    void theRowIsLookedUpByTheNameAfterTheFirstAtSign() {
        when(registrations.findTopByUserNameAndInstituteId("amy@example.com", "inst-1"))
                .thenReturn(Optional.of(row("reg-8", "amy@example.com", "u-8")));
        RegistrationUserDetails caller = (RegistrationUserDetails) service().loadUserByUsername("inst-1@amy@example.com");
        assertThat(caller.getRegistrationId()).isEqualTo("reg-8");
        assertThat(caller.getUsername()).isEqualTo("amy@example.com");
    }

    @Test
    void aNameWithoutARowIsNotFound() {
        when(registrations.findTopByUserNameAndInstituteId(any(), any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service().loadUserByUsername("inst-1@amy"))
                .isInstanceOf(UsernameNotFoundException.class).hasMessage("User not found");
    }
}
