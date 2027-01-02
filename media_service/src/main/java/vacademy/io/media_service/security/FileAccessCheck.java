package vacademy.io.media_service.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.service.EvalApiFileService;
import vacademy.io.media_service.service.FileService;

/**
 * Whether the caller may have what is inside a file, for routes that take a file id and answer with
 * the file's content or a link to it: {@link MediaFileReadGuard} and {@link PersonFileCheck}, both.
 */
@Component
@RequiredArgsConstructor
public class FileAccessCheck {

    private final FileService fileService;
    private final MediaFileReadGuard readGuard;
    private final PersonFileCheck personFileCheck;

    /** 403 when the caller may not read the file; an unknown id is left to the route to report. */
    public void require(String route, String fileId, HttpServletRequest request) {
        if (!allows(route, fileId, request)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "You do not have access to this file");
        }
    }

    public boolean allows(String route, String fileId, HttpServletRequest request) {
        return fileService.findMetadata(fileId).map(file -> allows(route, file, request)).orElse(true);
    }

    private boolean allows(String route, FileMetadata file, HttpServletRequest request) {
        return !EvalApiFileService.isReservedSource(file.getSource())
                && readGuard.allow(route, file, request, () -> fileService.isInPublicBucket(file.getKey()))
                && personFileCheck.allow(route, file, request);
    }
}
