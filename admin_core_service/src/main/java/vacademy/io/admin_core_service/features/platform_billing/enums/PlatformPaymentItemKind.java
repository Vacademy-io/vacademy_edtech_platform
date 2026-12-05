package vacademy.io.admin_core_service.features.platform_billing.enums;

/**
 * {@code platform_payment_item.item_kind} (V590). Existing rows are all CREDIT_PACK.
 */
public enum PlatformPaymentItemKind {
    CREDIT_PACK,
    AI_SUBSCRIPTION,
    /** Pages bought on a product workspace (Evalezy top-up): credits, no catalogue pack (V792). */
    PRODUCT_PAGES,
    /** A product workspace's one-time setup and support charge: no credits (V792). */
    SETUP_FEE;

    /** Null or unknown values are treated as CREDIT_PACK, the column default. */
    public static PlatformPaymentItemKind parse(String raw) {
        if (raw != null) {
            for (PlatformPaymentItemKind k : values()) {
                if (k.name().equalsIgnoreCase(raw.trim())) {
                    return k;
                }
            }
        }
        return CREDIT_PACK;
    }
}
