package vacademy.io.admin_core_service.features.class_timetable.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.DeliveryMode;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Venue;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;

import java.util.ArrayList;
import java.util.List;

/** Where one date of a class is held, for the messages and pages that tell learners about it. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClassPlaceService {

    private static final Place ONLINE = new Place(DeliveryMode.ONLINE, null);

    private final ClassTimetableRepository repository;

    public record Place(DeliveryMode mode, Venue venue) {

        /** Nothing to join: the class exists only in the room. */
        public boolean inPersonOnly() {
            return mode == DeliveryMode.IN_PERSON;
        }

        /** "Room 4, Main Block, Floor 2", or empty when no room is set. */
        public String label() {
            if (venue == null) {
                return "";
            }
            List<String> parts = new ArrayList<>();
            for (String part : new String[] {venue.name(), venue.building(), floorLabel(venue.floor())}) {
                if (StringUtils.hasText(part)) {
                    parts.add(part.trim());
                }
            }
            return String.join(", ", parts);
        }

        private static String floorLabel(String floor) {
            return floor != null && floor.trim().matches("-?\\d+") ? "Floor " + floor.trim() : floor;
        }
    }

    /**
     * The series' mode and room, unless this date has its own. {@code scheduleId} may be null. Never throws:
     * if the place cannot be read the class counts as online, as every class did before rooms existed.
     */
    public Place placeOf(String seriesMode, String seriesVenueId, String scheduleId) {
        try {
            String[] own = StringUtils.hasText(scheduleId) ? repository.findDatePlace(scheduleId) : new String[2];
            DeliveryMode mode = DeliveryMode.of(own[0] != null ? own[0] : seriesMode);
            String venueId = own[1] != null ? own[1] : seriesVenueId;
            if (!mode.hasRoom()) {
                return ONLINE;
            }
            return place(mode, venueId);
        } catch (Exception e) {
            log.warn("class_timetable.place_failed schedule={}: {}", scheduleId, e.getMessage());
            return ONLINE;
        }
    }

    /** As {@link #placeOf(String, String, String)}, for a caller that only has the date's id. */
    public Place placeOfDate(String scheduleId) {
        try {
            return repository.findBySchedule(scheduleId).filter(d -> d.mode().hasRoom())
                    .map(d -> place(d.mode(), d.venueId())).orElse(ONLINE);
        } catch (Exception e) {
            log.warn("class_timetable.place_failed schedule={}: {}", scheduleId, e.getMessage());
            return ONLINE;
        }
    }

    private Place place(DeliveryMode mode, String venueId) {
        return new Place(mode, venueId == null ? null : repository.findVenuesByIds(List.of(venueId)).get(venueId));
    }
}
