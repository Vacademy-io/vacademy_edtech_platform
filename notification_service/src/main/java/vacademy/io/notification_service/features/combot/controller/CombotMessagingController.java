package vacademy.io.notification_service.features.combot.controller;

import org.springframework.web.server.ResponseStatusException;
import org.springframework.beans.factory.annotation.Value;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.notification_service.features.announcements.security.InternalClientGuard;
import vacademy.io.notification_service.features.combot.dto.InactivePhonesRequest;
import vacademy.io.notification_service.features.combot.dto.InactiveUsersRequest;
import vacademy.io.notification_service.features.combot.dto.LogSequenceRequest;
import vacademy.io.notification_service.features.combot.dto.UsersByMessagesRequest;
import vacademy.io.notification_service.features.combot.dto.WhatsAppTemplateRequest;
import vacademy.io.notification_service.features.combot.dto.WhatsAppTemplateResponse;
import vacademy.io.notification_service.features.combot.service.CombotMessagingService;
import vacademy.io.notification_service.features.combot.service.MessageFilterChannelGuard;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.util.List;

/**
 * Controller for sending WhatsApp messages via Com.bot
 * Called by admin_core_service with pre-built Meta API payloads
 */
@RestController
@RequestMapping("/notification-service/v1/combot")
@RequiredArgsConstructor
@Slf4j
public class CombotMessagingController {

    private final CombotMessagingService combotMessagingService;
    private final InternalClientGuard internalClientGuard;
    /**
     * With an {@code instituteId} in the query, the user filters below answer for that institute: from one of
     * its channels when the body names a channel, else from the messages stored for it.
     */
    private final MessageFilterChannelGuard messageFilterChannelGuard;

    /**
     * {@code security.combot-filters.mode} (env COMBOT_FILTERS_MODE): the user filters below read
     * message history across institutes, so they are for signed service calls (workflow INTERNAL
     * requests). {@code log} writes {@code COMBOT_FILTER_WOULD_REFUSE} for an unsigned
     * or wrongly signed call and answers as before; {@code enforce} (default) answers 401.
     */
    @Value("${security.combot-filters.mode:enforce}")
    private String filtersMode = "enforce";

    void checkFilterCaller(String route, String clientName, String signature) {
        try {
            internalClientGuard.requireInternalClient(clientName, signature);
        } catch (ResponseStatusException refused) {
            if ("enforce".equalsIgnoreCase(filtersMode == null ? "" : filtersMode.trim())) {
                throw refused;
            }
            log.warn("COMBOT_FILTER_WOULD_REFUSE route={} reason={}", route, refused.getReason());
        }
    }

    @PostMapping("/send-template")
    public ResponseEntity<WhatsAppTemplateResponse> sendTemplateMessage(
            @RequestHeader(value = "clientName", required = false) String clientName,
            @RequestHeader(value = "Signature", required = false) String signature,
            @RequestBody WhatsAppTemplateRequest request) {
        internalClientGuard.requireInternalClient(clientName, signature);
        return combotMessagingService.sendTemplateMessage(request);
    }

    @PostMapping("/filter-adjacent-sequence")
    public ResponseEntity<List<String>> filterUsersByAdjacentSequence(
            @RequestHeader(value = "clientName", required = false) String clientName,
            @RequestHeader(value = "Signature", required = false) String signature,
            @RequestParam(value = "instituteId", required = false) String instituteId,
            @RequestBody LogSequenceRequest request) {
        checkFilterCaller("filter-adjacent-sequence", clientName, signature);
        List<String> userIds = messageFilterChannelGuard.peopleOf("filter-adjacent-sequence", instituteId,
                () -> combotMessagingService.filterUsersByStrictSequence(request),
                institute -> combotMessagingService.filterUsersByStrictSequence(request, institute));
        return ResponseEntity.ok(userIds);
    }

    @PostMapping("/filter-inactive-users")
    public ResponseEntity<List<String>> filterInactiveUsers(
            @RequestHeader(value = "clientName", required = false) String clientName,
            @RequestHeader(value = "Signature", required = false) String signature,
            @RequestParam(value = "instituteId", required = false) String instituteId,
            @RequestBody InactiveUsersRequest request) {
        checkFilterCaller("filter-inactive-users", clientName, signature);
        List<String> userIds = messageFilterChannelGuard.peopleOfChannel("filter-inactive-users", instituteId,
                request.getSenderBusinessChannelId(), () -> combotMessagingService.findInactiveUsers(request));
        return ResponseEntity.ok(userIds);
    }

    @PostMapping("/filter-users-by-messages")
    public ResponseEntity<List<String>> filterUsersByMessages(
            @RequestHeader(value = "clientName", required = false) String clientName,
            @RequestHeader(value = "Signature", required = false) String signature,
            @RequestParam(value = "instituteId", required = false) String instituteId,
            @RequestBody UsersByMessagesRequest request) {
        checkFilterCaller("filter-users-by-messages", clientName, signature);
        List<String> userIds = messageFilterChannelGuard.peopleOfChannel("filter-users-by-messages", instituteId,
                request.getSenderBusinessChannelId(), () -> combotMessagingService.findUsersByAllMessages(request));
        return ResponseEntity.ok(userIds);
    }

    /**
     * Return recipient phone numbers (channel_id) that received outgoing WhatsApp on the
     * channel within the lookback window but sent no inbound reply in that window.
     * Phone-based — unaffected by missing outgoing user_id. Used by the inactivity opt-out scan.
     */
    @PostMapping("/filter-inactive-phones")
    public ResponseEntity<List<String>> filterInactivePhones(
            @RequestHeader(value = "clientName", required = false) String clientName,
            @RequestHeader(value = "Signature", required = false) String signature,
            @RequestBody InactivePhonesRequest request) {
        internalClientGuard.requireInternalClient(clientName, signature);
        List<String> phones = combotMessagingService.findInactivePhones(request);
        return ResponseEntity.ok(phones);
    }

}
