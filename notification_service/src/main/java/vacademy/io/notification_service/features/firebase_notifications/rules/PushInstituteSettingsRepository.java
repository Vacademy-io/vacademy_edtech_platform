package vacademy.io.notification_service.features.firebase_notifications.rules;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PushInstituteSettingsRepository extends JpaRepository<PushInstituteSettings, String> {
}
