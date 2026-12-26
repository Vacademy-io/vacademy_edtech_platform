package vacademy.io.admin_core_service.features.inbox_lead.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** @param detail also the next follow-up and the last note (one open chat, not a whole page) */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record InboxLeadByPhonesRequest(String instituteId, List<String> phones, boolean detail) {
}
