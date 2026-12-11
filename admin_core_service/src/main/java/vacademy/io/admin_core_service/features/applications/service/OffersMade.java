package vacademy.io.admin_core_service.features.applications.service;

import java.util.List;

/** Places offered, to be told to the families once committed. */
public record OffersMade(String instituteId, List<String> choiceIds) {
}
