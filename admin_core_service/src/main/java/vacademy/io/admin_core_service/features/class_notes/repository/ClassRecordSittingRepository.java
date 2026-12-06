package vacademy.io.admin_core_service.features.class_notes.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vacademy.io.admin_core_service.features.class_notes.entity.ClassRecordSitting;

import java.util.Collection;
import java.util.List;

public interface ClassRecordSittingRepository extends JpaRepository<ClassRecordSitting, String> {

    List<ClassRecordSitting> findTop20ByRecordIdOrderByStartedAtDesc(String recordId);

    List<ClassRecordSitting> findByRecordIdInOrderByStartedAtDesc(Collection<String> recordIds);
}
