package vacademy.io.admin_core_service.features.applications.link;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.applications.service.ApplicationReader;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.intake.dto.IntakeChoicesDTO;
import vacademy.io.admin_core_service.features.intake.dto.LeadInterestDTO;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.service.IntakeService;
import vacademy.io.admin_core_service.features.intake.service.LeadInterestReader;
import vacademy.io.admin_core_service.features.learner.service.LearnerPortalAccessService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.auth.dto.learner.UserWithJwtDTO;
import vacademy.io.common.institute.entity.Institute;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * The page behind an apply link. A message can be forwarded, so the link alone never opens somebody's account:
 * it signs in only an account that nobody has ever used and that has no role anywhere, right after applying.
 * Everyone else signs in with a code sent to them.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplyPageService {

    private final ApplyLinks links;
    private final IntakeService intakes;
    private final LeadInterestReader interests;
    private final InstituteRepository institutes;
    private final AuthService authService;
    private final LearnerPortalAccessService portal;

    public ApplyPageDTO view(String code) {
        ApplyLink link = links.opened(code);
        Intake intake = intakes.get(link.getIntakeId());
        String institute = institutes.findById(link.getInstituteId()).map(Institute::getInstituteName).orElse("");
        ApplyLinks.Lead lead = links.lead(link.getResponseId()).orElse(null);
        if (lead == null || !lead.active() || !StringUtils.hasText(lead.userId())) {
            return page(ApplyPageDTO.State.CLOSED, link, institute, intake, null, IntakeChoicesDTO.NONE, List.of(), null);
        }
        if (links.hasApplied(intake.getId(), lead.userId())) {
            UserDTO user = user(lead.userId());
            return page(ApplyPageDTO.State.APPLIED, link, institute, intake, lead, IntakeChoicesDTO.NONE, List.of(),
                    user == null ? null : user.getUsername());
        }
        IntakeChoicesDTO choices = intakes.choicesOf(intake);
        if (!ApplyLinks.takesApplications(intake, ApplicationReader.today()) || choices.programmes().isEmpty()) {
            return page(ApplyPageDTO.State.CLOSED, link, institute, intake, lead, IntakeChoicesDTO.NONE, List.of(), null);
        }
        Set<String> offered = choices.programmes().stream().map(IntakeChoicesDTO.Option::id).collect(Collectors.toSet());
        LeadInterestDTO asked = interests.byLead(List.of(link.getResponseId())).get(link.getResponseId());
        List<String> chosen = asked == null ? List.of() : asked.programmes().stream().map(LeadInterestDTO.Programme::id)
                .filter(offered::contains).limit(choices.maxChoices()).toList();
        if (!StringUtils.hasText(lead.name())) lead = named(lead);
        return page(ApplyPageDTO.State.OPEN, link, institute, intake, lead, choices, chosen, null);
    }

    public ApplyResultDTO apply(String code, List<String> programmeIds) {
        ApplyLink link = links.opened(code);
        String userId = links.lead(link.getResponseId()).map(ApplyLinks.Lead::userId).orElse(null);
        // Read before applying, which gives the account its first role.
        boolean brandNew = isBrandNew(userId == null ? null : user(userId));
        ApplyLinks.Applied applied = links.apply(code, programmeIds);
        authService.addRolesToUserInternal(applied.userId(), List.of("STUDENT"), link.getInstituteId());
        if (brandNew) {
            try {
                UserWithJwtDTO signedIn = authService.generateJwtTokensWithUser(applied.userId(), link.getInstituteId());
                if (StringUtils.hasText(signedIn.getAccessToken())) {
                    return new ApplyResultDTO(applied.number(), null, signedIn.getAccessToken(), signedIn.getRefreshToken());
                }
            } catch (Exception e) {
                log.warn("apply_link.sign_in_failed userId={}: {}", applied.userId(), e.getMessage());
            }
        }
        UserDTO user = user(applied.userId());
        return new ApplyResultDTO(applied.number(), user == null ? null : user.getUsername(), null, null);
    }

    /**
     * Nobody has used this account and it opens nothing yet, so the link may sign its holder in. The root flag says
     * nothing here: nearly every account has it, learners too.
     */
    static boolean isBrandNew(UserDTO user) {
        return user != null && user.getLastLoginTime() == null && user.getRoles() != null && user.getRoles().isEmpty()
                && !SuperAdminAuthUtil.isSuperAdminUserId(user.getId());
    }

    /** Most enquiries have the name on the account only. */
    private ApplyLinks.Lead named(ApplyLinks.Lead lead) {
        UserDTO user = user(lead.userId());
        return new ApplyLinks.Lead(lead.userId(), user == null ? null : user.getFullName(), lead.active());
    }

    /** One link per intake that takes applications now and they have not applied to; the one they asked about comes first. */
    public List<ApplyLinkUrlDTO> urls(String instituteId, String userId, Predicate<Intake> mayUse) {
        String responseId = links.latestLead(instituteId, userId).orElse(null);
        if (responseId == null) return List.of();
        LeadInterestDTO asked = interests.byLead(List.of(responseId)).get(responseId);
        String askedIntake = asked == null ? null : asked.intakeId();
        return intakes.ofInstitute(instituteId).stream()
                .filter(i -> ApplyLinks.takesApplications(i, ApplicationReader.today())).filter(mayUse)
                .filter(i -> !links.hasApplied(i.getId(), userId))
                .sorted(Comparator.comparing((Intake i) -> !i.getId().equals(askedIntake)).thenComparing(Intake::getName))
                .map(i -> new ApplyLinkUrlDTO(i.getId(), i.getName(), url(instituteId, userId, responseId, i.getId()))).toList();
    }

    public String url(String instituteId, String userId, String responseId, String intakeId) {
        String base = portal.resolvePortalBaseUrl(instituteId, userId);
        return base.replaceAll("/+$", "") + "/apply/" + links.codeFor(instituteId, responseId, intakeId);
    }

    private UserDTO user(String userId) {
        return authService.getUsersFromAuthServiceByUserIds(List.of(userId)).stream().findFirst().orElse(null);
    }

    private static ApplyPageDTO page(ApplyPageDTO.State state, ApplyLink link, String institute, Intake intake, ApplyLinks.Lead lead,
                                     IntakeChoicesDTO choices, List<String> chosen, String username) {
        return new ApplyPageDTO(state, link.getInstituteId(), institute, lead == null ? null : firstName(lead.name()),
                intake.getClosesOn(), new IntakeChoicesDTO(intake.getName(), choices.maxChoices(), choices.programmes()), chosen, username);
    }

    static String firstName(String name) {
        return StringUtils.hasText(name) ? name.trim().split("\\s+")[0] : null;
    }
}
