package vacademy.io.admin_core_service.features.audience.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lets the staff of a lead form's institute open the files a public submission of that form
 * carries.
 *
 * <p>Signed-out form pages upload through the media service's open signed-URL route, so the
 * stored file names no institute and the media service refuses a signed link to everyone but a
 * platform super admin: the "View attachment" link on the lead does not open. Once a submission
 * is saved, this tells the media service which institute owns the form; the media service only
 * grants files that sit in that form's own upload folder.
 *
 * <p>Runs off the request thread and never fails the submission; a failure is logged as
 * {@code FORM_UPLOAD_GRANT_FAILED}.
 */
@Slf4j
@Component
public class FormUploadAccessGranter {

    static final String ROUTE = "/media-service/internal/private-media/form-upload-grants";

    private final AudienceRepository audienceRepository;
    private final InternalClientUtils internalClientUtils;
    private final String clientName;
    private final String mediaServerBaseUrl;

    public FormUploadAccessGranter(AudienceRepository audienceRepository,
                                   InternalClientUtils internalClientUtils,
                                   @Value("${spring.application.name}") String clientName,
                                   @Value("${media.server.baseurl}") String mediaServerBaseUrl) {
        this.audienceRepository = audienceRepository;
        this.internalClientUtils = internalClientUtils;
        this.clientName = clientName;
        this.mediaServerBaseUrl = mediaServerBaseUrl;
    }

    /**
     * @param audienceId the lead form that was submitted
     * @param uploads    the submitted answers that hold an upload issued for that form
     *                   ({@code OpenUploadFormCheck.uploadsIssuedFor})
     */
    @Async("taskExecutor")
    public void grantLeadFormUploads(String audienceId, List<String> uploads) {
        if (audienceId == null || audienceId.isBlank() || uploads == null || uploads.isEmpty()) {
            return;
        }
        try {
            String instituteId = audienceRepository.findById(audienceId)
                    .map(Audience::getInstituteId)
                    .orElse(null);
            if (instituteId == null) {
                return;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("institute_id", instituteId);
            body.put("form_id", audienceId);
            body.put("urls", uploads);
            internalClientUtils.makeHmacRequest(clientName, HttpMethod.POST.name(), mediaServerBaseUrl, ROUTE, body);
        } catch (Exception e) {
            log.warn("FORM_UPLOAD_GRANT_FAILED form={} files={} error={}", audienceId, uploads.size(),
                    e.getClass().getSimpleName());
        }
    }
}
