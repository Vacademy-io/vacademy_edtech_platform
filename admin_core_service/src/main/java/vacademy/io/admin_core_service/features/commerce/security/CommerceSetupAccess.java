package vacademy.io.admin_core_service.features.commerce.security;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Set;

/**
 * Access to the setup screens that belong to no single feature (Settings opens on
 * "any commerce feature"). The caller must be a member of the institute,
 * the institute must have at least one commerce feature, and the caller must hold one of the
 * roles. Every check is the one of {@link CommerceAccessGuard}; nothing is relaxed.
 */
@Component
@RequiredArgsConstructor
public class CommerceSetupAccess {

    /**
     * Whether the shop-wide money settings (shipping rule, checkout settings incl. COD and the
     * return policy) need an institute-wide writer ({@link #requireInstituteWide}) or any store
     * manager ({@link #require}, today's rule). Off until the owner agrees to the tightening.
     */
    public static final boolean WRITE_NEEDS_INSTITUTE_WIDE = false;

    private final CommerceAccessGuard accessGuard;

    public void require(CustomUserDetails user, String instituteId, Set<CommerceRole> allowedRoles) {
        CommerceAccessDeniedException featureDisabled = null;
        for (CommerceFeature feature : CommerceFeature.values()) {
            try {
                accessGuard.require(user, instituteId, feature, allowedRoles);
                return;
            } catch (CommerceAccessDeniedException e) {
                if (!CommerceAccessDeniedException.FEATURE_DISABLED.equals(e.getCode())) {
                    throw e;
                }
                featureDisabled = e;
            }
        }
        throw featureDisabled != null ? featureDisabled
                : new CommerceAccessDeniedException(CommerceAccessDeniedException.FEATURE_DISABLED,
                        "commerce is not enabled for this institute");
    }

    /**
     * As {@link #require}, and the caller must act for every location of the institute
     * ({@link CommerceAccessGuard#isInstituteWide}: an institute ADMIN, or a store manager or
     * accountant with an all-locations scope row). For shop-wide money settings (delivery charges,
     * cash on delivery, the return policy) that a manager limited to one store must not change.
     * Refusals in order: those of {@link #require}, then {@code INSTITUTE_WIDE_REQUIRED}.
     */
    public void requireInstituteWide(CustomUserDetails user, String instituteId, Set<CommerceRole> allowedRoles) {
        require(user, instituteId, allowedRoles);
        if (!accessGuard.isInstituteWide(user, instituteId)) {
            throw new CommerceAccessDeniedException(CommerceAccessDeniedException.INSTITUTE_WIDE_REQUIRED,
                    "this needs a manager or accountant who acts for every location");
        }
    }

    /** {@link #requireInstituteWide} when {@code instituteWide}, else {@link #require}. */
    public void requireWrite(CustomUserDetails user, String instituteId, Set<CommerceRole> allowedRoles,
                             boolean instituteWide) {
        if (instituteWide) {
            requireInstituteWide(user, instituteId, allowedRoles);
        } else {
            require(user, instituteId, allowedRoles);
        }
    }
}
