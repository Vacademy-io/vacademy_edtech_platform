package vacademy.io.admin_core_service.features.free_preview.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vacademy.io.admin_core_service.features.free_preview.entity.CourseFreePreview;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CourseFreePreviewRepository extends JpaRepository<CourseFreePreview, String> {

    List<CourseFreePreview> findByPackageId(String packageId);

    List<CourseFreePreview> findByPackageIdAndSlideIdIn(String packageId, Collection<String> slideIds);

    Optional<CourseFreePreview> findByPackageIdAndSlideId(String packageId, String slideId);
}
