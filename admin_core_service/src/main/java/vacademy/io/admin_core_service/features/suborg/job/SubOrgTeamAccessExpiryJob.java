package vacademy.io.admin_core_service.features.suborg.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.faculty.dto.UserSubOrgLinkRow;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgRoleAccessService;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * Nightly sweep that enforces SOFT sub-org removals. A member removed with mode=SOFT
 * stays ACTIVE with an {@code access_till_date} in the future; once that date passes,
 * this job ends their access the way a HARD removal does: the access rows go INACTIVE,
 * and with the last of them the role that came with it is paused.
 *
 * <p>Each person is one transaction. When auth_service cannot be reached theirs rolls back
 * (they stay limited to their sub-org) and the next run tries again.
 *
 * <p>ShedLock guards against the multi-replica prod topology running the sweep more
 * than once per window.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SubOrgTeamAccessExpiryJob {

    private final FacultySubjectPackageSessionMappingRepository facultyMappingRepository;
    private final SubOrgRoleAccessService subOrgRoleAccessService;
    private final TransactionTemplate transactionTemplate;

    /** Runs at 02:30 UTC daily. */
    @Scheduled(cron = "0 30 2 * * *", zone = "UTC")
    @SchedulerLock(name = "SubOrgTeamAccessExpiryJob", lockAtMostFor = "PT15M", lockAtLeastFor = "PT1M")
    public void run() {
        runOnce();
    }

    /** Exposed so it can be triggered manually (tests / actuator). */
    public int runOnce() {
        Timestamp now = Timestamp.from(Instant.now());
        int ended = 0;
        for (UserSubOrgLinkRow due : facultyMappingRepository.findExpiredSoftRemovals(now)) {
            try {
                Integer rows = transactionTemplate.execute(tx -> {
                    int updated = facultyMappingRepository.deactivateExpiredSoftRemoval(
                            due.getUserId(), due.getSubOrgId(), now);
                    subOrgRoleAccessService.accessEndedUnderEveryParent(
                            due.getSubOrgId(), List.of(due.getUserId()), "ACCESS_DATE_PASSED");
                    return updated;
                });
                ended += rows == null ? 0 : rows;
            } catch (RuntimeException e) {
                log.error("Sub-org access of user {} to {} could not be ended, will retry next run: {}",
                        due.getUserId(), due.getSubOrgId(), e.getMessage());
            }
        }
        if (ended > 0) {
            log.info("Sub-org team access expiry sweep deactivated {} soft-removed member mapping(s)", ended);
        }
        return ended;
    }
}
