package vacademy.io.admin_core_service.features.name_split;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * {@code setting_json.setting.NAME_SPLIT_SETTING.data}: whether the institute collects a
 * person's name as First Name + Last Name, and which custom fields hold the two halves.
 * The account name (user.full_name) is always "First Last".
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class NameSplitSetting {

    public static final String SETTING_KEY = "NAME_SPLIT_SETTING";

    private boolean enabled;
    private String firstNameFieldId;
    private String lastNameFieldId;
    /** The name field's label before the toggle was turned on, restored when it is turned off. */
    private String firstNamePreviousLabel;
    /** The name field's own placeholder before the switch (may be null), restored when off. */
    private String firstNamePreviousPlaceholder;
    /** Form entries the switch added (removed again when it is turned off). */
    private java.util.List<String> addedMappingIds;
    /** Duplicate name entries the switch hid (shown again when it is turned off). */
    private java.util.List<String> hiddenMappingIds;
    /**
     * Last Name entries that were already on forms before the switch was turned on. Turning
     * it off removes every other Last Name entry, including ones added later by form saves
     * or copied into new invites. Null when unknown: then every Last Name entry is removed.
     */
    private java.util.List<String> keptLastNameMappingIds;

    public static NameSplitSetting off() {
        return NameSplitSetting.builder().enabled(false).build();
    }
}
