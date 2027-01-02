package vacademy.io.admin_core_service.features.fee_dues.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.fee_dues.dto.FeeDuesDTO.LearnerDues;
import vacademy.io.admin_core_service.features.fee_dues.service.FeeDuesService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/** The calling learner's own unpaid fees, and whether the dashboard should pop them up. */
@RestController
@RequestMapping("/admin-core-service/learner/v1/fee-dues")
@RequiredArgsConstructor
public class FeeDuesLearnerController {

    private final FeeDuesService service;
    private final InstituteAccessValidator instituteAccessValidator;
    private final AuthService authService;

    @GetMapping
    public LearnerDues mine(@RequestAttribute("user") CustomUserDetails user, @RequestParam String instituteId) {
        instituteAccessValidator.requireInstituteMemberOrSuperAdmin(user, instituteId);
        UserDTO me = null;
        try {
            List<UserDTO> found = authService.getUsersFromAuthServiceByUserIds(List.of(user.getUserId()));
            if (!found.isEmpty()) me = found.get(0);
        } catch (Exception ignored) {
            // name and username only fill the wording and the membership link
        }
        if (me == null) {
            me = new UserDTO();
            me.setId(user.getUserId());
            me.setUsername(user.getUsername());
        }
        return service.forLearner(instituteId, me);
    }
}
