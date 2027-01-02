package vacademy.io.assessment_service.features.assessment.controller;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.assessment_service.features.assessment.manager.AdminExportManager;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A failed PDF export must hand the caller its real reason even though the caller only accepts a PDF. */
class AdminExportExceptionHandlerTest {

    @Test
    void failedPdfExportReturnsTheReasonAsJsonDespitePdfAccept() throws Exception {
        AdminExportManager manager = Mockito.mock(AdminExportManager.class);
        Mockito.when(manager.getAiStudentReportPdf(any(), anyString(), anyString(), anyString(), anyBoolean()))
                .thenThrow(new VacademyException("The AI analysis is still being generated."));
        AdminExportController controller = new AdminExportController();
        ReflectionTestUtils.setField(controller, "adminExportManager", manager);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new AdminExportExceptionHandler())
                .build();

        mvc.perform(get("/assessment-service/assessment/export/pdf/ai-student-report")
                        .param("assessmentId", "a").param("attemptId", "b").param("instituteId", "c")
                        .requestAttr("user", Mockito.mock(CustomUserDetails.class))
                        .accept("application/pdf"))
                .andExpect(status().is(HttpStatus.NOT_EXTENDED.value()))
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.ex").value("The AI analysis is still being generated."));
    }
}
