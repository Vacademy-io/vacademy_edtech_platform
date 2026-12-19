package vacademy.io.admin_core_service.features.invoice.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.catalog_api.rules.CourseFormats;
import vacademy.io.admin_core_service.features.invoice.util.CourseFormatResolver.CourseSource;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.institute.entity.Institute;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CourseFormatResolverTest {

    private static final String SITE = """
            {"globalSettings":{"courseFormats":{
              "ebook":{"label":"E-books","tags":["ebook","e-book"],"levels":["eBook"]},
              "live":{"label":"Live sessions","tags":["live session","live"]},
              "elearning":{"label":"Interactive, self-paced E-learning","tags":["self paced"]}
            }}}""";

    private static CourseFormats.Resolved formats() throws Exception {
        JsonNode root = new ObjectMapper().readTree(SITE);
        return CourseFormats.resolve(root.path("globalSettings"));
    }

    @Test
    @DisplayName("a course takes its format from a tag")
    void byTag() throws Exception {
        assertEquals(List.of("Live sessions"),
                CourseFormatResolver.labels(formats(), List.of(new CourseSource("Women, Live Session", "Level 1"))));
    }

    @Test
    @DisplayName("a course takes its format from its level name when no tag matches")
    void byLevel() throws Exception {
        assertEquals(List.of("E-books"),
                CourseFormatResolver.labels(formats(), List.of(new CourseSource("health", "ebook"))));
    }

    @Test
    @DisplayName("a format- tag names the format directly")
    void byFormatTag() throws Exception {
        assertEquals(List.of("Interactive, self-paced E-learning"),
                CourseFormatResolver.labels(formats(), List.of(new CourseSource("format-elearning", null))));
    }

    @Test
    @DisplayName("several courses list each format once, in the order matched")
    void severalCourses() throws Exception {
        assertEquals(List.of("E-books", "Live sessions"), CourseFormatResolver.labels(formats(), List.of(
                new CourseSource("ebook", null), new CourseSource("live", null), new CourseSource("e-book", null))));
    }

    @Test
    @DisplayName("no match, no formats, or no courses gives no label")
    void nothing() throws Exception {
        assertEquals(List.of(), CourseFormatResolver.labels(formats(), List.of(new CourseSource("other", "other"))));
        assertEquals(List.of(), CourseFormatResolver.labels(null, List.of(new CourseSource("ebook", null))));
        assertEquals(List.of(), CourseFormatResolver.labels(formats(), null));
        assertEquals(List.of(), CourseFormatResolver.labels(formats(), List.of()));
    }

    @Test
    @DisplayName("an institute that never set courseFormatSiteTag is off")
    void offByDefault() {
        InstituteSettingService settings = mock(InstituteSettingService.class);
        Institute institute = new Institute();
        CourseFormatResolver resolver = new CourseFormatResolver(settings, null, null, new ObjectMapper());

        when(settings.getSettingData(institute, "INVOICE_SETTING")).thenReturn(Map.of("taxIncluded", true));
        assertNull(resolver.siteTagOf(institute));
        when(settings.getSettingData(institute, "INVOICE_SETTING")).thenReturn(null);
        assertNull(resolver.siteTagOf(institute));
        when(settings.getSettingData(institute, "INVOICE_SETTING")).thenReturn(Map.of("courseFormatSiteTag", "  "));
        assertNull(resolver.siteTagOf(institute));
        assertNull(resolver.siteTagOf(null));
    }

    @Test
    @DisplayName("the site tag is read from the invoice settings, trimmed")
    void onWhenNamed() {
        InstituteSettingService settings = mock(InstituteSettingService.class);
        Institute institute = new Institute();
        when(settings.getSettingData(institute, "INVOICE_SETTING"))
                .thenReturn(Map.of("courseFormatSiteTag", " store "));

        assertEquals("store",
                new CourseFormatResolver(settings, null, null, new ObjectMapper()).siteTagOf(institute));
    }

    @Test
    @DisplayName("a payment that cannot be resolved has no format and no error")
    void unresolvable() {
        CourseFormatResolver resolver = new CourseFormatResolver(null, null, null, new ObjectMapper());
        assertEquals("", resolver.labelFor(new Institute(), "store", null));
        assertEquals("", resolver.labelFor(null, "store", null));
    }
}
