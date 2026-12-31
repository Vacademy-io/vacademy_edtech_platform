package vacademy.io.notification_service.features.announcements.service.resolver;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import vacademy.io.notification_service.features.announcements.client.AuthServiceClient;

import java.util.HashSet;
import java.util.Set;

/**
 * Resolves ROLE type recipients to user IDs through auth-service
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RoleRecipientResolver implements RecipientResolver {
    
    private final AuthServiceClient authServiceClient;
    
    @Override
    public Set<String> resolve(String recipientId, String fallbackInstituteId) {
        log.debug("Resolving role: {} to users (fallback institute: {})", recipientId, fallbackInstituteId);
        
        try {
            // Prefer institute from Announcement, ignore any suffix in roleId. Still tolerate legacy "role:institute" format.
            String[] parts = recipientId.split(":");
            String roleName = parts[0];
            String instituteId = (fallbackInstituteId != null && !fallbackInstituteId.isBlank())
                    ? fallbackInstituteId
                    : (parts.length > 1 ? parts[1] : null);
            if (instituteId == null || instituteId.isBlank()) {
                log.warn("Institute ID unavailable for role resolution (roleId: {}).", recipientId);
                return new HashSet<>();
            }
            
            // IDs only: a role can hold 100K+ users
            Set<String> allUserIds = new HashSet<>(authServiceClient.getUserIdsByRole(instituteId, roleName));
            log.debug("Resolved role {} to {} users", recipientId, allUserIds.size());
            return allUserIds;
            
        } catch (Exception e) {
            log.error("Error resolving role {} to users", recipientId, e);
            return new HashSet<>();
        }
    }
    
    @Override
    public boolean canResolve(String recipientType) {
        return "ROLE".equals(recipientType);
    }
}

