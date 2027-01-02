package vacademy.io.media_service.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.media_service.dto.PrivateMediaSignRequest;
import vacademy.io.media_service.dto.PrivateMediaSignResponse;
import vacademy.io.media_service.security.PrivateMediaAccessPolicy.Caller;
import vacademy.io.media_service.security.TokenInstituteRoles;
import vacademy.io.media_service.service.PrivateMediaSignService;

import java.util.List;

/**
 * Exchanges raw private-bucket links for short-lived signed links, for signed-in callers
 * allowed to read them. See {@link PrivateMediaSignService}.
 */
@RestController
@RequestMapping("/media-service/private-media")
public class PrivateMediaController {

    @Autowired
    private PrivateMediaSignService signService;

    @PostMapping("/sign")
    public ResponseEntity<PrivateMediaSignResponse> sign(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestAttribute(value = SuperAdminAuthUtil.JWT_USER_ID_ATTRIBUTE, required = false) String tokenUserId,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody PrivateMediaSignRequest request) {
        String userId = user == null ? null : user.getUserId();
        Caller caller = new Caller(userId,
                userId != null && (tokenUserId == null || tokenUserId.equals(userId))
                        && SuperAdminAuthUtil.isSuperAdminUserId(userId),
                TokenInstituteRoles.fromAuthorizationHeader(authorization, userId));
        List<PrivateMediaSignResponse.Item> items = signService.sign(request == null ? null : request.getUrls(), caller);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new PrivateMediaSignResponse(items));
    }
}
