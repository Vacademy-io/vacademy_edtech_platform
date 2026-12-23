package vacademy.io.notification_service.features.announcements.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.features.announcements.dto.*;
import vacademy.io.notification_service.features.announcements.enums.AnnouncementStatus;
import vacademy.io.notification_service.features.announcements.enums.ModeType;
import vacademy.io.notification_service.features.announcements.security.AnnouncementAccessGuard;
import vacademy.io.notification_service.features.announcements.security.AnnouncementStatusRule;
import vacademy.io.notification_service.features.announcements.service.AnnouncementDeliveryService;
import vacademy.io.notification_service.features.announcements.service.AnnouncementService;
import vacademy.io.notification_service.features.announcements.service.EmailConfigurationService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.validation.annotation.Validated;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/notification-service/v1/announcements")
@RequiredArgsConstructor
@Slf4j
@CrossOrigin(origins = "*")
@Validated
public class AnnouncementController {

    private final AnnouncementService announcementService;
    private final EmailConfigurationService emailConfigurationService;
    private final AnnouncementDeliveryService deliveryService;
    // Every endpoint here is a signed-in staff call and checks its caller. Services create
    // announcements through AnnouncementInternalController with service credentials.
    private final AnnouncementAccessGuard accessGuard;
    // Which status changes, deliveries and edits are for an ADMIN.
    private final AnnouncementStatusRule statusRule;

    /**
     * Create a new announcement as a staff member of the request's institute. The creator id and
     * role are taken from the caller's token (see AnnouncementAccessGuard#prepareCreateRequest).
     */
    @PostMapping
    public ResponseEntity<AnnouncementResponse> createAnnouncement(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @Valid @RequestBody CreateAnnouncementRequest request) {
        accessGuard.prepareCreateRequest(user, clientId, request);
        log.info("Creating announcement: {} for institute: {}", request.getTitle(), request.getInstituteId());

        try {
            AnnouncementResponse response = announcementService.createAnnouncement(request);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("Error creating announcement", e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Get announcement by ID
     */
    @GetMapping("/{announcementId}")
    public ResponseEntity<AnnouncementResponse> getAnnouncement(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable @NotBlank(message = "Announcement ID is required") String announcementId) {
        accessGuard.requireStaffForAnnouncement(user, clientId, announcementId);
        try {
            AnnouncementResponse response = announcementService.getAnnouncement(announcementId);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("Error getting announcement: {}", announcementId, e);
            return ResponseEntity.notFound().build();
        }
    }

    /**
     * Get announcements by institute with pagination
     */
    @GetMapping("/institute/{instituteId}")
    public ResponseEntity<Page<AnnouncementResponse>> getAnnouncementsByInstitute(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String instituteId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status) {

        accessGuard.requireStaff(user, clientId, instituteId);
        try {
            Pageable pageable = PageRequest.of(page, size);
            Page<AnnouncementResponse> response;

            if (status != null) {
                AnnouncementStatus announcementStatus = AnnouncementStatus.valueOf(status.toUpperCase());
                response = announcementService.getAnnouncementsByInstituteAndStatus(instituteId, announcementStatus, pageable);
            } else {
                response = announcementService.getAnnouncementsByInstitute(instituteId, pageable);
            }

            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("Error getting announcements for institute: {}", instituteId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Planned announcements for calendar view (admin/teacher dashboards)
     * Optional date filter using from/to (ISO LocalDateTime)
     */
    @GetMapping("/institute/{instituteId}/planned")
    public ResponseEntity<Page<AnnouncementCalendarItem>> getPlannedAnnouncements(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String instituteId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        accessGuard.requireStaff(user, clientId, instituteId);
        try {
            Pageable pageable = PageRequest.of(page, size);
            java.time.LocalDateTime fromDate = parseFlexibleDateTime(from);
            java.time.LocalDateTime toDate = parseFlexibleDateTime(to);
            return ResponseEntity.ok(announcementService.getPlannedAnnouncements(instituteId, fromDate, toDate, pageable));
        } catch (Exception e) {
            log.error("Error getting planned announcements for institute: {}", instituteId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Past announcements for calendar view (admin/teacher dashboards)
     * Optional date filter using from/to (ISO LocalDateTime)
     */
    @GetMapping("/institute/{instituteId}/past")
    public ResponseEntity<Page<AnnouncementCalendarItem>> getPastAnnouncements(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String instituteId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        accessGuard.requireStaff(user, clientId, instituteId);
        try {
            Pageable pageable = PageRequest.of(page, size);
            java.time.LocalDateTime fromDate = parseFlexibleDateTime(from);
            java.time.LocalDateTime toDate = parseFlexibleDateTime(to);
            return ResponseEntity.ok(announcementService.getPastAnnouncements(instituteId, fromDate, toDate, pageable));
        } catch (Exception e) {
            log.error("Error getting past announcements for institute: {}", instituteId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    // Accepts ISO-8601 local (yyyy-MM-dd'T'HH:mm:ss) or offset/Z timestamps (e.g., 2025-08-08T18:30:00Z)
    private java.time.LocalDateTime parseFlexibleDateTime(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return java.time.LocalDateTime.parse(value);
        } catch (java.time.format.DateTimeParseException e1) {
            try {
                return java.time.OffsetDateTime.parse(value).toLocalDateTime();
            } catch (java.time.format.DateTimeParseException e2) {
                try {
                    return java.time.Instant.parse(value).atZone(java.time.ZoneOffset.UTC).toLocalDateTime();
                } catch (java.time.format.DateTimeParseException e3) {
                    // Re-throw original to keep error context
                    throw e1;
                }
            }
        }
    }

    /**
     * Update an existing announcement before it has been delivered.
     * Blocked for ACTIVE/INACTIVE/EXPIRED/REJECTED, or SCHEDULED whose nextRunTime has passed.
     */
    @PutMapping("/{announcementId}")
    public ResponseEntity<AnnouncementResponse> updateAnnouncement(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable @NotBlank(message = "Announcement ID is required") String announcementId,
            @Valid @RequestBody CreateAnnouncementRequest request) {
        boolean byAdmin = accessGuard.prepareUpdateRequest(user, clientId, announcementId, request);
        statusRule.checkEdit(user, clientId, announcementId, request);
        try {
            AnnouncementResponse response = announcementService.updateAnnouncement(announcementId, request, byAdmin);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("Error updating announcement: {}", announcementId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Update announcement status. AnnouncementStatusRule says which changes are for an ADMIN.
     */
    @PutMapping("/{announcementId}/status")
    public ResponseEntity<AnnouncementResponse> updateAnnouncementStatus(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String announcementId,
            @RequestBody Map<String, String> statusUpdate) {
        accessGuard.requireStaffForAnnouncement(user, clientId, announcementId);
        try {
            String statusValue = statusUpdate.get("status");
            AnnouncementStatus status = AnnouncementStatus.valueOf(statusValue.toUpperCase());
            statusRule.checkStatusChange(user, clientId, announcementId, status);

            AnnouncementResponse response = announcementService.updateAnnouncementStatus(announcementId, status);
            return ResponseEntity.ok(response);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            log.error("Error updating announcement status: {}", announcementId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Delete announcement
     */
    @DeleteMapping("/{announcementId}")
    public ResponseEntity<Void> deleteAnnouncement(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String announcementId) {
        accessGuard.requireStaffForAnnouncement(user, clientId, announcementId);
        try {
            announcementService.deleteAnnouncement(announcementId);
            return ResponseEntity.noContent().build();
        } catch (Exception e) {
            log.error("Error deleting announcement: {}", announcementId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Submit announcement for approval
     */
    @PostMapping("/{announcementId}/submit-approval")
    public ResponseEntity<AnnouncementResponse> submitForApproval(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String announcementId,
            @RequestParam String submittedByRole) {
        accessGuard.requireStaffForAnnouncement(user, clientId, announcementId);
        try {
            AnnouncementResponse response = announcementService.submitForApproval(announcementId, submittedByRole);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("Error submitting announcement for approval: {}", announcementId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Approve announcement (ADMIN)
     */
    @PostMapping("/{announcementId}/approve")
    public ResponseEntity<AnnouncementResponse> approveAnnouncement(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String announcementId,
            // Ignored: the role comes from the caller's token. Kept so existing clients still bind.
            @RequestParam(required = false) String approvedByRole) {
        accessGuard.requireAdminForAnnouncement(user, clientId, announcementId);
        try {
            AnnouncementResponse response = announcementService.approveAnnouncement(announcementId, "ADMIN");
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("Error approving announcement: {}", announcementId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Get email configurations for dropdown
     */
    @GetMapping("/email-configurations/{instituteId}")
    public ResponseEntity<List<EmailConfigDTO>> getEmailConfigurations(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String instituteId) {
        accessGuard.requireStaff(user, clientId, instituteId);
        try {
            List<EmailConfigDTO> configurations = emailConfigurationService.getEmailConfigurations(instituteId);
            return ResponseEntity.ok(configurations);
        } catch (Exception e) {
            log.error("Error getting email configurations for institute: {}", instituteId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    // COMMENTED OUT - Unused endpoint (service method doesn't exist)
    // /**
    //  * Debug endpoint to check institute settings structure
    //  */
    // @GetMapping("/debug/institute-settings/{instituteId}")
    // public ResponseEntity<?> debugInstituteSettings(@PathVariable String instituteId) {
    //     try {
    //         var institute = emailConfigurationService.getInstituteSettings(instituteId);
    //         if (institute == null) {
    //             return ResponseEntity.ok(Map.of(
    //                 "instituteId", instituteId,
    //                 "error", "Institute not found",
    //                 "message", "The institute with this ID does not exist in the database"
    //             ));
    //         }
    //
    //         return ResponseEntity.ok(Map.of(
    //             "instituteId", instituteId,
    //             "instituteName", institute.getInstituteName(),
    //             "hasSettings", institute.getSetting() != null && !institute.getSetting().trim().isEmpty(),
    //             "settings", institute.getSetting() != null ? institute.getSetting() : "null",
    //             "settingsLength", institute.getSetting() != null ? institute.getSetting().length() : 0
    //         ));
    //     } catch (Exception e) {
    //         log.error("Error getting institute settings for debug: {}", instituteId, e);
    //         return ResponseEntity.badRequest().body(Map.of(
    //             "instituteId", instituteId,
    //             "error", e.getMessage(),
    //             "message", "Failed to fetch institute from admin-core-service"
    //         ));
    //     }
    // }

    // COMMENTED OUT - Unused endpoint (service method doesn't exist)
    // /**
    //  * Generate settings JSON for manual database update
    //  */
    // @PostMapping("/email-configurations/{instituteId}/generate-json")
    // public ResponseEntity<?> generateSettingsJson(
    //         @PathVariable String instituteId,
    //         @RequestBody EmailConfigDTO emailConfig) {
    //     try {
    //         String generatedJson = emailConfigurationService.generateSettingsJson(instituteId, emailConfig);
    //         return ResponseEntity.ok(Map.of(
    //             "instituteId", instituteId,
    //             "generatedSettingsJson", generatedJson,
    //             "message", "Copy this JSON and update the institute settings in the database"
    //         ));
    //     } catch (Exception e) {
    //         log.error("Error generating settings JSON for institute: {}", instituteId, e);
    //         return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    //     }
    // }

    // COMMENTED OUT - Unused endpoint (service method doesn't exist)
    // /**
    //  * Get email configuration by type
    //  */
    // @GetMapping("/email-configurations/{instituteId}/{emailType}")
    // public ResponseEntity<EmailConfigDTO> getEmailConfigurationByType(
    //         @PathVariable String instituteId,
    //         @PathVariable String emailType) {
    //     try {
    //         EmailConfigDTO configuration = emailConfigurationService.getEmailConfigurationByType(instituteId, emailType);
    //         if (configuration != null) {
    //             return ResponseEntity.ok(configuration);
    //         } else {
    //             return ResponseEntity.notFound().build();
    //         }
    //     } catch (Exception e) {
    //         log.error("Error getting email configuration for institute: {} type: {}", instituteId, emailType, e);
    //         return ResponseEntity.badRequest().build();
    //     }
    // }

    /**
     * Add new email configuration
     */
    @PostMapping("/email-configurations/{instituteId}")
    public ResponseEntity<?> addEmailConfiguration(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String instituteId,
            @RequestBody EmailConfigDTO emailConfig,
            @RequestHeader(value = "Authorization", required = false) String authToken) {
        // Staff, not ADMIN-only: non-admin roles can be given the Settings page (ui.showSettings).
        accessGuard.requireStaff(user, clientId, instituteId);
        try {
            log.info("Received request to add email configuration for institute: {}, config: {}", instituteId, emailConfig);
            log.info("Auth token provided: {}", authToken != null ? "Yes" : "No");

            // Validate required fields
            if (emailConfig.getEmail() == null || emailConfig.getEmail().trim().isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Email is required"));
            }
            if (emailConfig.getType() == null || emailConfig.getType().trim().isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Type is required"));
            }
            if (emailConfig.getName() == null || emailConfig.getName().trim().isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Name is required"));
            }

            // Extract Bearer token if present
            String token = null;
            if (authToken != null && authToken.startsWith("Bearer ")) {
                token = authToken.substring(7);
            }

            EmailConfigDTO addedConfig = emailConfigurationService.addEmailConfiguration(instituteId, emailConfig, token);
            return ResponseEntity.ok(addedConfig);
        } catch (Exception e) {
            log.error("Error adding email configuration for institute: {}", instituteId, e);
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Update an existing email configuration. The path param `{emailType}` is the
     * primary key — it is immutable. Only email/name (and any optional fields the
     * service knows how to persist) can change.
     */
    @PutMapping("/email-configurations/{instituteId}/{emailType}")
    public ResponseEntity<?> updateEmailConfiguration(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String instituteId,
            @PathVariable String emailType,
            @RequestBody EmailConfigDTO emailConfig,
            @RequestHeader(value = "Authorization", required = false) String authToken) {
        // Staff, not ADMIN-only: non-admin roles can be given the Settings page (ui.showSettings).
        accessGuard.requireStaff(user, clientId, instituteId);
        try {
            String token = null;
            if (authToken != null && authToken.startsWith("Bearer ")) {
                token = authToken.substring(7);
            }

            EmailConfigDTO updatedConfig = emailConfigurationService.updateEmailConfiguration(
                    instituteId, emailType, emailConfig, token);
            if (updatedConfig != null) {
                return ResponseEntity.ok(updatedConfig);
            }
            return ResponseEntity.notFound().build();
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("Error updating email configuration for institute: {} type: {}",
                    instituteId, emailType, e);
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Delete an email configuration by type.
     */
    @DeleteMapping("/email-configurations/{instituteId}/{emailType}")
    public ResponseEntity<?> deleteEmailConfiguration(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String instituteId,
            @PathVariable String emailType,
            @RequestHeader(value = "Authorization", required = false) String authToken) {
        // Staff, not ADMIN-only: non-admin roles can be given the Settings page (ui.showSettings).
        accessGuard.requireStaff(user, clientId, instituteId);
        try {
            String token = null;
            if (authToken != null && authToken.startsWith("Bearer ")) {
                token = authToken.substring(7);
            }

            boolean deleted = emailConfigurationService.deleteEmailConfiguration(
                    instituteId, emailType, token);
            if (deleted) {
                return ResponseEntity.noContent().build();
            }
            return ResponseEntity.notFound().build();
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("Error deleting email configuration for institute: {} type: {}",
                    instituteId, emailType, e);
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Reject announcement (ADMIN)
     */
    @PostMapping("/{announcementId}/reject")
    public ResponseEntity<AnnouncementResponse> rejectAnnouncement(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String announcementId,
            // Ignored: the role comes from the caller's token. Kept so existing clients still bind.
            @RequestParam(required = false) String rejectedByRole,
            @RequestParam(required = false) String reason) {
        accessGuard.requireAdminForAnnouncement(user, clientId, announcementId);
        try {
            AnnouncementResponse response = announcementService.rejectAnnouncement(announcementId, "ADMIN", reason);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("Error rejecting announcement: {}", announcementId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Manually trigger announcement delivery (for testing/admin use)
     */
    @PostMapping("/{announcementId}/deliver")
    public ResponseEntity<Map<String, String>> deliverAnnouncement(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String announcementId) {
        accessGuard.requireStaffForAnnouncement(user, clientId, announcementId);
        statusRule.checkDelivery(user, clientId, announcementId);
        try {
            // Guard: delivery will internally be a no-op if pending approval or rejected
            announcementService.processAnnouncementDelivery(announcementId);
            return ResponseEntity.ok(Map.of("message", "Announcement delivery initiated", "announcementId", announcementId));
        } catch (Exception e) {
            log.error("Error delivering announcement: {}", announcementId, e);
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "Failed to deliver announcement", "message", e.getMessage()));
        }
    }

    /**
     * Who an unsaved announcement would reach — the create / edit forms call this with the
     * recipients they would submit. Nothing is saved or sent.
     */
    @PostMapping("/recipients/preview")
    public ResponseEntity<RecipientPreviewResponse> previewRecipients(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @Valid @RequestBody RecipientPreviewRequest request) {
        accessGuard.requireStaff(user, clientId, request.getInstituteId());
        try {
            return ResponseEntity.ok(announcementService.previewRecipients(request));
        } catch (Exception e) {
            log.error("Error previewing recipients for institute: {}", request.getInstituteId(), e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Who a saved (e.g. scheduled) announcement would reach if it were delivered now. Unlike
     * {@code /{id}/recipients}, which lists messages already created by a send.
     */
    @GetMapping("/{announcementId}/recipients/preview")
    public ResponseEntity<RecipientPreviewResponse> previewAnnouncementRecipients(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String announcementId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        accessGuard.requireStaffForAnnouncement(user, clientId, announcementId);
        try {
            return ResponseEntity.ok(announcementService.previewRecipients(announcementId, page, size));
        } catch (Exception e) {
            log.error("Error previewing recipients for announcement: {}", announcementId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Send the announcement's email to a few test addresses (max 10). Works for drafts and saved
     * announcements alike; nothing is persisted and the real audience is not contacted.
     */
    @PostMapping("/test-send")
    public ResponseEntity<TestSendAnnouncementResponse> testSendAnnouncement(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @Valid @RequestBody TestSendAnnouncementRequest request) {
        accessGuard.requireStaff(user, clientId, request.getInstituteId());
        try {
            return ResponseEntity.ok(deliveryService.sendTestEmails(request));
        } catch (Exception e) {
            log.error("Error sending test announcement for institute: {}", request.getInstituteId(), e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Get announcement delivery statistics
     */
    @GetMapping("/{announcementId}/stats")
    public ResponseEntity<AnnouncementResponse.AnnouncementStatsResponse> getAnnouncementStats(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String announcementId) {
        accessGuard.requireStaffForAnnouncement(user, clientId, announcementId);
        try {
            return ResponseEntity.ok(announcementService.getAnnouncementStats(announcementId));
        } catch (Exception e) {
            log.error("Error getting announcement stats: {}", announcementId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * List per-recipient delivery + read/dismiss state for an announcement
     * (admin analytics: which students have seen/dismissed it)
     */
    @GetMapping("/{announcementId}/recipients")
    public ResponseEntity<Page<AnnouncementRecipientInteractionResponse>> getRecipientInteractions(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String announcementId,
            @RequestParam(required = false) String modeType,
            // Report filters: channel = EMAIL / WHATSAPP / PUSH_NOTIFICATION or an in-app mode,
            // status = DELIVERED / FAILED / PENDING.
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        accessGuard.requireStaffForAnnouncement(user, clientId, announcementId);
        try {
            ModeType mode = modeType != null ? ModeType.valueOf(modeType.toUpperCase()) : null;
            // CSV export pages through this endpoint, so allow larger pages but keep a ceiling.
            Pageable pageable = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 500));
            return ResponseEntity.ok(announcementService.getRecipientInteractions(
                    announcementId, mode, channel, status, pageable));
        } catch (Exception e) {
            log.error("Error getting recipient interactions for announcement: {}", announcementId, e);
            return ResponseEntity.badRequest().build();
        }
    }

    /**
     * Debug endpoint to check email tracking data for an announcement
     */
    @GetMapping("/{announcementId}/debug-email-tracking")
    public ResponseEntity<?> debugEmailTracking(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String announcementId) {
        accessGuard.requireStaffForAnnouncement(user, clientId, announcementId);
        try {
            return ResponseEntity.ok(announcementService.debugEmailTracking(announcementId));
        } catch (Exception e) {
            log.error("Error debugging email tracking: {}", announcementId, e);
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Test endpoint to check institute settings parsing
     */
    @GetMapping("/email-configurations/{instituteId}/test-settings")
    public ResponseEntity<?> testSettingsParsing(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String instituteId) {
        accessGuard.requireStaff(user, clientId, instituteId);
        try {
            // Use the existing getEmailConfigurations method to test parsing
            List<EmailConfigDTO> configs = emailConfigurationService.getEmailConfigurations(instituteId);

            return ResponseEntity.ok(Map.of(
                "instituteId", instituteId,
                "emailConfigurationsCount", configs.size(),
                "emailConfigurations", configs,
                "message", "Settings parsing successful"
            ));
        } catch (Exception e) {
            log.error("Error testing settings parsing for institute: {}", instituteId, e);
            return ResponseEntity.badRequest().body(Map.of("error", "Failed to parse settings: " + e.getMessage()));
        }
    }

    /**
     * Recovery endpoint to restore default email configurations
     */
    @PostMapping("/email-configurations/{instituteId}/restore-defaults")
    public ResponseEntity<?> restoreDefaultEmailConfigurations(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @PathVariable String instituteId,
            @RequestHeader(value = "Authorization", required = false) String authToken) {
        accessGuard.requireAdmin(user, clientId, instituteId);
        try {
            log.info("Restoring default email configurations for institute: {}", instituteId);

            // Extract Bearer token
            String token = null;
            if (authToken != null && authToken.startsWith("Bearer ")) {
                token = authToken.substring(7);
            }

            // Add common email configurations
            List<EmailConfigDTO> defaultConfigs = List.of(
                EmailConfigDTO.builder()
                    .email("marketing@vidyayatan.com")
                    .name("Marketing Team")
                    .type("MARKETING_EMAIL")
                    .description("Marketing and promotional emails")
                    .build(),
                EmailConfigDTO.builder()
                    .email("notifications@vidyayatan.com")
                    .name("System Notifications")
                    .type("UTILITY_EMAIL")
                    .description("System and utility notifications")
                    .build(),
                EmailConfigDTO.builder()
                    .email("info@vidyayatan.com")
                    .name("General Information")
                    .type("INFO_EMAIL")
                    .description("General information emails")
                    .build()
            );

            List<EmailConfigDTO> addedConfigs = new ArrayList<>();
            for (EmailConfigDTO config : defaultConfigs) {
                try {
                    EmailConfigDTO added = emailConfigurationService.addEmailConfiguration(instituteId, config, token);
                    addedConfigs.add(added);
                } catch (Exception e) {
                    log.warn("Failed to add default config {}: {}", config.getType(), e.getMessage());
                }
            }

            return ResponseEntity.ok(Map.of(
                "message", "Default email configurations restored",
                "addedConfigurations", addedConfigs,
                "totalAdded", addedConfigs.size()
            ));

        } catch (Exception e) {
            log.error("Error restoring default email configurations for institute: {}", instituteId, e);
            return ResponseEntity.badRequest().body(Map.of("error", "Failed to restore defaults: " + e.getMessage()));
        }
    }

    @PostMapping("/multiple")
    public ResponseEntity<String> createAnnouncements(
            @AuthenticationPrincipal CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @Valid @RequestBody List<CreateAnnouncementRequest> requests) {
        // Check every item before creating any, so a refused item never leaves the others half-sent.
        for (CreateAnnouncementRequest request : requests) {
            accessGuard.prepareCreateRequest(user, clientId, request);
        }

        for(CreateAnnouncementRequest request:requests){
            try {
                AnnouncementResponse response = announcementService.createAnnouncement(request);
            } catch (Exception e) {
                log.error("Error creating announcement", e);
            }
        }
        return ResponseEntity.ok("");
    }
}
