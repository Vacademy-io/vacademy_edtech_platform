package vacademy.io.admin_core_service.features.institute.service.setting;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.admin_core_service.features.institute.dto.settings.WhatsAppProviderCredentialsRequest;
import vacademy.io.admin_core_service.features.institute.dto.settings.SwitchWhatsAppProviderRequest;
import vacademy.io.admin_core_service.features.institute.dto.settings.WhatsAppProviderStatusResponse;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.util.PublicSettingRedactor;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class WhatsAppSettingService {

    /** Where messages for a provider are sent (WATI, Com.bot); Meta's address is fixed. */
    private static final List<String> PROVIDER_ADDRESS_FIELDS = List.of("apiUrl", "api_url");

    /** Marks {@code meta} as connected through Meta's sign-up window ({@link ConnectedWhatsAppNumber}). */
    static final String CONNECTED_VIA = "connected_via";
    static final String EMBEDDED_SIGNUP = "EMBEDDED_SIGNUP";

    private final InstituteRepository instituteRepository;
    private final ObjectMapper objectMapper;
    private final InstituteSettingWriter instituteSettingWriter;

    /**
     * Gets the current status of configured and active WhatsApp providers for an
     * institute, with the provider keys left blank.
     */
    public WhatsAppProviderStatusResponse getProviderStatus(String instituteId) {
        return readProviderStatus(instituteId, false);
    }

    /** The same with the provider keys, for the institute's admins: their settings form shows and edits them. */
    public WhatsAppProviderStatusResponse getProviderStatusWithKeys(String instituteId) {
        return readProviderStatus(instituteId, true);
    }

    private WhatsAppProviderStatusResponse readProviderStatus(String instituteId, boolean withKeys) {
        Institute institute = getInstitute(instituteId);
        JsonNode root = getSettingNode(institute.getSetting());

        JsonNode settingsMap = root.has("setting") ? root.get("setting") : root;
        JsonNode utilityWhatsapp = settingsMap.path("WHATSAPP_SETTING").path("data").path("UTILITY_WHATSAPP");

        String activeProvider = utilityWhatsapp.path("provider").asText("META").toUpperCase();

        boolean hasCombot = isConfigured(utilityWhatsapp, "combot", "apiKey");
        boolean hasWati = isConfigured(utilityWhatsapp, "wati", "apiKey");
        boolean hasMeta = isConfigured(utilityWhatsapp, "meta", "access_token");
        // A connected number's token belongs to Vacademy's app: nobody types it in, so nobody is shown it.
        boolean metaWithKeys = withKeys && !isConnectedNumber(utilityWhatsapp);

        return WhatsAppProviderStatusResponse.builder()
                .instituteId(instituteId)
                .activeProvider(activeProvider)
                .providers(List.of(
                        WhatsAppProviderStatusResponse.ProviderDetails.builder()
                                .name("COMBOT")
                                .isConfigured(hasCombot)
                                .isActive("COMBOT".equals(activeProvider))
                                .credentials(extractCredentials(utilityWhatsapp, "combot", withKeys))
                                .savedKeys(savedKeys(utilityWhatsapp.path("combot")))
                                .build(),
                        WhatsAppProviderStatusResponse.ProviderDetails.builder()
                                .name("WATI")
                                .isConfigured(hasWati)
                                .isActive("WATI".equals(activeProvider))
                                .credentials(extractCredentials(utilityWhatsapp, "wati", withKeys))
                                .savedKeys(savedKeys(utilityWhatsapp.path("wati")))
                                .build(),
                        WhatsAppProviderStatusResponse.ProviderDetails.builder()
                                .name("META")
                                .isConfigured(hasMeta)
                                .isActive("META".equals(activeProvider))
                                .credentials(extractCredentials(utilityWhatsapp, "meta", metaWithKeys))
                                .savedKeys(savedKeys(utilityWhatsapp.path("meta")))
                                .build()))
                .build();
    }

    /**
     * Switches the active WhatsApp provider.
     */
    @Transactional
    @org.springframework.cache.annotation.CacheEvict(value = { "openInstituteDetails",
            "openInstituteDetailsNonBatches" }, key = "#instituteId")
    public void switchProvider(String instituteId, SwitchWhatsAppProviderRequest request) {
        String newProvider = request.getNewProvider().toUpperCase();

        if (!List.of("COMBOT", "WATI", "META").contains(newProvider)) {
            throw new VacademyException("Invalid provider type. Allowed types: COMBOT, WATI, META.");
        }

        Institute institute = getInstitute(instituteId);
        ObjectNode root = getMutableSettingNode(institute.getSetting());
        ObjectNode utilityWhatsapp = getOrCreateUtilityWhatsappNode(root);

        // Check if the requested provider is actually configured
        if (newProvider.equals("WATI") && !isConfigured(utilityWhatsapp, "wati", "apiKey")) {
            throw new VacademyException("Cannot switch to WATI. Credentials are not configured or missing 'apiKey'.");
        }
        if (newProvider.equals("COMBOT") && !isConfigured(utilityWhatsapp, "combot", "apiKey")) {
            throw new VacademyException("Cannot switch to COMBOT. Credentials are not configured or missing 'apiKey'.");
        }
        if (newProvider.equals("META") && !isConfigured(utilityWhatsapp, "meta", "access_token")) {
            throw new VacademyException(
                    "Cannot switch to META. Credentials are not configured or missing 'access_token'.");
        }

        utilityWhatsapp.put("provider", newProvider);
        saveSettings(institute, root);
        log.info("Institute {} successfully switched active WhatsApp Provider to {}", instituteId, newProvider);
    }

    /**
     * Updates or Adds credentials for a given WhatsApp provider. A key that comes back blank keeps the
     * stored one, because {@link #getProviderStatus} shows it blank; a changed provider address needs the
     * key to be entered again.
     */
    @Transactional
    @org.springframework.cache.annotation.CacheEvict(value = { "openInstituteDetails",
            "openInstituteDetailsNonBatches" }, key = "#instituteId")
    public void updateCredentials(String instituteId, WhatsAppProviderCredentialsRequest request) {
        String providerName = request.getProviderName().toLowerCase();

        if (!List.of("combot", "wati", "meta").contains(providerName)) {
            throw new VacademyException("Invalid provider name. Allowed: combot, wati, meta.");
        }

        Institute institute = getInstitute(instituteId);
        ObjectNode root = getMutableSettingNode(institute.getSetting());
        ObjectNode utilityWhatsapp = getOrCreateUtilityWhatsappNode(root);

        refuseForConnectedNumber(utilityWhatsapp, providerName);

        // Fetch or create the particular provider node
        ObjectNode providerNode;
        if (utilityWhatsapp.has(providerName)) {
            providerNode = (ObjectNode) utilityWhatsapp.get(providerName);
        } else {
            providerNode = utilityWhatsapp.putObject(providerName);
        }

        Map<String, String> sent = request.getCredentials() == null ? Map.of() : request.getCredentials();
        requireKeysForNewAddress(providerNode, sent);

        // Apply new credentials
        for (Map.Entry<String, String> entry : sent.entrySet()) {
            if (isBlank(entry.getValue()) && holdsKey(providerNode, entry.getKey())) {
                continue;
            }
            providerNode.put(entry.getKey(), entry.getValue());
        }

        saveSettings(institute, root);
        log.info("Updated configured WhatsApp credentials for provider '{}' in Institute '{}'", providerName,
                instituteId);
    }

    /**
     * Removes the configured credentials for a provider.
     * If the provider was currently active, the system falls back to the next
     * available one.
     */
    @Transactional
    @org.springframework.cache.annotation.CacheEvict(value = { "openInstituteDetails",
            "openInstituteDetailsNonBatches" }, key = "#instituteId")
    public void removeCredentials(String instituteId, String providerName) {
        providerName = providerName.toLowerCase();

        if (!List.of("combot", "wati", "meta").contains(providerName)) {
            throw new VacademyException("Invalid provider name. Allowed: combot, wati, meta.");
        }

        Institute institute = getInstitute(instituteId);
        ObjectNode root = getMutableSettingNode(institute.getSetting());
        ObjectNode utilityWhatsapp = getOrCreateUtilityWhatsappNode(root);

        refuseForConnectedNumber(utilityWhatsapp, providerName);

        // Step 1: Remove the provider credentials entirely from JSON
        if (utilityWhatsapp.has(providerName)) {
            utilityWhatsapp.remove(providerName);
        }

        // Step 2: Fallback logic - If we just deleted the Active Provider, we MUST
        // switch!
        String activeProvider = utilityWhatsapp.path("provider").asText("META").toLowerCase();

        if (activeProvider.equals(providerName)) {
            // Find another configured provider
            boolean hasCombot = isConfigured(utilityWhatsapp, "combot", "apiKey");
            boolean hasWati = isConfigured(utilityWhatsapp, "wati", "apiKey");
            boolean hasMeta = isConfigured(utilityWhatsapp, "meta", "access_token");

            String newActive = "";
            if (hasCombot)
                newActive = "COMBOT";
            else if (hasWati)
                newActive = "WATI";
            else if (hasMeta)
                newActive = "META";

            utilityWhatsapp.put("provider", newActive); // if all empty, will be ""
            log.info("Active provider was deleted! Auto-falling back to: {}", newActive.isEmpty() ? "NONE" : newActive);
        }

        saveSettings(institute, root);
        log.info("Successfully removed WhatsApp credentials for '{}' in Institute '{}'", providerName, instituteId);
    }

    // --- Numbers connected through Meta's sign-up window ---

    /** The connected number, or empty when there is none or its keys were typed in by hand. */
    @Transactional
    public Optional<ConnectedWhatsAppNumber> connectedNumber(String instituteId) {
        JsonNode utilityWhatsapp = utilityWhatsapp(getInstitute(instituteId));
        if (!isConnectedNumber(utilityWhatsapp)) {
            return Optional.empty();
        }
        JsonNode meta = utilityWhatsapp.path("meta");
        return Optional.of(new ConnectedWhatsAppNumber(meta.path("access_token").asText(""),
                meta.path("app_id").asText(""), meta.path("wabaId").asText(""),
                meta.path("phoneNumberId").asText(""), meta.path("display_number").asText(""),
                meta.path("verified_name").asText(""), meta.path("registration_pin_secret").asText(""),
                meta.path("connected_at").asText(""), meta.path("on_phone_app").asBoolean(false),
                meta.path("phone_sync").asText("")));
    }

    /**
     * Whether any WhatsApp provider is set up, in any of the shapes older institutes have. Such an
     * institute is never connected through the sign-up window: its messages must keep going out as they do.
     */
    @Transactional
    public boolean hasAnyProvider(String instituteId) {
        return hasAnyProvider(getInstitute(instituteId));
    }

    private boolean hasAnyProvider(Institute institute) {
        JsonNode data = whatsappData(institute);
        return holdsAnyKey(data.path("UTILITY_WHATSAPP")) || holdsAnyKey(data.path("UTILITY_META_WHATSAPP"));
    }

    /** Keys typed in by hand need no entry in the messaging service, so it cannot answer this alone. */
    @Transactional
    public boolean isNumberInAnotherInstitute(String instituteId, String phoneNumberId) {
        return instituteRepository.isInAnotherInstitutesSettings(instituteId, "\"" + phoneNumberId + "\"");
    }

    /** Refuses when a provider was set up in the meantime, so it never writes over one. */
    @Transactional
    @org.springframework.cache.annotation.CacheEvict(value = { "openInstituteDetails",
            "openInstituteDetailsNonBatches" }, key = "#instituteId")
    public void saveConnectedNumber(String instituteId, ConnectedWhatsAppNumber number) {
        Institute institute = getInstituteLocked(instituteId);
        if (hasAnyProvider(institute)) {
            throw new VacademyException(HttpStatus.CONFLICT, "This institute already has WhatsApp set up");
        }
        ObjectNode root = getMutableSettingNode(institute.getSetting());
        ObjectNode utilityWhatsapp = getOrCreateUtilityWhatsappNode(root);
        ObjectNode meta = utilityWhatsapp.putObject("meta");
        meta.put(CONNECTED_VIA, EMBEDDED_SIGNUP);
        meta.put("access_token", number.accessToken());
        meta.put("app_id", number.appId());
        // No app_secret: it is the platform's, and stays out of an institute's settings.
        meta.put("phoneNumberId", number.phoneNumberId());
        meta.put("wabaId", number.accountId());
        meta.put("display_number", number.displayNumber());
        meta.put("verified_name", number.verifiedName());
        // The name ends in "secret" so every reader that blanks credentials blanks it.
        meta.put("registration_pin_secret", number.pin());
        meta.put("connected_at", number.connectedAt());
        if (number.onPhoneApp()) {
            meta.put("on_phone_app", true);
        }
        utilityWhatsapp.put("provider", "META");
        saveSettings(institute, root);
        log.info("WhatsApp number {} connected for institute {}", number.phoneNumberId(), instituteId);
    }

    @Transactional
    @org.springframework.cache.annotation.CacheEvict(value = { "openInstituteDetails",
            "openInstituteDetailsNonBatches" }, key = "#instituteId")
    public void removeConnectedNumber(String instituteId) {
        Institute institute = getInstituteLocked(instituteId);
        ObjectNode root = getMutableSettingNode(institute.getSetting());
        ObjectNode utilityWhatsapp = getOrCreateUtilityWhatsappNode(root);
        if (!isConnectedNumber(utilityWhatsapp)) {
            return;
        }
        utilityWhatsapp.remove("meta");
        if ("META".equalsIgnoreCase(utilityWhatsapp.path("provider").asText(""))) {
            utilityWhatsapp.put("provider", "");
        }
        saveSettings(institute, root);
    }

    @Transactional
    public void savePhoneSync(String instituteId, String phoneSync) {
        Institute institute = getInstituteLocked(instituteId);
        ObjectNode root = getMutableSettingNode(institute.getSetting());
        ObjectNode utilityWhatsapp = getOrCreateUtilityWhatsappNode(root);
        if (isConnectedNumber(utilityWhatsapp)) {
            ((ObjectNode) utilityWhatsapp.path("meta")).put("phone_sync", phoneSync);
            saveSettings(institute, root);
        }
    }

    private static boolean isConnectedNumber(JsonNode utilityWhatsapp) {
        return EMBEDDED_SIGNUP.equals(utilityWhatsapp.path("meta").path(CONNECTED_VIA).asText(""));
    }

    private static void refuseForConnectedNumber(JsonNode utilityWhatsapp, String providerName) {
        if ("meta".equals(providerName) && isConnectedNumber(utilityWhatsapp)) {
            throw new VacademyException(HttpStatus.CONFLICT,
                    "This number was connected with Facebook. Disconnect it first");
        }
    }

    /** A key at any depth: older settings keep them beside {@code provider} instead of under its name. */
    private static boolean holdsAnyKey(JsonNode node) {
        if (!node.isObject()) {
            return false;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            JsonNode value = field.getValue();
            if (value.isObject() ? holdsAnyKey(value)
                    : PublicSettingRedactor.isSecretFieldName(field.getKey()) && !isBlank(value.asText(""))) {
                return true;
            }
        }
        return false;
    }

    private JsonNode whatsappData(Institute institute) {
        JsonNode root = getSettingNode(institute.getSetting());
        JsonNode settingsMap = root.has("setting") ? root.get("setting") : root;
        return settingsMap.path("WHATSAPP_SETTING").path("data");
    }

    private JsonNode utilityWhatsapp(Institute institute) {
        return whatsappData(institute).path("UTILITY_WHATSAPP");
    }

    // --- Helper Methods ---

    /** Locks the row: two saves at once would each miss the other's change. */
    private Institute getInstituteLocked(String instituteId) {
        return instituteRepository.findByIdForUpdate(instituteId)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Institute not found"));
    }

    private Institute getInstitute(String instituteId) {
        return instituteRepository.findById(instituteId)
                .orElseThrow(() -> new VacademyException("Institute Not Found: " + instituteId));
    }

    private JsonNode getSettingNode(String settingJson) {
        if (settingJson == null || settingJson.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(settingJson);
        } catch (JsonProcessingException e) {
            log.warn("Corrupted setting JSON for institute, returning empty object", e);
            return objectMapper.createObjectNode();
        }
    }

    private ObjectNode getMutableSettingNode(String settingJson) {
        return (ObjectNode) getSettingNode(settingJson);
    }

    private ObjectNode getOrCreateUtilityWhatsappNode(ObjectNode root) {
        ObjectNode settingsMap;
        if (root.has("setting")) {
            settingsMap = (ObjectNode) root.get("setting");
        } else {
            settingsMap = root;
        }

        ObjectNode whatsappSetting;
        if (settingsMap.has("WHATSAPP_SETTING")) {
            whatsappSetting = (ObjectNode) settingsMap.get("WHATSAPP_SETTING");
        } else {
            whatsappSetting = settingsMap.putObject("WHATSAPP_SETTING");
        }

        ObjectNode dataNode;
        if (whatsappSetting.has("data")) {
            dataNode = (ObjectNode) whatsappSetting.get("data");
        } else {
            dataNode = whatsappSetting.putObject("data");
        }

        if (dataNode.has("UTILITY_WHATSAPP")) {
            return (ObjectNode) dataNode.get("UTILITY_WHATSAPP");
        } else {
            return dataNode.putObject("UTILITY_WHATSAPP");
        }
    }

    /**
     * A stored key is only ever used with the address it was saved for. The webhook's own secret is not
     * sent to that address, and the form does not show it, so it is kept without being asked for.
     */
    private static void requireKeysForNewAddress(JsonNode providerNode, Map<String, String> sent) {
        boolean newAddress = PROVIDER_ADDRESS_FIELDS.stream().anyMatch(field -> !isBlank(sent.get(field))
                && !sent.get(field).trim().equals(providerNode.path(field).asText("").trim()));
        if (!newAddress) {
            return;
        }
        providerNode.fieldNames().forEachRemaining(field -> {
            boolean sentToAddress = !field.toLowerCase(Locale.ROOT).startsWith("webhook");
            if (sentToAddress && holdsKey(providerNode, field) && isBlank(sent.get(field))) {
                throw new VacademyException(HttpStatus.BAD_REQUEST,
                        "Enter the API key again when you change the API URL");
            }
        });
    }

    private static List<String> savedKeys(JsonNode providerNode) {
        List<String> names = new ArrayList<>();
        providerNode.fieldNames().forEachRemaining(field -> {
            if (holdsKey(providerNode, field)) {
                names.add(field);
            }
        });
        return names;
    }

    private static boolean holdsKey(JsonNode providerNode, String field) {
        return PublicSettingRedactor.isSecretFieldName(field) && !isBlank(providerNode.path(field).asText(""));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** What is stored for a provider; keys and secrets (apiKey, access_token, app_secret) blank unless asked for. */
    private Map<String, String> extractCredentials(JsonNode utilityWhatsapp, String providerKey, boolean withKeys) {
        if (!utilityWhatsapp.has(providerKey)) {
            return Collections.emptyMap();
        }
        JsonNode stored = utilityWhatsapp.get(providerKey);
        JsonNode providerNode = withKeys ? stored : PublicSettingRedactor.redactValue(stored);
        Map<String, String> creds = new LinkedHashMap<>();
        providerNode.fields().forEachRemaining(entry -> {
            creds.put(entry.getKey(), entry.getValue().asText(""));
        });
        return creds;
    }

    private boolean isConfigured(JsonNode utilityWhatsapp, String providerKey, String mandatoryField) {
        if (!utilityWhatsapp.has(providerKey))
            return false;
        JsonNode providerNode = utilityWhatsapp.get(providerKey);
        return providerNode.has(mandatoryField) && !providerNode.get(mandatoryField).asText("").isBlank();
    }

    private void saveSettings(Institute institute, ObjectNode root) {
        try {
            instituteSettingWriter.save(institute, objectMapper.writeValueAsString(root));
        } catch (JsonProcessingException e) {
            throw new VacademyException("Error saving Institute JSON: " + e.getMessage());
        }
    }
}
