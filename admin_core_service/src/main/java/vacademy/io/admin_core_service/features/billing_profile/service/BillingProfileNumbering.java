package vacademy.io.admin_core_service.features.billing_profile.service;

import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.billing_profile.dto.BillingProfileSnapshot;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceNumberConfig;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceNumberContext;
import vacademy.io.admin_core_service.features.invoice.util.InvoiceNumberFormatter;

/**
 * Points a number allocation at a billing profile's own series. One place, so allocation,
 * preview and the retry after a lost insert all count in the same series.
 */
public final class BillingProfileNumbering {

    /** Start of the counter namespace of a profile series; no date-based scope key begins with it. */
    public static final String NAMESPACE_PREFIX = "BP";

    private BillingProfileNumbering() {
    }

    /** The counter namespace of a profile, e.g. {@code BPk3x9a2bq}. */
    public static String namespaceOf(BillingProfileSnapshot profile) {
        return NAMESPACE_PREFIX + profile.getSeriesKey();
    }

    /** True when the context counts in a billing profile's series. */
    public static boolean isProfileSeries(InvoiceNumberContext context) {
        return context != null && StringUtils.hasText(context.getBillingProfileId());
    }

    /**
     * The config to allocate with, after the caller has made its own adjustments (document type
     * prefix, namespace of a provisional document). With no profile, or a profile that shares
     * the institute's series, {@code config} is returned untouched and the context is not
     * changed: the allocation is exactly the institute's own.
     *
     * <p>For a profile with its own series: the number is the profile's prefix followed by the
     * institute's format, counted in the profile's namespace (kept apart from a provisional
     * document's namespace by joining the two), from the profile's own start number. Series
     * chosen by a learner field do not apply inside a profile's series.
     */
    public static InvoiceNumberConfig apply(BillingProfileSnapshot profile, InvoiceNumberConfig config,
                                            InvoiceNumberContext context) {
        if (profile == null || !profile.hasOwnSeries() || context == null) {
            return config;
        }
        InvoiceNumberConfig base = config != null ? config : InvoiceNumberConfig.legacyDefault();
        String prefix = profile.getNumberPrefix().trim();
        String format = prefix + base.getFormat();
        if (!InvoiceNumberFormatter.validate(format, base.getSeqPadding()).isValid()) {
            // The institute's format is unusable, or too long once prefixed. Keep the prefix:
            // without it this series' numbers would look like the institute's own.
            format = prefix + InvoiceNumberConfig.LEGACY_FORMAT;
        }
        InvoiceNumberConfig own = base.withFormat(format);
        own.setStartFrom(Math.max(0, profile.getNumberStartFrom()));

        String namespace = namespaceOf(profile);
        String existing = context.getSeqNamespace();
        if (!StringUtils.hasText(existing)) {
            context.setSeqNamespace(namespace);
        } else if (!existing.contains(namespace)) {
            context.setSeqNamespace(existing + "." + namespace);
        }
        context.setBillingProfileId(profile.getProfileId());
        return own;
    }
}
