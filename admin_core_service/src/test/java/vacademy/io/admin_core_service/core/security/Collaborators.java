package vacademy.io.admin_core_service.core.security;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceContext;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Test support for {@link RuleDeployment}: a mock of everything some classes cannot be started
 * without, whether it comes by constructor or by field. What a class can do without (an optional
 * field) is left out, so it is there only when the test starts it.
 */
public final class Collaborators {

    private final Map<Class<?>, Object> beans = new LinkedHashMap<>();
    private final Map<Class<?>, String> names = new LinkedHashMap<>();
    private final List<Object> mocks = new ArrayList<>();

    public static Collaborators of(Class<?>... classes) {
        Collaborators all = new Collaborators();
        for (Class<?> type : classes) {
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                for (Class<?> parameter : constructor.getParameterTypes()) {
                    all.mock(parameter, null);
                }
            }
            for (Field field : type.getDeclaredFields()) {
                Autowired wired = field.getAnnotation(Autowired.class);
                if (wired != null && wired.required()) {
                    all.mock(field.getType(), field.getAnnotation(Qualifier.class));
                }
                if (field.isAnnotationPresent(PersistenceContext.class)) {
                    all.mock(EntityManagerFactory.class, null);
                }
            }
        }
        return all;
    }

    private void mock(Class<?> type, Qualifier name) {
        if (beans.containsKey(type)) {
            return;
        }
        Object mock = Mockito.mock(type);
        beans.put(type, mock);
        mocks.add(mock);
        if (name != null) {
            names.put(type, name.value());
        }
    }

    /** {@code bean} in place of the mock of this type. */
    public <T> Collaborators with(Class<T> type, T bean) {
        mocks.remove(beans.put(type, bean));
        return this;
    }

    /** No bean of these types: the test starts them. */
    public Collaborators without(Class<?>... started) {
        for (Class<?> type : started) {
            mocks.remove(beans.remove(type));
        }
        return this;
    }

    public <T> T get(Class<T> type) {
        return type.cast(beans.get(type));
    }

    /** Every mock, to clear or to check them all. */
    public Object[] mocks() {
        return mocks.toArray();
    }

    /** Hands them all to a service about to start. */
    public RuleDeployment giveTo(RuleDeployment service) {
        beans.forEach((type, bean) -> service.given(names.getOrDefault(type, type.getName()), bean));
        return service;
    }
}
