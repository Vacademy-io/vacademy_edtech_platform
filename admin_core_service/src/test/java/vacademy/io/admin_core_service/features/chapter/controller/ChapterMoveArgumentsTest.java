package vacademy.io.admin_core_service.features.chapter.controller;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.features.chapter.service.ChapterService;
import vacademy.io.common.auth.model.CustomUserDetails;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** POST /chapter/v1/move: each id reaches the service as what its name says. */
class ChapterMoveArgumentsTest {

    @Test
    void theChapterThatMovesIsTheOneCalledChapterId() throws Exception {
        ChapterService chapters = mock(ChapterService.class);
        CustomUserDetails user = mock(CustomUserDetails.class);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ChapterController(chapters)).build();
        assertEquals(200, mvc.perform(MockMvcRequestBuilders.post("/admin-core-service/chapter/v1/move")
                .param("existingPackageSessionId", "batch-1").param("newPackageSessionId", "batch-2")
                .param("oldModuleId", "module-1").param("moduleId", "module-2")
                .param("oldSubjectId", "subject-1").param("subjectId", "subject-2")
                .param("chapterId", "chapter").requestAttr("user", user)).andReturn().getResponse().getStatus());
        verify(chapters).moveChapter("batch-1", "module-1", "subject-1", "batch-2", "module-2", "subject-2", "chapter", user);
    }
}
