package vacademy.io.auth_service.feature.user.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.notification.dto.NotificationDTO;
import vacademy.io.auth_service.feature.notification.dto.unified.UnifiedSendResponse;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.user.dto.CredentialShareResult;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.institute.OriginInstituteResolver;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** One list of people, two kinds of mail: only the staff members' mails are kept without their text. */
class ShareLoginDetailsTest {

    private final UserRepository users = mock(UserRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final UserOperationService service = new UserOperationService();

    private static User account(String id, String roleName) {
        Role name = new Role();
        name.setName(roleName);
        UserRole role = new UserRole();
        role.setRole(name);
        role.setInstituteId("inst-1");
        role.setStatus("ACTIVE");
        User user = new User();
        user.setId(id);
        user.setUsername(id);
        user.setEmail(id + "@example.com");
        user.setPassword("stored-pw");
        user.setRoles(Set.of(role));
        return user;
    }

    /** Who was mailed with the flag set, and who without it. */
    private Map<Boolean, List<String>> share(User... people) {
        OriginInstituteResolver institutes = mock(OriginInstituteResolver.class);
        InstitutePolicyService policies = mock(InstitutePolicyService.class);
        when(policies.fetchLmsLoginUrls(any(), any())).thenReturn(Map.of());
        when(users.findUserDetailsByIds(any())).thenReturn(List.of(people));
        Map<Boolean, List<String>> mailed = Map.of(true, new ArrayList<>(), false, new ArrayList<>());
        when(notifications.sendEmailViaUnified(any(), any(), anyBoolean())).thenAnswer(call -> {
            NotificationDTO mail = call.getArgument(0);
            mail.getUsers().forEach(person -> mailed.get(call.<Boolean>getArgument(2)).add(person.getUserId()));
            return UnifiedSendResponse.builder().accepted(mail.getUsers().size()).build();
        });
        ReflectionTestUtils.setField(service, "userRepository", users);
        ReflectionTestUtils.setField(service, "notificationService", notifications);
        ReflectionTestUtils.setField(service, "institutePolicyService", policies);
        ReflectionTestUtils.setField(service, "originInstituteResolver", institutes);
        result = service.shareUserPasswords(List.of(people).stream().map(User::getId).toList(), "caller-1");
        return mailed;
    }

    private CredentialShareResult result;

    @Test
    void staffAndLearnersInOneListAreMailedSeparately() {
        Map<Boolean, List<String>> mailed = share(
                account("learner-1", "STUDENT"), account("teacher-1", "TEACHER"), account("learner-2", "STUDENT"));
        assertEquals(List.of("teacher-1"), mailed.get(true));
        assertEquals(List.of("learner-1", "learner-2"), mailed.get(false));
        assertEquals(3, result.getSent());
        assertEquals(0, result.getFailed());
    }

    @Test
    void aListOfLearnersIsOneRequestAndMissingMailsAreCounted() {
        User noMail = account("learner-3", "STUDENT");
        noMail.setEmail(null);
        Map<Boolean, List<String>> mailed = share(account("learner-1", "STUDENT"), noMail);
        assertEquals(List.of(), mailed.get(true));
        assertEquals(List.of("learner-1"), mailed.get(false));
        assertEquals(1, result.getSent());
        assertEquals(1, result.getFailed());
        verify(notifications).sendEmailViaUnified(any(), any(), eq(false));
    }
}
