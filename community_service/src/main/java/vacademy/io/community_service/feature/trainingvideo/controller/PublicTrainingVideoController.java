package vacademy.io.community_service.feature.trainingvideo.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.community_service.feature.trainingvideo.dto.TrainingVideoDto;
import vacademy.io.community_service.feature.trainingvideo.publicview.PublicTrainingAccessService;
import vacademy.io.community_service.feature.trainingvideo.service.TrainingVideoService;

import java.util.List;
import java.util.Map;

/**
 * The shareable training page (admin app {@code /training}), for people without an admin login:
 * <pre>
 * POST /otp/request {email}        → 200; a 6-digit code is emailed
 * POST /otp/verify  {email, code}  → {token, email, expiresAt}  (a 30-day pass, not a login)
 * GET  /videos      X-Training-Token: &lt;token&gt; → the same active videos the admin popup shows
 * </pre>
 */
@RestController
@RequestMapping("/community-service/public/v1/training")
public class PublicTrainingVideoController {

    public static final String TOKEN_HEADER = "X-Training-Token";

    @Autowired
    private PublicTrainingAccessService access;
    @Autowired
    private TrainingVideoService videos;

    @Data
    public static class OtpBody {
        private String email;
        private String code;
    }

    @PostMapping("/otp/request")
    public ResponseEntity<Map<String, Object>> requestCode(HttpServletRequest http, @RequestBody OtpBody body) {
        access.requestCode(body == null ? null : body.getEmail(), http);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(Map.of("sent", true));
    }

    @PostMapping("/otp/verify")
    public ResponseEntity<Map<String, Object>> verifyCode(HttpServletRequest http, @RequestBody OtpBody body) {
        Map<String, Object> answer = access.verifyCode(body == null ? null : body.getEmail(),
                body == null ? null : body.getCode(), http);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(answer);
    }

    @GetMapping("/videos")
    public ResponseEntity<List<TrainingVideoDto>> videos(
            @RequestHeader(name = TOKEN_HEADER, required = false) String token) {
        access.requireViewer(token);
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(videos.listActive(null));
    }
}
