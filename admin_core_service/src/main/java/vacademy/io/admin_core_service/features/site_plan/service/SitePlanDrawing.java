package vacademy.io.admin_core_service.features.site_plan.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import vacademy.io.common.exceptions.VacademyException;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks a plan drawing before it is stored: the public site draws it as given.
 *
 * <pre>
 * { "width", "height",
 *   "shapes": [{"kind": "ground|park|gate|road", "d"}],
 *   "labels": [{"text", "x", "y", "angle", "kind"}],
 *   "units":  [{"code", "d", "x", "y", "angle"}] }
 * </pre>
 *
 * Every "d" is a path made of straight lines only (M, L, Z and numbers).
 */
final class SitePlanDrawing {

    static final int MAX_CHARS = 400_000;
    static final int MAX_UNITS = 3_000;
    private static final Pattern PATH = Pattern.compile("^[MLZ0-9 .,\\-]{1,8000}$");
    private static final Pattern CODE = Pattern.compile("^[\\p{L}\\p{N}][\\p{L}\\p{N} ./-]{0,31}$");

    private SitePlanDrawing() {
    }

    /** The unit codes of a valid drawing, in drawing order; throws 400 otherwise. */
    static Set<String> requireValid(JsonNode drawing) {
        if (drawing == null || !drawing.isObject()) throw bad("drawing is required");
        if (drawing.toString().length() > MAX_CHARS) throw bad("drawing is too large");
        requireNumber(drawing, "width");
        requireNumber(drawing, "height");
        for (JsonNode shape : drawing.path("shapes")) requirePath(shape);
        for (JsonNode label : drawing.path("labels")) {
            requireNumber(label, "x");
            requireNumber(label, "y");
            if (label.path("text").asText("").length() > 80) throw bad("a label is too long");
        }
        JsonNode units = drawing.path("units");
        if (!units.isArray() || units.isEmpty() || units.size() > MAX_UNITS) throw bad("drawing needs 1 to " + MAX_UNITS + " units");
        Set<String> codes = new LinkedHashSet<>();
        for (JsonNode unit : units) {
            String code = unit.path("code").asText("");
            if (!CODE.matcher(code).matches()) throw bad("not a unit code: " + code);
            if (!codes.add(code)) throw bad("unit " + code + " is drawn twice");
            requirePath(unit);
            requireNumber(unit, "x");
            requireNumber(unit, "y");
        }
        return codes;
    }

    private static void requirePath(JsonNode node) {
        if (!PATH.matcher(node.path("d").asText("")).matches()) throw bad("a shape is not a straight-line path");
    }

    private static void requireNumber(JsonNode node, String field) {
        if (!node.path(field).isNumber()) throw bad(field + " must be a number");
    }

    private static VacademyException bad(String message) {
        return new VacademyException(HttpStatus.BAD_REQUEST, message);
    }
}
