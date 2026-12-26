package vacademy.io.auth_service.feature.user.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.auth_service.feature.user.repository.UserMobileLookupDao;
import vacademy.io.auth_service.feature.user.repository.UserMobileLookupDao.MobileRow;

import java.util.List;

/**
 * Service-to-service (signed) phone lookups for whole pages of numbers. Used by admin_core to find
 * the lead behind each WhatsApp chat: about half the leads keep their number only on the account.
 */
@RestController
@RequestMapping("/auth-service/internal/user/v1/mobiles")
@RequiredArgsConstructor
public class UserMobileInternalController {

    static final int MAX_NUMBERS = 500;
    static final int MAX_USERS = 5000;

    private final UserMobileLookupDao dao;

    /** Body: phone numbers (any format, at most 500). Several people can share one number. */
    @PostMapping("/by-last10")
    public ResponseEntity<List<MobileRow>> byLast10(@RequestBody List<String> numbers) {
        if (numbers == null || numbers.size() > MAX_NUMBERS) return ResponseEntity.badRequest().build();
        return ResponseEntity.ok(dao.findByLast10(numbers));
    }

    /** Body: user ids (at most 5000). People without a number come back with last10 null. */
    @PostMapping("/by-user-ids")
    public ResponseEntity<List<MobileRow>> byUserIds(@RequestBody List<String> userIds) {
        if (userIds == null || userIds.size() > MAX_USERS) return ResponseEntity.badRequest().build();
        return ResponseEntity.ok(dao.findByUserIds(userIds));
    }
}
