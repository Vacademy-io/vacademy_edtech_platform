package vacademy.io.admin_core_service.features.enroll_invite.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteSettingDTO;
import vacademy.io.admin_core_service.features.enroll_invite.enums.EnrollInviteTag;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationSettingDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Who puts ADMIN, HR_ADMIN or HR_MANAGER into an invite, for the people who use it to get: an ADMIN
 * of the institute the invite belongs to, which need not be the one the caller has selected
 * ({@link InstituteStaffCheck#isAdminIn}), or a platform super admin. Names the stored invite gives
 * already do not count, so that other staff can go on editing the rest of it.
 *
 * <p>{@code security.invite-role-names.mode} (env SECURITY_INVITE_ROLE_NAMES_MODE), read at startup:
 * {@code log} (default) lets every request go on and writes
 * {@code INVITE_ROLE_WOULD_REFUSE route=... user=... institute=... invite=... role=... mode=...} for
 * a caller outside the rule, with the names that count; {@code enforce} writes the same line and
 * answers 403 before anything is stored; {@code off} does neither. Any other value means log.
 *
 * <p>A call the server makes for itself (a registration that is approved, the default invite of a
 * course) has no caller and passes. The rule reads nothing from the database.
 */
@Slf4j
@Component
public class InviteRoleNamesGuard implements InitializingBean {

    public static final String PROPERTY = "security.invite-role-names.mode";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final InstituteStaffCheck staff;
    private final RuleMode mode;

    public InviteRoleNamesGuard(InstituteStaffCheck staff, @Value("${" + PROPERTY + ":log}") String mode) {
        this.staff = staff;
        this.mode = RuleMode.of(mode);
    }

    /** What a class that is built without Spring has: the rule is off. */
    public static InviteRoleNamesGuard off() {
        return new InviteRoleNamesGuard(null, RuleMode.OFF.toString());
    }

    @Override
    public void afterPropertiesSet() {
        log.info("ADMIN and the HR roles are put into an invite by an admin of its institute: {}={}.", PROPERTY, mode);
    }

    /**
     * Call before anything is stored.
     *
     * @param caller   the signed-in person; null for a call the server makes for itself
     * @param inviteId null for a new invite
     * @param names    the role names the invite is to give
     * @param held     those the stored invite gives already; null for a new invite
     * @throws ForbiddenException (403) in enforce mode, for a caller outside the rule
     */
    public void check(String route, CustomUserDetails caller, String instituteId, String inviteId,
                      Collection<String> names, Collection<String> held) {
        if (mode == RuleMode.OFF || caller == null) {
            return;
        }
        List<String> added = new ArrayList<>(InstituteAccessValidator.rolesGivenByAdmins(names));
        added.removeAll(InstituteAccessValidator.rolesGivenByAdmins(held));
        if (added.isEmpty() || staff.isAdminIn(caller, instituteId)) {
            return;
        }
        log.warn("INVITE_ROLE_WOULD_REFUSE route={} user={} institute={} invite={} role={} mode={}", route,
                InstituteStaffCheck.logId(caller.getUserId()), InstituteStaffCheck.logId(instituteId),
                InstituteStaffCheck.logId(inviteId), String.join(",", added), mode);
        if (mode == RuleMode.ENFORCE) {
            throw new ForbiddenException("Only an admin of the institute can give an invite the role "
                    + String.join(", ", added));
        }
    }

    /**
     * The role names in the settings of an invite: AUTH_ROLES of {@code setting.SUB_ORG_SETTING},
     * for the people who enrol through the invite of a sub-organisation, and of
     * {@code SUB_ORG_REGISTRATION_SETTING}, for the admin of an organisation that registers through
     * it. Both count for every tag, except that only a registration invite gives ADMIN by naming no
     * role. Settings that cannot be read name none, as where the invite is used.
     */
    public static List<String> rolesIn(String tag, String settingJson) {
        List<String> names = new ArrayList<>(read(settingJson, EnrollInviteSettingDTO.class)
                .map(EnrollInviteSettingDTO::getSetting)
                .map(EnrollInviteSettingDTO.Settings::getSubOrgSetting)
                .map(EnrollInviteSettingDTO.SubOrgSetting::getAuthRoles)
                .orElse(List.of()));
        List<String> registration = read(settingJson, SubOrgRegistrationSettingDTO.class)
                .map(SubOrgRegistrationSettingDTO::getRegistrationSetting)
                .map(SubOrgRegistrationSettingDTO.RegistrationSetting::getAuthRoles)
                .orElse(List.of());
        names.addAll(registration);
        if (registration.isEmpty() && EnrollInviteTag.SUB_ORG_REGISTRATION.name().equals(tag)) {
            names.add("ADMIN"); // SubOrgRegistrationService's default
        }
        return names;
    }

    private static <T> Optional<T> read(String settingJson, Class<T> type) {
        if (!StringUtils.hasText(settingJson)) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(JSON.readValue(settingJson, type));
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
