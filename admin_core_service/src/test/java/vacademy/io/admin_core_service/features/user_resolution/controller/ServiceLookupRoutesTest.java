package vacademy.io.admin_core_service.features.user_resolution.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.core.security.OwnServiceCallGuard;
import vacademy.io.common.exceptions.VacademyException;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** Every route of the two lookup controllers asks for a service's signature before it reads anything. */
class ServiceLookupRoutesTest {

    static Stream<Method> routes() {
        return Stream.of(UserResolutionController.class, CentralizedRecipientResolutionController.class)
                .flatMap(type -> Stream.of(type.getDeclaredMethods()))
                .filter(m -> m.isAnnotationPresent(PostMapping.class) || m.isAnnotationPresent(GetMapping.class));
    }

    @Test
    void allSevenRoutesAreCovered() {
        assertThat(routes()).hasSize(7);
    }

    @ParameterizedTest
    @MethodSource("routes")
    void anUnsignedCallReadsNothing(Method route) throws Exception {
        OwnServiceCallGuard guard = new OwnServiceCallGuard(mock(OpenRouteGuard.class), true);
        Constructor<?> constructor = route.getDeclaringClass().getDeclaredConstructors()[0];
        List<Object> services = new ArrayList<>();
        Object[] parts = Stream.of(constructor.getParameterTypes()).map(type -> {
            if (type == OwnServiceCallGuard.class) {
                return guard;
            }
            Object service = mock(type);
            services.add(service);
            return service;
        }).toArray();
        Object controller = constructor.newInstance(parts);
        Object[] arguments = Stream.of(route.getParameterTypes()).map(type -> {
            if (type == HttpServletRequest.class) {
                return new MockHttpServletRequest();
            }
            return type == int.class ? (Object) 0 : mock(type);
        }).toArray();

        Throwable refused = catchThrowable(() -> route.invoke(controller, arguments));

        assertThat(refused).isInstanceOf(InvocationTargetException.class);
        assertThat(refused.getCause()).isInstanceOf(VacademyException.class)
                .hasMessageContaining("Invalid client authentication");
        assertThat(services).isNotEmpty();
        services.forEach(service -> verifyNoInteractions(service));
    }
}
