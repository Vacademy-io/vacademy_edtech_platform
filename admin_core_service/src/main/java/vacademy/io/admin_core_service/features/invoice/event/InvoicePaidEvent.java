package vacademy.io.admin_core_service.features.invoice.event;

/** A raised invoice was paid, online or recorded by staff. Listen AFTER_COMMIT. */
public record InvoicePaidEvent(String invoiceId, String instituteId) {
}
