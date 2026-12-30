package vacademy.io.admin_core_service.features.live_session.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A class's own "what the host can see" values are set by an institute ADMIN only, the same people
 * who set its Live Class default. A teacher saving the class keeps whatever the admin stored.
 */
class Step1HostViewAdminOnlyTest {

    private static final String INSTITUTE = "inst-1";

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private static void appSelects(String instituteId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (instituteId != null) {
            request.addHeader("clientId", instituteId);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static LiveSessionStep1RequestDTO.BbbConfigDTO config(Boolean list, Boolean count) {
        LiveSessionStep1RequestDTO.BbbConfigDTO cfg = new LiveSessionStep1RequestDTO.BbbConfigDTO();
        cfg.setRecord(true);
        cfg.setHostShowParticipantList(list);
        cfg.setHostShowParticipantCount(count);
        return cfg;
    }

    /** Runs the real save step (no beans involved) and returns the bbb_config JSON it stored. */
    private static String save(LiveSession session, LiveSessionStep1RequestDTO.BbbConfigDTO cfg,
            CustomUserDetails user) throws Exception {
        LiveSessionStep1RequestDTO request = new LiveSessionStep1RequestDTO();
        request.setInstituteId(INSTITUTE);
        request.setBbbConfig(cfg);
        Method m = Step1Service.class.getDeclaredMethod("updateSessionFields",
                LiveSession.class, LiveSessionStep1RequestDTO.class, CustomUserDetails.class);
        m.setAccessible(true);
        m.invoke(new Step1Service(), session, request, user);
        return session.getBbbConfigJson();
    }

    private static LiveSession storedClass(String bbbConfigJson) {
        LiveSession session = new LiveSession();
        session.setInstituteId(INSTITUTE);
        session.setBbbConfigJson(bbbConfigJson);
        return session;
    }

    @Test
    @DisplayName("an ADMIN of the class's institute may choose")
    void adminMayChoose() {
        appSelects(INSTITUTE);
        assertTrue(Step1Service.mayChooseHostView(principal("admin-1", "ADMIN"), INSTITUTE));
    }

    @Test
    @DisplayName("a teacher, an admin of another institute, or a call without the institute header may not")
    void othersMayNot() {
        appSelects(INSTITUTE);
        assertFalse(Step1Service.mayChooseHostView(principal("teacher-1", "TEACHER"), INSTITUTE));
        appSelects("other-inst");
        assertFalse(Step1Service.mayChooseHostView(principal("admin-1", "ADMIN"), INSTITUTE));
        appSelects(null);
        assertFalse(Step1Service.mayChooseHostView(principal("admin-1", "ADMIN"), INSTITUTE));
        RequestContextHolder.resetRequestAttributes();
        assertFalse(Step1Service.mayChooseHostView(principal("admin-1", "ADMIN"), INSTITUTE));
        assertFalse(Step1Service.mayChooseHostView(null, INSTITUTE));
    }

    @Test
    @DisplayName("admin save: the class stores the admin's choice")
    void adminSaveStoresChoice() throws Exception {
        appSelects(INSTITUTE);
        String json = save(storedClass(null), config(false, true), principal("admin-1", "ADMIN"));
        assertTrue(json.contains("\"host_show_participant_list\":false"), json);
        assertTrue(json.contains("\"host_show_participant_count\":true"), json);
    }

    @Test
    @DisplayName("teacher edit: the admin's stored values stay, whatever the teacher sent")
    void teacherEditKeepsAdminValues() throws Exception {
        appSelects(INSTITUTE);
        LiveSession session = storedClass(
                "{\"record\":true,\"host_show_participant_list\":false,\"host_show_participant_count\":false}");
        String json = save(session, config(true, true), principal("teacher-1", "TEACHER"));
        assertTrue(json.contains("\"host_show_participant_list\":false"), json);
        assertTrue(json.contains("\"host_show_participant_count\":false"), json);
    }

    @Test
    @DisplayName("teacher creating a class: no values stored, so it follows the institute setting")
    void teacherCreateStoresNone() throws Exception {
        appSelects(INSTITUTE);
        String json = save(storedClass(null), config(true, true), principal("teacher-1", "TEACHER"));
        assertTrue(json.contains("\"host_show_participant_list\":null"), json);
        assertTrue(json.contains("\"host_show_participant_count\":null"), json);
    }

    @Test
    @DisplayName("teacher edit changes the rest of the BBB options as before")
    void teacherEditKeepsOtherOptionsWorking() throws Exception {
        appSelects(INSTITUTE);
        LiveSession session = storedClass("{\"record\":false}");
        LiveSessionStep1RequestDTO.BbbConfigDTO cfg = config(null, null);
        cfg.setDisableCam(true);
        String json = save(session, cfg, principal("teacher-1", "TEACHER"));
        assertTrue(json.contains("\"record\":true"), json);
        assertTrue(json.contains("\"disable_cam\":true"), json);
    }

    @Test
    @DisplayName("no BBB options in the request: the stored config is left alone")
    void noBbbConfigLeavesStoredAlone() throws Exception {
        appSelects(INSTITUTE);
        String stored = "{\"host_show_participant_list\":false}";
        LiveSession session = storedClass(stored);
        assertEquals(stored, save(session, null, principal("teacher-1", "TEACHER")));
    }

    @Test
    @DisplayName("a teacher's broken stored config cannot be used to unlock: values become unset")
    void brokenStoredConfig() throws Exception {
        appSelects(INSTITUTE);
        LiveSessionStep1RequestDTO.BbbConfigDTO cfg = config(true, true);
        save(storedClass("{not json"), cfg, principal("teacher-1", "TEACHER"));
        assertNull(cfg.getHostShowParticipantList());
        assertNull(cfg.getHostShowParticipantCount());
    }

    @Test
    @DisplayName("a class moved to another platform has no AI teacher in its meeting any more; staying on Meet changes nothing")
    void movedToAnotherPlatform() throws Exception {
        String stored = "{\"record\":true,\"ai_class\":\"AI\"}";
        for (String linkType : List.of("zoom", "ZOOM_MEETING", "OTHER", "gmeet")) {
            assertEquals("{\"record\":true,\"ai_class\":\"OFF\"}", saveMoved(stored, linkType), linkType);
        }
        for (String linkType : List.of("bbb", "BBB_MEETING")) {
            assertEquals(stored, saveMoved(stored, linkType), linkType);
        }
        assertEquals(stored, saveMoved(stored, null));
        assertEquals("{\"record\":true}", saveMoved("{\"record\":true}", "zoom"));
        assertNull(saveMoved(null, "zoom"));
    }

    private static String saveMoved(String stored, String linkType) throws Exception {
        LiveSession session = storedClass(stored);
        LiveSessionStep1RequestDTO request = new LiveSessionStep1RequestDTO();
        request.setInstituteId(INSTITUTE);
        request.setLinkType(linkType);
        Method m = Step1Service.class.getDeclaredMethod("updateSessionFields",
                LiveSession.class, LiveSessionStep1RequestDTO.class, CustomUserDetails.class);
        m.setAccessible(true);
        m.invoke(new Step1Service(), session, request, principal("teacher-1", "TEACHER"));
        return session.getBbbConfigJson();
    }
}
