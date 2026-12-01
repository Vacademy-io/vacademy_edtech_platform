package vacademy.io.admin_core_service.features.fee_control.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.fee_control.dto.PeriodLockDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.PeriodLockStateDTO;
import vacademy.io.admin_core_service.features.fee_control.entity.FeePeriodLock;
import vacademy.io.admin_core_service.features.fee_control.repository.FeePeriodLockRepository;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The period lock of an institute: set, moved forward, released. Every method takes the
 * institute the caller was checked against and only touches that institute's rows.
 *
 * <p>A lock can only move forward; to bring it back the institute releases it and sets a new
 * one. Today is never locked: the lock date must be before today in the institute's time zone.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeePeriodLockService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final FeePeriodLockRepository lockRepository;
    private final InstituteTimezoneService instituteTimezoneService;
    private final FeeControlGuard feeControlGuard;

    @Transactional(readOnly = true)
    public PeriodLockStateDTO get(String instituteId) {
        List<FeePeriodLock> inForce = lockRepository
                .findByInstituteIdAndReleasedAtIsNullOrderByLockedThroughDesc(instituteId);
        FeePeriodLock current = inForce.isEmpty() ? null : inForce.get(0);
        List<PeriodLockDTO> history = new ArrayList<>();
        for (FeePeriodLock lock : lockRepository.findTop100ByInstituteIdOrderByCreatedAtDesc(instituteId)) {
            history.add(toDto(lock, current));
        }
        return PeriodLockStateDTO.builder()
                .instituteId(instituteId)
                .lockedThrough(current == null ? null : current.getLockedThrough())
                .current(current == null ? null : toDto(current, current))
                .history(history)
                .build();
    }

    @Transactional
    public PeriodLockStateDTO set(String instituteId, LocalDate lockedThrough, String note, String actorUserId) {
        if (lockedThrough == null) {
            throw refused("Choose the date to lock through.");
        }
        LocalDate today = LocalDate.now(instituteTimezoneService.getZone(instituteId));
        if (!lockedThrough.isBefore(today)) {
            throw refused("The lock date must be before today (" + DAY.format(today) + ").");
        }
        List<FeePeriodLock> inForce = lockRepository
                .findByInstituteIdAndReleasedAtIsNullOrderByLockedThroughDesc(instituteId);
        if (!inForce.isEmpty() && !lockedThrough.isAfter(inForce.get(0).getLockedThrough())) {
            throw refused("Payments are already locked through " + DAY.format(inForce.get(0).getLockedThrough())
                    + ". A lock can only move forward; release it first to set an earlier date.");
        }
        FeePeriodLock lock = new FeePeriodLock();
        lock.setInstituteId(instituteId);
        lock.setLockedThrough(lockedThrough);
        lock.setNote(trim(note));
        lock.setLockedByUserId(actorUserId);
        lock.setCreatedAt(LocalDateTime.now());
        lockRepository.saveAndFlush(lock);
        feeControlGuard.forget(instituteId);
        log.info("fee_control.lock_set instituteId={} lockedThrough={} by={}", instituteId, lockedThrough, actorUserId);
        return get(instituteId);
    }

    /** Releases every lock in force, so nothing stays locked. */
    @Transactional
    public PeriodLockStateDTO release(String instituteId, String actorUserId) {
        List<FeePeriodLock> inForce = lockRepository
                .findByInstituteIdAndReleasedAtIsNullOrderByLockedThroughDesc(instituteId);
        if (inForce.isEmpty()) {
            throw refused("There is no lock to release.");
        }
        LocalDateTime now = LocalDateTime.now();
        for (FeePeriodLock lock : inForce) {
            lock.setReleasedAt(now);
            lock.setReleasedByUserId(actorUserId);
        }
        lockRepository.saveAllAndFlush(inForce);
        feeControlGuard.forget(instituteId);
        log.info("fee_control.lock_released instituteId={} by={}", instituteId, actorUserId);
        return get(instituteId);
    }

    private static PeriodLockDTO toDto(FeePeriodLock lock, FeePeriodLock current) {
        return PeriodLockDTO.builder()
                .id(lock.getId())
                .instituteId(lock.getInstituteId())
                .lockedThrough(lock.getLockedThrough())
                .note(lock.getNote())
                .lockedByUserId(lock.getLockedByUserId())
                .createdAt(lock.getCreatedAt())
                .releasedAt(lock.getReleasedAt())
                .releasedByUserId(lock.getReleasedByUserId())
                .inForce(current != null && current.getId().equals(lock.getId()))
                .build();
    }

    private static String trim(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > 2000 ? trimmed.substring(0, 2000) : trimmed;
    }

    private static VacademyException refused(String message) {
        return new FeeControlRefusal(FeeControlRefusal.INVALID_REQUEST, message);
    }
}
