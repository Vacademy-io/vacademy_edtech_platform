package vacademy.io.auth_service.feature.user.repository;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.RoleRowTime;
import vacademy.io.common.auth.entity.Permissions;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The queries of {@link UserInstituteRoleRepository} are read against the mapped entities when the
 * service starts. This reads them the same way, with the entities mapped and no database: every
 * entity, attribute and parameter a query names has to exist.
 */
class UserInstituteRoleRepositoryQueryTest {

    private static StandardServiceRegistry registry;
    private static SessionFactory sessions;

    @BeforeAll
    static void mapTheEntities() {
        registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
                // The table names and types come from the annotations; no connection is opened.
                .applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false")
                .build();
        sessions = new MetadataSources(registry)
                .addAnnotatedClass(User.class)
                .addAnnotatedClass(UserRole.class)
                .addAnnotatedClass(Role.class)
                .addAnnotatedClass(Permissions.class)
                .buildMetadata()
                .buildSessionFactory();
    }

    @AfterAll
    static void close() {
        if (sessions != null) {
            sessions.close();
        }
        if (registry != null) {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }

    private static List<Method> queryMethods() {
        List<Method> methods = new ArrayList<>();
        for (Method method : UserInstituteRoleRepository.class.getDeclaredMethods()) {
            if (method.isAnnotationPresent(Query.class)) {
                methods.add(method);
            }
        }
        return methods;
    }

    private static void read(String jpql) {
        try (Session session = sessions.openSession()) {
            session.createQuery(jpql, Object[].class);
        }
    }

    @Test
    void everyQueryOfTheRepositoryReadsTheMappedEntities() {
        List<Method> methods = queryMethods();
        assertEquals(Set.of("findInstituteRolesByUserId", "findInstituteRolesByUserIds", "findRowsByIds", "findHeldRoles",
                "findRoleRowTimesByUserIds", "findInstituteRoleIdsByUserId"), methods.stream().map(Method::getName).collect(Collectors.toSet()));
        for (Method method : methods) {
            assertDoesNotThrow(() -> read(method.getAnnotation(Query.class).value()), method.getName());
        }
    }

    @Test
    void aQueryThatNamesSomethingTheEntityDoesNotHaveIsNotRead() {
        // The same reader refuses a wrong name, so the test above is not passing on anything it is given.
        String good = "SELECT ur.user.id AS userId, ur.createdAt AS createdAt FROM UserRole ur WHERE ur.user.id IN :userIds";
        assertDoesNotThrow(() -> read(good));
        assertThrows(RuntimeException.class, () -> read(good.replace("ur.createdAt", "ur.createdOn")));
        assertThrows(RuntimeException.class, () -> read(good.replace("FROM UserRole", "FROM UserRoles")));
    }

    @Test
    void everyNamedParameterOfAQueryIsGivenByItsMethod() {
        for (Method method : queryMethods()) {
            String jpql = method.getAnnotation(Query.class).value();
            Set<String> given = Arrays.stream(method.getParameters()).map(p -> p.getAnnotation(Param.class))
                    .map(Param::value).collect(Collectors.toSet());
            try (Session session = sessions.openSession()) {
                Set<String> asked = session.createQuery(jpql, Object[].class).getParameters().stream()
                        .map(jakarta.persistence.Parameter::getName).collect(Collectors.toSet());
                assertEquals(asked, given, method.getName());
            }
        }
    }

    @Test
    void theCreationTimeQueryNamesWhatItsRowReads() throws Exception {
        String jpql = UserInstituteRoleRepository.class.getMethod("findRoleRowTimesByUserIds", java.util.Collection.class)
                .getAnnotation(Query.class).value();
        // A row is read by alias: one alias for each getter of the projection.
        for (Method getter : RoleRowTime.class.getDeclaredMethods()) {
            String attribute = Character.toLowerCase(getter.getName().charAt(3)) + getter.getName().substring(4);
            assertTrue(jpql.contains(" AS " + attribute), attribute);
        }
        for (String time : List.of("CreatedAt", "UpdatedAt")) {
            String attribute = Character.toLowerCase(time.charAt(0)) + time.substring(1);
            assertEquals(LocalDateTime.class, RoleRowTime.class.getMethod("get" + time).getReturnType());
            assertEquals(LocalDateTime.class, UserRole.class.getDeclaredField(attribute).getType());
            // Each alias reads the attribute of its own name.
            assertTrue(jpql.contains("ur." + attribute + " AS " + attribute), attribute);
        }
        // Rows of every status are read, each with its status: the reader decides which of them count.
        assertTrue(!jpql.substring(jpql.indexOf("WHERE")).contains("status"));
        Parameter ids = UserInstituteRoleRepository.class
                .getMethod("findRoleRowTimesByUserIds", java.util.Collection.class).getParameters()[0];
        assertEquals("userIds", ids.getAnnotation(Param.class).value());
    }
}
