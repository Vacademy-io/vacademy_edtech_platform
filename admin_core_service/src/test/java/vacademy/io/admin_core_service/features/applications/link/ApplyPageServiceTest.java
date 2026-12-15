package vacademy.io.admin_core_service.features.applications.link;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.applications.service.ApplicationReader;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.intake.dto.IntakeChoicesDTO;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.service.IntakeService;
import vacademy.io.admin_core_service.features.intake.service.LeadInterestReader;
import vacademy.io.admin_core_service.features.learner.service.LearnerPortalAccessService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.UserWithJwtDTO;

import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class ApplyPageServiceTest {

    private final ApplyLinks links = mock(ApplyLinks.class);
    private final IntakeService intakes = mock(IntakeService.class);
    private final LeadInterestReader interests = mock(LeadInterestReader.class);
    private final InstituteRepository institutes = mock(InstituteRepository.class);
    private final AuthService auth = mock(AuthService.class);
    private final ApplyPageService service = new ApplyPageService(links, intakes, interests, institutes, auth,
            mock(LearnerPortalAccessService.class));

    private final Intake intake = new Intake();
    private final UserDTO person = new UserDTO();

    @BeforeEach
    void setUp() {
        ApplyLink link = new ApplyLink();
        link.setInstituteId("inst");
        link.setIntakeId("in");
        link.setResponseId("lead");
        when(links.opened("code")).thenReturn(link);
        when(links.lead("lead")).thenReturn(Optional.of(new ApplyLinks.Lead("u", "Asha Rao", true)));
        intake.setId("in");
        intake.setStatus(Intake.ACTIVE);
        intake.setApplicationFlowId("flow");
        when(intakes.get("in")).thenReturn(intake);
        when(intakes.choicesOf(intake)).thenReturn(new IntakeChoicesDTO("2027", 1,
                List.of(new IntakeChoicesDTO.Option("p", "B.Com", null))));
        when(interests.byLead(any())).thenReturn(Map.of());
        person.setId("u");
        person.setUsername("asha");
        person.setRoles(List.of());
        person.setRootUser(true); // as nearly every account
        when(auth.getUsersFromAuthServiceByUserIds(anyList())).thenReturn(List.of(person));
        when(links.apply("code", List.of("p"))).thenReturn(new ApplyLinks.Applied("u", 7));
        UserWithJwtDTO tokens = new UserWithJwtDTO();
        tokens.setAccessToken("access");
        tokens.setRefreshToken("refresh");
        when(auth.generateJwtTokensWithUser("u", "inst")).thenReturn(tokens);
    }

    @Test
    void thePageNamesThePersonByFirstNameOnly() {
        ApplyPageDTO page = service.view("code");
        assertThat(page.state()).isEqualTo(ApplyPageDTO.State.OPEN);
        assertThat(page.firstName()).isEqualTo("Asha");
        assertThat(page.username()).isNull();
    }

    @Test
    void aNewApplicantIsSignedIn() {
        ApplyResultDTO result = service.apply("code", List.of("p"));
        assertThat(result.accessToken()).isEqualTo("access");
        assertThat(result.username()).isNull();
    }

    @Test
    void anAccountSomebodyUsesIsNeverOpenedByTheLink() {
        person.setLastLoginTime(new Date());
        assertThat(service.apply("code", List.of("p"))).isEqualTo(new ApplyResultDTO(7, "asha", null, null));

        person.setLastLoginTime(null);
        person.setRoles(List.of("STUDENT"));
        assertThat(service.apply("code", List.of("p")).accessToken()).isNull();

        person.setRoles(null); // not known
        assertThat(service.apply("code", List.of("p")).accessToken()).isNull();

        verify(auth, never()).generateJwtTokensWithUser(any(), any());
    }

    @Test
    void theApplicationStandsWhenSigningInFails() {
        when(auth.generateJwtTokensWithUser("u", "inst")).thenThrow(new IllegalStateException("down"));
        assertThat(service.apply("code", List.of("p"))).isEqualTo(new ApplyResultDTO(7, "asha", null, null));
    }

    @Test
    void whoAppliedSignsInInsteadOfApplyingAgain() {
        when(links.hasApplied("in", "u")).thenReturn(true);
        intake.setStatus("ARCHIVED");
        ApplyPageDTO page = service.view("code");
        assertThat(page.state()).isEqualTo(ApplyPageDTO.State.APPLIED);
        assertThat(page.username()).isEqualTo("asha");
    }

    @Test
    void thePageIsClosedOutsideTheDatesAndWithoutAProcess() {
        LocalDate today = ApplicationReader.today();
        intake.setClosesOn(today);
        assertThat(service.view("code").state()).isEqualTo(ApplyPageDTO.State.OPEN);
        intake.setClosesOn(today.minusDays(1));
        assertThat(service.view("code").state()).isEqualTo(ApplyPageDTO.State.CLOSED);
        intake.setClosesOn(null);
        intake.setOpensOn(today.plusDays(1));
        assertThat(service.view("code").state()).isEqualTo(ApplyPageDTO.State.CLOSED);
        intake.setOpensOn(null);
        intake.setApplicationFlowId(null);
        assertThat(service.view("code").state()).isEqualTo(ApplyPageDTO.State.CLOSED);
    }

    @Test
    void aRemovedEnquiryHasNoPage() {
        when(links.lead("lead")).thenReturn(Optional.of(new ApplyLinks.Lead("u", "Asha Rao", false)));
        ApplyPageDTO page = service.view("code");
        assertThat(page.state()).isEqualTo(ApplyPageDTO.State.CLOSED);
        assertThat(page.firstName()).isNull();
    }
}
