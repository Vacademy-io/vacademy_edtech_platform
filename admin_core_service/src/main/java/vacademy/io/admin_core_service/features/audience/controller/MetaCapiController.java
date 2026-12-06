package vacademy.io.admin_core_service.features.audience.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.audience.dto.MetaCapiConfigRequest;
import vacademy.io.admin_core_service.features.audience.dto.MetaCapiEventLogDTO;
import vacademy.io.admin_core_service.features.audience.dto.MetaCapiStatusDTO;
import vacademy.io.admin_core_service.features.audience.dto.MetaCapiTestRequest;
import vacademy.io.admin_core_service.features.audience.entity.FormWebhookConnector;
import vacademy.io.admin_core_service.features.audience.entity.MetaCapiConfig;
import vacademy.io.admin_core_service.features.audience.repository.FormWebhookConnectorRepository;
import vacademy.io.admin_core_service.features.audience.repository.MetaCapiConfigRepository;
import vacademy.io.admin_core_service.features.audience.repository.MetaCapiEventLogRepository;
import vacademy.io.admin_core_service.features.audience.service.MetaCapiClient;
import vacademy.io.admin_core_service.features.audience.service.MetaCapiSenderService;
import vacademy.io.admin_core_service.features.audience.service.TokenEncryptionService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Admin endpoints for Meta conversion tracking (Conversions API for CRM). Set up once
 * per institute: one dataset id + token cover every Meta lead form of the institute,
 * including forms connected later. The admin can leave single forms out. Same base path
 * and tenant rule as MetaOAuthController: the caller must be staff of the institute.
 * The access token is write-only, no endpoint returns it.
 */
@RestController
@RequestMapping("/admin-core-service/v1/oauth/meta")
@RequiredArgsConstructor
@Slf4j
public class MetaCapiController {

    private static final int MAX_EXCLUDED_KEYS = 100;

    private final MetaCapiConfigRepository configRepository;
    private final FormWebhookConnectorRepository connectorRepository;
    private final MetaCapiEventLogRepository eventLogRepository;
    private final MetaCapiSenderService senderService;
    private final TokenEncryptionService tokenEncryptionService;
    private final InstituteAccessValidator instituteAccessValidator;
    private final ObjectMapper objectMapper;

    /** Current settings, covered forms, health and 7-day counts. */
    @GetMapping("/capi")
    public ResponseEntity<MetaCapiStatusDTO> getCapi(@RequestParam String instituteId,
                                                     @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        return ResponseEntity.ok(toStatus(instituteId));
    }

    /** Save the settings. A blank datasetId or accessToken keeps the stored one. */
    @PutMapping("/capi")
    @Auditable(
            entityType = "LEAD_CONNECTOR",
            action = "UPDATE",
            entityIdExpr = "#instituteId",
            descriptionExpr = "'updated Meta conversion tracking'")
    public ResponseEntity<MetaCapiStatusDTO> saveCapi(@RequestParam String instituteId,
                                                      @RequestBody MetaCapiConfigRequest request,
                                                      @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        MetaCapiConfig current = configRepository.findByInstituteId(instituteId).orElse(null);
        boolean enabled = Boolean.TRUE.equals(request.getEnabled());

        // Blank keeps the stored dataset id, so turning the switch off doesn't erase it.
        String datasetId;
        if (StringUtils.hasText(request.getDatasetId())) {
            datasetId = request.getDatasetId().trim();
            if (!MetaCapiClient.isValidDatasetId(datasetId)) {
                throw new VacademyException("Dataset ID should be the number shown in Events Manager (digits only).");
            }
        } else {
            datasetId = current != null ? current.getDatasetId() : null;
        }

        String tokenEnc = null;
        if (StringUtils.hasText(request.getAccessToken())) {
            String token = request.getAccessToken().trim();
            if (token.length() < 20 || token.length() > 2000 || token.chars().anyMatch(Character::isWhitespace)) {
                throw new VacademyException("That doesn't look like a Meta access token. Copy it again from "
                        + "Events Manager → dataset Settings → Conversions API.");
            }
            tokenEnc = tokenEncryptionService.encrypt(token);
        }

        List<FormWebhookConnector> forms = metaForms(instituteId);
        if (request.getExcludedConnectorIds() != null) {
            Set<String> own = forms.stream().map(FormWebhookConnector::getId).collect(Collectors.toSet());
            List<String> excluded = request.getExcludedConnectorIds().stream()
                    .filter(own::contains).distinct().toList();
            // An empty IN list is not valid SQL. No connector id is blank, so this clears every flag.
            connectorRepository.updateCapiExcluded(instituteId, excluded.isEmpty() ? List.of("") : excluded);
            forms = metaForms(instituteId);
        }

        if (enabled) {
            if (datasetId == null) throw new VacademyException("Enter the Dataset ID to turn this on.");
            if (tokenEnc == null && (current == null || !StringUtils.hasText(current.getAccessTokenEnc()))) {
                throw new VacademyException("Paste the access token to turn this on.");
            }
            if (forms.stream().allMatch(f -> Boolean.TRUE.equals(f.getCapiExcluded()))) {
                throw new VacademyException("Keep at least one Meta lead form ticked, or turn tracking off.");
            }
        }

        String stageConfigJson = stageConfigJson(request.getExcludedStatusKeys(),
                current != null ? current.getStageConfigJson() : null);

        // Saving clears an earlier TOKEN_INVALID: the sender tries again with the new settings.
        configRepository.upsertSettings(current != null ? current.getId() : UUID.randomUUID().toString(),
                instituteId, enabled, datasetId, tokenEnc, stageConfigJson,
                enabled ? MetaCapiSenderService.STATUS_ACTIVE : MetaCapiSenderService.STATUS_DISABLED);
        log.info("Meta CAPI settings saved for institute {} (enabled={})", instituteId, enabled);
        return ResponseEntity.ok(toStatus(instituteId));
    }

    /** Send one test event (shown under Events Manager → Test Events, not used for ads). */
    @PostMapping("/capi/test")
    public ResponseEntity<MetaCapiSenderService.TestOutcome> testCapi(@RequestParam String instituteId,
                                                                      @RequestBody MetaCapiTestRequest request,
                                                                      @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        if (request == null || !StringUtils.hasText(request.getTestEventCode())) {
            throw new VacademyException("Copy the test code from Events Manager → Test Events first.");
        }
        MetaCapiConfig config = configRepository.findByInstituteId(instituteId).orElse(null);
        return ResponseEntity.ok(senderService.sendTest(config, request.getTestEventCode(), request.getLeadId()));
    }

    /** The 50 most recent send-log rows of the institute, with the form each lead came from. */
    @GetMapping("/capi/log")
    public ResponseEntity<List<MetaCapiEventLogDTO>> capiLog(@RequestParam String instituteId,
                                                             @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        Map<String, String> formNames = connectorRepository.findByInstituteIdAndIsActiveTrue(instituteId).stream()
                .filter(c -> MetaCapiSenderService.VENDOR.equals(c.getVendor()))
                .collect(Collectors.toMap(FormWebhookConnector::getId, MetaCapiController::formName, (a, b) -> a));
        return ResponseEntity.ok(eventLogRepository.findTop50ByInstituteIdOrderByUpdatedAtDesc(instituteId).stream()
                .map(l -> {
                    MetaCapiEventLogDTO dto = MetaCapiEventLogDTO.from(l);
                    dto.setFormName(formNames.get(l.getConnectorId()));
                    return dto;
                })
                .toList());
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /** Active Meta lead form connectors of the institute, covered or not. */
    private List<FormWebhookConnector> metaForms(String instituteId) {
        return connectorRepository.findByInstituteIdAndIsActiveTrue(instituteId).stream()
                .filter(c -> MetaCapiSenderService.VENDOR.equals(c.getVendor()))
                .filter(c -> StringUtils.hasText(c.getPlatformFormId()))
                .sorted(Comparator.comparing(MetaCapiController::formName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private static String formName(FormWebhookConnector c) {
        return StringUtils.hasText(c.getPlatformFormName()) ? c.getPlatformFormName()
                : StringUtils.hasText(c.getPlatformFormId()) ? c.getPlatformFormId() : c.getId();
    }

    /** The excluded keys as stored JSON. Null in the request keeps what is stored. */
    private String stageConfigJson(List<String> keys, String current) {
        if (keys == null) return current;
        LinkedHashSet<String> clean = new LinkedHashSet<>();
        for (String k : keys) {
            if (StringUtils.hasText(k)) clean.add(k.trim());
        }
        if (clean.size() > MAX_EXCLUDED_KEYS) throw new VacademyException("Too many excluded statuses");
        if (clean.isEmpty()) return null;
        try {
            return objectMapper.writeValueAsString(Map.of("excluded_status_keys", new ArrayList<>(clean)));
        } catch (Exception e) {
            throw new VacademyException("Could not save the status list");
        }
    }

    private MetaCapiStatusDTO toStatus(String instituteId) {
        MetaCapiConfig c = configRepository.findByInstituteId(instituteId).orElse(null);
        long sent = 0, failed = 0, skipped = 0;
        for (Object[] row : eventLogRepository.countByStatusLast7Days(instituteId)) {
            long n = ((Number) row[1]).longValue();
            switch (String.valueOf(row[0])) {
                case "SENT" -> sent = n;
                case "FAILED" -> failed = n;
                case "SKIPPED" -> skipped = n;
                default -> { }
            }
        }
        List<MetaCapiStatusDTO.Form> forms = metaForms(instituteId).stream()
                .map(f -> MetaCapiStatusDTO.Form.builder()
                        .connectorId(f.getId())
                        .formName(formName(f))
                        .formId(f.getPlatformFormId())
                        .included(!Boolean.TRUE.equals(f.getCapiExcluded()))
                        .build())
                .toList();
        return MetaCapiStatusDTO.builder()
                .instituteId(instituteId)
                .enabled(c != null && Boolean.TRUE.equals(c.getEnabled()))
                .datasetId(c != null ? c.getDatasetId() : null)
                .hasAccessToken(c != null && StringUtils.hasText(c.getAccessTokenEnc()))
                .status(c != null ? c.getStatus() : null)
                .statusDetail(c != null ? c.getStatusDetail() : null)
                .enabledAt(c != null && c.getEnabledAt() != null ? c.getEnabledAt().toString() : null)
                .lastSentAt(c != null && c.getLastSentAt() != null ? c.getLastSentAt().toString() : null)
                .excludedStatusKeys(readExcluded(c != null ? c.getStageConfigJson() : null))
                .initialEventName(MetaCapiSenderService.INITIAL_EVENT_NAME)
                .sentLast7Days(sent)
                .failedLast7Days(failed)
                .skippedLast7Days(skipped)
                .forms(forms)
                .build();
    }

    private List<String> readExcluded(String json) {
        List<String> out = new ArrayList<>();
        if (!StringUtils.hasText(json)) return out;
        try {
            objectMapper.readTree(json).path("excluded_status_keys").forEach(n -> out.add(n.asText()));
        } catch (Exception ignored) {
            // unreadable config shows as nothing excluded, which is what the sender does too
        }
        return out;
    }
}
