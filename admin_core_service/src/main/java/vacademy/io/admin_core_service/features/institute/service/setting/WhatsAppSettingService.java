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
import vacademy.io.admin_core_service.features.institute.dto.settings.WhatsAppNumberRequest;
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
                .numbers(readNumbers(utilityWhatsapp, withKeys))
                .build();
    }

    // --- Further numbers of a provider (UTILITY_WHATSAPP.numbers) ---
    // Each provider's first number stays in its own slot, which every reader of the settings
    // knows. Messages go from a further number only when a send names it (notification
    // service: WhatsAppSenderAccounts), or when it is made the default, which swaps it into
    // the slot.

    static final String NUMBERS = "numbers";
    private static final List<String> NUMBER_PROVIDERS = List.of("META", "COMBOT", "WATI");
    /** Fields of a number that are not its keys. */
    private static final Set<String> NUMBER_OWN_FIELDS = Set.of("id", "provider", "label");

    private List<WhatsAppProviderStatusResponse.NumberDetails> readNumbers(JsonNode utilityWhatsapp,
            boolean withKeys) {
        List<WhatsAppProviderStatusResponse.NumberDetails> out = new ArrayList<>();
        JsonNode numbers = utilityWhatsapp.path(NUMBERS);
        if (!numbers.isArray()) {
            return out;
        }
        for (JsonNode number : numbers) {
            String provider = number.path("provider").asText("").toUpperCase(Locale.ROOT);
            JsonNode shown = withKeys ? number : PublicSettingRedactor.redactValue(number);
            Map<String, String> creds = new LinkedHashMap<>();
            shown.fields().forEachRemaining(entry -> {
                if (!NUMBER_OWN_FIELDS.contains(entry.getKey())) {
                    creds.put(entry.getKey(), entry.getValue().asText(""));
                }
            });
            out.add(WhatsAppProviderStatusResponse.NumberDetails.builder()
                    .id(number.path("id").asText(""))
                    .provider(provider)
                    .label(number.path("label").asText(""))
                    .channelId(channelIdOf(provider, number))
                    .credentials(creds)
                    .savedKeys(savedKeys(number))
                    .build());
        }
        return out;
    }

    /** Adds a further number to a provider; returns its id. */
    @Transactional
    @org.springframework.cache.annotation.CacheEvict(value = { "openInstituteDetails",
            "openInstituteDetailsNonBatches" }, key = "#instituteId")
    public String addNumber(String instituteId, WhatsAppNumberRequest request) {
        String provider = numberProvider(request);
        Institute institute = getInstituteLocked(instituteId);
        ObjectNode root = getMutableSettingNode(institute.getSetting());
        ObjectNode utilityWhatsapp = getOrCreateUtilityWhatsappNode(root);

        ObjectNode number = objectMapper.createObjectNode();
        String id = UUID.randomUUID().toString();
        number.put("id", id);
        number.put("provider", provider);
        applyNumberFields(number, request);
        requireNumberKeys(provider, number);
        requireUnusedChannel(instituteId, utilityWhatsapp, channelIdOf(provider, number), null);

        numbersArray(utilityWhatsapp).add(number);
        saveSettings(institute, root);
        log.info("Added a {} WhatsApp number to institute {}", provider, instituteId);
        return id;
    }

    /** Changes a further number's label or keys; a key sent blank keeps the stored one. */
    @Transactional
    @org.springframework.cache.annotation.CacheEvict(value = { "openInstituteDetails",
            "openInstituteDetailsNonBatches" }, key = "#instituteId")
    public void updateNumber(String instituteId, String numberId, WhatsAppNumberRequest request) {
        Institute institute = getInstituteLocked(instituteId);
        ObjectNode root = getMutableSettingNode(institute.getSetting());
        ObjectNode utilityWhatsapp = getOrCreateUtilityWhatsappNode(root);
        ObjectNode number = findNumber(utilityWhatsapp, numberId);
        String provider = number.path("provider").asText("").toUpperCase(Locale.ROOT);

        Map<String, String> sent = request.getCredentials() == null ? Map.of() : request.getCredentials();
        requireKeysForNewAddress(number, sent);
        applyNumberFields(number, request);
        requireNumberKeys(provider, number);
        requireUnusedChannel(instituteId, utilityWhatsapp, channelIdOf(provider, number), numberId);

        saveSettings(institute, root);
        log.info("Updated WhatsApp number {} of institute {}", numberId, instituteId);
    }

    @Transactional
    @org.springframework.cache.annotation.CacheEvict(value = { "openInstituteDetails",
            "openInstituteDetailsNonBatches" }, key = "#instituteId")
    public void removeNumber(String instituteId, String numberId) {
        Institute institute = getInstituteLocked(instituteId);
        ObjectNode root = getMutableSettingNode(institute.getSetting());
        ObjectNode utilityWhatsapp = getOrCreateUtilityWhatsappNode(root);
        com.fasterxml.jackson.databind.node.ArrayNode numbers = numbersArray(utilityWhatsapp);
        for (int i = 0; i < numbers.size(); i++) {
            if (numberId.equals(numbers.get(i).path("id").asText(""))) {
                numbers.remove(i);
                saveSettings(institute, root);
                log.info("Removed WhatsApp number {} of institute {}", numberId, instituteId);
                return;
            }
        }
        throw new VacademyException(HttpStatus.NOT_FOUND, "WhatsApp number not found");
    }

    /**
     * Makes a further number the one messages go from when none is chosen: it takes its
     * provider's slot, the number that was there becomes a further number, and its provider
     * becomes the active one. A number connected with Facebook keeps the Meta slot, which is
     * where its connection is kept.
     */
    @Transactional
    @org.springframework.cache.annotation.CacheEvict(value = { "openInstituteDetails",
            "openInstituteDetailsNonBatches" }, key = "#instituteId")
    public void makeNumberDefault(String instituteId, String numberId) {
        Institute institute = getInstituteLocked(instituteId);
        ObjectNode root = getMutableSettingNode(institute.getSetting());
        ObjectNode utilityWhatsapp = getOrCreateUtilityWhatsappNode(root);
        ObjectNode number = findNumber(utilityWhatsapp, numberId);
        String provider = number.path("provider").asText("").toUpperCase(Locale.ROOT);
        String slotName = provider.toLowerCase(Locale.ROOT);
        if ("meta".equals(slotName) && isConnectedNumber(utilityWhatsapp)) {
            throw new VacademyException(HttpStatus.CONFLICT,
                    "The number connected with Facebook stays the first Meta number. Disconnect it first");
        }

        com.fasterxml.jackson.databind.node.ArrayNode numbers = numbersArray(utilityWhatsapp);
        for (int i = 0; i < numbers.size(); i++) {
            if (numberId.equals(numbers.get(i).path("id").asText(""))) {
                numbers.remove(i);
                break;
            }
        }
        JsonNode previous = utilityWhatsapp.path(slotName);
        if (previous.isObject() && holdsAnyKey(previous)) {
            ObjectNode moved = ((ObjectNode) previous).deepCopy();
            moved.put("id", UUID.randomUUID().toString());
            moved.put("provider", provider);
            numbers.add(moved);
        }
        ObjectNode slot = number.deepCopy();
        slot.remove("id");
        slot.remove("provider");
        utilityWhatsapp.set(slotName, slot);
        utilityWhatsapp.put("provider", provider);

        saveSettings(institute, root);
        log.info("WhatsApp number {} is now the default of institute {}", numberId, instituteId);
    }

    private static String numberProvider(WhatsAppNumberRequest request) {
        String provider = request.getProvider() == null ? "" : request.getProvider().trim().toUpperCase(Locale.ROOT);
        if (!NUMBER_PROVIDERS.contains(provider)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Choose Meta, Com.bot or WATI for the number");
        }
        return provider;
    }

    private static void applyNumberFields(ObjectNode number, WhatsAppNumberRequest request) {
        if (request.getLabel() != null) {
            number.put("label", request.getLabel().trim());
        }
        Map<String, String> sent = request.getCredentials() == null ? Map.of() : request.getCredentials();
        for (Map.Entry<String, String> entry : sent.entrySet()) {
            if (NUMBER_OWN_FIELDS.contains(entry.getKey())) {
                continue;
            }
            if (isBlank(entry.getValue()) && holdsKey(number, entry.getKey())) {
                continue;
            }
            number.put(entry.getKey(), entry.getValue() == null ? "" : entry.getValue().trim());
        }
    }

    /** The key a number sends with, and the id it is known by. */
    private static void requireNumberKeys(String provider, JsonNode number) {
        boolean hasKey = "META".equals(provider)
                ? !isBlank(number.path("access_token").asText(number.path("accessToken").asText("")))
                : !isBlank(number.path("apiKey").asText(number.path("api_key").asText("")));
        if (!hasKey) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "META".equals(provider) ? "Enter the access token" : "Enter the API key");
        }
        if (isBlank(channelIdOf(provider, number))) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "WATI".equals(provider) ? "Enter the WhatsApp number" : "Enter the phone number ID");
        }
    }

    /** One number is set up once: in this institute, and in no other. */
    private void requireUnusedChannel(String instituteId, JsonNode utilityWhatsapp, String channelId,
            String exceptNumberId) {
        for (String slot : List.of("meta", "combot", "wati")) {
            if (channelId.equals(channelIdOf(slot.toUpperCase(Locale.ROOT), utilityWhatsapp.path(slot)))) {
                throw new VacademyException(HttpStatus.CONFLICT, "This number is already set up here");
            }
        }
        for (JsonNode other : utilityWhatsapp.path(NUMBERS)) {
            String otherId = other.path("id").asText("");
            String otherProvider = other.path("provider").asText("").toUpperCase(Locale.ROOT);
            if (!otherId.equals(exceptNumberId) && channelId.equals(channelIdOf(otherProvider, other))) {
                throw new VacademyException(HttpStatus.CONFLICT, "This number is already set up here");
            }
        }
        if (isNumberInAnotherInstitute(instituteId, channelId)) {
            throw new VacademyException(HttpStatus.CONFLICT, "This number is set up in another institute");
        }
    }

    /** Same names as the notification service's WhatsAppSenderAccounts.channelIdOf. */
    static String channelIdOf(String provider, JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        List<String> names = switch (provider) {
            case "META" -> List.of("appId", "phoneNumberId", "phone_number_id");
            case "COMBOT" -> List.of("phone_number_id", "phoneNumberId");
            case "WATI" -> List.of("whatsappNumber", "whatsapp_number", "phone_number_id", "phoneNumberId");
            default -> List.of();
        };
        for (String name : names) {
            String value = node.path(name).asText("");
            if (!value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    private com.fasterxml.jackson.databind.node.ArrayNode numbersArray(ObjectNode utilityWhatsapp) {
        JsonNode existing = utilityWhatsapp.path(NUMBERS);
        if (existing.isArray()) {
            return (com.fasterxml.jackson.databind.node.ArrayNode) existing;
        }
        return utilityWhatsapp.putArray(NUMBERS);
    }

    private ObjectNode findNumber(JsonNode utilityWhatsapp, String numberId) {
        for (JsonNode number : utilityWhatsapp.path(NUMBERS)) {
            if (number.isObject() && numberId != null && numberId.equals(number.path("id").asText(""))) {
                return (ObjectNode) number;
            }
        }
        throw new VacademyException(HttpStatus.NOT_FOUND, "WhatsApp number not found");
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
