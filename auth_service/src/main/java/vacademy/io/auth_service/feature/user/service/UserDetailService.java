package vacademy.io.auth_service.feature.user.service;

import vacademy.io.auth_service.feature.auth.service.PasswordOnlyAccounts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vacademy.io.auth_service.feature.user.dto.UserBasicDetailsDto;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.LoginUse;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.StreamSupport;

@Service
public class UserDetailService {

    @Autowired
    UserRepository userRepository;

    @Autowired
    UserAccountAccessGuard accountAccessGuard;

    public List<UserBasicDetailsDto> getUserBasicDetails(CustomUserDetails userDetails, List<String> userIds) {
        List<User> allUsers = StreamSupport
            .stream(userRepository.findAllById(userIds).spliterator(), false)
            .toList();

        List<UserBasicDetailsDto> response = new ArrayList<>();
        allUsers.forEach(user->{
            response.add(UserBasicDetailsDto.builder()
                .id(user.getId())
                .faceFileId(user.getProfilePicFileId())
                .name(user.getFullName()).build());
        });

        return response;
    }

    /**
     * A person with their stored password, for one of our services.
     *
     * @param instituteId the institute the login is used for. The password is null for someone whose
     *                    login it does not get ({@link UserAccountAccessGuard#loginsKeptFrom})
     */
    public UserDTO getUserByIdWithPassword(String userId, String instituteId){
        User user = userRepository.findById(userId).orElseThrow(()->new VacademyException("User not found"));
        UserDTO userDTO = new UserDTO(user);
        boolean keptBack = accountAccessGuard.isLoginKeptFrom(LoginUse.STORED_LOGIN, instituteId, null, user.getId());
        userDTO.setPassword(keptBack ? null : PasswordOnlyAccounts.passwordForServices(user));
        return userDTO;
    }
}
