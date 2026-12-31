package vacademy.io.admin_core_service.features.content_scope.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.content_scope.dto.LearnerLoginGrantsDTO;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The roles an institute lets work with learners' logins. An admin always may, so only the Teacher
 * card and the cards of custom roles are read. A switch allows only when it is saved as {@code true}:
 * an absent one, any other value and an unreadable card allow nothing.
 * <ul>
 *   <li>{@code learnerManagement.viewLearnerLogins}: {@link #VIEW}, seeing a username and password;</li>
 *   <li>{@code learnerManagement.allowEditCredentials}: {@link #EDIT}, setting them;</li>
 *   <li>{@code learnerManagement.openLearnerPortal}: {@link #PORTAL}, opening the learner's portal.</li>
 * </ul>
 * {@code allowViewPassword} and {@code allowPortalAccess} are not read: they are saved as {@code true}
 * in most cards because that was the default, not because an admin chose it.
 */
@Service
@RequiredArgsConstructor
public class LearnerLoginGrants {

    public static final String VIEW = "view";
    public static final String EDIT = "edit";
    public static final String PORTAL = "portal";

    private static final String TEACHER_SETTINGS_KEY = "TEACHER_DISPLAY_SETTINGS";
    private static final String ROLE_SETTINGS_KEY = "ROLE_DISPLAY_SETTINGS";
    private static final Map<String, String> SWITCHES = switches();

    private final InstituteSettingService settingService;

    private static Map<String, String> switches() {
        Map<String, String> words = new LinkedHashMap<>();
        words.put("viewLearnerLogins", VIEW);
        words.put("allowEditCredentials", EDIT);
        words.put("openLearnerPortal", PORTAL);
        return words;
    }

    public LearnerLoginGrantsDTO of(String instituteId) {
        Map<String, List<String>> roles = new LinkedHashMap<>();
        if (settingService.getSettingByInstituteIdAndKey(instituteId, ROLE_SETTINGS_KEY) instanceof Map<?, ?> cards) {
            cards.forEach((roleId, card) -> {
                if (roleId != null && card instanceof Map<?, ?>) {
                    roles.put(roleId.toString(), allowedBy(card));
                }
            });
        }
        return new LearnerLoginGrantsDTO(
                allowedBy(settingService.getSettingByInstituteIdAndKey(instituteId, TEACHER_SETTINGS_KEY)), roles);
    }

    /**
     * Whether one of these staff roles was allowed {@code right} in the institute. A role with a card
     * of its own follows that card, every other one the Teacher card.
     */
    public boolean allows(String instituteId, Collection<String> roleIds, String right) {
        if (roleIds.isEmpty()) {
            return false;
        }
        LearnerLoginGrantsDTO saved = of(instituteId);
        return roleIds.stream().anyMatch(id -> {
            List<String> own = saved.roles().get(id);
            return (own == null ? saved.teacher() : own).contains(right);
        });
    }

    private static List<String> allowedBy(Object card) {
        List<String> allowed = new ArrayList<>();
        if (card instanceof Map<?, ?> sections && sections.get("learnerManagement") instanceof Map<?, ?> switches) {
            SWITCHES.forEach((name, word) -> {
                if (Boolean.TRUE.equals(switches.get(name))) {
                    allowed.add(word);
                }
            });
        }
        return allowed;
    }
}
