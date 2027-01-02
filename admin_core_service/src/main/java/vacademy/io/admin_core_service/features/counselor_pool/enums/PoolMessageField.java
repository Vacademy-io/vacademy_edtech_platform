package vacademy.io.admin_core_service.features.counselor_pool.enums;

import java.util.Arrays;
import java.util.Optional;

/** What a placeholder of a pool's WhatsApp template can be filled with. */
public enum PoolMessageField {
    COUNSELLOR_NAME("counsellor_name"),
    LEAD_NAME("lead_name"),
    LEAD_PHONE("lead_phone"),
    LEAD_EMAIL("lead_email"),
    CAMPAIGN_NAME("campaign_name"),
    POOL_NAME("pool_name");

    private final String key;

    PoolMessageField(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    public static Optional<PoolMessageField> fromKey(String key) {
        return Arrays.stream(values()).filter(f -> f.key.equals(key)).findFirst();
    }
}
