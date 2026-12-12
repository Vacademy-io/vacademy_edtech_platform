package vacademy.io.admin_core_service.features.zoho_crm;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/** Which institutes may use the connector while it is being rolled out (zoho.crm.institutes). */
@Component
public class ZohoCrmAccess {

    private final String institutes;

    public ZohoCrmAccess(@Value("${zoho.crm.institutes:}") String institutes) {
        this.institutes = institutes == null ? "" : institutes;
    }

    boolean allowed(String instituteId) {
        return Arrays.stream(institutes.split(",")).map(String::trim)
                .anyMatch(s -> "*".equals(s) || (!s.isEmpty() && s.equals(instituteId)));
    }
}
