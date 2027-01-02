package vacademy.io.admin_core_service.features.commerce.document.service;

import vacademy.io.admin_core_service.features.commerce.document.entity.CommerceDocumentSeries;
import vacademy.io.admin_core_service.features.commerce.document.enums.SeriesKind;
import vacademy.io.admin_core_service.features.commerce.document.enums.SeriesStatus;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Which series the first document of a financial year opens for that year (the carry-over). One rule for the
 * number service, the readiness screen and the scope check, so the three always agree.
 *
 * <p>A source is an ACTIVE SYSTEM series of the latest earlier year that has no row with its prefix in the
 * wanted year, and whose scope (seller GSTIN, location, register, channel) no ACTIVE SYSTEM series of the wanted
 * year holds yet. A series made for the new year (for example a new prefix set up in March) therefore takes over
 * from last year's series of the same scope instead of being shadowed by it.
 */
final class SeriesCarryOver {

    private static final String ACTIVE = SeriesStatus.ACTIVE.name();
    private static final String SYSTEM = SeriesKind.SYSTEM.name();

    private SeriesCarryOver() {
    }

    /**
     * The series the first document of {@code year} carries over, in prefix order.
     *
     * @param ofType every series of one document type of the institute, any year or status
     */
    static List<CommerceDocumentSeries> sources(List<CommerceDocumentSeries> ofType, String year) {
        Integer wanted = startYear(year);
        if (wanted == null || ofType == null) {
            return List.of();
        }
        Set<String> prefixesOfYear = new HashSet<>();
        List<CommerceDocumentSeries> heldInYear = new ArrayList<>();
        Integer latest = null;
        for (CommerceDocumentSeries s : ofType) {
            if (Objects.equals(year, s.getFinancialYear())) {
                prefixesOfYear.add(s.getPrefix());
                if (activeSystem(s)) {
                    heldInYear.add(s);
                }
            }
            Integer y = startYear(s.getFinancialYear());
            if (activeSystem(s) && y != null && y < wanted && (latest == null || y > latest)) {
                latest = y;
            }
        }
        if (latest == null) {
            return List.of();
        }
        List<CommerceDocumentSeries> out = new ArrayList<>();
        for (CommerceDocumentSeries s : ofType) {
            if (activeSystem(s) && latest.equals(startYear(s.getFinancialYear()))
                    && !prefixesOfYear.contains(s.getPrefix())
                    && heldInYear.stream().noneMatch(h -> sameScopeAnyYear(h, s))) {
                out.add(s);
            }
        }
        out.sort(Comparator.comparing(CommerceDocumentSeries::getPrefix));
        return out;
    }

    /** Same type, seller GSTIN, location, register and channel; the year is not compared. */
    static boolean sameScopeAnyYear(CommerceDocumentSeries a, CommerceDocumentSeries b) {
        return Objects.equals(a.getDocumentType(), b.getDocumentType())
                && Objects.equals(a.getSellerGstin(), b.getSellerGstin())
                && Objects.equals(a.getLocationId(), b.getLocationId())
                && Objects.equals(a.getRegisterId(), b.getRegisterId())
                && Objects.equals(a.getChannel(), b.getChannel());
    }

    private static boolean activeSystem(CommerceDocumentSeries s) {
        return ACTIVE.equals(s.getStatus()) && SYSTEM.equals(s.getKind());
    }

    private static Integer startYear(String year) {
        if (year == null) {
            return null;
        }
        try {
            return FinancialYear.startYear(year);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
