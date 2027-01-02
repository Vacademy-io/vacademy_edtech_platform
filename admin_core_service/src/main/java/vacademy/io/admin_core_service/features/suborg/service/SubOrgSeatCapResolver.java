package vacademy.io.admin_core_service.features.suborg.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.common.enums.StatusEnum;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteSettingDTO;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentPlan;
import vacademy.io.common.institute.entity.Institute;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The single answer to "how many learner seats does this sub-org have?".
 *
 * <ol>
 *   <li>{@code SUB_ORG_SETTING.MEMBER_COUNT} on the org-level invite: the value the admin set
 *       for THIS sub-org.</li>
 *   <li>{@code SUB_ORG_SEAT_LIMIT.member_count} in the sub-org's own institute setting: for
 *       sub-orgs with no org-level invite to hold the value (practices that were imported, not
 *       created from the Sub-Orgs page).</li>
 *   <li>The admin's {@code PaymentPlan.memberCount}: for sub-orgs that never stored a setting
 *       (a dedicated plan is the only place they keep their cap).</li>
 * </ol>
 *
 * The setting has to win because a sub-org created on a picked institute option shares that
 * option's plan with the whole institute, so the plan's member_count says nothing about this
 * sub-org. Reading the plan first capped such a sub-org at the institute plan's value.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SubOrgSeatCapResolver {

    /** Institute-setting key on the sub-org's own institute row. Data: {"member_count": n}. */
    public static final String SEAT_LIMIT_SETTING_KEY = "SUB_ORG_SEAT_LIMIT";
    public static final String SEAT_LIMIT_MEMBER_COUNT = "member_count";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final EnrollInviteRepository enrollInviteRepository;
    private final InstituteRepository instituteRepository;

    /** @return the seat cap, or {@code null} when none is configured (unlimited). */
    public Integer resolve(String subOrgId, String parentInstituteId, PaymentPlan adminPlan) {
        if (!StringUtils.hasText(subOrgId)) {
            return planMemberCount(adminPlan);
        }
        List<EnrollInvite> invites = StringUtils.hasText(parentInstituteId)
                ? enrollInviteRepository.findBySubOrgIdAndInstituteId(subOrgId, parentInstituteId,
                        List.of(StatusEnum.ACTIVE.name(), StatusEnum.INACTIVE.name(), StatusEnum.DELETED.name()))
                : List.of();
        Integer fromInvite = readMemberCountSetting(invites);
        if (fromInvite != null) {
            return fromInvite;
        }
        Integer fromInstitute = readInstituteSeatLimit(instituteRepository.findById(subOrgId).orElse(null));
        return fromInstitute != null ? fromInstitute : planMemberCount(adminPlan);
    }

    /** For callers that already loaded the sub-org's invites and institute row. */
    public Integer resolve(List<EnrollInvite> invites, Institute subOrgInstitute, PaymentPlan adminPlan) {
        Integer fromInvite = readMemberCountSetting(invites);
        if (fromInvite != null) {
            return fromInvite;
        }
        Integer fromInstitute = readInstituteSeatLimit(subOrgInstitute);
        return fromInstitute != null ? fromInstitute : planMemberCount(adminPlan);
    }

    /** {@code setting.SUB_ORG_SEAT_LIMIT.data.member_count} of the sub-org's institute row, or null. */
    public Integer readInstituteSeatLimit(Institute subOrgInstitute) {
        if (subOrgInstitute == null || !StringUtils.hasText(subOrgInstitute.getSetting())) {
            return null;
        }
        try {
            JsonNode count = OBJECT_MAPPER.readTree(subOrgInstitute.getSetting())
                    .path("setting").path(SEAT_LIMIT_SETTING_KEY).path("data").path(SEAT_LIMIT_MEMBER_COUNT);
            return count.canConvertToInt() && count.asInt() > 0 ? count.asInt() : null;
        } catch (Exception e) {
            log.debug("Could not read {} for sub-org {}: {}", SEAT_LIMIT_SETTING_KEY,
                    subOrgInstitute.getId(), e.getMessage());
            return null;
        }
    }

    private Integer planMemberCount(PaymentPlan plan) {
        return plan != null ? plan.getMemberCount() : null;
    }

    /** ACTIVE invites first, oldest first: the same invite configuration updates write to. */
    private Integer readMemberCountSetting(List<EnrollInvite> invites) {
        if (invites == null) {
            return null;
        }
        return invites.stream()
                .filter(invite -> StringUtils.hasText(invite.getSettingJson()))
                .sorted(Comparator
                        .comparing((EnrollInvite invite) -> !StatusEnum.ACTIVE.name().equalsIgnoreCase(invite.getStatus()))
                        .thenComparing(EnrollInvite::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(this::parseMemberCount)
                .flatMap(Optional::stream)
                .findFirst()
                .orElse(null);
    }

    private Optional<Integer> parseMemberCount(EnrollInvite invite) {
        try {
            return Optional.ofNullable(OBJECT_MAPPER.readValue(invite.getSettingJson(), EnrollInviteSettingDTO.class))
                    .map(EnrollInviteSettingDTO::getSetting)
                    .map(EnrollInviteSettingDTO.Settings::getSubOrgSetting)
                    .map(EnrollInviteSettingDTO.SubOrgSetting::getMemberCount);
        } catch (Exception e) {
            log.debug("Could not read MEMBER_COUNT from settingJson for invite {}: {}", invite.getId(), e.getMessage());
            return Optional.empty();
        }
    }
}
