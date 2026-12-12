package vacademy.io.admin_core_service.features.commerce.document.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.commerce.document.entity.CommerceDocumentSeries;
import vacademy.io.admin_core_service.features.commerce.document.enums.DocumentType;
import vacademy.io.admin_core_service.features.commerce.document.enums.SeriesKind;
import vacademy.io.admin_core_service.features.commerce.document.repository.CommerceDocumentSeriesRepository;
import vacademy.io.admin_core_service.features.commerce.pos.entity.PosRegister;
import vacademy.io.admin_core_service.features.commerce.pos.repository.PosRegisterRepository;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessGuard;
import vacademy.io.admin_core_service.features.commerce.security.CommerceFeature;
import vacademy.io.admin_core_service.features.commerce.stock.repository.StockLocationRepository;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceTaxContext;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceTaxSettingService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static vacademy.io.admin_core_service.features.commerce.tax.service.CommerceInputRules.require;
import static vacademy.io.admin_core_service.features.commerce.tax.service.CommerceInputRules.trimToNull;

/**
 * {@code GET /document-series/readiness}: loads what {@link SeriesReadiness} needs. Not
 * read-only on purpose: the screen calls it right after its own create, and a replica could
 * still answer without the new series.
 */
@Service
@RequiredArgsConstructor
public class CommerceSeriesReadinessService {

    private final CommerceDocumentSeriesRepository seriesRepository;
    private final StockLocationRepository locationRepository;
    /** Lazily, as in {@link CommerceDocumentSeriesService}: the document package needs no POS bean. */
    private final ObjectProvider<PosRegisterRepository> registerRepository;
    private final CommerceTaxSettingService taxSettingService;
    private final CommerceAccessGuard accessGuard;
    private final DocumentClock clock;

    @PersistenceContext
    private EntityManager entityManager;

    @Transactional
    public SeriesReadiness.Result readiness(String instituteId, String financialYear) {
        CommerceTaxContext tax = taxSettingService.context(instituteId);
        String year = trimToNull(financialYear);
        if (year == null) {
            year = FinancialYear.of(clock.today(instituteId), tax.getFyStartMonth());
        }
        require(year.matches("^[0-9]{4}(-[0-9]{2})?$"), "financialYear looks like 2026-27 or 2026");

        DocumentType saleType = SeriesReadiness.saleType(tax.getMode());
        List<CommerceDocumentSeries> series = new ArrayList<>(
                seriesRepository.findByInstituteIdAndDocumentType(instituteId, saleType.name()));
        series.addAll(seriesRepository.findByInstituteIdAndDocumentType(instituteId, DocumentType.CREDIT_NOTE.name()));

        List<SeriesReadiness.LocationFact> locations = locationRepository.findByInstituteIdOrderByCodeAsc(instituteId)
                .stream()
                .map(l -> new SeriesReadiness.LocationFact(l.getId(), l.getName(), trimToNull(l.getGstin()),
                        l.isSellsOnline(), l.isPosEnabled(), "ACTIVE".equals(l.getStatus())))
                .toList();
        PosRegisterRepository registerRows = registerRepository.getIfAvailable();
        List<SeriesReadiness.RegisterFact> registers = (registerRows == null ? List.<PosRegister>of() : registerRows.findByInstituteId(instituteId)).stream()
                .map(r -> new SeriesReadiness.RegisterFact(r.getId(), r.getCode(), r.getName(), r.getLocationId(),
                        "ACTIVE".equals(r.getStatus())))
                .toList();

        String fy = year;
        List<String> bookIds = series.stream()
                .filter(s -> SeriesKind.MANUAL_BOOK.name().equals(s.getKind()) && fy.equals(s.getFinancialYear()))
                .map(CommerceDocumentSeries::getId)
                .toList();

        return SeriesReadiness.evaluate(new SeriesReadiness.Input(year, tax.getMode(), tax.isConfigured(),
                trimToNull(tax.getSellerGstin()), accessGuard.featureOn(instituteId, CommerceFeature.ORDERS),
                accessGuard.featureOn(instituteId, CommerceFeature.POS), series, locations, registers,
                usedPages(instituteId, bookIds)));
    }

    /** Bill-book id → paper numbers already entered from it (cancelled bills included: the page is used). */
    private Map<String, Long> usedPages(String instituteId, List<String> bookIds) {
        Map<String, Long> out = new HashMap<>();
        if (bookIds.isEmpty() || entityManager == null) {
            return out;
        }
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery(
                        "SELECT series_id, COUNT(*) FROM invoice WHERE institute_id = ?1 AND series_id IN (?2)"
                                + " GROUP BY series_id")
                .setParameter(1, instituteId)
                .setParameter(2, bookIds)
                .getResultList();
        for (Object[] row : rows) {
            out.put(String.valueOf(row[0]), ((Number) row[1]).longValue());
        }
        return out;
    }
}
