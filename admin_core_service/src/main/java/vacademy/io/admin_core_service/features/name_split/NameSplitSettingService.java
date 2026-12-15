package vacademy.io.admin_core_service.features.name_split;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.common.entity.CustomFields;
import vacademy.io.admin_core_service.features.common.entity.InstituteCustomField;
import vacademy.io.admin_core_service.features.common.enums.CustomFieldTypeEnum;
import vacademy.io.admin_core_service.features.common.enums.StatusEnum;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.common.repository.InstituteCustomFieldRepository;
import vacademy.io.admin_core_service.features.common.util.CustomFieldKeyGenerator;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Reads and switches the institute's "Separate first and last name" option
 * ({@link NameSplitSetting}).
 *
 * <p>Switching it on relabels the default name field to "First Name" (its key, and so every
 * form that uses it, is unchanged), finds or creates the institute's "Last Name" field
 * ({@code last_name_inst_<id>}), makes both required, and adds Last Name to the institute's
 * fields in Custom Field settings. Switching it off relabels the name field back to
 * "Full Name" and makes Last Name optional; no field, form or answer is removed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NameSplitSettingService {

    public static final String CACHE = "nameSplitSettings";
    static final String FIRST_NAME_LABEL = "First Name";
    static final String LAST_NAME_LABEL = "Last Name";
    static final String FULL_NAME_LABEL = "Full Name";
    static final String FIRST_NAME_PLACEHOLDER = "Enter your first name";
    static final String LAST_NAME_PLACEHOLDER = "Enter your last name";
    private static final String CUSTOM_FIELD_SETTING = "CUSTOM_FIELD_SETTING";

    private final InstituteRepository instituteRepository;
    private final CustomFieldRepository customFieldRepository;
    private final InstituteCustomFieldRepository instituteCustomFieldRepository;
    private final CustomFieldKeyGenerator keyGenerator;
    private final InstituteSettingWriter instituteSettingWriter;
    private final ObjectMapper objectMapper;

    /** The stored setting; off when absent or unreadable. Cached for 2 minutes per institute. */
    @Cacheable(value = CACHE, key = "#instituteId")
    public NameSplitSetting getSetting(String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return NameSplitSetting.off();
        }
        try {
            String json = instituteRepository.findById(instituteId).map(Institute::getSetting).orElse(null);
            if (!StringUtils.hasText(json)) {
                return NameSplitSetting.off();
            }
            JsonNode data = objectMapper.readTree(json)
                    .path("setting").path(NameSplitSetting.SETTING_KEY).path("data");
            if (!data.isObject()) {
                return NameSplitSetting.off();
            }
            return objectMapper.treeToValue(data, NameSplitSetting.class);
        } catch (Exception e) {
            log.warn("Could not read {} for institute {}: {}", NameSplitSetting.SETTING_KEY, instituteId,
                    e.getMessage());
            return NameSplitSetting.off();
        }
    }

    /**
     * Also clears the public institute-details caches (as every setting save does), so
     * learner forms on this pod pick the change up at once.
     */
    @Transactional
    @CacheEvict(value = {CACHE, "openInstituteDetails", "openInstituteDetailsNonBatches", "instituteById"},
            key = "#instituteId")
    public NameSplitSetting update(String instituteId, boolean enabled) {
        Institute institute = instituteRepository.findById(instituteId)
                .orElseThrow(() -> new VacademyException("Institute not found"));

        List<InstituteCustomField> defaults = instituteCustomFieldRepository
                .findByInstituteIdAndTypeAndTypeIdAndStatusIn(instituteId,
                        CustomFieldTypeEnum.DEFAULT_CUSTOM_FIELD.name(), null, List.of(StatusEnum.ACTIVE.name()));

        NameSplitSetting current = getStoredSetting(institute);
        CustomFields firstField = findDefaultNameField(defaults)
                .orElseGet(() -> findOrCreateField(instituteId, enabled ? FIRST_NAME_LABEL : FULL_NAME_LABEL,
                        "full_name_inst_" + instituteId));
        // Remember the label the institute had ("Name", "Student Name") so switching off
        // gives it back instead of a fixed "Full Name".
        String previousLabel = current.getFirstNamePreviousLabel();
        if (enabled && StringUtils.hasText(firstField.getFieldName())
                && !FIRST_NAME_LABEL.equalsIgnoreCase(firstField.getFieldName().trim())) {
            previousLabel = firstField.getFieldName().trim();
        }
        firstField.setFieldName(enabled ? FIRST_NAME_LABEL
                : (StringUtils.hasText(previousLabel) ? previousLabel : FULL_NAME_LABEL));
        // The field's own placeholder ("Enter First Name and Last Name") would tell learners to
        // type the whole name into First Name; it is swapped while names are separate and
        // given back when they are not.
        String previousPlaceholder = current.getFirstNamePreviousPlaceholder();
        if (enabled) {
            String ownPlaceholder = readConfigText(firstField.getConfig(), "placeholder");
            if (!FIRST_NAME_PLACEHOLDER.equals(ownPlaceholder)) {
                previousPlaceholder = ownPlaceholder;
            }
            firstField.setConfig(withRequiredPlaceholder(firstField.getConfig(), FIRST_NAME_PLACEHOLDER));
        } else {
            firstField.setConfig(withPlaceholder(firstField.getConfig(), previousPlaceholder));
        }
        firstField.setIsMandatory(true);
        firstField.setStatus(StatusEnum.ACTIVE.name());
        customFieldRepository.save(firstField);
        InstituteCustomField firstMapping = ensureDefaultMapping(instituteId, firstField.getId(), defaults, null);

        String lastFieldId = null;
        if (enabled) {
            CustomFields lastField = findOrCreateField(instituteId, LAST_NAME_LABEL,
                    keyGenerator.generateFieldKey(LAST_NAME_LABEL, instituteId));
            lastField.setFieldName(LAST_NAME_LABEL);
            lastField.setIsMandatory(true);
            // Imported fields can carry {"isRequired":false}; form builders read it as the
            // default when the field is added to a form, so it would land there optional.
            lastField.setConfig(withRequiredPlaceholder(lastField.getConfig(), LAST_NAME_PLACEHOLDER));
            lastField.setStatus(StatusEnum.ACTIVE.name());
            customFieldRepository.save(lastField);
            Integer order = firstMapping.getIndividualOrder() == null ? null : firstMapping.getIndividualOrder() + 1;
            ensureDefaultMapping(instituteId, lastField.getId(), defaults, order);
            lastFieldId = lastField.getId();
            addLastNameToExistingForms(instituteId, lastField.getId());
        } else {
            if (StringUtils.hasText(current.getLastNameFieldId())) {
                customFieldRepository.findById(current.getLastNameFieldId()).ifPresent(lf -> {
                    lf.setIsMandatory(false);
                    customFieldRepository.save(lf);
                });
                lastFieldId = current.getLastNameFieldId();
            }
        }

        NameSplitSetting setting = NameSplitSetting.builder()
                .enabled(enabled)
                .firstNameFieldId(firstField.getId())
                .lastNameFieldId(lastFieldId)
                .firstNamePreviousLabel(previousLabel)
                .firstNamePreviousPlaceholder(previousPlaceholder)
                .build();
        writeSettings(institute, setting);
        log.info("Name split {} for institute {} (first field {}, last field {})",
                enabled ? "enabled" : "disabled", instituteId, firstField.getId(), lastFieldId);
        return setting;
    }

    private static final List<String> FORM_TYPES = List.of(
            CustomFieldTypeEnum.ENROLL_INVITE.name(), CustomFieldTypeEnum.AUDIENCE_FORM.name());

    /**
     * Every invite and audience form that asks for a first name (the default name field, or
     * any field whose key reads as a name) but has no last-name field gets a required Last
     * Name right after the name field; later fields move down one place. Without this, forms
     * created before the switch would collect a first name only.
     */
    private void addLastNameToExistingForms(String instituteId, String lastFieldId) {
        List<InstituteCustomField> mappings = new ArrayList<>();
        for (String type : FORM_TYPES) {
            mappings.addAll(instituteCustomFieldRepository.findByInstituteIdAndTypeAndStatus(instituteId, type,
                    StatusEnum.ACTIVE.name()));
        }
        if (mappings.isEmpty()) {
            return;
        }
        java.util.Map<String, CustomFields> fields = new java.util.HashMap<>();
        customFieldRepository.findAllById(mappings.stream().map(InstituteCustomField::getCustomFieldId)
                .filter(StringUtils::hasText).distinct().toList()).forEach(f -> fields.put(f.getId(), f));

        java.util.Map<String, List<InstituteCustomField>> forms = new java.util.LinkedHashMap<>();
        for (InstituteCustomField m : mappings) {
            if (StringUtils.hasText(m.getTypeId())) {
                forms.computeIfAbsent(m.getType() + "|" + m.getTypeId(), k -> new ArrayList<>()).add(m);
            }
        }
        int added = 0;
        for (List<InstituteCustomField> form : forms.values()) {
            boolean hasLast = form.stream().anyMatch(m -> lastFieldId.equals(m.getCustomFieldId())
                    || roleOf(fields.get(m.getCustomFieldId())) == NameFieldRoles.Role.LAST);
            if (hasLast) {
                continue;
            }
            Optional<InstituteCustomField> nameMapping = form.stream()
                    .filter(m -> roleOf(fields.get(m.getCustomFieldId())) == NameFieldRoles.Role.FIRST)
                    .min(Comparator.comparingInt(m -> m.getIndividualOrder() == null ? Integer.MAX_VALUE
                            : m.getIndividualOrder()));
            if (nameMapping.isEmpty()) {
                continue;
            }
            InstituteCustomField first = nameMapping.get();
            Integer firstOrder = first.getIndividualOrder();
            Integer lastOrder = null;
            if (firstOrder != null) {
                lastOrder = firstOrder + 1;
                for (InstituteCustomField m : form) {
                    if (m != first && m.getIndividualOrder() != null && m.getIndividualOrder() > firstOrder) {
                        m.setIndividualOrder(m.getIndividualOrder() + 1);
                    }
                }
                instituteCustomFieldRepository.saveAll(form);
            }
            InstituteCustomField lastMapping = instituteCustomFieldRepository
                    .findTopByInstituteIdAndCustomFieldIdAndTypeAndTypeIdAndStatusOrderByCreatedAtDesc(instituteId,
                            lastFieldId, first.getType(), first.getTypeId(), StatusEnum.DELETED.name())
                    .orElseGet(() -> InstituteCustomField.builder()
                            .instituteId(instituteId)
                            .customFieldId(lastFieldId)
                            .type(first.getType())
                            .typeId(first.getTypeId())
                            .build());
            lastMapping.setStatus(StatusEnum.ACTIVE.name());
            lastMapping.setIsMandatory(true);
            lastMapping.setIndividualOrder(lastOrder);
            lastMapping.setGroupName(first.getGroupName());
            instituteCustomFieldRepository.save(lastMapping);
            added++;
        }
        log.info("Name split: added Last Name to {} existing forms of institute {}", added, instituteId);
    }

    private String readConfigText(String config, String key) {
        try {
            if (!StringUtils.hasText(config)) {
                return null;
            }
            JsonNode node = objectMapper.readTree(config);
            return node.isObject() && node.hasNonNull(key) ? node.get(key).asText() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The field's config with {@code placeholder} set and any {@code isRequired:false} removed.
     * A config that is not a JSON object (e.g. a bare option list) is left as it is.
     */
    private String withRequiredPlaceholder(String config, String placeholder) {
        ObjectNode node = configObject(config);
        if (node == null) {
            return config;
        }
        node.remove("isRequired");
        node.put("placeholder", placeholder);
        return node.toString();
    }

    /** The field's config with {@code placeholder} set, or removed when null. */
    private String withPlaceholder(String config, String placeholder) {
        ObjectNode node = configObject(config);
        if (node == null) {
            return config;
        }
        if (StringUtils.hasText(placeholder)) {
            node.put("placeholder", placeholder);
        } else {
            node.remove("placeholder");
        }
        return node.toString();
    }

    private ObjectNode configObject(String config) {
        try {
            if (!StringUtils.hasText(config)) {
                return objectMapper.createObjectNode();
            }
            JsonNode node = objectMapper.readTree(config);
            return node.isObject() ? (ObjectNode) node : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static NameFieldRoles.Role roleOf(CustomFields field) {
        return field == null ? NameFieldRoles.Role.NONE
                : NameFieldRoles.roleOf(field.getFieldKey(), field.getFieldName());
    }

    /** The institute's default name field: key full_name..., else name / first_name. */
    private Optional<CustomFields> findDefaultNameField(List<InstituteCustomField> defaults) {
        List<String> ids = defaults.stream().map(InstituteCustomField::getCustomFieldId).toList();
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        return customFieldRepository.findAllById(ids).stream()
                .filter(cf -> NameFieldRoles.roleOf(cf.getFieldKey()) == NameFieldRoles.Role.FIRST)
                .min(Comparator.comparingInt(cf -> switch (NameFieldRoles.normalize(cf.getFieldKey())) {
                    case "fullname" -> 0;
                    case "firstname" -> 1;
                    default -> 2;
                }));
    }

    private CustomFields findOrCreateField(String instituteId, String label, String fieldKey) {
        List<CustomFields> existing = customFieldRepository.findByFieldKeyAnyStatusWithLock(fieldKey);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        return customFieldRepository.save(CustomFields.builder()
                .fieldKey(fieldKey)
                .fieldName(label)
                .fieldType("TEXT")
                .config("{}")
                .isMandatory(true)
                .isFilter(true)
                .isSortable(true)
                .status(StatusEnum.ACTIVE.name())
                .build());
    }

    /** Adds (or reactivates) the institute-level mapping that lists the field in settings. */
    private InstituteCustomField ensureDefaultMapping(String instituteId, String customFieldId,
            List<InstituteCustomField> activeDefaults, Integer order) {
        Optional<InstituteCustomField> active = activeDefaults.stream()
                .filter(m -> customFieldId.equals(m.getCustomFieldId()))
                .findFirst();
        InstituteCustomField mapping = active.orElseGet(() -> instituteCustomFieldRepository
                .findTopByInstituteIdAndCustomFieldIdAndTypeAndTypeIdAndStatusOrderByCreatedAtDesc(instituteId,
                        customFieldId, CustomFieldTypeEnum.DEFAULT_CUSTOM_FIELD.name(), null,
                        StatusEnum.DELETED.name())
                .orElseGet(() -> InstituteCustomField.builder()
                        .instituteId(instituteId)
                        .customFieldId(customFieldId)
                        .type(CustomFieldTypeEnum.DEFAULT_CUSTOM_FIELD.name())
                        .individualOrder(order)
                        .build()));
        mapping.setStatus(StatusEnum.ACTIVE.name());
        mapping.setIsMandatory(true);
        return instituteCustomFieldRepository.save(mapping);
    }

    private NameSplitSetting getStoredSetting(Institute institute) {
        try {
            if (!StringUtils.hasText(institute.getSetting())) {
                return NameSplitSetting.off();
            }
            JsonNode data = objectMapper.readTree(institute.getSetting())
                    .path("setting").path(NameSplitSetting.SETTING_KEY).path("data");
            return data.isObject() ? objectMapper.treeToValue(data, NameSplitSetting.class) : NameSplitSetting.off();
        } catch (Exception e) {
            return NameSplitSetting.off();
        }
    }

    /**
     * Writes NAME_SPLIT_SETTING and, in the same save, marks Last Name as a required
     * institute field in CUSTOM_FIELD_SETTING (or no longer required when switching off).
     */
    private void writeSettings(Institute institute, NameSplitSetting setting) {
        try {
            JsonNode parsed = StringUtils.hasText(institute.getSetting())
                    ? objectMapper.readTree(institute.getSetting())
                    : objectMapper.createObjectNode();
            ObjectNode root = parsed.isObject() ? (ObjectNode) parsed : objectMapper.createObjectNode();
            ObjectNode settings = root.has("setting") && root.get("setting").isObject()
                    ? (ObjectNode) root.get("setting")
                    : root.putObject("setting");

            ObjectNode splitNode = objectMapper.createObjectNode();
            splitNode.put("key", NameSplitSetting.SETTING_KEY);
            splitNode.put("name", "Separate first and last name");
            splitNode.set("data", objectMapper.valueToTree(setting));
            settings.set(NameSplitSetting.SETTING_KEY, splitNode);

            JsonNode cfData = settings.path(CUSTOM_FIELD_SETTING).path("data").path("data");
            if (cfData.isObject()) {
                ObjectNode cf = (ObjectNode) cfData;
                for (String id : new String[]{setting.getFirstNameFieldId(), setting.getLastNameFieldId()}) {
                    if (!StringUtils.hasText(id)) {
                        continue;
                    }
                    boolean required = setting.isEnabled() || id.equals(setting.getFirstNameFieldId());
                    addOrRemove(cf, "allCustomFields", id, true);
                    addOrRemove(cf, "compulsoryCustomFields", id, required);
                }
            }
            instituteSettingWriter.save(institute, objectMapper.writeValueAsString(root));
        } catch (VacademyException e) {
            throw e;
        } catch (Exception e) {
            throw new VacademyException("Could not save the name setting: " + e.getMessage());
        }
    }

    private static void addOrRemove(ObjectNode node, String arrayName, String id, boolean present) {
        ArrayNode current = node.path(arrayName).isArray() ? (ArrayNode) node.get(arrayName) : null;
        List<String> values = new ArrayList<>();
        if (current != null) {
            current.forEach(v -> values.add(v.asText()));
        }
        boolean has = values.contains(id);
        if (present && !has) {
            values.add(id);
        } else if (!present && has) {
            values.remove(id);
        } else {
            return;
        }
        ArrayNode updated = node.putArray(arrayName);
        values.forEach(updated::add);
    }
}
