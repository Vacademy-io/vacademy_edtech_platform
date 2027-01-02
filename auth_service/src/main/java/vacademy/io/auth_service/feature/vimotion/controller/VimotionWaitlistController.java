package vacademy.io.auth_service.feature.vimotion.controller;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.auth_service.feature.vimotion.dto.JoinWaitlistRequest;
import vacademy.io.auth_service.feature.vimotion.dto.WaitlistCountResponse;
import vacademy.io.auth_service.feature.vimotion.dto.WaitlistStatusResponse;
import vacademy.io.auth_service.feature.vimotion.service.WaitlistService;

@RestController
@RequestMapping("/auth-service/v1/vimotion/waitlist")
public class VimotionWaitlistController {

    private static final Logger log = LoggerFactory.getLogger(VimotionWaitlistController.class);

    static final String EXTRA_FIELDS_PROPERTY = "open.extra-fields.answer";

    @Autowired
    private WaitlistService waitlistService;

    /**
     * {@code open.extra-fields.answer} (env OPEN_EXTRA_FIELDS_ANSWER): what joining the waitlist
     * and the status check answer. {@code full} (the default, and any other value) answers the
     * whole waitlist entry. {@code minimal} leaves {@code id}, {@code full_name} and
     * {@code status} empty: the waitlist page shows the position, the counts and the referral
     * code, and reads none of the three. The value is read once, when the service starts.
     */
    @Value("${open.extra-fields.answer:full}")
    String extraFieldsAnswer = "full";

    @PostConstruct
    void logExtraFieldsAnswer() {
        log.info("Fields of waitlist answers that no page reads: {}={}.",
                EXTRA_FIELDS_PROPERTY, isMinimal() ? "minimal" : "full");
    }

    @PostMapping("/join")
    public WaitlistStatusResponse join(@RequestBody JoinWaitlistRequest request) {
        return answer(waitlistService.join(
                request == null ? null : request.getFullName(),
                request == null ? null : request.getEmail(),
                request == null ? null : request.getPhoneNumber(),
                request == null ? null : request.getReferralCode(),
                request == null ? null : request.getSource()));
    }

    @GetMapping("/status")
    public WaitlistStatusResponse status(@RequestParam("email") String email) {
        return answer(waitlistService.status(email));
    }

    @GetMapping("/count")
    public WaitlistCountResponse count() {
        return WaitlistCountResponse.builder().total(waitlistService.totalCount()).build();
    }

    /** True only for the value {@code minimal}; every other value is read as {@code full}. */
    private boolean isMinimal() {
        return "minimal".equalsIgnoreCase(extraFieldsAnswer == null ? "" : extraFieldsAnswer.trim());
    }

    /**
     * A waitlist entry as these two routes answer it. With {@code minimal} the three fields the
     * page does not read are left the way they look when they hold nothing (null).
     */
    private WaitlistStatusResponse answer(WaitlistStatusResponse entry) {
        if (entry != null && isMinimal()) {
            entry.setId(null);
            entry.setFullName(null);
            entry.setStatus(null);
        }
        return entry;
    }
}
