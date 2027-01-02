package vacademy.io.assessment_service.features.question_bank.controller;


import vacademy.io.assessment_service.core.security.InstituteStaffRoute;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.assessment_service.features.question_bank.dto.AddQuestionPaperDTO;
import vacademy.io.assessment_service.features.question_bank.dto.AddedQuestionPaperResponseDto;
import vacademy.io.assessment_service.features.question_bank.dto.EditQuestionPaperDTO;
import vacademy.io.assessment_service.features.question_bank.dto.UpdateQuestionPaperStatus;
import vacademy.io.assessment_service.features.question_bank.manager.AddQuestionPaperFromImportManager;
import vacademy.io.assessment_service.features.question_bank.manager.EditQuestionPaperManager;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

@RestController
@RequestMapping("/assessment-service/question-paper/manage/v1")
public class AddQuestionPaperController {

    @Autowired
    AddQuestionPaperFromImportManager addQuestionPaperFromImportManager;

    @Autowired
    EditQuestionPaperManager editQuestionPaperManager;

    @PostMapping("/add")
    @InstituteStaffRoute(institutes = "#questionRequestBody?.instituteId")
    public ResponseEntity<AddedQuestionPaperResponseDto> addQuestionPaper(@RequestAttribute("user") CustomUserDetails user, @RequestBody AddQuestionPaperDTO questionRequestBody) {
        try {
            return ResponseEntity.ok(addQuestionPaperFromImportManager.addQuestionPaper(user, questionRequestBody, false));
        } catch (JsonProcessingException e) {
            throw new VacademyException(e.getMessage());
        }
    }

    @PatchMapping("/edit")
    @InstituteStaffRoute(institutes = "#questionRequestBody?.instituteId", papersChanged = "#questionRequestBody?.id",
            questionsChanged = {"#questionRequestBody?.updatedQuestions?.![id]", "#questionRequestBody?.deletedQuestions?.![id]"})
    public ResponseEntity<Boolean> editQuestionPaper(@RequestAttribute("user") CustomUserDetails user, @RequestBody EditQuestionPaperDTO questionRequestBody) {

        try {
            return ResponseEntity.ok(addQuestionPaperFromImportManager.editQuestionPaper(user, questionRequestBody));
        } catch (JsonProcessingException e) {
            throw new VacademyException(e.getMessage());
        }

    }

    @PostMapping("/mark-status")
    @InstituteStaffRoute(institutes = "#updateQuestionPaperStatus?.instituteId", papersChanged = "#updateQuestionPaperStatus?.questionPaperId")
    public ResponseEntity<Boolean> markStatusOfQuestionPaper(@RequestAttribute("user") CustomUserDetails user, @RequestBody UpdateQuestionPaperStatus updateQuestionPaperStatus) {

        return ResponseEntity.ok(editQuestionPaperManager.markQuestionPaperAsFavourite(user, updateQuestionPaperStatus));
    }


}
