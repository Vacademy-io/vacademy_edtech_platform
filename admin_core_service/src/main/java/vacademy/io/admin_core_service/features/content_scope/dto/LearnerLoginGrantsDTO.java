package vacademy.io.admin_core_service.features.content_scope.dto;

import java.util.List;
import java.util.Map;

/**
 * Which roles of an institute may work with learners' logins, as its admins set it in Display
 * Settings. Each list holds the words of {@code LearnerLoginGrants}; an empty one allows nothing.
 *
 * @param teacher the Teacher card, which stands for every role without a card of its own
 * @param roles   by role id, every custom role that has a saved card, also one that allows nothing
 */
public record LearnerLoginGrantsDTO(List<String> teacher, Map<String, List<String>> roles) {
}
