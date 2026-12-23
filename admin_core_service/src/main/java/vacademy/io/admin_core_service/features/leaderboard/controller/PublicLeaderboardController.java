package vacademy.io.admin_core_service.features.leaderboard.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsAnswer;
import vacademy.io.admin_core_service.features.leaderboard.dto.LeaderboardEntryDTO;
import vacademy.io.admin_core_service.features.leaderboard.dto.LeaderboardResponseDTO;
import vacademy.io.admin_core_service.features.leaderboard.service.LeaderboardService;

/**
 * Public (no-auth) course leaderboard for the shareable, white-labelled page.
 * Lives under /public/** so it bypasses JWT auth (see ApplicationSecurityConfig).
 * Returns fully-anonymized data only (initials, points, badges — no PII).
 */
@RestController
@RequestMapping("/admin-core-service/public/leaderboard/v1")
@RequiredArgsConstructor
public class PublicLeaderboardController {

    private final LeaderboardService leaderboardService;

    /** {@code open.extra-fields.answer}: {@code full} unless the deployment says {@code minimal}. */
    @Autowired
    OpenExtraFieldsAnswer extraFields = new OpenExtraFieldsAnswer();

    @GetMapping("/course/{packageSessionId}")
    public ResponseEntity<LeaderboardResponseDTO> getPublicCourseLeaderboard(
            @PathVariable String packageSessionId,
            @RequestParam(required = false) String instituteId) {
        return ResponseEntity.ok(answer(
                leaderboardService.buildPublicCourseLeaderboard(packageSessionId, instituteId)));
    }

    /** Public, anonymized institute-WIDE leaderboard (all courses combined). */
    @GetMapping("/institute/{instituteId}")
    public ResponseEntity<LeaderboardResponseDTO> getPublicInstituteLeaderboard(
            @PathVariable String instituteId) {
        return ResponseEntity.ok(answer(leaderboardService.buildPublicInstituteLeaderboard(instituteId)));
    }

    /**
     * The board as this page receives it. With {@code minimal} it carries no account id on a row
     * and no row of the caller: the page prints rank, name, points and badges, and nobody is
     * signed in here. Each is left the way it looks on a board that has none (null, and false
     * for a row's flag).
     */
    private LeaderboardResponseDTO answer(LeaderboardResponseDTO board) {
        if (board == null || !extraFields.isMinimal()) {
            return board;
        }
        board.setCurrentUser(null);
        if (board.getEntries() != null) {
            for (LeaderboardEntryDTO row : board.getEntries()) {
                if (row != null) {
                    row.setUserId(null);
                    row.setCurrentUser(false);
                }
            }
        }
        return board;
    }
}
