package vacademy.io.admin_core_service.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Test support: a table whose ids are generated, saved to the way JPA saves an entity with
 * {@code @UuidGenerator}. An entity that carries the id of a row takes that row's place; any
 * other entity, with an id or without, becomes a new row with a generated id.
 */
public final class GeneratedIdTable<T> {

    private final Map<String, T> rows = new LinkedHashMap<>();
    private final Function<T, String> id;
    private final BiConsumer<T, String> setId;
    private int generated;

    public GeneratedIdTable(Function<T, String> id, BiConsumer<T, String> setId) {
        this.id = id;
        this.setId = setId;
    }

    /** A row that is there before the test starts, under the id it carries. */
    public void holds(T row) {
        rows.put(id.apply(row), row);
    }

    public T save(T entity) {
        if (!rows.containsKey(id.apply(entity))) {
            setId.accept(entity, "generated-" + ++generated);
        }
        rows.put(id.apply(entity), entity);
        return entity;
    }

    public List<T> saveAll(Iterable<T> entities) {
        List<T> saved = new ArrayList<>();
        entities.forEach(entity -> saved.add(save(entity)));
        return saved;
    }

    /** Null when no row has this id. */
    public T row(String id) {
        return rows.get(id);
    }

    public List<String> ids() {
        return List.copyOf(rows.keySet());
    }
}
