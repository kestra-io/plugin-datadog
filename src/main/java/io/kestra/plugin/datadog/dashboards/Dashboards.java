package io.kestra.plugin.datadog.dashboards;

import io.kestra.plugin.datadog.DatadogClient;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Helpers shared by the dashboard tasks: the list call, the writable fields of a definition and the field diff. */
final class Dashboards {
    static final String PATH = "/api/v1/dashboard";
    static final String ID_PATTERN = "[A-Za-z0-9_-]+";
    static final int PAGE_SIZE = 100;
    private static final Set<String> SERVER = Set.of("id", "author_handle", "author_name", "created_at", "modified_at", "url");

    private Dashboards() {
    }

    static String path(String id) {
        return "%s/%s".formatted(PATH, id);
    }

    /** Reads dashboard summaries page by page, at most {@code limit} of them. */
    static List<Map<String, Object>> collect(DatadogClient client, Map<String, Object> params, int limit) throws Exception {
        var rows = new ArrayList<Map<String, Object>>();
        while (rows.size() < limit) {
            var count = Math.min(PAGE_SIZE, limit - rows.size());
            params.put("count", count);
            params.put("start", rows.size());
            if (!(client.get(PATH, params).map().get("dashboards") instanceof List<?> page)) {
                throw new IllegalStateException("Datadog returned an unexpected answer for the dashboard list: a `dashboards` array was expected");
            }
            for (var row : page) {
                if (row instanceof Map<?, ?> raw && rows.size() < limit) {
                    rows.add(object(raw));
                }
            }
            if (page.size() < count) {
                break;
            }
        }
        return rows;
    }

    /** The fields Datadog accepts back: the server-owned ones are removed. */
    static Map<String, Object> writable(Map<String, Object> source) {
        var result = new LinkedHashMap<String, Object>();
        source.forEach((key, value) -> {
            if (!SERVER.contains(key)) {
                result.put(key, value);
            }
        });
        return result;
    }

    static Map<String, Object> definition(Map<String, Object> source) {
        var result = source == null ? Map.<String, Object>of() : writable(source);
        if (result.isEmpty()) {
            throw new IllegalArgumentException("A non-empty dashboard `definition` is required. Give at least `title`, `layout_type` and `widgets`");
        }
        return result;
    }

    static Map<String, Object> object(Map<?, ?> source) {
        var result = new LinkedHashMap<String, Object>();
        source.forEach((key, value) -> {
            if (!(key instanceof String text)) {
                throw new IllegalArgumentException("Definition object keys must be strings");
            }
            result.put(text, value);
        });
        return result;
    }

    /** The supplied top-level fields replace the current ones. Fields that are not supplied keep their current value. */
    static Map<String, Object> merge(Map<String, Object> current, Map<String, Object> desired) {
        var result = new LinkedHashMap<String, Object>(writable(current));
        result.putAll(desired);
        return result;
    }

    /**
     * Lists the supplied fields that differ from the current dashboard. Datadog adds defaults and widget ids of its own,
     * so an object only has to contain the supplied fields and a widget id the definition leaves out is not a change.
     */
    static List<Change> diff(Map<String, Object> current, Map<String, Object> desired) {
        var result = new ArrayList<Change>();
        var before = writable(current);
        desired.forEach((key, after) -> compare("/%s".formatted(escape(key)), before.get(key), after, result));
        return result;
    }

    private static void compare(String path, Object before, Object after, List<Change> result) {
        if (after instanceof Map<?, ?> map && before instanceof Map<?, ?> old) {
            var oldObject = object(old);
            object(map).forEach((key, value) -> compare("%s/%s".formatted(path, escape(key)), oldObject.get(key), value, result));
        } else if (after instanceof List<?> list && before instanceof List<?> old && list.size() == old.size()) {
            for (var index = 0; index < list.size(); index++) {
                compare("%s/%s".formatted(path, index), old.get(index), list.get(index), result);
            }
        } else if (!equivalent(before, after)) {
            result.add(Change.builder().field(path).before(before).after(after).build());
        }
    }

    private static boolean equivalent(Object before, Object after) {
        if (before instanceof Number left && after instanceof Number right) {
            return new BigDecimal(left.toString()).compareTo(new BigDecimal(right.toString())) == 0;
        }
        return Objects.equals(before, after);
    }

    private static String escape(String key) {
        return key.replace("~", "~0").replace("/", "~1");
    }

    @Builder
    @Getter
    public static class Change {
        @Schema(title = "JSON pointer to the changed field")
        private final String field;
        @Schema(title = "Previous value")
        private final Object before;
        @Schema(title = "Desired value")
        private final Object after;
    }
}
