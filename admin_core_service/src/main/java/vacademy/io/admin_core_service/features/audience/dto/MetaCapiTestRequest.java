package vacademy.io.admin_core_service.features.audience.dto;

import lombok.Data;

/** Body of POST /v1/oauth/meta/capi/test. */
@Data
public class MetaCapiTestRequest {

    /** Code from Events Manager → Test Events. Required: it keeps the event out of ad optimisation. */
    private String testEventCode;

    /**
     * Optional Meta lead id to test with (first column of the Ads Manager leads CSV).
     * When blank, the newest lead of the covered forms from the last 90 days is used.
     */
    private String leadId;
}
