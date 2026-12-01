package vacademy.io.admin_core_service.features.fee_control.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.centre.service.CentreFilter;
import vacademy.io.admin_core_service.features.centre.service.CollectionRights;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.fee_control.dto.CloseDayRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayCloseDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayCloseListDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayExpectedDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayNotClosedDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayPaymentDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.DayPreviewDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.ModeTotalDTO;
import vacademy.io.admin_core_service.features.fee_control.entity.FeeDayClose;
import vacademy.io.admin_core_service.features.fee_control.repository.FeeDayCloseRepository;
import vacademy.io.admin_core_service.features.fee_control.repository.FeeDayQuery;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Day close: what a centre (or the institute itself) collected by hand on a day, closing that
 * day against the cash counted, and reopening it.
 *
 * <p>Who may use it, once the institute has turned {@code FEE_CONTROL_SETTING.dayClose} on:
 * <ul>
 *   <li>an institute admin (the ADMIN authority for the institute): any centre and the
 *       institute itself, and the only one who can reopen a day;</li>
 *   <li>staff of a centre whom the institute lets record payments
 *       ({@link CollectionRights}, RECORD_PAYMENT): their own centre only, never the institute
 *       itself;</li>
 *   <li>nobody else. The root-user flag is not consulted.</li>
 * </ul>
 * With the setting off every route answers that day close is not enabled.
 *
 * <p>A closed day refuses new payments, voids and deletes for that centre through
 * {@link FeeControlGuard}; nothing here changes a payment.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeeDayCloseService {

    static final int MAX_RANGE_DAYS = 92;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final List<String> ACTIVE = List.of("ACTIVE");

    private final FeeDayCloseRepository dayCloseRepository;
    private final FeeDayQuery dayQuery;
    private final FeeControlGuard feeControlGuard;
    private final InstituteAccessValidator instituteAccessValidator;
    private final CollectionRights collectionRights;
    private final FacultySubjectPackageSessionMappingRepository facultyMappingRepository;
    private final ObjectMapper objectMapper;

    @PersistenceContext
    private EntityManager entityManager;

    // ------------------------------------------------------------------ routes

    @Transactional(readOnly = true)
    public DayPreviewDTO preview(CustomUserDetails user, String instituteId, String subOrgId, LocalDate day) {
        String centre = centreOf(subOrgId);
        requireMayUse(user, instituteId, centre);
        if (day == null) {
            throw refused("Choose the day.");
        }
        ZoneId zone = feeControlGuard.zoneOf(instituteId);
        List<FeeDayQuery.Row> rows = dayQuery.payments(instituteId, List.of(key(centre)), day, day, zone);
        List<DayPaymentDTO> payments = new ArrayList<>();
        List<DayPaymentDTO> voided = new ArrayList<>();
        for (FeeDayQuery.Row row : rows) {
            (isPaid(row) ? payments : voided).add(toDto(row));
        }
        FeeDayClose close = dayCloseRepository.findClosed(instituteId, key(centre), day).orElse(null);
        return DayPreviewDTO.builder()
                .instituteId(instituteId)
                .subOrgId(centre)
                .businessDate(day)
                .timeZone(zone.getId())
                .closed(close != null)
                .close(close == null ? null : toDto(close))
                .expected(withCashRefunds(toDto(expected(rows)), instituteId, centre, day))
                .payments(payments)
                .voided(voided)
                .build();
    }

    @Transactional
    public DayCloseDTO close(CustomUserDetails user, CloseDayRequestDTO request) {
        if (request == null || !StringUtils.hasText(request.getInstituteId())) {
            throw refused("institute_id is required");
        }
        String instituteId = request.getInstituteId();
        String centre = centreOf(request.getSubOrgId());
        requireMayUse(user, instituteId, centre);
        LocalDate day = request.getBusinessDate();
        if (day == null) {
            throw refused("Choose the day to close.");
        }
        ZoneId zone = feeControlGuard.zoneOf(instituteId);
        if (day.isAfter(LocalDate.now(zone))) {
            throw refused("A day that has not come yet cannot be closed.");
        }
        requireNotNegative(request.getCountedCash(), "The cash counted");
        requireNotNegative(request.getDepositAmount(), "The deposit amount");
        if (dayCloseRepository.findClosed(instituteId, key(centre), day).isPresent()) {
            throw alreadyClosed(day);
        }
        // Always from the server's own rows: nothing the caller sends decides what was expected.
        DayExpectedDTO expected = withCashRefunds(
                toDto(expected(dayQuery.payments(instituteId, List.of(key(centre)), day, day, zone))),
                instituteId, centre, day);

        FeeDayClose close = new FeeDayClose();
        close.setInstituteId(instituteId);
        close.setSubOrgId(centre);
        close.setBusinessDate(day);
        close.setStatus(FeeDayClose.STATUS_CLOSED);
        close.setExpectedJson(json(expected));
        close.setExpectedCash(expected.getExpectedCash());
        close.setCountedCash(request.getCountedCash());
        close.setVariance(DayCloseMath.variance(request.getCountedCash(), expected.getExpectedCash()));
        close.setDepositAmount(request.getDepositAmount());
        close.setDepositReference(trim(request.getDepositReference(), 255));
        close.setNote(trim(request.getNote(), 2000));
        close.setClosedByUserId(user.getUserId());
        close.setClosedAt(LocalDateTime.now());
        try {
            close = dayCloseRepository.saveAndFlush(close);
        } catch (DataIntegrityViolationException e) {
            // Two people closing the same day at once: the second one is told it is closed.
            throw alreadyClosed(day);
        }
        feeControlGuard.forget(instituteId);
        log.info("fee_control.day_closed instituteId={} subOrgId={} day={} by={}", instituteId, centre, day,
                user.getUserId());
        return toDto(close);
    }

    /** For an institute admin only; the caller is checked against the institute of the close itself. */
    @Transactional
    public DayCloseDTO reopen(CustomUserDetails user, String closeId, String reason) {
        FeeDayClose close = dayCloseRepository.findById(closeId)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Day close not found"));
        instituteAccessValidator.requireInstituteAdmin(user, close.getInstituteId());
        requireEnabled(close.getInstituteId());
        if (!FeeDayClose.STATUS_CLOSED.equals(close.getStatus())) {
            throw new FeeControlRefusal(FeeControlRefusal.WRONG_STATUS, "This day is not closed.");
        }
        if (!StringUtils.hasText(reason)) {
            throw refused("Give the reason for reopening this day.");
        }
        close.setStatus(FeeDayClose.STATUS_REOPENED);
        close.setReopenedByUserId(user.getUserId());
        close.setReopenedAt(LocalDateTime.now());
        close.setReopenReason(trim(reason, 2000));
        close = dayCloseRepository.saveAndFlush(close);
        feeControlGuard.forget(close.getInstituteId());
        log.info("fee_control.day_reopened instituteId={} subOrgId={} day={} by={}", close.getInstituteId(),
                close.getSubOrgId(), close.getBusinessDate(), user.getUserId());
        return toDto(close);
    }

    /**
     * The closes of a date range and the days that took payments but are not closed.
     *
     * @param subOrgIds centre ids, {@value CentreFilter#NO_CENTRE} for the institute itself; empty
     *                  means every centre the caller may see
     */
    @Transactional(readOnly = true)
    public DayCloseListDTO list(CustomUserDetails user, String instituteId, List<String> subOrgIds,
            LocalDate from, LocalDate to) {
        requireMember(user, instituteId);
        requireEnabled(instituteId);
        ZoneId zone = feeControlGuard.zoneOf(instituteId);
        LocalDate last = to != null ? to : LocalDate.now(zone);
        LocalDate first = from != null ? from : last.minusDays(30);
        if (first.isAfter(last)) {
            throw refused("The range starts after it ends.");
        }
        if (first.plusDays(MAX_RANGE_DAYS).isBefore(last)) {
            throw refused("Choose a range of at most " + MAX_RANGE_DAYS + " days.");
        }
        Set<String> centres = visibleCentres(user, instituteId, subOrgIds);

        List<DayCloseDTO> closes = new ArrayList<>();
        Set<String> closed = new HashSet<>();
        for (FeeDayClose close : dayCloseRepository.findInRange(instituteId, first, last)) {
            if (!centres.contains(key(close.getSubOrgId()))) {
                continue;
            }
            closes.add(toDto(close));
            if (FeeDayClose.STATUS_CLOSED.equals(close.getStatus())) {
                closed.add(key(close.getSubOrgId()) + "|" + close.getBusinessDate());
            }
        }

        Map<String, List<FeeDayQuery.Row>> byCentreDay = new LinkedHashMap<>();
        if (!centres.isEmpty()) {
            for (FeeDayQuery.Row row : dayQuery.payments(instituteId, centres, first, last, zone)) {
                if (isPaid(row)) {
                    byCentreDay.computeIfAbsent(key(row.subOrgId()) + "|" + row.businessDate(),
                            k -> new ArrayList<>()).add(row);
                }
            }
        }
        List<DayNotClosedDTO> notClosed = new ArrayList<>();
        for (Map.Entry<String, List<FeeDayQuery.Row>> entry : byCentreDay.entrySet()) {
            if (closed.contains(entry.getKey())) {
                continue;
            }
            FeeDayQuery.Row any = entry.getValue().get(0);
            DayCloseMath.Expected expected = expected(entry.getValue());
            notClosed.add(DayNotClosedDTO.builder()
                    .subOrgId(any.subOrgId())
                    .businessDate(any.businessDate())
                    .paymentCount(expected.paymentCount())
                    .totalAmount(expected.totalAmount())
                    .build());
        }
        notClosed.sort((a, b) -> {
            int byDay = b.getBusinessDate().compareTo(a.getBusinessDate());
            return byDay != 0 ? byDay : key(a.getSubOrgId()).compareTo(key(b.getSubOrgId()));
        });
        return DayCloseListDTO.builder()
                .instituteId(instituteId)
                .from(first)
                .to(last)
                .closes(closes)
                .notClosed(notClosed)
                .build();
    }

    // ------------------------------------------------------------------ access

    /** The caller may preview and close this centre's days ({@code centre} null = the institute itself). */
    private void requireMayUse(CustomUserDetails user, String instituteId, String centre) {
        requireMember(user, instituteId);
        requireEnabled(instituteId);
        if (centre != null && !centresOf(instituteId).contains(centre)) {
            throw refused("Centre not found in this institute");
        }
        if (isInstituteAdmin(user, instituteId)) {
            return;
        }
        if (centre != null && collectionRights.centreStaffMay(user.getUserId(),
                CollectionRights.Action.RECORD_PAYMENT, CollectionRights.Target.centre(instituteId, centre))) {
            return;
        }
        throw new ForbiddenException(centre == null
                ? "Access denied: only an institute admin can close a day for the institute itself"
                : "Access denied: you cannot close a day for this centre");
    }

    /** The centres whose days the caller may list, as keys ('' = the institute itself). */
    private Set<String> visibleCentres(CustomUserDetails user, String instituteId, List<String> requested) {
        Set<String> all = centresOf(instituteId);
        Set<String> allowed = new LinkedHashSet<>();
        if (isInstituteAdmin(user, instituteId)) {
            allowed.add(FeeDayQuery.INSTITUTE_ITSELF);
            allowed.addAll(all);
        } else {
            List<String> own;
            try {
                own = facultyMappingRepository.findDistinctSubOrgIdsByUserAndLinkage(user.getUserId(), ACTIVE);
            } catch (RuntimeException e) {
                own = List.of();
            }
            for (String centre : own == null ? List.<String>of() : own) {
                if (all.contains(centre) && collectionRights.centreStaffMay(user.getUserId(),
                        CollectionRights.Action.RECORD_PAYMENT, CollectionRights.Target.centre(instituteId, centre))) {
                    allowed.add(centre);
                }
            }
            if (allowed.isEmpty()) {
                throw new ForbiddenException("Access denied: you cannot see day closes of this institute");
            }
        }
        CentreFilter filter = CentreFilter.of(requested);
        if (filter.isOff()) {
            return allowed;
        }
        Set<String> asked = new LinkedHashSet<>();
        for (String centre : allowed) {
            if (filter.matches(centre.isEmpty() ? null : centre)) {
                asked.add(centre);
            }
        }
        return asked;
    }

    /** Membership of the institute with no root-flag bypass, and a staff principal. */
    private void requireMember(CustomUserDetails user, String instituteId) {
        instituteAccessValidator.requireInstituteMember(user, instituteId);
        if (!instituteAccessValidator.isStaffPrincipal(user)) {
            throw new ForbiddenException("Access denied: staff only");
        }
    }

    /** ADMIN among the caller's authorities; they are minted for the institute {@link #requireMember} checked. */
    private static boolean isInstituteAdmin(CustomUserDetails user, String instituteId) {
        return InstituteAccessValidator.isAdminPrincipalOf(user, instituteId);
    }

    private void requireEnabled(String instituteId) {
        if (!feeControlGuard.dayCloseEnabled(instituteId)) {
            throw new FeeControlRefusal(FeeControlRefusal.NOT_ENABLED, "Day close is not enabled for this institute.");
        }
    }

    private Set<String> centresOf(String instituteId) {
        @SuppressWarnings("unchecked")
        List<Object> rows = entityManager.createNativeQuery(
                        "SELECT s.suborg_id FROM institute_suborg s WHERE s.institute_id = :instituteId")
                .setParameter("instituteId", instituteId)
                .getResultList();
        Set<String> centres = new LinkedHashSet<>();
        for (Object row : rows) {
            if (row != null && StringUtils.hasText(row.toString())) {
                centres.add(row.toString());
            }
        }
        return centres;
    }

    // ------------------------------------------------------------------ figures and mapping

    private static DayCloseMath.Expected expected(Collection<FeeDayQuery.Row> rows) {
        List<DayCloseMath.Payment> paid = new ArrayList<>();
        for (FeeDayQuery.Row row : rows) {
            if (isPaid(row)) {
                paid.add(new DayCloseMath.Payment(row.paymentLogId(), row.paymentGroupId(), row.amount(),
                        row.mode(), row.currency()));
            }
        }
        return DayCloseMath.expected(paid);
    }

    /** Field-injected and null in tests that build this service by hand; every use checks. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private FeeRefundService feeRefundService;

    /**
     * Cash refunded that day for the centre is cash paid out of the same drawer: it comes off
     * the cash expected. Nothing changes on a day with no cash refund.
     */
    private DayExpectedDTO withCashRefunds(DayExpectedDTO expected, String instituteId, String centre, LocalDate day) {
        if (feeRefundService == null) {
            return expected;
        }
        BigDecimal refunded = feeRefundService.cashRefundedOn(instituteId, centre, day);
        if (refunded.signum() > 0) {
            BigDecimal collected = expected.getExpectedCash() == null ? BigDecimal.ZERO : expected.getExpectedCash();
            expected.setCashCollected(collected);
            expected.setCashRefunded(DayCloseMath.money(refunded));
            expected.setExpectedCash(DayCloseMath.money(collected.subtract(refunded)));
        }
        return expected;
    }

    private static boolean isPaid(FeeDayQuery.Row row) {
        return "PAID".equalsIgnoreCase(row.status());
    }

    /** A null, blank or {@value CentreFilter#NO_CENTRE} centre id is the institute itself. */
    private static String centreOf(String subOrgId) {
        return StringUtils.hasText(subOrgId) && !CentreFilter.NO_CENTRE.equalsIgnoreCase(subOrgId.trim())
                ? subOrgId.trim() : null;
    }

    private static String key(String centre) {
        return centre == null ? FeeDayQuery.INSTITUTE_ITSELF : centre;
    }

    private DayPaymentDTO toDto(FeeDayQuery.Row row) {
        DayPaymentDTO.DayPaymentDTOBuilder dto = DayPaymentDTO.builder()
                .paymentLogId(row.paymentLogId())
                .userId(row.userId())
                .learnerName(row.learnerName())
                .amount(row.amount())
                .currency(row.currency())
                .mode(row.mode())
                .subMode(row.subMode())
                .reference(row.reference())
                .recordedByUserId(row.recordedByUserId())
                .recordedAt(row.recordedAt())
                .paymentDate(row.paymentDate())
                .status(row.status());
        if (!isPaid(row) && StringUtils.hasText(row.specificData())) {
            try {
                JsonNode data = objectMapper.readTree(row.specificData());
                dto.voidedAt(data.path("voided_at").asText(null))
                        .voidedBy(data.path("voided_by").asText(null))
                        .voidReason(data.path("void_reason").asText(null));
            } catch (Exception e) {
                // The row is still listed; only the void details are left out.
            }
        }
        return dto.build();
    }

    private static DayExpectedDTO toDto(DayCloseMath.Expected expected) {
        List<ModeTotalDTO> totals = new ArrayList<>();
        for (DayCloseMath.ModeTotal total : expected.totals()) {
            totals.add(new ModeTotalDTO(total.mode(), total.amount(), total.count()));
        }
        return DayExpectedDTO.builder()
                .totals(totals)
                .totalAmount(expected.totalAmount())
                .paymentCount(expected.paymentCount())
                .expectedCash(expected.expectedCash())
                .currencies(expected.currencies())
                .build();
    }

    private DayCloseDTO toDto(FeeDayClose close) {
        DayExpectedDTO expected = null;
        if (StringUtils.hasText(close.getExpectedJson())) {
            try {
                expected = objectMapper.readValue(close.getExpectedJson(), DayExpectedDTO.class);
            } catch (Exception e) {
                log.warn("fee_control.expected_unreadable closeId={}", close.getId());
            }
        }
        return DayCloseDTO.builder()
                .id(close.getId())
                .instituteId(close.getInstituteId())
                .subOrgId(close.getSubOrgId())
                .businessDate(close.getBusinessDate())
                .status(close.getStatus())
                .expected(expected)
                .expectedCash(close.getExpectedCash())
                .countedCash(close.getCountedCash())
                .variance(close.getVariance())
                .depositAmount(close.getDepositAmount())
                .depositReference(close.getDepositReference())
                .note(close.getNote())
                .closedByUserId(close.getClosedByUserId())
                .closedAt(close.getClosedAt())
                .reopenedByUserId(close.getReopenedByUserId())
                .reopenedAt(close.getReopenedAt())
                .reopenReason(close.getReopenReason())
                .build();
    }

    private String json(DayExpectedDTO expected) {
        try {
            return objectMapper.writeValueAsString(expected);
        } catch (Exception e) {
            throw new VacademyException("Could not store the day's figures");
        }
    }

    private static void requireNotNegative(BigDecimal value, String what) {
        if (value != null && value.signum() < 0) {
            throw refused(what + " cannot be negative.");
        }
    }

    private static VacademyException alreadyClosed(LocalDate day) {
        return new FeeControlRefusal(FeeControlRefusal.DAY_CLOSED, DAY.format(day) + " is already closed.");
    }

    private static String trim(String value, int max) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }

    private static VacademyException refused(String message) {
        return new FeeControlRefusal(FeeControlRefusal.INVALID_REQUEST, message);
    }
}
