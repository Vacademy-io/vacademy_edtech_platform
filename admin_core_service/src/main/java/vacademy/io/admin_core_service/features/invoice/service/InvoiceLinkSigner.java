package vacademy.io.admin_core_service.features.invoice.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.VacademyException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The reference on a payment link: {@code <invoice id>-<expiry>-<signature>}. The payment page opens
 * without a login, so the invoice id alone must not open it. The reference takes the id's place in
 * the address, so every page that puts "the invoice id" there works unchanged.
 *
 * <p>Links made before this existed carry the id only. {@code invoice.links.bare-created-before}
 * (a UTC date-time) keeps them working for invoices created before it that still wait for payment,
 * until {@code invoice.links.bare-until}. Blank = ids are accepted as before and only noted in the log.
 */
@Slf4j
@Component
public class InvoiceLinkSigner {

    /** A link inside the signed-in app is used at once; one that is sent may wait in an inbox. */
    private static final Duration IN_APP = Duration.ofDays(7);
    private static final Duration SENT = Duration.ofDays(60);
    private static final Duration AFTER_DUE_DATE = Duration.ofDays(30);
    private static final Duration LONGEST = Duration.ofDays(400);

    private static final String UUID_PATTERN = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    private static final Pattern BARE = Pattern.compile(UUID_PATTERN);
    private static final Pattern SIGNED = Pattern.compile("(" + UUID_PATTERN + ")-([0-9a-z]{1,10})-([0-9a-f]{32})");

    private final InvoiceRepository invoices;
    private final byte[] key;
    private final Instant bareCreatedBefore;
    private final Instant bareUntil;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public InvoiceLinkSigner(InvoiceRepository invoices,
                             @Value("${invoice.links.key:}") String key,
                             @Value("${invoice.links.bare-created-before:}") String bareCreatedBefore,
                             @Value("${invoice.links.bare-until:}") String bareUntil) {
        this(invoices, key, bareCreatedBefore, bareUntil, Clock.systemUTC());
    }

    InvoiceLinkSigner(InvoiceRepository invoices, String key, String bareCreatedBefore, String bareUntil, Clock clock) {
        this.invoices = invoices;
        // Without a key of its own it uses one derived from the platform's signing key.
        this.key = StringUtils.hasText(key) ? key.trim().getBytes(StandardCharsets.UTF_8)
                : hmac(JwtService.signingKey().getEncoded(), "invoice-link-key");
        this.bareCreatedBefore = instant(bareCreatedBefore);
        this.bareUntil = instant(bareUntil);
        this.clock = clock;
    }

    /** For a page the person opens now from their own account. */
    public String forApp(String invoiceId) {
        return invoiceId == null ? null : sign(invoiceId, clock.instant().plus(IN_APP));
    }

    /** For a link that is sent or copied: 60 days, or 30 days past the due date when that is later. */
    public String forSending(Invoice invoice) {
        Instant now = clock.instant();
        Instant end = now.plus(SENT);
        if (invoice.getDueDate() != null) {
            Instant afterDue = invoice.getDueDate().toInstant(ZoneOffset.UTC).plus(AFTER_DUE_DATE);
            end = afterDue.isAfter(end) ? afterDue : end;
        }
        Instant longest = now.plus(LONGEST);
        return sign(invoice.getId(), end.isAfter(longest) ? longest : end);
    }

    /** The invoice id a payment link stands for; refuses one that is not ours, changed or expired. */
    public String open(String reference) {
        String ref = reference == null ? "" : reference.trim();
        Matcher signed = SIGNED.matcher(ref);
        if (signed.matches()) {
            String id = signed.group(1);
            if (!MessageDigest.isEqual(signature(id, signed.group(2)).getBytes(StandardCharsets.US_ASCII),
                    signed.group(3).getBytes(StandardCharsets.US_ASCII))) {
                throw notFound();
            }
            if (clock.instant().getEpochSecond() > Long.parseLong(signed.group(2), 36)) {
                throw expired();
            }
            return id;
        }
        if (!BARE.matcher(ref).matches()) {
            throw notFound();
        }
        if (bareCreatedBefore == null) {
            log.info("INVOICE_LINK_ID_ONLY accepted");
            return ref;
        }
        Invoice invoice = invoices.findById(ref).orElseThrow(InvoiceLinkSigner::notFound);
        LocalDateTime created = invoice.getCreatedAt();
        // An unpaid invoice from before: its link may be in someone's inbox. Anything else never had one.
        if (created == null || !created.toInstant(ZoneOffset.UTC).isBefore(bareCreatedBefore)
                || !"PENDING_PAYMENT".equalsIgnoreCase(invoice.getStatus())) {
            log.info("INVOICE_LINK_ID_ONLY refused");
            throw notFound();
        }
        if (bareUntil != null && clock.instant().isAfter(bareUntil)) {
            throw expired();
        }
        log.info("INVOICE_LINK_ID_ONLY older link");
        return ref;
    }

    private String sign(String invoiceId, Instant end) {
        String expiry = Long.toString(end.getEpochSecond(), 36);
        return invoiceId + "-" + expiry + "-" + signature(invoiceId, expiry);
    }

    private String signature(String invoiceId, String expiry) {
        return HexFormat.of().formatHex(hmac(key, "invoice-link:" + invoiceId + ":" + expiry), 0, 16);
    }

    private static byte[] hmac(byte[] key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("Could not sign a payment link", e);
        }
    }

    private static Instant instant(String value) {
        return StringUtils.hasText(value) ? LocalDateTime.parse(value.trim()).toInstant(ZoneOffset.UTC) : null;
    }

    private static VacademyException notFound() {
        return new VacademyException(HttpStatus.NOT_FOUND, "Invoice not found");
    }

    private static VacademyException expired() {
        return new VacademyException(HttpStatus.GONE, "This payment link has expired. Please ask for a new one.");
    }
}
