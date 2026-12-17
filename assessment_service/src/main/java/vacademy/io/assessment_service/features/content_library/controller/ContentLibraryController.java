package vacademy.io.assessment_service.features.content_library.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.assessment_service.features.assessment_folder.service.AssessmentFolderAccessGuard;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Counts;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.FilterRequest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.IdsRequest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.ImportRequest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.ImportResponse;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Interest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Material;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.MaterialPage;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Pack;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.SearchRequest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.SearchResponse;
import vacademy.io.assessment_service.features.content_library.service.ContentLibrarySearchIndexer;
import vacademy.io.assessment_service.features.content_library.service.ContentLibrarySearchService;
import vacademy.io.assessment_service.features.content_library.service.ContentLibrarySearchStore;
import vacademy.io.assessment_service.features.content_library.service.ContentLibraryService;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryAccess;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

/** Content Library materials. Institute staff read and add; only the owner institute imports, approves and removes. */
@RestController
@RequestMapping("/assessment-service/content-library/v1")
@RequiredArgsConstructor
public class ContentLibraryController {

    private final ContentLibraryService service;
    private final ContentLibrarySearchService searchService;
    private final ContentLibrarySearchStore searchStore;
    private final ContentLibrarySearchIndexer searchIndexer;
    private final QuestionLibraryAccess libraryAccess;
    private final AssessmentFolderAccessGuard accessGuard;

    @GetMapping("/counts")
    public ResponseEntity<Counts> counts(@RequestAttribute("user") CustomUserDetails user,
                                         @RequestHeader(value = "clientId", required = false) String clientId,
                                         @RequestParam("instituteId") String instituteId,
                                         @RequestParam(value = "levels", required = false) Integer levels,
                                         @RequestParam(value = "under", required = false) String under) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(service.counts(instituteId, levels, under));
    }

    @PostMapping("/materials/filter")
    public ResponseEntity<MaterialPage> list(@RequestAttribute("user") CustomUserDetails user,
                                             @RequestHeader(value = "clientId", required = false) String clientId,
                                             @RequestParam("instituteId") String instituteId,
                                             @RequestParam(value = "pageNo", defaultValue = "0") int pageNo,
                                             @RequestParam(value = "pageSize", defaultValue = "24") int pageSize,
                                             @RequestBody(required = false) FilterRequest request) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(service.list(instituteId, request, pageNo, pageSize));
    }

    /** Videos, PDFs, interactive pages and questions in one answer, with the tags that narrow it down. */
    @PostMapping("/search")
    public ResponseEntity<SearchResponse> search(@RequestAttribute("user") CustomUserDetails user,
                                                 @RequestHeader(value = "clientId", required = false) String clientId,
                                                 @RequestParam("instituteId") String instituteId,
                                                 @RequestParam(value = "pageNo", defaultValue = "0") int pageNo,
                                                 @RequestParam(value = "pageSize", defaultValue = "24") int pageSize,
                                                 @RequestBody SearchRequest request) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(searchService.search(instituteId, request, pageNo, pageSize));
    }

    @GetMapping("/pack")
    public ResponseEntity<Pack> pack(@RequestAttribute("user") CustomUserDetails user,
                                     @RequestHeader(value = "clientId", required = false) String clientId,
                                     @RequestParam("instituteId") String instituteId,
                                     @RequestParam("nodeId") String nodeId,
                                     @RequestParam(value = "languages", required = false) List<String> languages) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(service.pack(instituteId, nodeId, languages));
    }

    @PostMapping("/materials/prepare")
    public ResponseEntity<List<Material>> prepare(@RequestAttribute("user") CustomUserDetails user,
                                                  @RequestHeader(value = "clientId", required = false) String clientId,
                                                  @RequestParam("instituteId") String instituteId,
                                                  @RequestBody IdsRequest request) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(service.prepare(instituteId, request.ids()));
    }

    @GetMapping("/interest")
    public ResponseEntity<Interest> interest(@RequestAttribute("user") CustomUserDetails user,
                                             @RequestHeader(value = "clientId", required = false) String clientId,
                                             @RequestParam("instituteId") String instituteId) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(service.interest(instituteId));
    }

    @PutMapping("/interest")
    public ResponseEntity<Interest> saveInterest(@RequestAttribute("user") CustomUserDetails user,
                                                 @RequestHeader(value = "clientId", required = false) String clientId,
                                                 @RequestParam("instituteId") String instituteId,
                                                 @RequestBody Interest request) {
        accessGuard.requireStaff(user, clientId, instituteId);
        return ResponseEntity.ok(service.saveInterest(instituteId, user.getUserId(), request));
    }

    @PostMapping("/materials/import")
    public ResponseEntity<ImportResponse> importItems(@RequestAttribute("user") CustomUserDetails user,
                                                      @RequestHeader(value = "clientId", required = false) String clientId,
                                                      @RequestParam("instituteId") String instituteId,
                                                      @RequestBody ImportRequest request) {
        requireOwner(user, clientId, instituteId);
        ImportResponse done = service.importItems(instituteId, user.getUserId(), request);
        searchIndexer.ask();
        return ResponseEntity.ok(done);
    }

    @PostMapping("/materials/approve")
    public ResponseEntity<Map<String, Integer>> approve(@RequestAttribute("user") CustomUserDetails user,
                                                        @RequestHeader(value = "clientId", required = false) String clientId,
                                                        @RequestParam("instituteId") String instituteId,
                                                        @RequestBody IdsRequest request) {
        requireOwner(user, clientId, instituteId);
        int approved = service.approve(instituteId, request.ids());
        searchIndexer.ask();
        return ResponseEntity.ok(Map.of("approved", approved));
    }

    @PostMapping("/materials/remove")
    public ResponseEntity<Map<String, Integer>> remove(@RequestAttribute("user") CustomUserDetails user,
                                                       @RequestHeader(value = "clientId", required = false) String clientId,
                                                       @RequestParam("instituteId") String instituteId,
                                                       @RequestBody IdsRequest request) {
        requireOwner(user, clientId, instituteId);
        int removed = service.remove(instituteId, request.ids());
        if (removed > 0) searchStore.dropItems(request.ids());
        return ResponseEntity.ok(Map.of("removed", removed));
    }

    private void requireOwner(CustomUserDetails user, String clientId, String instituteId) {
        accessGuard.requireStaff(user, clientId, instituteId);
        libraryAccess.requireOwner(instituteId);
    }
}
