package vacademy.io.admin_core_service.features.enroll_invite.service;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.PackageSessionToPaymentOptionDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.UpdateEnrollInvitePackageSessionPaymentOptionDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentPlanDTO;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionInstituteGuard;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The referral options the body of an invite route names. A payment plan in such a body can carry
 * a referral option, and a save links the stored option with that id to the invite; nothing else
 * of the option in the body is read. {@link ReferralOptionInstituteGuard} is asked about every
 * stored option a body names, with the switch and the line of the referral option routes; the
 * route in the line is {@code invite-create}, {@code invite-update} or
 * {@code invite-payment-option}.
 *
 * <p>A body that names none costs nothing. One that names an option costs one statement, which
 * reads them all; with one persistence context for the request (open-in-view) the save then finds
 * them there and sends none of its own for them. The rule costs what {@code InstituteStaffCheck}
 * costs for their institutes, and one lookup of an institute for a line. A route asks before the
 * transaction of its save begins, so a read that fails here does not end it.
 */
@Component
public class InviteReferralOptions {

    private final ReferralOptionInstituteGuard guard;
    private final ReferralOptionService options;

    public InviteReferralOptions(ReferralOptionInstituteGuard guard, ReferralOptionService options) {
        this.guard = guard;
        this.options = options;
    }

    /**
     * Call with the body of {@code POST /v1/enroll-invite} before the service stores anything.
     *
     * @throws ForbiddenException (403) when the referral option rule refuses; so do the others
     */
    public void checkCreate(CustomUserDetails user, EnrollInviteDTO body) {
        check("invite-create", user, body == null ? null : body.getPackageSessionToPaymentOptions());
    }

    /** Call with the body of {@code PUT /v1/enroll-invite/enroll-invite} before the service changes anything. */
    public void checkUpdate(CustomUserDetails user, EnrollInviteDTO body) {
        check("invite-update", user, body == null ? null : body.getPackageSessionToPaymentOptions());
    }

    /** Call with the body of {@code PUT /v1/enroll-invite/enroll-invite-payment-option} before the service changes anything. */
    public void checkPaymentOptions(CustomUserDetails user, List<UpdateEnrollInvitePackageSessionPaymentOptionDTO> body) {
        List<PackageSessionToPaymentOptionDTO> links = new ArrayList<>();
        if (body != null) {
            for (UpdateEnrollInvitePackageSessionPaymentOptionDTO invite : body) {
                if (invite == null || invite.getUpdatePaymentOptions() == null) {
                    continue;
                }
                for (UpdateEnrollInvitePackageSessionPaymentOptionDTO.UpdatePaymentOptionDTO change : invite.getUpdatePaymentOptions()) {
                    if (change != null) {
                        links.add(change.getNewPackageSessionPaymentOption());
                    }
                }
            }
        }
        check("invite-payment-option", user, links);
    }

    private void check(String route, CustomUserDetails user, List<PackageSessionToPaymentOptionDTO> links) {
        Set<String> ids = idsNamedIn(links);
        if (!ids.isEmpty()) {
            guard.checkNamedInInvite(route, user, () -> options.findAllNamed(ids));
        }
    }

    /** The id of every referral option a payment plan of these links carries: the ones a save looks up. */
    static Set<String> idsNamedIn(List<PackageSessionToPaymentOptionDTO> links) {
        Set<String> ids = new LinkedHashSet<>();
        if (links == null) {
            return ids;
        }
        for (PackageSessionToPaymentOptionDTO link : links) {
            if (link == null || link.getPaymentOption() == null || link.getPaymentOption().getPaymentPlans() == null) {
                continue;
            }
            for (PaymentPlanDTO plan : link.getPaymentOption().getPaymentPlans()) {
                if (plan != null && plan.getReferralOption() != null && StringUtils.hasText(plan.getReferralOption().getId())) {
                    ids.add(plan.getReferralOption().getId());
                }
            }
        }
        return ids;
    }
}
