package vacademy.io.admin_core_service.features.name_split;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;

/**
 * The signed-in learner's own first and last name, for prefilling the First Name / Last Name
 * boxes on Edit profile (the stored Last Name keeps "Mary Anne" / "Smith" whole). Only ever
 * the caller's own name.
 */
@RestController
@RequestMapping("/admin-core-service/learner/info/v1/name-parts")
@RequiredArgsConstructor
public class LearnerNamePartsController {

    private final PersonNameService personNameService;

    @GetMapping
    public ResponseEntity<Map<String, String>> get(@RequestAttribute("user") CustomUserDetails user,
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "fullName", required = false) String fullName) {
        NameParts parts = personNameService.resolve(user.getUserId(), instituteId, fullName);
        return ResponseEntity.ok(Map.of("first_name", parts.first(), "last_name", parts.last()));
    }
}
