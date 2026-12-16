package vacademy.io.admin_core_service.features.name_split;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import vacademy.io.admin_core_service.features.common.entity.CustomFields;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.common.service.CustomFieldValueService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A form that still carries an older "name" field next to First Name must build the
 * account name from First Name, whatever order the answers arrive in.
 */
class PersonNameServiceComposeTest {

    private static final String INSTITUTE = "inst-1";
    private static final String FIRST_ID = "06550c1f-461b-4b04-ba6f-198eca842f63";
    private static final String LAST_ID = "05de00ea-6bed-4a00-b80a-9900c8a2e88d";
    private static final String OLD_NAME_ID = "11111111-2222-3333-4444-555555555555";

    private PersonNameService service;

    @BeforeEach
    void setUp() {
        NameSplitSettingService settings = mock(NameSplitSettingService.class);
        when(settings.getSetting(anyString())).thenReturn(NameSplitSetting.builder()
                .enabled(true).firstNameFieldId(FIRST_ID).lastNameFieldId(LAST_ID).build());
        CustomFieldRepository repo = mock(CustomFieldRepository.class);
        when(repo.findAllById(any())).thenReturn(List.of(
                CustomFields.builder().id(FIRST_ID).fieldKey("full_name_inst_" + INSTITUTE).fieldName("First Name").build(),
                CustomFields.builder().id(LAST_ID).fieldKey("last_name_inst_" + INSTITUTE).fieldName("Last Name").build(),
                CustomFields.builder().id(OLD_NAME_ID).fieldKey("name").fieldName("name").build()));
        service = new PersonNameService(settings, repo, mock(NamedParameterJdbcTemplate.class),
                mock(CustomFieldValueService.class));
    }

    @Test
    void configuredFirstNameWinsOverOldNameFieldInEitherOrder() {
        Map<String, String> oldFirst = new LinkedHashMap<>();
        oldFirst.put(OLD_NAME_ID, "test");
        oldFirst.put(FIRST_ID, "jaiswar");
        oldFirst.put(LAST_ID, "manshu");
        assertThat(service.composeFromAnswers(INSTITUTE, oldFirst)).contains("jaiswar manshu");

        Map<String, String> configuredFirst = new LinkedHashMap<>();
        configuredFirst.put(FIRST_ID, "jaiswar");
        configuredFirst.put(OLD_NAME_ID, "test");
        configuredFirst.put(LAST_ID, "manshu");
        assertThat(service.composeFromAnswers(INSTITUTE, configuredFirst)).contains("jaiswar manshu");
    }

    @Test
    void oldNameFieldStillUsedWhenFirstNameIsBlank() {
        Map<String, String> answers = new LinkedHashMap<>();
        answers.put(FIRST_ID, " ");
        answers.put(OLD_NAME_ID, "Anne");
        answers.put(LAST_ID, "Smith");
        assertThat(service.composeFromAnswers(INSTITUTE, answers)).contains("Anne Smith");
    }

    @Test
    void anExistingAccountTakesTheTypedFirstAndLastName() {
        vacademy.io.common.auth.dto.UserDTO account = new vacademy.io.common.auth.dto.UserDTO();
        account.setId("u-1");
        account.setFullName("SelfSignUptesting");
        Map<String, String> answers = new LinkedHashMap<>();
        answers.put(FIRST_ID, "Manshu");
        answers.put(LAST_ID, "testing");
        java.util.List<String> sent = new java.util.ArrayList<>();

        service.keepTypedNameOnAccount(account, INSTITUTE, answers,
                (patch, userId) -> sent.add(userId + "=" + patch.getFullName() + "|" + patch.getEmail()));

        assertThat(sent).containsExactly("u-1=Manshu testing|null");
        assertThat(account.getFullName()).isEqualTo("Manshu testing");
    }

    @Test
    void anAccountWhoseNameAlreadyMatchesIsLeftAlone() {
        vacademy.io.common.auth.dto.UserDTO account = new vacademy.io.common.auth.dto.UserDTO();
        account.setId("u-1");
        account.setFullName("manshu  Testing");
        Map<String, String> answers = new LinkedHashMap<>();
        answers.put(FIRST_ID, "Manshu");
        answers.put(LAST_ID, "testing");
        java.util.List<String> sent = new java.util.ArrayList<>();

        service.keepTypedNameOnAccount(account, INSTITUTE, answers, (patch, userId) -> sent.add(userId));
        // No Last Name answer (a form without split names): nothing either.
        service.keepTypedNameOnAccount(account, INSTITUTE, Map.of(FIRST_ID, "Someone"), (patch, userId) -> sent.add(userId));

        assertThat(sent).isEmpty();
        assertThat(account.getFullName()).isEqualTo("manshu  Testing");
    }
}
