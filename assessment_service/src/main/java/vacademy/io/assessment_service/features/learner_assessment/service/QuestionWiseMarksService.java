package vacademy.io.assessment_service.features.learner_assessment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.Top3CorrectResponseDto;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.Section;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.enums.QuestionResponseEnum;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.SectionRepository;
import vacademy.io.assessment_service.features.assessment.service.AttemptJsonScope;
import vacademy.io.assessment_service.features.learner_assessment.constants.AttemptJsonConstants;
import vacademy.io.assessment_service.features.learner_assessment.dto.QuestionStatusDto;
import vacademy.io.assessment_service.features.learner_assessment.dto.status_json.manual.LearnerManualAttemptDataDto;
import vacademy.io.assessment_service.features.learner_assessment.dto.status_json.manual.ManualQuestionAttemptDto;
import vacademy.io.assessment_service.features.learner_assessment.dto.status_json.manual.ManualSectionAttemptDto;
import vacademy.io.assessment_service.features.learner_assessment.entity.QuestionWiseMarks;
import vacademy.io.assessment_service.features.learner_assessment.repository.QuestionWiseMarksRepository;
import vacademy.io.assessment_service.features.question_core.entity.Question;
import vacademy.io.assessment_service.features.question_core.repository.QuestionRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Service
public class QuestionWiseMarksService {

    @Autowired
    QuestionWiseMarksRepository questionWiseMarksRepository;

    @Autowired
    SectionRepository sectionRepository;

    @Autowired
    QuestionRepository questionRepository;

    @Autowired
    QuestionAssessmentSectionMappingRepository questionAssessmentSectionMappingRepository;

    /** What counts in a paper handed in with an answer sheet. Optional in unit tests (then it is used as sent). */
    @Autowired(required = false)
    AttemptJsonScope attemptJsonScope = AttemptJsonScope.off();


    public QuestionWiseMarks updateQuestionWiseMarksForEveryQuestion(Assessment assessment,
                                                                     StudentAttempt attempt,
                                                                     Question question,
                                                                     String responseJson,
                                                                     Long timeTakenInSecs,
                                                                     String answerStatus,
                                                                     Section section,
                                                                     double marks,
                                                                     String marksSource) {

        Optional<QuestionWiseMarks> questionWiseMarksOpt = questionWiseMarksRepository.findByAssessmentIdAndStudentAttemptIdAndQuestionIdAndSectionId(assessment.getId(), attempt.getId(), question.getId(), section.getId());

        if (questionWiseMarksOpt.isPresent()) {
            QuestionWiseMarks questionWiseMarks = questionWiseMarksOpt.get();
            if (!Objects.isNull(timeTakenInSecs)) {
                questionWiseMarks.setTimeTakenInSeconds(timeTakenInSecs);
            }
            if (!Objects.isNull(responseJson)) {
                questionWiseMarks.setResponseJson(responseJson);
            }

            if (Math.abs(questionWiseMarks.getMarks() - marks) > 0.0001
                    || !Objects.equals(questionWiseMarks.getStatus(), answerStatus)
                    || !Objects.equals(questionWiseMarks.getMarksSource(), marksSource)) {
                // Submission review: the mark changed - an open edit form must notice.
                questionWiseMarks.setRevision(questionWiseMarks.getRevision() + 1);
            }
            questionWiseMarks.setMarks(marks);

            questionWiseMarks.setSection(section);
            questionWiseMarks.setStatus(answerStatus);
            // The caller's (re)scored source: KEYWORD for a keyword-matched long answer.
            questionWiseMarks.setMarksSource(marksSource);

            return questionWiseMarksRepository.save(questionWiseMarks);
        }

        QuestionWiseMarks questionWiseMarks = QuestionWiseMarks.builder()
                .assessment(assessment)
                .studentAttempt(attempt)
                .question(question)
                .timeTakenInSeconds(timeTakenInSecs)
                .responseJson(responseJson)
                .section(section)
                .status(answerStatus)
                .marksSource(marksSource)
                .marks(marks).build();


        return questionWiseMarksRepository.save(questionWiseMarks);


    }

    public QuestionStatusDto getQuestionStatusForAssessmentAndQuestion(String assessmentId, String questionId, String sectionId) {
        return questionWiseMarksRepository.findQuestionStatusAssessmentIdAndQuestionId(assessmentId, questionId, sectionId);
    }

    public List<Top3CorrectResponseDto> getTop3ParticipantsForCorrectResponse(String assessmentId, String questionId, String sectionId) {
        return questionWiseMarksRepository.findTop3ParticipantsForCorrectResponse(assessmentId, questionId, sectionId);
    }

    public List<QuestionWiseMarks> getAllQuestionWiseMarksForQuestionIdsAndAttemptId(String attemptId, List<String> questionIds, String sectionId) {
        return questionWiseMarksRepository.findAllQuestionWiseMarksForQuestionIdAndAttemptId(questionIds, attemptId, sectionId);
    }

    public List<QuestionWiseMarks> getAllQuestionWiseMarksForAttemptId(String attemptId, String assessmentId) {
        return questionWiseMarksRepository.findByStudentAttemptIdAndAssessmentId(attemptId, assessmentId);
    }

    public List<QuestionWiseMarks> createQuestionWiseMarks(List<QuestionWiseMarks> questionWiseMarks) {
        return questionWiseMarksRepository.saveAll(questionWiseMarks);
    }

    public Optional<QuestionWiseMarks> getQuestionWiseMarkForAssessmentIdAndSectionIdAndQuestionIdAndAttemptId(String assessmentId, String attemptId, String sectionId, String questionId) {
        return questionWiseMarksRepository.findByAssessmentIdAndStudentAttemptIdAndQuestionIdAndSectionId(assessmentId, attemptId, questionId, sectionId);
    }

    public QuestionWiseMarks createQuestionWiseMark(QuestionWiseMarks questionWiseMark) {
        return questionWiseMarksRepository.save(questionWiseMark);
    }

    public List<QuestionWiseMarks> createOrUpdateQuestionWiseMarksDataForManualAssessment(Assessment assessment, StudentAttempt studentAttempt, String jsonContent, LearnerManualAttemptDataDto attemptData) {
        SheetPaper paper = paperToUse(assessment, studentAttempt, jsonContent, attemptData.getSections());
        List<QuestionWiseMarks> allQuestionAttempts = new ArrayList<>();

        paper.sections().forEach(section -> {
            String sectionId = section.getSectionId();
            List<ManualQuestionAttemptDto> questions = section.getQuestions();

            Optional<Section> currentSection = paper.sectionRows().containsKey(sectionId)
                    ? paper.sectionRows().get(sectionId) : sectionRepository.findById(sectionId);
            if (currentSection.isEmpty()) throw new VacademyException("Section Not Found");

            for (ManualQuestionAttemptDto questionAttemptDto : questions) {

                String questionResponse = getQuestionDetails(questionAttemptDto.getQuestionId(), paper.json());

                Optional<QuestionWiseMarks> existingEntry = getQuestionWiseMarkForAssessmentIdAndSectionIdAndQuestionIdAndAttemptId(
                        assessment.getId(), studentAttempt.getId(), sectionId, questionAttemptDto.getQuestionId()
                );

                if (existingEntry.isEmpty()) {
                    allQuestionAttempts.add(QuestionWiseMarks.builder()
                            .assessment(assessment)
                            .section(currentSection.get())
                            .question(questionOf(questionAttemptDto.getQuestionId(), sectionId, paper))
                            .status(QuestionResponseEnum.PENDING.name())
                            .studentAttempt(studentAttempt)
                            .responseJson(questionResponse)
                            .build());
                } else {
                    // Update existing entry
                    QuestionWiseMarks existingMarks = existingEntry.get();
                    existingMarks.setStatus(QuestionResponseEnum.PENDING.name());
                    existingMarks.setResponseJson(questionResponse);
                    allQuestionAttempts.add(existingMarks);
                }
            }
        });

        return questionWiseMarksRepository.saveAll(allQuestionAttempts);

    }

    /**
     * A paper handed in with an answer sheet, as its marks rows are made from it.
     *
     * @param sectionRows for each section id the paper names, the section row read for it or that there
     *                    is none; empty in off mode
     * @param held        {@code question|section} of each question those sections' own lists hold; empty in off mode
     */
    private record SheetPaper(String json, List<ManualSectionAttemptDto> sections,
                              Map<String, Optional<Section>> sectionRows, Set<String> held) {
    }

    /**
     * The paper as sent or, in enforce mode, what counts of it (see {@link AttemptJsonScope}). The
     * sections it names are one read, however many ids there are, and their own lists are another;
     * when one of them fails the paper is used as sent.
     */
    private SheetPaper paperToUse(Assessment assessment, StudentAttempt studentAttempt, String jsonContent,
                                  List<ManualSectionAttemptDto> sections) {
        SheetPaper sent = new SheetPaper(jsonContent, sections, new HashMap<>(), new HashSet<>());
        if (!attemptJsonScope.active()) {
            return sent;
        }
        AttemptJsonScope.Reading reading = attemptJsonScope.reading(AttemptJsonScope.SHEET, studentAttempt.getId(),
                assessment.getId(), sections == null ? 0 : sections.size());
        SheetPaper paper = sent;
        try {
            paper = whatCounts(sent, reading);
        } catch (Exception e) {
            reading.notDecided();
        }
        reading.done();
        return paper;
    }

    private SheetPaper whatCounts(SheetPaper sent, AttemptJsonScope.Reading reading) throws JsonProcessingException {
        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode root = objectMapper.readTree(sent.json());
        JsonNode sections = root.path(AttemptJsonConstants.sections);

        Set<String> sectionIds = new LinkedHashSet<>();
        for (JsonNode section : sections) {
            String sectionId = section.path("sectionId").asText(null);
            if (sectionId != null) {
                sectionIds.add(sectionId);
            }
        }
        Map<String, Section> rows = new HashMap<>();
        if (!sectionIds.isEmpty()) {
            sectionRepository.findAllWithTestByIdIn(sectionIds).forEach(row -> rows.put(row.getId(), row));
            // After the read, so that a read that fails leaves every section to a read of its own, as in off mode.
            // An id without a row is one that no section has.
            sectionIds.forEach(id -> sent.sectionRows().put(id, Optional.ofNullable(rows.get(id))));
        }
        Map<String, Integer> listedAgain = new HashMap<>();
        if (!rows.isEmpty()) {
            for (QuestionAssessmentSectionMappingRepository.MarkingSchemeRow row : questionAssessmentSectionMappingRepository
                    .findMarkingSchemeRowsBySectionIds(new ArrayList<>(rows.keySet()))) {
                String key = row.getQuestionId() + "|" + row.getSectionId();
                if (!sent.held().add(key)) {
                    listedAgain.merge(key, 1, Integer::sum);
                }
            }
        }

        JsonNode own = reading.sectionsToUse(sections, rows, new AttemptJsonScope.Held(sent.held(), listedAgain, null));
        if (own == sections) {
            return sent;
        }
        ((ObjectNode) root).set(AttemptJsonConstants.sections, own);
        return new SheetPaper(objectMapper.writeValueAsString(root),
                objectMapper.treeToValue(root, LearnerManualAttemptDataDto.class).getSections(), sent.sectionRows(),
                sent.held());
    }

    /** A question that a section's own list holds exists: the row takes a reference to it, without a read. */
    private Question questionOf(String questionId, String sectionId, SheetPaper paper) {
        if (paper.held().contains(questionId + "|" + sectionId)) {
            return questionRepository.getReferenceById(questionId);
        }
        return questionRepository.findById(questionId)
                .orElseThrow(() -> new VacademyException("Question Not Found"));
    }

    public String getQuestionDetails(String questionId, String attemptDataJson) {
        try {
            ObjectMapper objectMapper = new ObjectMapper();
            JsonNode rootNode = objectMapper.readTree(attemptDataJson);

            // Iterate over the sections array
            JsonNode sections = rootNode.path(AttemptJsonConstants.sections);
            for (JsonNode section : sections) {
                JsonNode questions = section.path(AttemptJsonConstants.questions);

                // Iterate over the questions in the current section
                for (JsonNode question : questions) {
                    // Compare question_id to find the correct question
                    if (question.path(AttemptJsonConstants.questionId).asText().equals(questionId)) {
                        return objectMapper.writeValueAsString(question); // Return question as JSON string
                    }
                }
            }
            return "{}"; // Return empty JSON if questionId not found
        } catch (Exception e) {
            return "{}"; // Return empty JSON in case of error
        }
    }

    public List<QuestionWiseMarks> getAllQuestionWiseAttemptsForAssessmentIdAndQuestionIdAndSectionId(String assessmentId, String questionId, String sectionId){
        return questionWiseMarksRepository.findByAssessmentIdAndQuestionIdAndSectionId(questionId,assessmentId,sectionId);
    }

    public Long countUniqueRespondentForAssessment(String assessmentId) {
        return questionWiseMarksRepository.countUniqueRespondentForAssessment(assessmentId);
    }
}
