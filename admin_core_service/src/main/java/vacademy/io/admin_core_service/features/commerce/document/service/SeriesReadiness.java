package vacademy.io.admin_core_service.features.commerce.document.service;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import vacademy.io.admin_core_service.features.commerce.document.entity.CommerceDocumentSeries;
import vacademy.io.admin_core_service.features.commerce.document.enums.DocumentChannel;
import vacademy.io.admin_core_service.features.commerce.document.enums.DocumentType;
import vacademy.io.admin_core_service.features.commerce.document.enums.SeriesKind;
import vacademy.io.admin_core_service.features.commerce.document.enums.SeriesStatus;
import vacademy.io.admin_core_service.features.commerce.tax.enums.TaxMode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * "What is missing before you can bill": for every kind of sale the shop can make, the series
 * the number service would use, or MISSING. Pure: the caller loads the series, locations and
 * registers. The choice is {@link SeriesPicker#pick} over the same candidates as
 * {@link CommerceDocumentNumberService}, including the series of the latest earlier year that
 * the first document of a new year carries over (numbered from 1).
 *
 * <p>Cases: with the orders module, channel ONLINE and ADMIN at each online location (no online
 * location: one case without a location); with the counter module, channel POS at each ACTIVE
 * register. Each for the sale document of the tax mode and for the credit note (a credit note
 * carries the invoice's location and channel and no register).
 */
public final class SeriesReadiness {

    public static final String READY = "READY";
    public static final String MISSING = "MISSING";
    private static final String ACTIVE = "ACTIVE";

    private SeriesReadiness() {
    }

    /** A stock location as readiness needs it. */
    public record LocationFact(String id, String name, String gstin, boolean sellsOnline, boolean posEnabled,
                               boolean active) {
    }

    /** A POS register as readiness needs it. */
    public record RegisterFact(String id, String code, String name, String locationId, boolean active) {
    }

    /**
     * @param series         every series of the institute of the sale type and of CREDIT_NOTE, any year
     *                       or status
     * @param usedPagesByBook bill-book id → numbers already entered from it
     */
    public record Input(String financialYear, TaxMode taxMode, boolean taxConfigured, String instituteGstin,
                        boolean ordersOn, boolean posOn, List<CommerceDocumentSeries> series,
                        List<LocationFact> locations, List<RegisterFact> registers,
                        Map<String, Long> usedPagesByBook) {
    }

    /** One kind of sale and the series it would be numbered from. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Case(String documentType, String channel, String locationId, String locationName,
                       String registerId, String registerName, String sellerGstin, String status,
                       String seriesId, String prefix, String nextNumber, boolean carriedOver) {
    }

    /** The paper bill books of one counter location for the year. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record BillBooks(String locationId, String locationName, int activeBooks, long pagesLeft) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Result(String financialYear, String taxMode, boolean taxConfigured, String saleDocumentType,
                         boolean ordersOn, boolean posOn, int onlineLocations, int activeRegisters,
                         List<Case> cases, int missing, List<BillBooks> billBooks) {
    }

    /** The sale document of a tax mode (as the invoice service issues it). */
    public static DocumentType saleType(TaxMode mode) {
        return CommerceInvoiceService.documentTypeFor(mode == null ? TaxMode.UNREGISTERED : mode);
    }

    public static Result evaluate(Input in) {
        DocumentType saleType = saleType(in.taxMode());
        List<CommerceDocumentSeries> series = in.series() == null ? List.of() : in.series();
        List<LocationFact> locations = in.locations() == null ? List.of() : in.locations();
        List<RegisterFact> registers = in.registers() == null ? List.of() : in.registers();

        List<LocationFact> online = locations.stream().filter(l -> l.sellsOnline() && l.active()).toList();
        List<RegisterFact> activeRegisters = registers.stream().filter(RegisterFact::active)
                .sorted(Comparator.comparing((RegisterFact r) -> r.code() == null ? "" : r.code())).toList();

        List<Case> cases = new ArrayList<>();
        for (DocumentType type : List.of(saleType, DocumentType.CREDIT_NOTE)) {
            Candidates candidates = candidates(series, type, in.financialYear());
            if (in.ordersOn()) {
                List<LocationFact> places = online.isEmpty() ? Collections.singletonList(null) : online;
                for (LocationFact place : places) {
                    for (DocumentChannel channel : List.of(DocumentChannel.ONLINE, DocumentChannel.ADMIN)) {
                        cases.add(decide(candidates, type, channel, place, null, in.instituteGstin()));
                    }
                }
            }
            if (in.posOn()) {
                if (type == DocumentType.CREDIT_NOTE) {
                    Set<String> seen = new LinkedHashSet<>();
                    for (RegisterFact register : activeRegisters) {
                        if (seen.add(register.locationId())) {
                            cases.add(decide(candidates, type, DocumentChannel.POS,
                                    location(locations, register.locationId()), null, in.instituteGstin()));
                        }
                    }
                } else {
                    for (RegisterFact register : activeRegisters) {
                        cases.add(decide(candidates, type, DocumentChannel.POS,
                                location(locations, register.locationId()), register, in.instituteGstin()));
                    }
                }
            }
        }

        List<BillBooks> books = new ArrayList<>();
        if (in.posOn()) {
            for (LocationFact place : locations) {
                if (!place.posEnabled() || !place.active()) {
                    continue;
                }
                int count = 0;
                long left = 0;
                for (CommerceDocumentSeries s : series) {
                    if (SeriesKind.MANUAL_BOOK.name().equals(s.getKind())
                            && SeriesStatus.ACTIVE.name().equals(s.getStatus())
                            && saleType.name().equals(s.getDocumentType())
                            && Objects.equals(in.financialYear(), s.getFinancialYear())
                            && place.id().equals(s.getLocationId())
                            && s.getBookFrom() != null && s.getBookTo() != null) {
                        count++;
                        long used = in.usedPagesByBook() == null ? 0L
                                : in.usedPagesByBook().getOrDefault(s.getId(), 0L);
                        left += Math.max(0L, s.getBookTo() - s.getBookFrom() + 1 - used);
                    }
                }
                books.add(new BillBooks(place.id(), place.name(), count, left));
            }
        }

        int missing = (int) cases.stream().filter(c -> MISSING.equals(c.status())).count();
        return new Result(in.financialYear(), (in.taxMode() == null ? TaxMode.UNREGISTERED : in.taxMode()).name(),
                in.taxConfigured(), saleType.name(), in.ordersOn(), in.posOn(), online.size(),
                activeRegisters.size(), cases, missing, books);
    }

    /** The year's ACTIVE series plus the ones the first document of the year would carry over. */
    private record Candidates(List<CommerceDocumentSeries> all, Set<CommerceDocumentSeries> carried) {
    }

    private static Candidates candidates(List<CommerceDocumentSeries> series, DocumentType type, String year) {
        List<CommerceDocumentSeries> ofType = series.stream().filter(s -> type.name().equals(s.getDocumentType()))
                .toList();
        List<CommerceDocumentSeries> all = new ArrayList<>(ofType.stream()
                .filter(s -> Objects.equals(year, s.getFinancialYear()) && ACTIVE.equals(s.getStatus())).toList());
        Set<CommerceDocumentSeries> carried = Collections.newSetFromMap(new IdentityHashMap<>());
        int wanted;
        try {
            wanted = FinancialYear.startYear(year);
        } catch (RuntimeException e) {
            return new Candidates(all, carried);
        }
        Set<String> prefixesOfYear = new HashSet<>();
        for (CommerceDocumentSeries s : ofType) {
            if (Objects.equals(year, s.getFinancialYear())) {
                prefixesOfYear.add(s.getPrefix());
            }
        }
        List<CommerceDocumentSeries> earlier = ofType.stream()
                .filter(s -> ACTIVE.equals(s.getStatus()) && SeriesKind.SYSTEM.name().equals(s.getKind()))
                .filter(s -> s.getFinancialYear() != null && FinancialYear.startYear(s.getFinancialYear()) < wanted)
                .toList();
        Optional<Integer> latest = earlier.stream().map(s -> FinancialYear.startYear(s.getFinancialYear()))
                .max(Comparator.naturalOrder());
        if (latest.isPresent()) {
            for (CommerceDocumentSeries source : earlier) {
                if (FinancialYear.startYear(source.getFinancialYear()) == latest.get()
                        && !prefixesOfYear.contains(source.getPrefix())) {
                    CommerceDocumentSeries copy = copyForYear(source, year);
                    all.add(copy);
                    carried.add(copy);
                }
            }
        }
        return new Candidates(all, carried);
    }

    private static CommerceDocumentSeries copyForYear(CommerceDocumentSeries source, String year) {
        CommerceDocumentSeries copy = new CommerceDocumentSeries();
        copy.setId(null);
        copy.setInstituteId(source.getInstituteId());
        copy.setSellerGstin(source.getSellerGstin());
        copy.setLocationId(source.getLocationId());
        copy.setRegisterId(source.getRegisterId());
        copy.setChannel(source.getChannel());
        copy.setDocumentType(source.getDocumentType());
        copy.setKind(source.getKind());
        copy.setPrefix(source.getPrefix());
        copy.setFinancialYear(year);
        copy.setNextValue(1L);
        copy.setStatus(ACTIVE);
        return copy;
    }

    private static Case decide(Candidates candidates, DocumentType type, DocumentChannel channel,
                               LocationFact place, RegisterFact register, String instituteGstin) {
        String locationId = place == null ? (register == null ? null : register.locationId()) : place.id();
        String gstin = place != null && place.gstin() != null && !place.gstin().isBlank() ? place.gstin()
                : instituteGstin;
        String registerId = register == null ? null : register.id();
        Optional<CommerceDocumentSeries> chosen = SeriesPicker.pick(candidates.all(), gstin, locationId, registerId,
                channel.name());
        String registerName = register == null ? null : register.name();
        String locationName = place == null ? null : place.name();
        if (chosen.isEmpty()) {
            return new Case(type.name(), channel.name(), locationId, locationName, registerId, registerName, gstin,
                    MISSING, null, null, null, false);
        }
        CommerceDocumentSeries s = chosen.get();
        boolean carried = candidates.carried().contains(s);
        return new Case(type.name(), channel.name(), locationId, locationName, registerId, registerName, gstin,
                READY, s.getId(), s.getPrefix(), CommerceDocumentSeriesService.nextNumber(s), carried);
    }

    private static LocationFact location(List<LocationFact> locations, String id) {
        if (id == null) {
            return null;
        }
        return locations.stream().filter(l -> id.equals(l.id())).findFirst().orElse(null);
    }
}
