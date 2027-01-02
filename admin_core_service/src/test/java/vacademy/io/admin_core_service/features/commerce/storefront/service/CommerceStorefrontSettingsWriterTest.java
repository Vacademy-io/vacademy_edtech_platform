package vacademy.io.admin_core_service.features.commerce.storefront.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.catalog_api.settings.CatalogSiteResolver;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.course_catalogue.dtos.CourseCatalogueResponse;
import vacademy.io.admin_core_service.features.course_catalogue.service.CourseCatalogueService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.institute.entity.Institute;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The storefront settings writer: tags, lead tag and content block presets; a tag photos still
 * carry cannot be removed; version 409; one audit row per change; every other key kept.
 */
class CommerceStorefrontSettingsWriterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STORED = """
            {"setting": {
               "COMMERCE_SETTING": {"key": "COMMERCE_SETTING", "name": "Commerce", "data": {
                  "holdMinutes": 20, "baseLocale": "hi", "limits": {"cashierDiscountPercent": 5.00},
                  "printing": {"labels": {"showSku": false}},
                  "cod": {"enabled": false, "maxOrderValue": 4000.00, "blockedPincodes": ["190001"]}}},
               "NAMING_SETTING": {"key": "NAMING_SETTING", "data": {"x": 1}}}}
            """;
    private static final String[] OTHER_KEYS = {"holdMinutes", "baseLocale", "limits", "printing", "cod"};

    private InstituteRepository instituteRepository;
    private InstituteSettingWriter settingWriter;
    private CommerceAuditService audit;
    private CatalogSiteResolver siteResolver;
    private CourseCatalogueService catalogueService;
    private Query photoQuery;
    private CommerceStorefrontSettingsWriter writer;
    private Institute institute;
    private final List<Object> photoRows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        instituteRepository = mock(InstituteRepository.class);
        settingWriter = mock(InstituteSettingWriter.class);
        audit = mock(CommerceAuditService.class);
        siteResolver = mock(CatalogSiteResolver.class);
        catalogueService = mock(CourseCatalogueService.class);
        institute = new Institute();
        institute.setId("inst-1");
        institute.setSetting(STORED);
        when(instituteRepository.findByIdForUpdate("inst-1")).thenReturn(Optional.of(institute));
        when(instituteRepository.findById("inst-1")).thenReturn(Optional.of(institute));
        when(siteResolver.resolve("inst-1")).thenReturn(new CatalogSiteResolver.Resolution(null, null, null, null));
        EntityManager entityManager = mock(EntityManager.class);
        photoQuery = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(photoQuery);
        when(photoQuery.setParameter(anyString(), any())).thenReturn(photoQuery);
        when(photoQuery.getResultList()).thenReturn(photoRows);
        writer = new CommerceStorefrontSettingsWriter(instituteRepository, settingWriter, audit, siteResolver,
                catalogueService);
        writer.setEntityManager(entityManager);
        // The setting writer stores what it is given, as the real one does.
        when(settingWriter.putSettingKey(eq(institute), eq("COMMERCE_SETTING"), any(), any())).thenAnswer(call -> {
            JsonNode root = JSON.readTree(institute.getSetting());
            ((ObjectNode) root.get("setting")).set("COMMERCE_SETTING", call.getArgument(2));
            institute.setSetting(JSON.writeValueAsString(root));
            return null;
        });
    }

    private JsonNode storedData() throws Exception {
        return JSON.readTree(institute.getSetting()).get("setting").get("COMMERCE_SETTING").get("data");
    }

    private Map<String, Object> put(String body) throws Exception {
        return writer.update("inst-1", "staff-1", JSON.readTree(body));
    }

    private void assertNothingWritten(String settingBefore) {
        assertEquals(settingBefore, institute.getSetting());
        verify(settingWriter, never()).putSettingKey(any(), anyString(), any(), any());
        verify(audit, never()).record(anyString(), anyString(), any(), anyString(), anyString(), anyString(), any(),
                any(), any());
    }

    @Test
    void aShopThatNeverSavedReadsTheBuiltInTagsAndNoSite() {
        Map<String, Object> answer = writer.get("inst-1");
        assertEquals(List.of("HERO", "SWATCH", "SIZE_CHART"), answer.get("media_tags"));
        assertEquals(false, answer.get("media_tags_configured"));
        assertNull(answer.get("lead_tag"));
        assertEquals(List.of(), answer.get("content_blocks"));
        assertNull(answer.get("site"));
        assertTrue(answer.get("version").toString().matches("^[0-9a-f]{16}$"));

        institute.setSetting("{not json");
        assertEquals(false, writer.get("inst-1").get("media_tags_configured"));
    }

    /** A site tag naming a deleted or archived catalogue: no lookup that would throw, the site reads as none. */
    @Test
    void aSiteTagOfAMissingCatalogueReadsAsNoSiteWithoutTheLookup() {
        when(siteResolver.resolve("inst-1")).thenReturn(new CatalogSiteResolver.Resolution("gone", "settings", null,
                null));
        when(siteResolver.catalogueExists("inst-1", "gone")).thenReturn(false);
        assertNull(writer.get("inst-1").get("site"));
        org.mockito.Mockito.verify(catalogueService, org.mockito.Mockito.never())
                .getCatalogueByInstituteAndTag(org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void theSitePanelShowsTheSiteLanguagesBaseFirst() {
        when(siteResolver.resolve("inst-1")).thenReturn(new CatalogSiteResolver.Resolution("my shop", "settings", null,
                null));
        when(siteResolver.catalogueExists("inst-1", "my shop")).thenReturn(true);
        when(catalogueService.getCatalogueByInstituteAndTag("inst-1", "my shop")).thenReturn(CourseCatalogueResponse
                .builder().id("cat-1").catalogueJson("""
                        {"globalSettings": {"i18n": {"enabled": true, "defaultLocale": "HI",
                          "locales": [{"code": "en", "label": "English"}, {"code": "hi"}, {"code": "not a code"}]}}}
                        """).build());
        @SuppressWarnings("unchecked")
        Map<String, Object> site = (Map<String, Object>) writer.get("inst-1").get("site");
        assertEquals("cat-1", site.get("id"));
        assertEquals("hi", site.get("base_locale"));
        assertEquals(List.of("hi", "en"), site.get("locales"));
        assertEquals("/manage-pages/editor/my%20shop", site.get("editor_path"));

        when(catalogueService.getCatalogueByInstituteAndTag("inst-1", "my shop"))
                .thenThrow(new RuntimeException("Catalogue not found for tag"));
        assertNull(writer.get("inst-1").get("site"));
    }

    @Test
    void aSaveWritesOnlyItsKeysAndKeepsEveryOtherKeyByteEqual() throws Exception {
        JsonNode before = storedData().deepCopy();
        String naming = JSON.readTree(institute.getSetting()).get("setting").get("NAMING_SETTING").toString();

        Map<String, Object> answer = put("""
                {"media_tags": [" real", "RENDER", "real"], "lead_tag": "real",
                 "content_blocks": [{"code": "care", "title": {"hi": " देखभाल ", "en": "Care"}}, {"code": "story"}]}
                """);

        JsonNode data = storedData();
        for (String key : OTHER_KEYS) {
            assertEquals(before.get(key).toString(), data.get(key).toString(), key);
        }
        assertEquals(naming, JSON.readTree(institute.getSetting()).get("setting").get("NAMING_SETTING").toString());
        assertEquals("[\"REAL\",\"RENDER\"]", data.get("mediaTags").toString());
        assertEquals("REAL", data.get("leadMediaTag").asText());
        assertEquals("[{\"code\":\"care\",\"title\":{\"hi\":\"देखभाल\",\"en\":\"Care\"}},{\"code\":\"story\"}]",
                data.get("contentBlocks").toString());
        assertEquals(List.of("REAL", "RENDER"), answer.get("media_tags"));
        assertEquals("REAL", answer.get("lead_tag"));
        assertEquals(answer.get("version"), writer.get("inst-1").get("version"), "the answer is what a GET reads");

        ArgumentCaptor<String> was = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> now = ArgumentCaptor.forClass(String.class);
        verify(settingWriter, times(1)).putSettingKey(eq(institute), eq("COMMERCE_SETTING"), any(), any());
        verify(audit, times(1)).record(eq("inst-1"), eq("staff-1"), isNull(), eq("STOREFRONT_SETTINGS_CHANGED"),
                eq("COMMERCE_SETTING"), eq("COMMERCE_SETTING"), was.capture(), now.capture(), isNull());
        assertEquals("{}", was.getValue());
        assertTrue(now.getValue().contains("\"leadMediaTag\":\"REAL\""));
        assertFalse(now.getValue().contains("holdMinutes"), "the audit row holds this section only");
    }

    @Test
    void theSameValuesAgainWriteNothing() throws Exception {
        put("{\"media_tags\": [\"REAL\"], \"lead_tag\": \"REAL\"}");
        String setting = institute.getSetting();
        Map<String, Object> again = put("{\"media_tags\": [\"real\"], \"lead_tag\": \"REAL\", \"content_blocks\": []}");
        assertEquals(setting, institute.getSetting());
        verify(settingWriter, times(1)).putSettingKey(any(), anyString(), any(), any());
        verify(audit, times(1)).record(anyString(), anyString(), any(), anyString(), anyString(), anyString(), any(),
                any(), any());
        assertEquals(writer.get("inst-1").get("version"), again.get("version"));
    }

    @Test
    void aLeadTagOutsideTheListIsRefused() throws Exception {
        String setting = institute.getSetting();
        InvalidRequestException refused = assertThrows(InvalidRequestException.class,
                () -> put("{\"media_tags\": [\"REAL\"], \"lead_tag\": \"RENDER\"}"));
        assertTrue(refused.getMessage().contains("lead_tag RENDER"));
        assertThrows(InvalidRequestException.class, () -> put("{\"lead_tag\": \"HERO\"}"),
                "the built-in tags are not a list of the shop's own");
        assertNothingWritten(setting);

        put("{\"media_tags\": [\"REAL\", \"RENDER\"], \"lead_tag\": \"REAL\"}");
        assertThrows(InvalidRequestException.class, () -> put("{\"media_tags\": [\"RENDER\"]}"),
                "dropping the lead tag from the list needs a new lead");
        assertNull(put("{\"media_tags\": [\"RENDER\"], \"lead_tag\": null}").get("lead_tag"));
    }

    @Test
    void aTagPhotosStillCarryCannotBeRemoved() throws Exception {
        put("{\"media_tags\": [\"REAL\", \"RENDER\"], \"lead_tag\": \"REAL\"}");
        String setting = institute.getSetting();
        photoRows.add(new Object[]{"RENDER", 2L});

        ConflictException refused = assertThrows(ConflictException.class, () -> put("{\"media_tags\": [\"REAL\"]}"));
        assertTrue(refused.getMessage().startsWith("TAG_IN_USE: RENDER on 2 photos"), refused.getMessage());
        assertEquals(setting, institute.getSetting());
        verify(photoQuery).setParameter("tags", List.of("RENDER"));
        verify(photoQuery, atLeastOnce()).setParameter("instituteId", "inst-1");
        verify(settingWriter, times(1)).putSettingKey(any(), anyString(), any(), any());

        photoRows.clear();
        assertEquals(List.of("REAL"), put("{\"media_tags\": [\"REAL\"]}").get("media_tags"));
    }

    @Test
    void replacingTheBuiltInTagsChecksThemToo() throws Exception {
        photoRows.add(new Object[]{"HERO", 1L});
        ConflictException refused = assertThrows(ConflictException.class,
                () -> put("{\"media_tags\": [\"REAL\"], \"lead_tag\": \"REAL\"}"));
        assertTrue(refused.getMessage().contains("HERO on 1 photo;"), refused.getMessage());
        verify(photoQuery).setParameter("tags", List.of("HERO", "SWATCH", "SIZE_CHART"));
    }

    @Test
    void removingAPresetIsAllowedAndNeedsNoPhotoCount() throws Exception {
        put("{\"content_blocks\": [{\"code\": \"care\"}, {\"code\": \"story\"}]}");
        Map<String, Object> answer = put("{\"content_blocks\": [{\"code\": \"story\", \"title\": {\"en\": \"Story\"}}]}");
        assertEquals(1, ((List<?>) answer.get("content_blocks")).size());
        assertEquals("[{\"code\":\"story\",\"title\":{\"en\":\"Story\"}}]", storedData().get("contentBlocks").toString());
        verify(photoQuery, never()).getResultList();
        assertEquals(List.of(), put("{\"content_blocks\": null}").get("content_blocks"));
        assertFalse(storedData().has("contentBlocks"));
    }

    @Test
    void aStaleVersionIsRefusedAndWritesNothing() throws Exception {
        String version = writer.get("inst-1").get("version").toString();
        put("{\"media_tags\": [\"REAL\"], \"lead_tag\": \"REAL\"}");
        String setting = institute.getSetting();
        ConflictException refused = assertThrows(ConflictException.class,
                () -> put("{\"version\": \"" + version + "\", \"media_tags\": [\"REAL\", \"RENDER\"]}"));
        assertTrue(refused.getMessage().startsWith("SETTINGS_CHANGED"));
        assertEquals(setting, institute.getSetting());

        String fresh = writer.get("inst-1").get("version").toString();
        assertNotEquals(version, fresh);
        assertEquals(List.of("REAL", "RENDER"),
                put("{\"version\": \"" + fresh + "\", \"media_tags\": [\"REAL\", \"RENDER\"]}").get("media_tags"));
    }

    @Test
    void anotherWritersKeyDoesNotChangeTheVersion() throws Exception {
        String version = writer.get("inst-1").get("version").toString();
        JsonNode root = JSON.readTree(institute.getSetting());
        ((ObjectNode) root.get("setting").get("COMMERCE_SETTING").get("data")).put("holdMinutes", 30);
        institute.setSetting(JSON.writeValueAsString(root));
        assertEquals(version, writer.get("inst-1").get("version"));
    }

    @Test
    void badValuesAreRefusedAndNothingIsWritten() {
        String setting = institute.getSetting();
        String longTitle = "x".repeat(61);
        StringBuilder manyTags = new StringBuilder("[");
        StringBuilder manyBlocks = new StringBuilder("[");
        for (int i = 0; i < 31; i++) {
            manyTags.append(i == 0 ? "" : ",").append("\"T").append(i).append('"');
            manyBlocks.append(i == 0 ? "" : ",").append("{\"code\": \"b").append(i).append("\"}");
        }
        for (String body : new String[]{
                "{\"media_tags\": [\"REAL-1\"]}",
                "{\"media_tags\": [\"" + "A".repeat(33) + "\"]}",
                "{\"media_tags\": [\"\"]}",
                "{\"media_tags\": [7]}",
                "{\"media_tags\": \"REAL\"}",
                "{\"media_tags\": " + manyTags.substring(0, manyTags.lastIndexOf(",\"T21\"")) + "]}",
                "{\"lead_tag\": 3}",
                "{\"content_blocks\": [{\"code\": \"Care\"}]}",
                "{\"content_blocks\": [{\"code\": \"care__x\"}]}",
                "{\"content_blocks\": [{\"code\": \"care\"}, {\"code\": \"care\"}]}",
                "{\"content_blocks\": [{\"code\": \"care\", \"title\": {\"en\": \"" + longTitle + "\"}}]}",
                "{\"content_blocks\": [{\"code\": \"care\", \"title\": {\"fr\": \"Soin\"}}]}",
                "{\"content_blocks\": [{\"code\": \"care\", \"title\": \"Care\"}]}",
                "{\"content_blocks\": [{\"code\": \"care\", \"html\": \"<p>x</p>\"}]}",
                "{\"content_blocks\": " + manyBlocks + "]}",
                "{\"shipping\": 1}",
                "[]"}) {
            assertThrows(InvalidRequestException.class, () -> put(body), body);
        }
        assertNothingWritten(setting);
    }
}
