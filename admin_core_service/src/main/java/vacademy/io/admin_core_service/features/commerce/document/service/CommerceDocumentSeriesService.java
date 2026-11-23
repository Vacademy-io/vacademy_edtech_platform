package vacademy.io.admin_core_service.features.commerce.document.service;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.commerce.document.dto.DocumentSeriesDTO;
import vacademy.io.admin_core_service.features.commerce.document.entity.CommerceDocumentSeries;
import vacademy.io.admin_core_service.features.commerce.document.enums.DocumentChannel;
import vacademy.io.admin_core_service.features.commerce.document.enums.DocumentType;
import vacademy.io.admin_core_service.features.commerce.document.enums.SeriesKind;
import vacademy.io.admin_core_service.features.commerce.document.enums.SeriesStatus;
import vacademy.io.admin_core_service.features.commerce.document.repository.CommerceDocumentSeriesRepository;
import vacademy.io.admin_core_service.features.commerce.pos.entity.PosRegister;
import vacademy.io.admin_core_service.features.commerce.pos.repository.PosRegisterRepository;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceInputRules;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceTaxSettingService;
import vacademy.io.admin_core_service.features.commerce.tax.service.GstinValidator;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import static vacademy.io.admin_core_service.features.commerce.tax.service.CommerceInputRules.enumValue;
import static vacademy.io.admin_core_service.features.commerce.tax.service.CommerceInputRules.require;
import static vacademy.io.admin_core_service.features.commerce.tax.service.CommerceInputRules.trimToNull;

/**
 * Setup of document series and bill books. A series is fixed once created (prefix, year, type,
 * place): only its status changes, so the numbers it has issued always read the same way.
 *
 * <p>Two ACTIVE SYSTEM series never share a scope (type, year, GSTIN, location, register,
 * channel): the series picker would otherwise let the lower prefix decide and the numbering
 * could switch mid-year. The check runs under the institute row lock, so two creates at once
 * cannot both pass it.
 */
@Service
@RequiredArgsConstructor
public class CommerceDocumentSeriesService {

    /** GST allows letters, digits, slash and hyphen in a document number. */
    private static final Pattern PREFIX = Pattern.compile("^[A-Z0-9][A-Z0-9/-]{0,5}$");
    private static final Pattern FINANCIAL_YEAR = Pattern.compile("^[0-9]{4}(-[0-9]{2})?$");
    /** Longest reason kept for a series that starts above 1. */
    static final int MAX_REASON_LENGTH = 200;
    public static final String SERIES_SCOPE_TAKEN = "SERIES_SCOPE_TAKEN";

    private final CommerceDocumentSeriesRepository seriesRepository;
    private final InvoiceRepository invoiceRepository;
    private final CommerceTaxSettingService taxSettingService;
    private final CommerceSellerLookup sellerLookup;
    private final DocumentClock clock;
    private final CommerceAuditService auditService;

    /** The POS registers (WP-42); resolved lazily so the document package needs no POS bean. */
    private ObjectProvider<PosRegisterRepository> registerRepository;

    @Autowired(required = false)
    public void setRegisterRepository(ObjectProvider<PosRegisterRepository> registerRepository) {
        this.registerRepository = registerRepository;
    }

    /** The institute row lock that serialises the scope check; absent only in services built by hand. */
    private InstituteRepository instituteRepository;

    @Autowired(required = false)
    public void setInstituteRepository(InstituteRepository instituteRepository) {
        this.instituteRepository = instituteRepository;
    }

    @Transactional(readOnly = true)
    public Page<DocumentSeriesDTO> list(String instituteId, int page, int size) {
        return seriesRepository.findByInstituteId(instituteId, CommerceInputRules.page(page, size,
                        Sort.by(Sort.Order.desc("financialYear"), Sort.Order.asc("documentType"),
                                Sort.Order.asc("prefix"))))
                .map(CommerceDocumentSeriesService::toDto);
    }

    @Transactional(readOnly = true)
    public DocumentSeriesDTO get(String instituteId, String seriesId) {
        return toDto(requireSeries(instituteId, seriesId));
    }

    /**
     * The create of the setup screen and the API ({@code POST /document-series}). On top of
     * {@link #create}: a SYSTEM series that starts above 1 (continuing an earlier numbering)
     * needs a {@code reason} of up to 200 characters and must be of the current financial year;
     * the reason is kept in the audit row.
     */
    @Transactional
    public DocumentSeriesDTO createFromSetup(String instituteId, String actorUserId, DocumentSeriesDTO request) {
        require(request != null, "request body is required");
        String reason = trimToNull(request.getReason());
        SeriesKind kind = enumValue(SeriesKind.class, request.getKind(), "kind");
        boolean system = kind == null || kind == SeriesKind.SYSTEM;
        if (system && request.getNextValue() != null && request.getNextValue() > 1) {
            require(reason != null, "VALIDATION: a series that starts above 1 needs a reason"
                    + " (for example the last number of the earlier numbering)");
            require(reason.length() <= MAX_REASON_LENGTH, "VALIDATION: the reason is at most "
                    + MAX_REASON_LENGTH + " characters");
            String current = FinancialYear.of(clock.today(instituteId),
                    taxSettingService.context(instituteId).getFyStartMonth());
            String asked = trimToNull(request.getFinancialYear());
            require(asked == null || asked.equals(current), "VALIDATION: only a series of the current financial year ("
                    + current + ") can start above 1");
        } else {
            reason = null;
        }
        return createSeries(instituteId, actorUserId, request, reason);
    }

    /**
     * A new series as asked, numbering from {@code next_value} (default 1) without a reason:
     * the register setup calls this for a register's own series and audits the register.
     */
    @Transactional
    public DocumentSeriesDTO create(String instituteId, String actorUserId, DocumentSeriesDTO request) {
        return createSeries(instituteId, actorUserId, request, null);
    }

    private DocumentSeriesDTO createSeries(String instituteId, String actorUserId, DocumentSeriesDTO request,
                                           String reason) {
        require(request != null, "request body is required");
        DocumentType documentType = enumValue(DocumentType.class, request.getDocumentType(), "document_type");
        require(documentType != null, "document_type is required");
        SeriesKind kind = enumValue(SeriesKind.class, request.getKind(), "kind");
        if (kind == null) {
            kind = SeriesKind.SYSTEM;
        }
        DocumentChannel channel = enumValue(DocumentChannel.class, request.getChannel(), "channel");
        if (channel == null) {
            channel = DocumentChannel.ALL;
        }
        String prefix = trimToNull(request.getPrefix());
        require(prefix != null, "prefix is required");
        prefix = prefix.toUpperCase(Locale.ROOT);
        require(PREFIX.matcher(prefix).matches(),
                "prefix is 1 to 6 characters: letters, digits, slash and hyphen, starting with a letter or digit");

        String financialYear = trimToNull(request.getFinancialYear());
        if (financialYear == null) {
            financialYear = FinancialYear.of(clock.today(instituteId),
                    taxSettingService.context(instituteId).getFyStartMonth());
        }
        require(FINANCIAL_YEAR.matcher(financialYear).matches(), "financial_year looks like 2026-27 or 2026");

        String sellerGstin = GstinValidator.normalise(request.getSellerGstin());
        require(sellerGstin == null || GstinValidator.isValid(sellerGstin), "seller_gstin is not a valid GSTIN");

        String locationId = trimToNull(request.getLocationId());
        if (locationId != null) {
            require(sellerLookup.locationBelongsToInstitute(instituteId, locationId),
                    "location_id is not a location of this institute");
        }
        // A register's own series: a SYSTEM series of the register's location, for counter sales.
        String registerId = trimToNull(request.getRegisterId());
        if (registerId != null) {
            requireRegisterOf(instituteId, registerId, locationId);
            require(channel == DocumentChannel.POS || channel == DocumentChannel.ALL,
                    "VALIDATION: a register series has the channel POS or ALL");
            require(kind == SeriesKind.SYSTEM, "VALIDATION: a register series is a SYSTEM series, not a bill book");
        }

        CommerceDocumentSeries series = new CommerceDocumentSeries();
        series.setInstituteId(instituteId);
        series.setDocumentType(documentType.name());
        series.setKind(kind.name());
        series.setChannel(channel.name());
        series.setPrefix(prefix);
        series.setFinancialYear(financialYear);
        series.setSellerGstin(sellerGstin);
        series.setLocationId(locationId);
        series.setRegisterId(registerId);
        series.setStatus(SeriesStatus.ACTIVE.name());

        if (kind == SeriesKind.MANUAL_BOOK) {
            require(documentType != DocumentType.CREDIT_NOTE, "a bill book cannot be a credit note series");
            require(locationId != null, "a bill book belongs to a location: location_id is required");
            require(request.getBookFrom() != null && request.getBookTo() != null,
                    "book_from and book_to are required for a bill book");
            require(request.getBookFrom() >= 1 && request.getBookTo() >= request.getBookFrom(),
                    "book_to cannot be below book_from, and both start at 1");
            series.setBookFrom(request.getBookFrom());
            series.setBookTo(request.getBookTo());
            series.setNextValue(1L);
            require(DocumentNumberAllocator.format(prefix, financialYear, request.getBookTo()).length()
                    <= DocumentNumberAllocator.MAX_NUMBER_LENGTH, "book_to is too large for a 16-character number");
        } else {
            require(request.getBookFrom() == null && request.getBookTo() == null,
                    "book_from and book_to are only for a bill book");
            long start = request.getNextValue() == null ? 1L : request.getNextValue();
            require(start >= 1, "next_value starts at 1");
            require(DocumentNumberAllocator.format(prefix, financialYear, start).length()
                    <= DocumentNumberAllocator.MAX_NUMBER_LENGTH, "next_value is too large for a 16-character number");
            series.setNextValue(start);
        }

        lockInstitute(instituteId);
        requireScopeFree(series);
        if (seriesRepository.findByInstituteIdAndPrefixAndFinancialYear(instituteId, prefix, financialYear)
                .isPresent()) {
            throw new ConflictException("A series with the prefix " + prefix + " already exists for " + financialYear);
        }
        // invoice.invoice_number is unique per institute across the old numbering too. A commerce
        // number that met an old one would fail at issue time, every time; refuse the prefix now.
        String numberStart = prefix + FinancialYear.token(financialYear) + "-";
        if (documentType != DocumentType.CREDIT_NOTE
                && invoiceRepository.existsByInstituteIdAndInvoiceNumberStartingWith(instituteId, numberStart)) {
            throw new ConflictException("SERIES_PREFIX_IN_USE: existing invoice numbers already start with "
                    + numberStart + "; choose another prefix");
        }

        series = seriesRepository.save(series);
        Map<String, Object> after = auditView(series);
        if (series.getNextValue() != null && series.getNextValue() > 1 && SeriesKind.SYSTEM.name().equals(series.getKind())) {
            after.put("next_value", series.getNextValue());
        }
        if (reason != null) {
            after.put("reason", reason);
        }
        auditService.record(instituteId, actorUserId, locationId, "DOCUMENT_SERIES_CREATED", "DOCUMENT_SERIES",
                series.getId(), null, CommerceInputRules.json(after), null);
        return toDto(series);
    }

    /**
     * Close or reopen. Nothing else about a series can change. Reopening a SYSTEM series whose
     * scope an ACTIVE series has taken meanwhile is refused (409 SERIES_SCOPE_TAKEN).
     */
    @Transactional
    public DocumentSeriesDTO setStatus(String instituteId, String actorUserId, String seriesId, String status) {
        SeriesStatus wanted = enumValue(SeriesStatus.class, status, "status");
        require(wanted != null, "status is required");
        CommerceDocumentSeries series = requireSeries(instituteId, seriesId);
        if (wanted == SeriesStatus.ACTIVE && !wanted.name().equals(series.getStatus())) {
            lockInstitute(instituteId);
            requireScopeFree(series);
        }
        if (!wanted.name().equals(series.getStatus())) {
            String before = CommerceInputRules.json(auditView(series));
            series.setStatus(wanted.name());
            series = seriesRepository.save(series);
            auditService.record(instituteId, actorUserId, series.getLocationId(), "DOCUMENT_SERIES_STATUS",
                    "DOCUMENT_SERIES", series.getId(), before, CommerceInputRules.json(auditView(series)), null);
        }
        return toDto(series);
    }

    /** The location a series belongs to (null: every location), for the location check of a write. */
    @Transactional(readOnly = true)
    public String locationOf(String instituteId, String seriesId) {
        return requireSeries(instituteId, seriesId).getLocationId();
    }

    /**
     * Takes the institute row lock until the transaction ends. Every create and reopen takes it
     * before the scope check, so two of them never pass the check together. Row lock only: no
     * session setting is touched (the pooler runs in transaction mode).
     */
    private void lockInstitute(String instituteId) {
        if (instituteRepository != null) {
            instituteRepository.findByIdForUpdate(instituteId)
                    .orElseThrow(() -> new ResourceNotFoundException("Institute not found"));
        }
    }

    /** 409 SERIES_SCOPE_TAKEN when another ACTIVE SYSTEM series has the identical scope. */
    private void requireScopeFree(CommerceDocumentSeries series) {
        if (!SeriesKind.SYSTEM.name().equals(series.getKind())) {
            return;
        }
        List<CommerceDocumentSeries> active = seriesRepository.findByInstituteIdAndDocumentTypeAndFinancialYearAndStatus(
                series.getInstituteId(), series.getDocumentType(), series.getFinancialYear(),
                SeriesStatus.ACTIVE.name());
        for (CommerceDocumentSeries other : active) {
            if (SeriesKind.SYSTEM.name().equals(other.getKind())
                    && !Objects.equals(other.getId(), series.getId())
                    && sameScope(other, series)) {
                throw new ConflictException(SERIES_SCOPE_TAKEN + ": " + other.getPrefix()
                        + " already numbers these documents for " + series.getFinancialYear()
                        + "; close it first, or choose another location, register or channel");
            }
        }
        // The first document of a year carries last year's series over (SeriesCarryOver). In the current year
        // (or an earlier one) that can happen at any moment, so a series that would be carried over into this
        // scope counts as taken: the create cannot slip in beside it. A series made for a coming year is
        // accepted; at that year's first document it takes over and last year's series is not carried over.
        if (!comingYear(series)) {
            List<CommerceDocumentSeries> ofType = seriesRepository.findByInstituteIdAndDocumentType(
                    series.getInstituteId(), series.getDocumentType());
            for (CommerceDocumentSeries source : SeriesCarryOver.sources(ofType, series.getFinancialYear())) {
                if (!Objects.equals(source.getId(), series.getId())
                        && SeriesCarryOver.sameScopeAnyYear(source, series)) {
                    throw new ConflictException(SERIES_SCOPE_TAKEN + ": " + source.getPrefix() + " ("
                            + source.getFinancialYear() + ") numbers these documents and carries over to "
                            + series.getFinancialYear() + " at its first document; close it first, or choose another"
                            + " location, register or channel");
                }
            }
        }
    }

    /** True when the series is for a financial year after the current one. */
    private boolean comingYear(CommerceDocumentSeries series) {
        String current = FinancialYear.of(clock.today(series.getInstituteId()),
                taxSettingService.context(series.getInstituteId()).getFyStartMonth());
        return FinancialYear.startYear(series.getFinancialYear()) > FinancialYear.startYear(current);
    }

    /** Same type, year, seller GSTIN, location, register and channel. */
    static boolean sameScope(CommerceDocumentSeries a, CommerceDocumentSeries b) {
        return Objects.equals(a.getDocumentType(), b.getDocumentType())
                && Objects.equals(a.getFinancialYear(), b.getFinancialYear())
                && Objects.equals(a.getSellerGstin(), b.getSellerGstin())
                && Objects.equals(a.getLocationId(), b.getLocationId())
                && Objects.equals(a.getRegisterId(), b.getRegisterId())
                && Objects.equals(a.getChannel(), b.getChannel());
    }

    /** 400 unless the register is a register of this institute at {@code locationId}. */
    private void requireRegisterOf(String instituteId, String registerId, String locationId) {
        PosRegisterRepository registers = registerRepository == null ? null : registerRepository.getIfAvailable();
        PosRegister register = registers == null ? null
                : registers.findByInstituteIdAndId(instituteId, registerId).orElse(null);
        require(register != null && locationId != null && locationId.equals(register.getLocationId()),
                "VALIDATION: register_id is not a register of this location");
    }

    private CommerceDocumentSeries requireSeries(String instituteId, String seriesId) {
        return seriesRepository.findByInstituteIdAndId(instituteId, seriesId)
                .orElseThrow(() -> new ResourceNotFoundException("Document series not found"));
    }

    private static DocumentSeriesDTO toDto(CommerceDocumentSeries series) {
        boolean system = SeriesKind.SYSTEM.name().equals(series.getKind());
        return DocumentSeriesDTO.builder()
                .id(series.getId())
                .sellerGstin(series.getSellerGstin())
                .locationId(series.getLocationId())
                .registerId(series.getRegisterId())
                .channel(series.getChannel())
                .documentType(series.getDocumentType())
                .kind(series.getKind())
                .prefix(series.getPrefix())
                .financialYear(series.getFinancialYear())
                .nextValue(system ? series.getNextValue() : null)
                .bookFrom(series.getBookFrom())
                .bookTo(series.getBookTo())
                .status(series.getStatus())
                .nextNumberPreview(nextNumber(series))
                .nextNumber(nextNumber(series))
                .build();
    }

    /** The next number of a SYSTEM series; null for a bill book or a challan book. */
    static String nextNumber(CommerceDocumentSeries series) {
        return SeriesKind.SYSTEM.name().equals(series.getKind()) && series.getNextValue() != null
                ? DocumentNumberAllocator.format(series.getPrefix(), series.getFinancialYear(), series.getNextValue())
                : null;
    }

    private static Map<String, Object> auditView(CommerceDocumentSeries series) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("document_type", series.getDocumentType());
        view.put("kind", series.getKind());
        view.put("prefix", series.getPrefix());
        view.put("financial_year", series.getFinancialYear());
        view.put("channel", series.getChannel());
        view.put("location_id", series.getLocationId());
        if (series.getRegisterId() != null) {
            view.put("register_id", series.getRegisterId());
        }
        view.put("seller_gstin", series.getSellerGstin());
        view.put("book_from", series.getBookFrom());
        view.put("book_to", series.getBookTo());
        view.put("status", series.getStatus());
        return view;
    }
}
