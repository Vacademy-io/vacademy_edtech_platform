package vacademy.io.community_service.feature.presentation.controller;


import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.community_service.feature.presentation.dto.question.AddPresentationDto;
import vacademy.io.community_service.feature.presentation.dto.question.EditPresentationDto;
import vacademy.io.community_service.feature.presentation.dto.question.PresentationSlideDto;
import vacademy.io.community_service.feature.presentation.manager.PresentationCrudManager;
import vacademy.io.community_service.feature.presentation.util.AnswerKeySanitizer;

import java.util.List;

@RestController
@RequestMapping("/community-service/presentation")
public class AddEditPresentationController {

    @Autowired
    PresentationCrudManager presentationCrudManager;

    @Autowired
    PresentationAccess access;

    @PostMapping("/add-presentation")
    public ResponseEntity<AddPresentationDto> addPresentation(@RequestBody AddPresentationDto addPresentationDto, @RequestParam(required = false) String instituteId, @RequestHeader(value = "clientId", required = false) String clientId) {
        access.toInstitute(instituteId, clientId);
        return presentationCrudManager.addPresentation(addPresentationDto, instituteId);
    }

    @PostMapping("/edit-presentation")
    public ResponseEntity<List<PresentationSlideDto>> editPresentation(@RequestBody EditPresentationDto editPresentationDto, @RequestHeader(value = "clientId", required = false) String clientId) {
        access.toPresentation(editPresentationDto.getId(), clientId);
        return presentationCrudManager.editPresentation(editPresentationDto);
    }

    /**
     * Staff of the deck's institute get the full deck (the editor needs the answers). Everyone
     * else, including the anonymous public viewer, gets it without answer keys.
     */
    @GetMapping("/get-presentation")
    public ResponseEntity<?> getPresentation(@RequestParam String presentationId, @RequestHeader(value = "clientId", required = false) String clientId) {
        ResponseEntity<AddPresentationDto> full = presentationCrudManager.getPresentation(presentationId);
        if (access.mayReadAnswers(presentationId, clientId)) {
            return full;
        }
        return ResponseEntity.ok(AnswerKeySanitizer.sanitizedPresentation(full.getBody()));
    }

    @GetMapping("/get-all-presentation")
    public ResponseEntity<List<AddPresentationDto>> getAllPresentation(@RequestParam String instituteId, @RequestHeader(value = "clientId", required = false) String clientId) {
        access.toInstitute(instituteId, clientId);
        return presentationCrudManager.getAllPresentation(instituteId);

    }

    // In class AddEditPresentationController

    @PostMapping("/add-slide/after/{afterSlideOrder}")
    public ResponseEntity<PresentationSlideDto> addSlideInPresentation(
            @RequestParam String presentationId,
            @PathVariable Integer afterSlideOrder,
            @RequestBody PresentationSlideDto newSlideDto, @RequestHeader(value = "clientId", required = false) String clientId) {
        access.toPresentation(presentationId, clientId);
        return presentationCrudManager.addSlideAfterIndex(presentationId, afterSlideOrder, newSlideDto);
    }

}
