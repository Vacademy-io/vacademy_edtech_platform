package vacademy.io.admin_core_service.features.session.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.commerce.common.CommerceLegacyGuard;
import vacademy.io.admin_core_service.features.enroll_invite.service.DefaultEnrollInviteService;
import vacademy.io.admin_core_service.features.faculty.service.FacultyService;
import vacademy.io.admin_core_service.features.group.service.GroupService;
import vacademy.io.admin_core_service.features.learner_invitation.services.LearnerInvitationService;
import vacademy.io.admin_core_service.features.level.dto.AddLevelWithSessionDTO;
import vacademy.io.admin_core_service.features.level.repository.LevelRepository;
import vacademy.io.admin_core_service.features.level.service.LevelService;
import vacademy.io.admin_core_service.features.packages.repository.PackageRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.packages.service.PackageSessionService;
import vacademy.io.admin_core_service.features.session.dto.AddNewSessionDTO;
import vacademy.io.admin_core_service.features.session.dto.EditSessionDTO;
import vacademy.io.admin_core_service.features.session.repository.SessionRepository;
import vacademy.io.admin_core_service.features.subject.service.SubjectService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.institute.entity.Level;
import vacademy.io.common.institute.entity.PackageEntity;
import vacademy.io.common.institute.entity.session.Session;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The level and session rows DEFAULT and INVITED stand for "none" in every institute. A request that
 * names one uses it and never writes to it; an institute's own row is still written.
 */
class SharedLevelAndSessionRowsTest {

    private final SessionRepository sessions = mock(SessionRepository.class);
    private final LevelRepository levels = mock(LevelRepository.class);
    private final PackageSessionRepository batches = mock(PackageSessionRepository.class);
    private final CustomUserDetails user = mock(CustomUserDetails.class);
    private SessionService service;
    private LevelService levelService;

    @BeforeEach
    void setUp() {
        service = new SessionService(sessions, batches, mock(LevelService.class), mock(PackageRepository.class),
                mock(SubjectService.class), mock(LearnerInvitationService.class), mock(GroupService.class),
                mock(DefaultEnrollInviteService.class), mock(FacultyService.class), mock(PackageSessionService.class),
                mock(CommerceLegacyGuard.class));
        levelService = new LevelService(levels, mock(PackageRepository.class), mock(PackageSessionService.class), sessions,
                batches, mock(LearnerInvitationService.class), mock(GroupService.class), mock(CommerceLegacyGuard.class));
        when(sessions.save(any(Session.class))).thenAnswer(call -> call.getArgument(0));
        when(levels.save(any(Level.class))).thenAnswer(call -> call.getArgument(0));
    }

    private Session session(String id) {
        Session session = new Session();
        session.setId(id);
        session.setSessionName("as it is");
        session.setStatus("ACTIVE");
        when(sessions.findById(id)).thenReturn(Optional.of(session));
        return session;
    }

    private Level level(String id) {
        Level level = new Level();
        level.setId(id);
        level.setLevelName("as it is");
        level.setDurationInDays(1);
        when(levels.findById(id)).thenReturn(Optional.of(level));
        return level;
    }

    private static EditSessionDTO edit() {
        EditSessionDTO edit = new EditSessionDTO();
        edit.setSessionName("another name");
        edit.setStatus("DELETED");
        edit.setCommaSeparatedHiddenPackageSessionIds("batch-1");
        edit.setCommaSeparatedVisiblePackageSessionIds("batch-2");
        return edit;
    }

    @Test
    void editingASharedSessionHidesAndShowsBatchesOnly() {
        for (String id : List.of("DEFAULT", "INVITED")) {
            Session shared = session(id);
            assertEquals("Session updated successfully.", service.editSession(edit(), id, user));
            assertEquals("as it is", shared.getSessionName());
            assertEquals("ACTIVE", shared.getStatus());
        }
        verify(sessions, never()).save(any());
        verify(batches, org.mockito.Mockito.times(2)).updateStatusByPackageSessionIds(eq("HIDDEN"), eq(new String[] {"batch-1"}));
        verify(batches, org.mockito.Mockito.times(2)).updateStatusByPackageSessionIds(eq("ACTIVE"), eq(new String[] {"batch-2"}));

        Session own = session("own");
        service.editSession(edit(), "own", user);
        assertEquals("another name", own.getSessionName());
        assertEquals("DELETED", own.getStatus());
        verify(sessions).save(own);
    }

    @Test
    void aCourseSavedWithASharedSessionLeavesItAsItIs() {
        for (String[] idAndStatus : new String[][] {{"DEFAULT", "ACTIVE"}, {"INVITED", "ACTIVE"}, {"INVITED", "DELETED"},
                {" invited ", "DELETED"}, {"DEFAULT", "DELETED"}}) {
            Session shared = session(idAndStatus[0].trim().toUpperCase());
            for (boolean asNew : new boolean[] {false, true}) {
                AddNewSessionDTO request = new AddNewSessionDTO();
                request.setId(idAndStatus[0]);
                request.setNewSession(asNew);
                request.setSessionName("another name");
                request.setStatus(idAndStatus[1]);
                request.setLevels(List.of(new AddLevelWithSessionDTO()));
                service.addOrUpdateSession(request, new PackageEntity(), "a", user);
                assertEquals("as it is", shared.getSessionName(), idAndStatus[0]);
                assertEquals("ACTIVE", shared.getStatus(), idAndStatus[0]);
            }
        }
        verify(sessions, never()).save(any());

        Session own = session("own");
        AddNewSessionDTO request = new AddNewSessionDTO();
        request.setId("own");
        request.setSessionName("another name");
        request.setStatus("DELETED");
        request.setLevels(List.of(new AddLevelWithSessionDTO()));
        service.addOrUpdateSession(request, new PackageEntity(), "a", user);
        assertEquals("another name", own.getSessionName());
        assertEquals("DELETED", own.getStatus());
    }

    @Test
    void aSharedLevelIsUsedAsItIs() {
        for (String id : List.of("DEFAULT", "INVITED")) {
            Level shared = level(id);
            assertSame(shared, levelService.createOrAddLevel(id, false, "another name", 99, "file", "a"));
            assertEquals("as it is", shared.getLevelName());
            assertEquals(1, shared.getDurationInDays());
        }
        verify(levels, never()).save(any());

        Level own = level("own");
        assertSame(own, levelService.createOrAddLevel("own", false, "another name", 99, "file", "a"));
        assertEquals("another name", own.getLevelName());
        assertEquals(99, own.getDurationInDays());
        verify(levels).save(own);
    }
}
