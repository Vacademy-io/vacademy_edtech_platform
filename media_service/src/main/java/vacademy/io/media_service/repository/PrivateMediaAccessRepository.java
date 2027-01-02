package vacademy.io.media_service.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vacademy.io.media_service.entity.PrivateMediaAccess;

import java.util.Collection;
import java.util.List;

public interface PrivateMediaAccessRepository extends JpaRepository<PrivateMediaAccess, String> {
    List<PrivateMediaAccess> findByObjectKeyIn(Collection<String> objectKeys);
}
