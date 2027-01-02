package vacademy.io.admin_core_service.features.fee_dues.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.fee_dues.dto.FeeDuesDTO.Lists;
import vacademy.io.admin_core_service.features.fee_dues.service.FeeDuesService;
import vacademy.io.admin_core_service.features.student_fees.service.StudentFeesAccess;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * Staff: the Overdue (due up to yesterday) and Due today lists. Same access as the Student Fees
 * page; centre staff see their own centres only. Read only.
 */
@RestController
@RequestMapping("/admin-core-service/v1/fee-dues")
@RequiredArgsConstructor
public class FeeDuesController {

    private final FeeDuesService service;
    private final StudentFeesAccess access;

    @GetMapping
    public Lists lists(@RequestAttribute("user") CustomUserDetails user, @RequestParam String instituteId) {
        return service.lists(instituteId, access.requireCentres(user, instituteId, null));
    }
}
