package vacademy.io.admin_core_service.features.commerce.label.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.commerce.stock.service.CommerceStockSettings;
import vacademy.io.admin_core_service.features.commerce.storefront.service.SettingsVersion;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.util.List;
import java.util.Map;

/**
 * Reads and writes {@code COMMERCE_SETTING.printing} ({@link CommercePrintSettings}).
 *
 * <p>A write is read-modify-write under a row lock on the institute, as the other commerce
 * setting writers do: only the {@code printing} key changes; every other key of the setting and
 * every other setting of the institute stays as stored. The answer carries a {@code version}
 * ({@link SettingsVersion} of the stored {@code printing} key); a PUT that sends a version that no
 * longer matches is refused with 409 {@code SETTINGS_CHANGED} and writes nothing. A save that
 * changes something writes the setting (with its history row) and one {@code commerce_audit} row
 * {@code PRINT_SETTINGS_CHANGED} with the section before and after; a save that changes nothing
 * writes nothing.
 */
@Service
public class CommercePrintSettingsService {

    public static final String AUDIT_KIND = "PRINT_SETTINGS_CHANGED";
    static final String AUDIT_REFERENCE_TYPE = "COMMERCE_SETTING";
    static final String KEY = CommerceStockSettings.SETTING_KEY;
    static final List<String> VERSION_KEYS = List.of(CommercePrintSettings.KEY);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final InstituteRepository instituteRepository;
    private final InstituteSettingWriter settingWriter;
    private final CommerceAuditService auditService;

    @PersistenceContext
    private EntityManager entityManager;

    public CommercePrintSettingsService(InstituteRepository instituteRepository, InstituteSettingWriter settingWriter,
                                        CommerceAuditService auditService) {
        this.instituteRepository = instituteRepository;
        this.settingWriter = settingWriter;
        this.auditService = auditService;
    }

    /** The settings in force (defaults where nothing readable is stored) with the {@code version} to send back. */
    @Transactional(readOnly = true)
    public Map<String, Object> get(String instituteId) {
        JsonNode data;
        try {
            String settingJson = instituteRepository.findById(instituteId).map(Institute::getSetting).orElse(null);
            data = dataOf(currentEntry(settingJson));
        } catch (RuntimeException e) {
            // Unreadable settings print as today.
            data = MAPPER.createObjectNode();
        }
        return answer(data);
    }

    /**
     * Applies a PUT body ({@code labels}, {@code receipt}, optional {@code version}).
     *
     * @throws InvalidRequestException for a value that is not allowed (nothing is written)
     * @throws vacademy.io.common.exceptions.ConflictException {@code SETTINGS_CHANGED} for a stale version
     */
    @Transactional
    public Map<String, Object> update(String instituteId, String userId, JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidRequestException("invalid_request: the body is a JSON object");
        }
        Institute institute = instituteRepository.findByIdForUpdate(instituteId)
                .orElseThrow(() -> new VacademyException("Institute not found"));
        if (entityManager != null) {
            // A copy loaded earlier in this request is not refreshed by the locking query.
            entityManager.refresh(institute);
        }
        ObjectNode entry = currentEntry(institute.getSetting());
        JsonNode existingData = entry.get("data");
        ObjectNode data = existingData instanceof ObjectNode o ? o : entry.putObject("data");
        JsonNode before = normalized(data);
        SettingsVersion.check(body, SettingsVersion.of(before, VERSION_KEYS));

        CommercePrintSettings.Settings current = CommercePrintSettings.parse(data.get(CommercePrintSettings.KEY));
        CommercePrintSettings.Settings next = CommercePrintSettings.fromBody(body, current);
        if (next.equals(current)) {
            // Nothing to change: no setting write, no history row, no audit row.
            return answer(before);
        }
        JsonNode was = data.get(CommercePrintSettings.KEY);
        String wasJson = was == null || was.isNull() ? null : was.toString();
        ObjectNode stored = CommercePrintSettings.toStored(next);
        data.set(CommercePrintSettings.KEY, stored);
        settingWriter.putSettingKey(institute, KEY, entry, InstituteSettingWriter.Actor.tenant(userId));
        auditService.record(instituteId, userId, null, AUDIT_KIND, AUDIT_REFERENCE_TYPE, KEY,
                wasJson == null ? MAPPER.createObjectNode().toString() : wasJson, stored.toString(), null);
        return answer(normalized(data));
    }

    private static Map<String, Object> answer(JsonNode data) {
        Map<String, Object> answer = CommercePrintSettings.view(
                CommercePrintSettings.parse(data == null ? null : data.get(CommercePrintSettings.KEY)));
        JsonNode stored = data == null ? null : data.get(CommercePrintSettings.KEY);
        answer.put("configured", stored != null && stored.isObject());
        answer.put(SettingsVersion.FIELD, SettingsVersion.of(data, VERSION_KEYS));
        return answer;
    }

    private static JsonNode dataOf(ObjectNode entry) {
        JsonNode data = entry.get("data");
        return data == null || !data.isObject() ? MAPPER.createObjectNode() : data;
    }

    /** The value as it reads back once stored (serialised and parsed again), so versions compare like for like. */
    private static JsonNode normalized(JsonNode node) {
        try {
            return MAPPER.readTree(MAPPER.writeValueAsString(node));
        } catch (Exception e) {
            throw new VacademyException("Commerce settings could not be serialised");
        }
    }

    /** A copy of the stored {key, name, data} entry of {@code COMMERCE_SETTING}, or a new one. */
    static ObjectNode currentEntry(String settingJson) {
        JsonNode existing = null;
        if (settingJson != null && !settingJson.isBlank()) {
            try {
                JsonNode root = MAPPER.readTree(settingJson);
                existing = root == null || root.get("setting") == null ? null : root.get("setting").get(KEY);
            } catch (Exception e) {
                throw new VacademyException("Institute settings are not valid JSON; refusing to overwrite them.");
            }
        }
        if (existing instanceof ObjectNode o) {
            return o.deepCopy();
        }
        ObjectNode entry = MAPPER.createObjectNode();
        entry.put("key", KEY);
        entry.put("name", "Commerce Settings");
        entry.putObject("data");
        return entry;
    }
}
