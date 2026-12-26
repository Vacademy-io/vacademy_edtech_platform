package vacademy.io.admin_core_service.features.learner.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.learner.dto.*;
import vacademy.io.admin_core_service.features.learner.service.SubOrgLearnerService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

@RestController
@RequestMapping("/admin-core-service/sub-org/v1")
public class SubOrgLearnerController {

    @Autowired
    private SubOrgLearnerService subOrgLearnerService;

    /** Limits every sub-org-keyed read to the channel partners the caller is assigned to.
     *  Root / true institute admins are unrestricted. */
    @Autowired
    private SubOrgAccessScopeService subOrgAccessScopeService;

    @Autowired
    private InstituteAccessValidator instituteAccessValidator;

    /** Sub-organization reads: an admin of that sub-organization, or staff of its parent institute. */
    @Autowired
    private vacademy.io.admin_core_service.core.security.StaffRouteGuard staffRouteGuard;

    @Autowired
    private vacademy.io.admin_core_service.features.suborg.service.SubOrgBulkMemberService subOrgBulkMemberService;


    @GetMapping("/members")
    public ResponseEntity<SubOrgResponseDTO> getUsersByPackageAndSubOrg(
            @RequestParam("package_session_id") String packageSessionId,
            @RequestParam("sub_org_id") String subOrgId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {

        staffRouteGuard.stagedSubOrgAdminOrStaff("subOrgs.members", user, subOrgId, null);
        subOrgAccessScopeService.assertNotCrossSubOrg(user, subOrgId);
        SubOrgResponseDTO response = subOrgLearnerService
                .getUsersByPackageSessionAndSubOrg(packageSessionId, subOrgId);
        
        return ResponseEntity.ok(response);
    }
    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.centre.service.CollectionRights collectionRights;

    @PostMapping("/add-member")
    public ResponseEntity<SubOrgEnrollResponseDTO> enrollLearner(
            @RequestBody SubOrgEnrollRequestDTO request,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {

        requireCanAddMember(user, request);
        // For admins of the sub-organization as well: they need not be an ADMIN of the institute.
        instituteAccessValidator.guardRolesOfNewPeople(user, request.getInstituteId(),
                request.getUser() == null ? null : request.getUser().getRoles());
        // The payment rule (CENTRE_SETTING.centreCollection) is only watched here: a payment
        // recorded while enrolling is logged when the rule would refuse it, never refused.
        if (collectionRights != null && request != null && "OFFLINE".equalsIgnoreCase(request.getPaymentMode())) {
            collectionRights.watch("subOrgs.addMember", user, vacademy.io.admin_core_service.features.centre.service.CollectionRights.Action.RECORD_PAYMENT,
                    vacademy.io.admin_core_service.features.centre.service.CollectionRights.Target.centre(request.getInstituteId(), request.getSubOrgId()), null);
        }
        SubOrgEnrollResponseDTO response = subOrgLearnerService.enrollLearnerToSubOrg(request,user);

        return ResponseEntity.ok(response);
    }

    /**
     * Adding a member: a platform super-admin, an admin of this sub-organization (the learner
     * portal's team page), or staff of the institute (admin dashboard, assistant tools) who is
     * not limited to other sub-organizations.
     */
    private void requireCanAddMember(CustomUserDetails user, SubOrgEnrollRequestDTO request) {
        if (request == null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        requireSubOrgAdminOrStaff(user, request.getSubOrgId(), request.getInstituteId());
    }

    /** Platform super-admin, an admin of this sub-organization, or institute staff not limited to other sub-orgs. */
    private void requireSubOrgAdminOrStaff(CustomUserDetails user, String subOrgId, String instituteId) {
        if (user == null || !StringUtils.hasText(user.getUserId())) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "Only staff of this institute can add members");
        }
        if (isSuperAdmin(user)
                || subOrgLearnerService.isActiveAdminOfSubOrg(user.getUserId(), subOrgId, instituteId)) {
            return;
        }
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        subOrgAccessScopeService.assertNotCrossSubOrg(user, subOrgId);
    }

    /**
     * Parent-institute staff adding many learners to one batch of a sub-organization (the
     * sub-org page's Learners tab). A learner already ACTIVE in the batch is moved into the
     * sub-org instead of being enrolled a second time. Answers per learner.
     */
    @PostMapping("/bulk-add-members")
    public ResponseEntity<vacademy.io.admin_core_service.features.suborg.dto.SubOrgBulkMembersResponseDTO> bulkAddMembers(
            @RequestBody vacademy.io.admin_core_service.features.suborg.dto.SubOrgBulkAddMembersRequestDTO request,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {
        if (request == null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        requireStaffManagingSubOrg(user, request.getSubOrgId(), request.getInstituteId());
        return ResponseEntity.ok(subOrgBulkMemberService.addMembers(request, user));
    }

    /**
     * Moves learners' existing ACTIVE enrollments into a sub-organization (students list →
     * select → Move to sub-org). Answers per learner.
     */
    @PostMapping("/move-members")
    public ResponseEntity<vacademy.io.admin_core_service.features.suborg.dto.SubOrgBulkMembersResponseDTO> moveMembers(
            @RequestBody vacademy.io.admin_core_service.features.suborg.dto.SubOrgMoveMembersRequestDTO request,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {
        if (request == null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        requireStaffManagingSubOrg(user, request.getSubOrgId(), request.getInstituteId());
        return ResponseEntity.ok(subOrgBulkMemberService.moveMembers(request, user));
    }

    /**
     * Staff of the parent institute (or a platform super-admin) who may see this sub-org and
     * hold the Sub-Organizations "manage team" capability. Sub-org admins on the learner portal
     * keep using add-member one by one.
     */
    private void requireStaffManagingSubOrg(CustomUserDetails user, String subOrgId, String instituteId) {
        if (!StringUtils.hasText(subOrgId) || !StringUtils.hasText(instituteId)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "sub_org_id and institute_id are required");
        }
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        subOrgAccessScopeService.assertCanAccessSubOrg(user, subOrgId, instituteId);
        subOrgAccessScopeService.assertRolePermission(user, instituteId, SubOrgAccessScopeService.PERM_MANAGE_TEAM);
    }

    /**
     * Seat usage of one batch for the learner portal team page (used / total seats, plus the
     * institute email to ask for more). Same access as adding a member.
     */
    @GetMapping("/seat-usage")
    public ResponseEntity<vacademy.io.admin_core_service.features.suborg.dto.SeatUsageDTO> getSeatUsage(
            @RequestParam("package_session_id") String packageSessionId,
            @RequestParam("sub_org_id") String subOrgId,
            @RequestParam("institute_id") String instituteId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {
        requireSubOrgAdminOrStaff(user, subOrgId, instituteId);
        return ResponseEntity.ok(
                subOrgLearnerService.getSeatUsageForPortal(subOrgId, instituteId, packageSessionId));
    }

    @Autowired
    private vacademy.io.admin_core_service.features.centre.service.CentreFeePlanEnrolment centreFeePlanEnrolment;

    /**
     * The fee plans that may be chosen when adding a learner of this sub-organization to one
     * batch: what add-member accepts as {@code payment_option_id} for it. Disabled and empty
     * unless the institute has turned the choice on. Same access as adding a member.
     */
    @GetMapping("/fee-plan-options")
    public ResponseEntity<CentreFeePlanOptionsDTO> getFeePlanOptions(
            @RequestParam("subOrgId") String subOrgId,
            @RequestParam("instituteId") String instituteId,
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {
        requireSubOrgAdminOrStaff(user, subOrgId, instituteId);
        return ResponseEntity.ok(centreFeePlanEnrolment.options(instituteId, subOrgId, packageSessionId));
    }

    private static boolean isSuperAdmin(CustomUserDetails user) {
        try {
            SuperAdminAuthUtil.requireSuperAdmin(user);
            return true;
        } catch (VacademyException e) {
            return false;
        }
    }

    @PostMapping("/terminate-member")
    public ResponseEntity<SubOrgTerminateResponseDTO> terminateLearners(
            @RequestBody SubOrgTerminateRequestDTO request,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {

        staffRouteGuard.stagedSubOrgAdminOrStaff("subOrgs.terminateMember", user,
                request == null ? null : request.getSubOrgId(), null);
        SubOrgTerminateResponseDTO response = subOrgLearnerService.terminateLearners(request,user);

        return ResponseEntity.ok(response);
    }

    @GetMapping("/member-admin-details")
    public ResponseEntity<UserAdminDetailsResponseDTO> getAdminDetailsByUserId(
            @RequestParam("userId") String userId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {

        staffRouteGuard.stagedSelfOrSubOrgAdminOrStaff("subOrgs.memberAdminDetails", user, userId);
        UserAdminDetailsResponseDTO response = subOrgLearnerService.getAdminDetailsByUserId(userId);

        return ResponseEntity.ok(response);
    }
    @GetMapping("/sub-org-admins")
    public ResponseEntity<SubOrgAdminsResponseDTO> getSubOrgAdmins(
            @RequestParam("userId") String userId,
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestParam("subOrgId") String subOrgId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {

        staffRouteGuard.stagedSubOrgAdminOrStaff("subOrgs.subOrgAdmins", user, subOrgId, null);
        subOrgAccessScopeService.assertNotCrossSubOrg(user, subOrgId);
        SubOrgAdminsResponseDTO response = subOrgLearnerService.getSubOrgAdmins(userId, packageSessionId, subOrgId);

        return ResponseEntity.ok(response);
    }

    /**
     * Sub-orgs already present in a package session, with their admins (name + email).
     * Drives the sub-org picker in the admin "Enroll Learner" wizard, shown only for package
     * sessions flagged {@code is_org_associated}.
     */
    @GetMapping("/by-package-session")
    public ResponseEntity<java.util.List<vacademy.io.admin_core_service.features.learner.dto.PackageSessionSubOrgDTO>> getSubOrgsByPackageSession(
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {

        staffRouteGuard.stagedSubOrgAdminOrStaffOfBatch("subOrgs.byPackageSession", user, packageSessionId);
        return ResponseEntity.ok(subOrgLearnerService.getSubOrgsByPackageSession(packageSessionId));
    }

    /**
     * Search box of the same picker: sub-orgs anywhere in the institute whose name contains
     * {@code search} (at least 2 characters), so an organization with no member in the batch yet
     * can still be picked. Limited to the sub-orgs the caller may see.
     */
    @GetMapping("/search")
    public ResponseEntity<java.util.List<vacademy.io.admin_core_service.features.learner.dto.PackageSessionSubOrgDTO>> searchSubOrgs(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("search") String search,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {

        staffRouteGuard.stagedSubOrgAdminOrStaff("subOrgs.search", user, null, null, instituteId,
                () -> instituteId == null ? java.util.List.of() : java.util.List.of(instituteId),
                () -> instituteAccessValidator.validateUserAccess(user, instituteId));
        java.util.List<String> visible = subOrgAccessScopeService.resolveVisibleSubOrgIds(user, instituteId);
        return ResponseEntity.ok(subOrgLearnerService.searchInstituteSubOrgs(instituteId, search, visible));
    }

    @GetMapping("/all-admins")
    public ResponseEntity<SubOrgAdminsResponseDTO> getAllAdminsBySubOrg(
            @RequestParam("subOrgId") String subOrgId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {

        staffRouteGuard.stagedSubOrgAdminOrStaff("subOrgs.allAdmins", user, subOrgId, null);
        subOrgAccessScopeService.assertNotCrossSubOrg(user, subOrgId);
        SubOrgAdminsResponseDTO response = subOrgLearnerService.getAllAdminsBySubOrg(subOrgId);

        return ResponseEntity.ok(response);
    }

}
