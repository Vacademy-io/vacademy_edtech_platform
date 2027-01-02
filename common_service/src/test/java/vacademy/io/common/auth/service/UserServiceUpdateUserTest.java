package vacademy.io.common.auth.service;

import org.junit.jupiter.api.Test;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class UserServiceUpdateUserTest {

    private final List<User> saved = new ArrayList<>();

    private UserService service() {
        UserService service = new UserService();
        service.userRepository = (UserRepository) Proxy.newProxyInstance(UserRepository.class.getClassLoader(),
                new Class<?>[]{UserRepository.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("save")) {
                        saved.add((User) args[0]);
                        return args[0];
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        return service;
    }

    @Test
    void theRootFlagKeepsItsStoredValueWhateverTheBodySays() {
        for (boolean stored : new boolean[]{true, false}) {
            for (boolean sent : new boolean[]{true, false}) {
                User user = User.builder().id("user-1").fullName("Asha").city("Pune").isRootUser(stored).build();
                UserDTO body = new UserDTO();
                body.setFullName("Asha Verma");
                body.setRootUser(sent);

                saved.clear();
                User answer = service().updateUser(user, body);

                assertSame(user, answer);
                assertEquals(List.of(user), saved);
                assertEquals(stored, answer.isRootUser());
                // The other fields are written as the body has them.
                assertEquals("Asha Verma", answer.getFullName());
                assertEquals("Pune", answer.getCity());
            }
        }
    }
}
