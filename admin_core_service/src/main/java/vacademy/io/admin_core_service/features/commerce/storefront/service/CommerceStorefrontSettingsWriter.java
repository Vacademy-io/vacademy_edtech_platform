package vacademy.io.admin_core_service.features.commerce.storefront.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.catalog_api.settings.CatalogSiteResolver;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.commerce.stock.service.CommerceStockSettings;
import vacademy.io.admin_core_service.features.commerce.storefront.model.StorefrontSettings;
import vacademy.io.admin_core_service.features.commerce.storefront.model.StorefrontSettings.ContentBlockPreset;
import vacademy.io.admin_core_service.features.course_catalogue.dtos.CourseCatalogueResponse;
import vacademy.io.admin_core_service.features.course_catalogue.service.CourseCatalogueService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads and writes the storefront part of {@code COMMERCE_SETTING}: the photo tags
 * ({@code mediaTags}), the lead tag ({@code leadMediaTag}) and the content block presets
 * ({@code contentBlocks}). The read also shows the site the shop lives on (base language and
 * languages, from the site in Manage Pages, which stays their only writer).
 *
 * <p>A write is read-modify-write under a row lock on the institute, as the other commerce
 * setting writers do: only these three keys change; every other key of the setting and every
 * other setting of the institute stays as stored. The answer carries a {@code version}
 * ({@link SettingsVersion} of the three stored keys); a PUT that sends a version that no longer
 * matches is refused with 409 {@code SETTINGS_CHANGED} and writes nothing. A photo tag that photos
 * of the institute still carry cannot be taken off the list (409 {@code TAG_IN_USE}); a preset can
 * be removed at any time (products keep their text). A save that changes something writes the
 * setting (with its history row) and one {@code commerce_audit} row
 * {@code STOREFRONT_SETTINGS_CHANGED} with the section before and after; a save that changes
 * nothing writes nothing.
 *
 * <p>The public shop reads these values through its snapshot (30 s per pod), so a change reaches
 * the store within a minute. No cache is added here.
 */
@Slf4j
@Service
public class CommerceStorefrontSettingsWriter {

    public static final String AUDIT_KIND = "STOREFRONT_SETTINGS_CHANGED";
    public static final String TAG_IN_USE = "TAG_IN_USE";
    static final String AUDIT_REFERENCE_TYPE = "COMMERCE_SETTING";
    static final String KEY = CommerceStockSettings.SETTING_KEY;
    static final String MEDIA_TAGS = "mediaTags";
    static final String LEAD_TAG = "leadMediaTag";
    static final String CONTENT_BLOCKS = "contentBlocks";
    static final List<String> VERSION_KEYS = List.of(MEDIA_TAGS, LEAD_TAG, CONTENT_BLOCKS);
    static final int MAX_MEDIA_TAGS = 20;
    static final Pattern MEDIA_TAG = Pattern.compile("^[A-Z0-9_]{1,32}$");
    static final String EDITOR_PATH = "/manage-pages/editor/";
    private static final Set<String> BODY_KEYS = Set.of(SettingsVersion.FIELD, "media_tags", "lead_tag",
            "content_blocks");
    private static final Pattern LOCALE = Pattern.compile("^[a-z]{2,3}(-[a-z0-9]{2,8})?$");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final InstituteRepository instituteRepository;
    private final InstituteSettingWriter settingWriter;
    private final CommerceAuditService auditService;
    private final CatalogSiteResolver siteResolver;
    private final CourseCatalogueService catalogueService;

    @PersistenceContext
    private EntityManager entityManager;

    public CommerceStorefrontSettingsWriter(InstituteRepository instituteRepository,
                                            InstituteSettingWriter settingWriter,
                                            CommerceAuditService auditService,
                                            CatalogSiteResolver siteResolver,
                                            CourseCatalogueService catalogueService) {
        this.instituteRepository = instituteRepository;
        this.settingWriter = settingWriter;
        this.auditService = auditService;
        this.siteResolver = siteResolver;
        this.catalogueService = catalogueService;
    }

    /** For tests: the entity manager the photo count runs on. */
    void setEntityManager(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /**
     * The values in force (built-in tags when the shop has no list), the site and the {@code version}. No
     * transaction of its own: the site lookup may fail inside its own transaction (a site tag naming a deleted
     * catalogue), and that must not mark a surrounding one rollback-only and turn the read into a 500.
     */
    public Map<String, Object> get(String instituteId) {
        JsonNode data;
        try {
            String settingJson = instituteRepository.findById(instituteId).map(Institute::getSetting).orElse(null);
            data = dataOf(currentEntry(settingJson));
        } catch (RuntimeException e) {
            // Unreadable settings read as the defaults, as the shop itself does.
            data = MAPPER.createObjectNode();
        }
        Map<String, Object> answer = answer(data);
        answer.put("site", site(instituteId));
        return answer;
    }

    /**
     * Applies a PUT body ({@code media_tags}, {@code lead_tag}, {@code content_blocks}, optional
     * {@code version}); a key left out keeps its value.
     *
     * @throws InvalidRequestException for a value that is not allowed (nothing is written)
     * @throws ConflictException {@code SETTINGS_CHANGED} for a stale version, {@code TAG_IN_USE}
     *                           for a removed tag that photos still carry
     */
    @Transactional
    public Map<String, Object> update(String instituteId, String userId, JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidRequestException("invalid_request: the body is a JSON object");
        }
        for (Iterator<String> names = body.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            if (!BODY_KEYS.contains(name)) {
                throw new InvalidRequestException("invalid_request: unknown field " + name);
            }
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

        StorefrontSettings current = StorefrontSettings.parse(before);
        List<String> currentTags = current.mediaTags();
        String currentLead = upper(current.leadMediaTag());
        List<String> tags = body.has("media_tags") ? mediaTags(body.get("media_tags")) : currentTags;
        String lead = body.has("lead_tag") ? leadTag(body.get("lead_tag")) : currentLead;
        boolean tagsSent = body.has("media_tags") || body.has("lead_tag");
        if (tagsSent && lead != null && !tags.contains(lead)) {
            throw new InvalidRequestException(body.has("lead_tag")
                    ? "invalid_request: lead_tag " + lead + " is not one of media_tags"
                    : "invalid_request: the lead tag " + lead + " is not in media_tags; choose another lead tag");
        }
        List<ContentBlockPreset> blocks = body.has("content_blocks")
                ? contentBlocks(body.get("content_blocks")) : current.contentBlocks();

        if (tags.equals(currentTags) && java.util.Objects.equals(lead, currentLead)
                && blocks.equals(current.contentBlocks())) {
            // Nothing to change: no setting write, no history row, no audit row.
            return answer(before);
        }

        List<String> removed = new ArrayList<>(offered(currentTags, currentLead));
        removed.removeAll(offered(tags, lead));
        refuseTagsInUse(instituteId, removed);

        String wasJson = section(before).toString();
        if (tags.isEmpty()) {
            data.remove(MEDIA_TAGS);
        } else {
            ArrayNode list = data.putArray(MEDIA_TAGS);
            tags.forEach(list::add);
        }
        if (lead == null) {
            data.remove(LEAD_TAG);
        } else {
            data.put(LEAD_TAG, lead);
        }
        if (blocks.isEmpty()) {
            data.remove(CONTENT_BLOCKS);
        } else {
            data.set(CONTENT_BLOCKS, storedBlocks(blocks));
        }
        settingWriter.putSettingKey(institute, KEY, entry, InstituteSettingWriter.Actor.tenant(userId));
        JsonNode after = normalized(data);
        auditService.record(instituteId, userId, null, AUDIT_KIND, AUDIT_REFERENCE_TYPE, KEY, wasJson,
                section(after).toString(), null);
        return answer(after);
    }

    // ------------------------------------------------------------------ validation

    /** Upper-cased, de-duplicated in the order given, each {@code ^[A-Z0-9_]{1,32}$}, at most 20. */
    static List<String> mediaTags(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new InvalidRequestException("invalid_request: media_tags is a list");
        }
        Set<String> tags = new LinkedHashSet<>();
        for (JsonNode item : node) {
            if (!item.isTextual()) {
                throw new InvalidRequestException("invalid_request: each media tag is text");
            }
            String tag = item.asText().trim().toUpperCase(Locale.ROOT);
            if (!MEDIA_TAG.matcher(tag).matches()) {
                throw new InvalidRequestException("invalid_request: media tag " + item.asText().trim()
                        + " may use only letters A-Z, digits and _ (1 to 32)");
            }
            tags.add(tag);
        }
        if (tags.size() > MAX_MEDIA_TAGS) {
            throw new InvalidRequestException("invalid_request: at most " + MAX_MEDIA_TAGS + " media tags");
        }
        return List.copyOf(tags);
    }

    static String leadTag(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw new InvalidRequestException("invalid_request: lead_tag is text or null");
        }
        String tag = node.asText().trim().toUpperCase(Locale.ROOT);
        return tag.isEmpty() ? null : tag;
    }

    /** Each {@code {code, title{hi, en}}}: code as the product editor checks it, titles at most 60; at most 30. */
    static List<ContentBlockPreset> contentBlocks(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new InvalidRequestException("invalid_request: content_blocks is a list");
        }
        if (node.size() > StorefrontSettings.MAX_CONTENT_BLOCKS) {
            throw new InvalidRequestException("invalid_request: at most " + StorefrontSettings.MAX_CONTENT_BLOCKS
                    + " content block presets");
        }
        List<ContentBlockPreset> out = new ArrayList<>();
        Set<String> codes = new LinkedHashSet<>();
        for (JsonNode item : node) {
            if (!item.isObject()) {
                throw new InvalidRequestException("invalid_request: each content block preset is an object");
            }
            for (Iterator<String> names = item.fieldNames(); names.hasNext(); ) {
                String name = names.next();
                if (!"code".equals(name) && !"title".equals(name)) {
                    throw new InvalidRequestException("invalid_request: unknown content block field " + name);
                }
            }
            JsonNode codeNode = item.get("code");
            String code = codeNode != null && codeNode.isTextual() ? codeNode.asText().trim() : "";
            if (code.isEmpty() || code.length() > StorefrontSettings.MAX_CONTENT_BLOCK_CODE_LENGTH
                    || !StorefrontSettings.CONTENT_BLOCK_CODE.matcher(code).matches()) {
                throw new InvalidRequestException("invalid_request: content block code " + code
                        + " may use only a-z, 0-9 and single _ between them");
            }
            if (!codes.add(code)) {
                throw new InvalidRequestException("invalid_request: content block code " + code + " is listed twice");
            }
            out.add(new ContentBlockPreset(code, title(code, item.get("title"))));
        }
        return List.copyOf(out);
    }

    private static Map<String, String> title(String code, JsonNode node) {
        Map<String, String> title = new LinkedHashMap<>();
        if (node == null || node.isNull()) {
            return Map.of();
        }
        if (!node.isObject()) {
            throw new InvalidRequestException("invalid_request: the title of " + code + " is {hi, en}");
        }
        for (Iterator<Map.Entry<String, JsonNode>> fields = node.fields(); fields.hasNext(); ) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (!StorefrontSettings.CONTENT_BLOCK_TITLE_LOCALES.contains(field.getKey())) {
                throw new InvalidRequestException("invalid_request: the title of " + code + " takes hi and en only");
            }
            JsonNode value = field.getValue();
            if (value == null || value.isNull()) {
                continue;
            }
            if (!value.isTextual()) {
                throw new InvalidRequestException("invalid_request: the title of " + code + " is text");
            }
            String text = value.asText().trim();
            if (text.length() > StorefrontSettings.MAX_CONTENT_BLOCK_TITLE_LENGTH) {
                throw new InvalidRequestException("invalid_request: the " + field.getKey() + " title of " + code
                        + " is at most " + StorefrontSettings.MAX_CONTENT_BLOCK_TITLE_LENGTH + " characters");
            }
            if (!text.isEmpty()) {
                title.put(field.getKey(), text);
            }
        }
        return Map.copyOf(title);
    }

    // ------------------------------------------------------------------ photo tags in use

    /** The tags the product editor offers, as {@link StorefrontSettings#offeredMediaTags()}. */
    static List<String> offered(List<String> tags, String lead) {
        List<String> out = new ArrayList<>();
        if (lead != null) {
            out.add(lead);
        }
        for (String tag : tags) {
            if (!out.contains(tag)) {
                out.add(tag);
            }
        }
        return out.isEmpty() ? StorefrontSettings.DEFAULT_MEDIA_TAGS : out;
    }

    private void refuseTagsInUse(String instituteId, List<String> removed) {
        if (removed.isEmpty()) {
            return;
        }
        Map<String, Long> inUse = photosByTag(instituteId, removed);
        List<String> problems = new ArrayList<>();
        for (String tag : removed) {
            long count = inUse.getOrDefault(tag, 0L);
            if (count > 0) {
                problems.add(tag + " on " + count + (count == 1 ? " photo" : " photos"));
            }
        }
        if (!problems.isEmpty()) {
            throw new ConflictException(TAG_IN_USE + ": " + String.join("; ", problems)
                    + "; change those photos' tag first");
        }
    }

    /** How many photos of the institute carry each of these tags (compared upper-case). */
    Map<String, Long> photosByTag(String instituteId, List<String> tags) {
        Map<String, Long> out = new LinkedHashMap<>();
        if (entityManager == null || tags.isEmpty()) {
            return out;
        }
        List<?> rows = entityManager.createNativeQuery("""
                        SELECT UPPER(m.tag) AS tag, COUNT(*) AS photos
                          FROM commerce_product_media m
                         WHERE m.institute_id = :instituteId
                           AND UPPER(m.tag) IN (:tags)
                         GROUP BY UPPER(m.tag)
                        """)
                .setParameter("instituteId", instituteId)
                .setParameter("tags", tags)
                .getResultList();
        for (Object row : rows) {
            if (row instanceof Object[] cells && cells.length == 2 && cells[0] != null && cells[1] instanceof Number n) {
                out.put(cells[0].toString(), n.longValue());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ answer

    private static Map<String, Object> answer(JsonNode data) {
        StorefrontSettings settings = StorefrontSettings.parse(data);
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("media_tags", screenTags(settings));
        answer.put("media_tags_configured", !settings.mediaTags().isEmpty() || settings.leadMediaTag() != null);
        answer.put("default_media_tags", StorefrontSettings.DEFAULT_MEDIA_TAGS);
        answer.put("lead_tag", upper(settings.leadMediaTag()));
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (ContentBlockPreset preset : settings.contentBlocks()) {
            Map<String, Object> block = new LinkedHashMap<>();
            block.put("code", preset.code());
            Map<String, Object> title = new LinkedHashMap<>();
            for (String locale : StorefrontSettings.CONTENT_BLOCK_TITLE_LOCALES) {
                title.put(locale, preset.title().get(locale));
            }
            block.put("title", title);
            blocks.add(block);
        }
        answer.put("content_blocks", blocks);
        answer.put(SettingsVersion.FIELD, SettingsVersion.of(data, VERSION_KEYS));
        return answer;
    }

    /**
     * The tag list as the screen edits it: the stored list in its order (the lead tag first when a
     * stored lead is missing from it), or the built-in tags when the shop has none.
     */
    private static List<String> screenTags(StorefrontSettings settings) {
        String lead = upper(settings.leadMediaTag());
        if (settings.mediaTags().isEmpty() && lead == null) {
            return StorefrontSettings.DEFAULT_MEDIA_TAGS;
        }
        List<String> out = new ArrayList<>();
        if (lead != null && !settings.mediaTags().contains(lead)) {
            out.add(lead);
        }
        out.addAll(settings.mediaTags());
        return out;
    }

    private static ArrayNode storedBlocks(List<ContentBlockPreset> blocks) {
        ArrayNode list = MAPPER.createArrayNode();
        for (ContentBlockPreset preset : blocks) {
            ObjectNode block = list.addObject();
            block.put("code", preset.code());
            if (!preset.title().isEmpty()) {
                ObjectNode title = block.putObject("title");
                for (String locale : StorefrontSettings.CONTENT_BLOCK_TITLE_LOCALES) {
                    if (preset.title().get(locale) != null) {
                        title.put(locale, preset.title().get(locale));
                    }
                }
            }
        }
        return list;
    }

    /** The three stored keys (missing ones left out), for the audit row. */
    private static ObjectNode section(JsonNode data) {
        ObjectNode section = MAPPER.createObjectNode();
        for (String key : VERSION_KEYS) {
            JsonNode value = data == null ? null : data.get(key);
            if (value != null && !value.isNull()) {
                section.set(key, value);
            }
        }
        return section;
    }

    // ------------------------------------------------------------------ site

    /**
     * The site the shop lives on: id, tag, base language, languages (base first) and the admin
     * path of its editor in Manage Pages; null when the institute has no site or it cannot be read.
     */
    Map<String, Object> site(String instituteId) {
        String tag;
        try {
            tag = siteResolver.resolve(instituteId).siteTag();
        } catch (RuntimeException e) {
            log.warn("storefront settings: could not resolve the site of institute {}: {}", instituteId,
                    e.getMessage());
            return null;
        }
        if (tag == null || tag.isBlank()) {
            return null;
        }
        if (!siteResolver.catalogueExists(instituteId, tag)) {
            log.warn("storefront settings: the site tag {} of institute {} names no live catalogue", tag, instituteId);
            return null;
        }
        CourseCatalogueResponse site;
        try {
            site = catalogueService.getCatalogueByInstituteAndTag(instituteId, tag);
        } catch (RuntimeException e) {
            log.warn("storefront settings: could not read site {} of institute {}: {}", tag, instituteId,
                    e.getMessage());
            return null;
        }
        if (site == null) {
            return null;
        }
        JsonNode json = null;
        try {
            String raw = site.getCatalogueJson();
            json = raw == null || raw.isBlank() ? null : MAPPER.readTree(raw);
        } catch (Exception e) {
            log.warn("storefront settings: site {} of institute {} is not readable JSON", tag, instituteId);
        }
        String base = StorefrontSiteLocale.parse(json);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", site.getId());
        out.put("tag", tag);
        out.put("base_locale", base);
        out.put("locales", locales(json, base));
        out.put("editor_path", EDITOR_PATH + URLEncoder.encode(tag, StandardCharsets.UTF_8).replace("+", "%20"));
        return out;
    }

    /** {@code globalSettings.i18n.locales[].code}, lower-case and valid, with the base language first. */
    static List<String> locales(JsonNode site, String base) {
        Set<String> out = new LinkedHashSet<>();
        if (base != null) {
            out.add(base);
        }
        JsonNode list = site == null ? null : site.path("globalSettings").path("i18n").path("locales");
        if (list != null && list.isArray()) {
            for (JsonNode locale : list) {
                JsonNode code = locale.isTextual() ? locale : locale.path("code");
                if (code.isTextual()) {
                    String value = code.asText().trim().toLowerCase(Locale.ROOT).replace('_', '-');
                    if (LOCALE.matcher(value).matches()) {
                        out.add(value);
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------ storage

    private static String upper(String value) {
        return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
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
