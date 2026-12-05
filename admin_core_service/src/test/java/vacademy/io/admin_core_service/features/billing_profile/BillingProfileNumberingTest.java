package vacademy.io.admin_core_service.features.billing_profile;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.billing_profile.dto.BillingProfileSnapshot;
import vacademy.io.admin_core_service.features.billing_profile.service.BillingProfileNumbering;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceNumberAllocation;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceNumberConfig;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceNumberContext;
import vacademy.io.admin_core_service.features.invoice.enums.InvoiceSeqScope;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceNumberService;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A billing profile's own number series, and that the institute's series is left exactly alone. */
class BillingProfileNumberingTest {

    private static final String INSTITUTE = "inst-1";
    private static final LocalDate DAY = LocalDate.of(2026, 11, 30);

    /** A stand-in for the invoice table: the rows are the counter, as in production. */
    private final Map<String, Long> highestByScope = new HashMap<>();
    private final Set<String> numbers = new HashSet<>();
    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final InvoiceNumberService service = new InvoiceNumberService();

    BillingProfileNumberingTest() {
        ReflectionTestUtils.setField(service, "invoiceRepository", invoices);
        when(invoices.highestSeqNo(anyString(), anyString()))
                .thenAnswer(call -> highestByScope.getOrDefault(call.getArgument(1, String.class), 0L));
        when(invoices.existsByInstituteIdAndInvoiceNumber(anyString(), anyString()))
                .thenAnswer(call -> numbers.contains(call.getArgument(1, String.class)));
    }

    private void issue(InvoiceNumberAllocation allocation) {
        assertTrue(numbers.add(allocation.number()), "duplicate number " + allocation.number());
        highestByScope.merge(allocation.scopeKey(), allocation.seqNo(), Math::max);
    }

    private static InvoiceNumberConfig instituteConfig() {
        return InvoiceNumberConfig.builder().format("INV/{{seq}}").seqPadding(4)
                .seqScope(InvoiceSeqScope.NEVER).instituteCode("").fyStartMonth(4).sanitizeTokens(true).build();
    }

    private static InvoiceNumberContext context() {
        return InvoiceNumberContext.builder().instituteId(INSTITUTE).date(DAY).docType("INV").build();
    }

    private static BillingProfileSnapshot profile(String id, String prefix, String key, long startFrom) {
        return BillingProfileSnapshot.builder().profileId(id).numberPrefix(prefix).seriesKey(key)
                .numberStartFrom(startFrom).build();
    }

    private InvoiceNumberAllocation next(BillingProfileSnapshot profile) {
        InvoiceNumberContext context = context();
        InvoiceNumberAllocation allocation = service.generate(
                BillingProfileNumbering.apply(profile, instituteConfig(), context), context);
        issue(allocation);
        return allocation;
    }

    @Test
    void withNoProfileNothingIsTouched() {
        InvoiceNumberConfig config = instituteConfig();
        InvoiceNumberContext context = context();
        assertSame(config, BillingProfileNumbering.apply(null, config, context));
        assertNull(context.getSeqNamespace());
        assertNull(context.getBillingProfileId());
        assertFalse(BillingProfileNumbering.isProfileSeries(context));

        // a profile that only carries an identity shares the institute's series
        BillingProfileSnapshot identityOnly = profile("p0", null, "k0", 0);
        assertSame(config, BillingProfileNumbering.apply(identityOnly, config, context));
        assertNull(context.getSeqNamespace());
        assertNull(context.getBillingProfileId());
    }

    @Test
    void eachProfileCountsInItsOwnSeriesAndTheInstitutesIsUnaffected() {
        BillingProfileSnapshot pune = profile("p1", "PUNE/", "aaaa1111", 0);
        BillingProfileSnapshot goa = profile("p2", "GOA/", "bbbb2222", 500);

        assertEquals("INV/0001", next(null).number());
        assertEquals("PUNE/INV/0001", next(pune).number());
        assertEquals("PUNE/INV/0002", next(pune).number());
        assertEquals("GOA/INV/0500", next(goa).number(), "the profile's own start number");
        assertEquals("INV/0002", next(null).number());
        assertEquals("GOA/INV/0501", next(goa).number());
        InvoiceNumberAllocation third = next(pune);
        assertEquals("PUNE/INV/0003", third.number());
        assertEquals(3L, third.seqNo());
        assertEquals("BPaaaa1111:ALL", third.scopeKey());
        assertTrue(third.scopeKey().length() <= 32, "fits invoice.seq_scope_key");
    }

    @Test
    void aProvisionalDocumentOfAProfileHasItsOwnCounterToo() {
        BillingProfileSnapshot pune = profile("p1", "PUNE/", "aaaa1111", 0);
        InvoiceNumberContext context = context();
        context.setSeqNamespace("PRO");
        InvoiceNumberConfig config = BillingProfileNumbering.apply(pune, instituteConfig().withFormat("PRO-INV/{{seq}}"), context);
        InvoiceNumberAllocation allocation = service.generate(config, context);
        assertEquals("PUNE/PRO-INV/0001", allocation.number());
        assertEquals("PRO.BPaaaa1111:ALL", allocation.scopeKey());
        // the longest window key still fits the column
        assertTrue(("PRO.BPaaaa1111:" + InvoiceSeqScope.DAILY.scopeKey(DAY)).length() <= 32);
    }

    @Test
    void afterALostInsertAProfileSeriesTakesTheVeryNextNumber() {
        BillingProfileSnapshot pune = profile("p1", "PUNE/", "aaaa1111", 0);
        next(pune); // 0001
        // Two issuers both computed 0002; the other one committed it first.
        InvoiceNumberContext mine = context();
        InvoiceNumberConfig config = BillingProfileNumbering.apply(pune, instituteConfig(), mine);
        assertEquals("PUNE/INV/0002", service.generate(config, mine).number());
        next(pune); // the other issuer's 0002 is now a row

        InvoiceNumberContext retry = context();
        InvoiceNumberAllocation again = service.nextAfterCollision(
                BillingProfileNumbering.apply(pune, instituteConfig(), retry), retry, 1);
        assertEquals("PUNE/INV/0003", again.number(), "no number is skipped");

        // The institute's own series keeps its existing retry rule: start + attempt.
        next(null); // INV/0001
        next(null); // INV/0002
        InvoiceNumberContext plain = context();
        assertEquals("INV/0004", service.nextAfterCollision(instituteConfig(), plain, 1).number());
    }

    @Test
    void anUnusableInstituteFormatStillKeepsTheProfilesPrefix() {
        BillingProfileSnapshot pune = profile("p1", "PUNE/", "aaaa1111", 0);
        InvoiceNumberContext context = context();
        InvoiceNumberConfig broken = instituteConfig().withFormat("INV/{{no_such_token}}");
        InvoiceNumberConfig applied = BillingProfileNumbering.apply(pune, broken, context);
        assertTrue(applied.getFormat().startsWith("PUNE/"));
        assertTrue(service.generate(applied, context).number().startsWith("PUNE/INV-"));
    }
}
