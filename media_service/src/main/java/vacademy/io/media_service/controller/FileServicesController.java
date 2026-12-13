package vacademy.io.media_service.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.media_service.dto.UserToFileDTO;
import vacademy.io.media_service.security.MediaOwnerCheck;
import vacademy.io.media_service.service.UserToFileService;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/media-service")
public class FileServicesController {

    @Autowired
    private UserToFileService userToFileService;

    @Autowired
    private MediaOwnerCheck mediaOwnerCheck;

    @GetMapping("/get-user-files/{userId}")
    public ResponseEntity<List<UserToFileDTO>> getUserFilesByUserId(@RequestAttribute("user") CustomUserDetails userDetails, @PathVariable("userId") String userId) {
        mediaOwnerCheck.check("get-user-files", userDetails, userId);
        return ResponseEntity.ok(userToFileService.getUserFilesByUserId(userId));
    }

    @DeleteMapping("/delete-file/{fileIds}")
    public ResponseEntity<String> deleteFileByFileId(@RequestAttribute("user") CustomUserDetails userDetails, @PathVariable("fileIds") String fileIds) {
        return ResponseEntity.ok(userToFileService.deleteFilesByFileIds(fileIds, userDetails));
    }

    @GetMapping("/get-user-files-by-folders/{folderNames}/{userId}")
    public ResponseEntity<Map<String, List<UserToFileDTO>>> getUserFilesByFolder(@RequestAttribute("user") CustomUserDetails userDetails, @PathVariable("folderNames") String folderNames, @PathVariable("userId") String userId) {
        mediaOwnerCheck.check("get-user-files-by-folders", userDetails, userId);
        return ResponseEntity.ok(userToFileService.getUserFilesByFoldersAndUserId(folderNames, userId));
    }

    @GetMapping("/get-user-file/{userId}/{fileIds}")
    public ResponseEntity<List<UserToFileDTO>> getUserFile(@RequestAttribute("user") CustomUserDetails userDetails, @PathVariable("userId") String userId, @PathVariable("fileIds") String fileIds) {
        mediaOwnerCheck.check("get-user-file", userDetails, userId);
        return ResponseEntity.ok(userToFileService.getUserFiles(userId, fileIds));
    }
}