package vacademy.io.admin_core_service.features.onboarding.interview;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Date;
import java.util.List;

/** What an interview step records for one person. */
final class InterviewData {

    static final String BOOKING = "booking_id";
    static final String AT = "at";
    static final String PLACE = "place";
    static final String LINK = "link";
    static final String SCORE = "score";
    static final String NOTE = "note";

    private InterviewData() {
    }

    static Date at(ObjectNode data) {
        return data.path(AT).isNumber() ? new Date(data.path(AT).longValue()) : null;
    }

    static void clearTime(ObjectNode data) {
        data.remove(List.of(BOOKING, AT, PLACE, LINK));
    }
}
