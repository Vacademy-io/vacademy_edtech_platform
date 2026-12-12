package vacademy.io.admin_core_service.features.class_timetable.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Venue;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.UUID;

/** Rooms, halls and labs of an institute. */
@Service
@RequiredArgsConstructor
public class ClassVenueService {

    private final ClassTimetableRepository repository;

    public List<Venue> list(String instituteId) {
        return repository.findVenues(instituteId);
    }

    public Venue save(String instituteId, String venueId, Venue v, String by) {
        if (v == null || !StringUtils.hasText(v.name())) {
            throw bad("Give the room a name");
        }
        if (v.capacity() != null && v.capacity() < 1) {
            throw bad("Capacity must be at least 1");
        }
        if ((v.latitude() == null) != (v.longitude() == null)) {
            throw bad("Give both latitude and longitude, or neither");
        }
        if (v.latitude() != null && (Math.abs(v.latitude()) > 90 || Math.abs(v.longitude()) > 180)) {
            throw bad("That location is not on the map");
        }
        if (v.radiusM() != null && (v.radiusM() < 10 || v.radiusM() > 5000)) {
            throw bad("The allowed distance must be between 10 and 5000 metres");
        }
        if (venueId != null) {
            requireOwn(venueId, instituteId);
        }
        // A room's branch: one of the institute's branches, or the institute itself for head office.
        String branch = cut(v.subOrgId(), 255);
        if (branch != null && !branch.equals(instituteId) && !repository.isActiveBranchOf(branch, instituteId)) {
            throw bad("That branch is not part of this institute");
        }
        Venue saved = new Venue(venueId != null ? venueId : UUID.randomUUID().toString(), cut(v.subOrgId(), 255),
                cut(v.name(), 255), cut(v.building(), 255), cut(v.floor(), 64), v.capacity(), v.latitude(),
                v.longitude(), v.radiusM(), cut(v.classroomRoomId(), 255));
        repository.saveVenue(instituteId, saved, by);
        return saved;
    }

    /** Classes already in the room keep it; it is only no longer offered. */
    public void delete(String instituteId, String venueId) {
        repository.deleteVenue(venueId, instituteId);
    }

    public void requireOwn(String venueId, String instituteId) {
        if (!repository.isActiveVenueOf(venueId, instituteId)) {
            throw new VacademyException(HttpStatus.NOT_FOUND, "Room not found");
        }
    }

    static String cut(String value, int max) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }

    static VacademyException bad(String message) {
        return new VacademyException(HttpStatus.BAD_REQUEST, message);
    }
}
