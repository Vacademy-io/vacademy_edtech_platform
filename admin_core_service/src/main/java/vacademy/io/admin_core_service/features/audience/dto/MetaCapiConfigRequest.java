package vacademy.io.admin_core_service.features.audience.dto;

import lombok.Data;

import java.util.List;

/**
 * Body of PUT /v1/oauth/meta/capi: the institute Meta Conversions API settings an admin
 * copies from Events Manager. One setup covers every Meta lead form of the institute.
 */
@Data
public class MetaCapiConfigRequest {

    /** Turn sending on or off. */
    private Boolean enabled;

    /** Dataset id (Events Manager, also shown as Pixel id). Digits only. Blank keeps the stored one. */
    private String datasetId;

    /**
     * Dataset access token (Events Manager → dataset Settings → Conversions API →
     * Generate access token). Null or blank keeps the stored token.
     */
    private String accessToken;

    /** lead_status.status_key values not to send to Meta, e.g. ["DUPLICATE"]. Null keeps the stored list. */
    private List<String> excludedStatusKeys;

    /** Meta connectors (forms) to leave out. Every other form is covered. Null keeps the stored choice. */
    private List<String> excludedConnectorIds;
}
