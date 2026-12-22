package io.kestra.plugin.datadog.slos;

import io.kestra.plugin.datadog.DatadogClient;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Slos {
    static final String PATH = "/api/v1/slo";
    static final String ID_PATTERN = "[A-Za-z0-9_-]+";
    static final int PAGE_SIZE = 1000;
    private static final Set<String> SERVER = Set.of("id", "creator", "created_at", "modified_at");

    private Slos() {
    }

    static String path(String id) {
        return "%s/%s".formatted(PATH, id);
    }

    static List<Map<String, Object>> collect(DatadogClient client, Map<String, Object> params, int limit) throws Exception {
        var rows = new ArrayList<Map<String, Object>>();
        while (rows.size() < limit) {
            var count = Math.min(PAGE_SIZE, limit - rows.size());
            params.put("limit", count);
            params.put("offset", rows.size());
            if (!(client.get(PATH, params).map().get("data") instanceof List<?> page)) {
                throw new IllegalStateException("Datadog returned an unexpected answer for the SLO list: a `data` array was expected");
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

    static Map<String, Object> definition(Map<String, Object> source) {
        var result = new LinkedHashMap<String, Object>();
        if (source != null) {
            source.forEach((key, value) -> {
                if (!SERVER.contains(key)) {
                    result.put(key, value);
                }
            });
        }
        if (result.isEmpty()) {
            throw new IllegalArgumentException("A non-empty SLO `definition` is required. Give at least `name`, `type` and `thresholds`");
        }
        return result;
    }

    static Map<String, Object> object(Map<?, ?> source) {
        var result = new LinkedHashMap<String, Object>();
        source.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    static Map<String, Object> first(Map<String, Object> response) {
        if (response.get("data") instanceof List<?> data && !data.isEmpty() && data.getFirst() instanceof Map<?, ?> slo) {
            return object(slo);
        }
        throw new IllegalStateException("Datadog returned no SLO: a non-empty `data` array was expected");
    }

    static Map<String, Object> history(DatadogClient client, String id, long from, long to, Double target, Boolean corrections) throws Exception {
        var params = DatadogClient.query();
        params.put("from_ts", from);
        params.put("to_ts", to);
        if (target != null) {
            params.put("target", target);
        }
        if (corrections != null) {
            params.put("apply_correction", corrections);
        }
        var response = client.get("%s/history".formatted(path(id)), params).map();
        if (hasErrors(response.get("errors"))) {
            throw new IllegalStateException("Datadog reported errors for the history of SLO %s: %s. Fix the query or the window and run it again".formatted(id, response.get("errors")));
        }
        if (!(response.get("data") instanceof Map<?, ?> data)) {
            throw new IllegalStateException("Datadog returned an unexpected answer for the SLO history: a `data` object was expected");
        }
        return object(data);
    }

    static boolean hasErrors(Object errors) {
        return switch (errors) {
            case null -> false;
            case Collection<?> collection -> !collection.isEmpty();
            case Map<?, ?> map -> !map.isEmpty();
            case CharSequence text -> !text.toString().isBlank();
            default -> true;
        };
    }

    static void window(long from, long to) {
        if (to <= from) {
            throw new IllegalArgumentException("`to` must be later than `from`. Both are Unix epoch seconds");
        }
    }

    record Budget(double sli, double remaining) {
    }

    static Budget budget(Map<String, Object> history, double target) {
        if (!(history.get("overall") instanceof Map<?, ?> raw)) {
            throw new IllegalStateException("Datadog returned no `overall` SLI for this window, so the error budget cannot be computed");
        }
        var overall = object(raw);
        if (overall.get("errors") instanceof List<?> errors && !errors.isEmpty()) {
            throw new IllegalStateException("Datadog reported errors for the overall SLI of this window: %s".formatted(errors));
        }
        if (Boolean.TRUE.equals(overall.get("preview"))) {
            throw new IllegalStateException("Datadog is still replaying the history of this SLO and returned preview data. Run the check again later");
        }
        if (!(overall.get("sli_value") instanceof Number sli) || !Double.isFinite(sli.doubleValue()) || sli.doubleValue() < 0 || sli.doubleValue() > 100) {
            throw new IllegalStateException("Datadog did not return a `sli_value` between 0 and 100 in `overall` for this window");
        }
        var hundred = BigDecimal.valueOf(100);
        var objective = BigDecimal.valueOf(target);
        var remaining = hundred.multiply(new BigDecimal(sli.toString()).subtract(objective))
            .divide(hundred.subtract(objective), MathContext.DECIMAL128).doubleValue();
        return new Budget(sli.doubleValue(), remaining);
    }
}
