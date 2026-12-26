package vacademy.io.admin_core_service.features.enroll_invite;

import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link EnrollInviteRepository#findInstituteIdById} reads one column of an invite link. A query
 * that does not fit the mapping of the link stops the whole service from starting, so it is read
 * against that mapping here; no database is asked.
 */
class EnrollInviteInstituteLookupTest {

    @Test
    @DisplayName("the institute of a link is looked up by the link's id, as text and not as the link itself")
    void theLookupSelectsTheInstituteIdAlone() throws Exception {
        Method lookup = EnrollInviteRepository.class.getMethod("findInstituteIdById", String.class);
        assertEquals("java.util.Optional<java.lang.String>", lookup.getGenericReturnType().getTypeName());
        String query = lookup.getAnnotation(Query.class).value();

        var registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", "false")
                .applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false")
                .applySetting("hibernate.hbm2ddl.auto", "none")
                .build();
        try (SessionFactory links = new MetadataSources(registry).addAnnotatedClass(EnrollInvite.class)
                .buildMetadata().buildSessionFactory();
             var session = links.openSession()) {
            assertDoesNotThrow(() -> session.createSelectionQuery(query, String.class).setParameter("id", "invite-1"));
            // A query that selects the link does not pass for text.
            assertThrows(RuntimeException.class, () -> session.createSelectionQuery(
                    "SELECT ei FROM EnrollInvite ei WHERE ei.id = :id", String.class));
        }
    }
}
