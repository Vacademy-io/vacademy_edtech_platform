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
        ensureDefaultMapping(instituteId, firstField.getId(), defaults, null);

        String lastFieldId = null;
        List<String> added = new ArrayList<>();
        List<String> hidden = new ArrayList<>();
        List<String> kept = null;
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
            lastFieldId = lastField.getId();
            if (current.getAddedMappingIds() != null) {
                added.addAll(current.getAddedMappingIds());
            }
            if (current.getHiddenMappingIds() != null) {
                hidden.addAll(current.getHiddenMappingIds());
            }
            if (current.isEnabled()) {
                kept = current.getKeptLastNameMappingIds();
            } else {
                kept = activeMappingIds(instituteId, lastFieldId);
            }
            tidyAllForms(instituteId, firstField.getId(), lastFieldId, added, hidden);
        } else {
            if (StringUtils.hasText(current.getLastNameFieldId())) {
                customFieldRepository.findById(current.getLastNameFieldId()).ifPresent(lf -> {
                    lf.setIsMandatory(false);
                    customFieldRepository.save(lf);
                });
                lastFieldId = current.getLastNameFieldId();
            }
            undoFormChanges(instituteId, current);
        }

        NameSplitSetting setting = NameSplitSetting.builder()
                .enabled(enabled)
                .firstNameFieldId(firstField.getId())
                .lastNameFieldId(lastFieldId)
                .firstNamePreviousLabel(previousLabel)
                .firstNamePreviousPlaceholder(previousPlaceholder)
                .addedMappingIds(enabled ? added : null)
                .hiddenMappingIds(enabled ? hidden : null)
                .keptLastNameMappingIds(enabled ? kept : null)
                .build();
        writeSettings(institute, setting);
        log.info("Name split {} for institute {} (first field {}, last field {})",
                enabled ? "enabled" : "disabled", instituteId, firstField.getId(), lastFieldId);
        return setting;
    }

    private static final List<String> FORM_TYPES = List.of(
            CustomFieldTypeEnum.ENROLL_INVITE.name(), CustomFieldTypeEnum.AUDIENCE_FORM.name());

    /**
     * Puts every invite and audience form, and the institute's own field list, in shape for
     * separate names (see {@link #tidyForm}): the institute's First Name with a required Last
     * Name right after it. Entries it adds or hides are recorded so turning the switch off
     * puts every form back as it was.
     */
    private void tidyAllForms(String instituteId, String firstId, String lastId, List<String> added,
            List<String> hidden) {
        List<InstituteCustomField> mappings = new ArrayList<>();
        for (String type : FORM_TYPES) {
            mappings.addAll(instituteCustomFieldRepository.findByInstituteIdAndTypeAndStatus(instituteId, type,
                    StatusEnum.ACTIVE.name()));
        }
        mappings.addAll(instituteCustomFieldRepository.findByInstituteIdAndTypeAndTypeIdAndStatusIn(instituteId,
                CustomFieldTypeEnum.DEFAULT_CUSTOM_FIELD.name(), null, List.of(StatusEnum.ACTIVE.name())));
        java.util.Map<String, CustomFields> fields = loadFields(mappings, firstId, lastId);

        java.util.Map<String, List<InstituteCustomField>> forms = new java.util.LinkedHashMap<>();
        for (InstituteCustomField m : mappings) {
            forms.computeIfAbsent(m.getType() + "|" + m.getTypeId(), k -> new ArrayList<>()).add(m);
        }
        int changed = 0;
        for (List<InstituteCustomField> form : forms.values()) {
            InstituteCustomField any = form.get(0);
            if (tidyForm(instituteId, any.getType(), any.getTypeId(), form, fields, firstId, lastId, true,
                    added, hidden)) {
                changed++;
            }
        }
        log.info("Name split: tidied {} forms of institute {} (added {}, hid {})", changed, instituteId,
                added.size(), hidden.size());
    }

    /**
     * Called after an invite or audience form is saved while names are separate: keeps First
     * Name and Last Name on the form and required. The admin's field order is kept; only a
     * field this adds (Last Name removed by hand) is placed, right after First Name. Never
     * hides fields the admin chose.
     */
    @Transactional
    public void tidySavedForm(String instituteId, String type, String typeId) {
        try {
            if (!StringUtils.hasText(typeId) || !FORM_TYPES.contains(type)) {
                return;
            }
            NameSplitSetting setting = getStoredSettingById(instituteId);
            if (!setting.isEnabled() || !StringUtils.hasText(setting.getFirstNameFieldId())
                    || !StringUtils.hasText(setting.getLastNameFieldId())) {
                return;
            }
            List<InstituteCustomField> form = new ArrayList<>(instituteCustomFieldRepository
                    .findByInstituteIdAndTypeAndTypeIdAndStatusIn(instituteId, type, typeId,
                            List.of(StatusEnum.ACTIVE.name())));
            if (form.isEmpty()) {
                return;
            }
            java.util.Map<String, CustomFields> fields = loadFields(form, setting.getFirstNameFieldId(),
                    setting.getLastNameFieldId());
            tidyForm(instituteId, type, typeId, form, fields, setting.getFirstNameFieldId(),
                    setting.getLastNameFieldId(), false, new ArrayList<>(), new ArrayList<>());
        } catch (Exception e) {
            log.warn("Could not tidy the name fields of {} {}: {}", type, typeId, e.getMessage());
        }
    }

    private java.util.Map<String, CustomFields> loadFields(List<InstituteCustomField> mappings, String firstId,
            String lastId) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        mappings.forEach(m -> {
            if (StringUtils.hasText(m.getCustomFieldId())) {
                ids.add(m.getCustomFieldId());
            }
        });
        ids.add(firstId);
        ids.add(lastId);
        java.util.Map<String, CustomFields> fields = new java.util.HashMap<>();
        customFieldRepository.findAllById(ids).forEach(f -> fields.put(f.getId(), f));
        return fields;
    }

    /**
     * One form (or the institute's field list when {@code typeId} is null):
     * <ul>
     *   <li>a form that asks for no name at all is left alone;</li>
     *   <li>the institute's First Name is the form's name field - when the form only has
     *       another name-like field (an older "name", an imported "FIRST NAME"), First Name
     *       takes its place (with {@code replaceDuplicates});</li>
     *   <li>other name-like duplicates are hidden (with {@code replaceDuplicates});</li>
     *   <li>Last Name sits right after First Name, and both are required.</li>
     * </ul>
     * Entries are renumbered in their current order. Returns whether anything changed.
     */
    private boolean tidyForm(String instituteId, String type, String typeId, List<InstituteCustomField> form,
            java.util.Map<String, CustomFields> fields, String firstId, String lastId, boolean replaceDuplicates,
            List<String> added, List<String> hidden) {
        List<InstituteCustomField> sorted = new ArrayList<>(form);
        sorted.sort(Comparator
                .comparingInt((InstituteCustomField m) -> m.getIndividualOrder() == null ? Integer.MAX_VALUE
                        : m.getIndividualOrder())
                .thenComparing(m -> m.getCreatedAt() == null ? new java.util.Date(0) : m.getCreatedAt()));

        InstituteCustomField first = null;
        InstituteCustomField last = null;
        List<InstituteCustomField> otherFirst = new ArrayList<>();
        List<InstituteCustomField> otherLast = new ArrayList<>();
        for (InstituteCustomField m : sorted) {
            if (firstId.equals(m.getCustomFieldId())) {
                first = first == null ? m : first;
            } else if (lastId.equals(m.getCustomFieldId())) {
                last = last == null ? m : last;
            } else {
                NameFieldRoles.Role role = roleOf(fields.get(m.getCustomFieldId()));
                if (role == NameFieldRoles.Role.FIRST) {
                    otherFirst.add(m);
                } else if (role == NameFieldRoles.Role.LAST) {
                    otherLast.add(m);
                }
            }
        }
        if (first == null && otherFirst.isEmpty() && last == null && otherLast.isEmpty()) {
            return false; // the form asks for no name
        }
        java.util.Set<InstituteCustomField> toHide = new java.util.LinkedHashSet<>();
        java.util.Set<InstituteCustomField> touched = new java.util.LinkedHashSet<>();
        // Only a field this call adds (or the one-time tidy when the switch is turned on) is
        // placed by us; on an ordinary save the admin's own order is kept as it is.
        boolean placeFields = replaceDuplicates;

        if (first == null) {
            if (replaceDuplicates || otherFirst.isEmpty()) {
                // The institute's First Name takes the place of the form's own name field.
                InstituteCustomField at = otherFirst.isEmpty() ? null : otherFirst.get(0);
                first = activate(instituteId, type, typeId, firstId, at, added);
                placeFields = true;
                int idx = at == null ? 0 : sorted.indexOf(at);
                sorted.add(Math.max(idx, 0), first);
                if (at != null) {
                    toHide.add(at);
                }
            } else {
                first = otherFirst.get(0); // a save: keep the admin's own name field
            }
        }
        if (replaceDuplicates) {
            otherFirst.stream().filter(m -> m != null).forEach(toHide::add);
            toHide.addAll(otherLast);
        }
        if (last == null) {
            last = activate(instituteId, type, typeId, lastId, null, added);
            sorted.add(last);
            placeFields = true;
        }

        for (InstituteCustomField m : toHide) {
            if (m == first) {
                continue;
            }
            m.setStatus(StatusEnum.DELETED.name());
            hidden.add(m.getId());
            touched.add(m);
            sorted.remove(m);
        }
        if (replaceDuplicates) {
            // Turning the switch on: the name comes first on every form, as a registration
            // form normally starts. Many forms carry no real order (every field at 999), and
            // keeping "creation order" there buried the name below Job Title.
            sorted.remove(first);
            sorted.remove(last);
            sorted.add(0, first);
            sorted.add(1, last);
        } else if (placeFields) {
            sorted.remove(last);
            sorted.add(sorted.indexOf(first) + 1, last);
        }

        if (!Boolean.TRUE.equals(first.getIsMandatory())) {
            first.setIsMandatory(true);
            touched.add(first);
        }
        if (!Boolean.TRUE.equals(last.getIsMandatory())) {
            last.setIsMandatory(true);
            touched.add(last);
        }
        boolean anyChange = !touched.isEmpty();
        for (int i = 0; placeFields && i < sorted.size(); i++) {
            InstituteCustomField m = sorted.get(i);
            if (m.getIndividualOrder() == null || m.getIndividualOrder() != i) {
                m.setIndividualOrder(i);
                touched.add(m);
                anyChange = true;
            }
        }
        if (!touched.isEmpty()) {
            instituteCustomFieldRepository.saveAll(new ArrayList<>(touched));
        }
        return anyChange;
    }

    /** Adds (or reactivates) the field on the form, recording it as added by the switch. */
    private InstituteCustomField activate(String instituteId, String type, String typeId, String customFieldId,
            InstituteCustomField copyFrom, List<String> added) {
        InstituteCustomField mapping = instituteCustomFieldRepository
                .findTopByInstituteIdAndCustomFieldIdAndTypeAndTypeIdAndStatusOrderByCreatedAtDesc(instituteId,
                        customFieldId, type, typeId, StatusEnum.DELETED.name())
                .orElseGet(() -> InstituteCustomField.builder()
                        .instituteId(instituteId)
                        .customFieldId(customFieldId)
                        .type(type)
                        .typeId(typeId)
                        .build());
        mapping.setStatus(StatusEnum.ACTIVE.name());
        mapping.setIsMandatory(true);
        if (copyFrom != null) {
            mapping.setGroupName(copyFrom.getGroupName());
        }
        mapping = instituteCustomFieldRepository.save(mapping);
        added.add(mapping.getId());
        return mapping;
    }

    /** Switching off: removes the entries the switch added and shows the ones it hid. */
    private void undoFormChanges(String instituteId, NameSplitSetting current) {
        List<String> addedIds = current.getAddedMappingIds() == null ? List.of() : current.getAddedMappingIds();
        List<String> hiddenIds = current.getHiddenMappingIds() == null ? List.of() : current.getHiddenMappingIds();
        java.util.Set<String> kept = current.getKeptLastNameMappingIds() == null ? java.util.Set.of()
                : new java.util.HashSet<>(current.getKeptLastNameMappingIds());
        List<InstituteCustomField> changed = new ArrayList<>();
        java.util.Set<String> removed = new java.util.HashSet<>();
        instituteCustomFieldRepository.findAllById(addedIds).forEach(m -> {
            m.setStatus(StatusEnum.DELETED.name());
            changed.add(m);
            removed.add(m.getId());
        });
        // Last Name entries the switch did not record - added by later form saves or copied
        // into invites created while it was on - would stay on forms, still required.
        if (StringUtils.hasText(current.getLastNameFieldId())) {
            instituteCustomFieldRepository.findByInstituteIdAndCustomFieldIdInAndStatusIn(instituteId,
                    List.of(current.getLastNameFieldId()), List.of(StatusEnum.ACTIVE.name())).forEach(m -> {
                if (!kept.contains(m.getId()) && removed.add(m.getId())) {
                    m.setStatus(StatusEnum.DELETED.name());
                    changed.add(m);
                }
            });
        }
        instituteCustomFieldRepository.findAllById(hiddenIds).forEach(m -> {
            m.setStatus(StatusEnum.ACTIVE.name());
            changed.add(m);
        });
        if (!changed.isEmpty()) {
            instituteCustomFieldRepository.saveAll(changed);
        }
    }

    private List<String> activeMappingIds(String instituteId, String customFieldId) {
        return instituteCustomFieldRepository.findByInstituteIdAndCustomFieldIdInAndStatusIn(instituteId,
                List.of(customFieldId), List.of(StatusEnum.ACTIVE.name())).stream()
                .map(InstituteCustomField::getId).toList();
    }

    private NameSplitSetting getStoredSettingById(String instituteId) {
        return instituteRepository.findById(instituteId).map(this::getStoredSetting).orElse(NameSplitSetting.off());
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
