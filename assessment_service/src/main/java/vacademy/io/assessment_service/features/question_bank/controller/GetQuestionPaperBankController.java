package vacademy.io.assessment_service.features.question_bank.controller;


import vacademy.io.assessment_service.core.security.InstituteStaffRoute;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.assessment_service.features.question_bank.dto.AllQuestionPaperResponse;
import vacademy.io.assessment_service.features.question_bank.dto.QuestionPaperFilter;
import vacademy.io.assessment_service.features.question_bank.manager.GetQuestionPaperManager;
import vacademy.io.assessment_service.features.tags.dto.TagDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static vacademy.io.common.core.constants.PageConstants.DEFAULT_PAGE_NUMBER;
import static vacademy.io.common.core.constants.PageConstants.DEFAULT_PAGE_SIZE;

@RestController
@RequestMapping("/assessment-service/question-paper/view/v1")

public class GetQuestionPaperBankController {

    @Autowired
    GetQuestionPaperManager getQuestionPaperManager;

    @PostMapping("/get-with-filters")
    @InstituteStaffRoute(institutes = "#instituteId")
    public ResponseEntity<AllQuestionPaperResponse> getQuestionPapers(@RequestAttribute("user") CustomUserDetails user, @RequestBody QuestionPaperFilter questionPaperFilter,
                                                                      @RequestParam(value = "pageNo", defaultValue = DEFAULT_PAGE_NUMBER, required = false) int pageNo,
                                                                      @RequestParam(value = "instituteId", required = true) String instituteId,
                                                                      @RequestParam(value = "pageSize", defaultValue = DEFAULT_PAGE_SIZE, required = false) int pageSize) {
        return ResponseEntity.ok(getQuestionPaperManager.getQuestionPapers(user, questionPaperFilter, instituteId, pageNo, pageSize));
    }

    @GetMapping("/question-tags")
    @InstituteStaffRoute(institutes = "#instituteId")
    public ResponseEntity<List<TagDTO>> getQuestionTags(@RequestAttribute("user") CustomUserDetails user,
                                                        @RequestParam("instituteId") String instituteId,
                                                        @RequestParam(value = "search", required = false) String search) {
        return ResponseEntity.ok(getQuestionPaperManager.getQuestionTags(instituteId, search));
    }
}
