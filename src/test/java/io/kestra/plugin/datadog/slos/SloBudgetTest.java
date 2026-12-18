package io.kestra.plugin.datadog.slos;

import io.kestra.core.models.property.Property;
import io.kestra.core.utils.IdUtils;
import io.kestra.plugin.datadog.AbstractDatadogTest;
import io.kestra.plugin.datadog.DatadogClient;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SloBudgetTest extends AbstractDatadogTest {
    private static final long WEEK = 7 * 24 * 3600;
    private static final long CLOCK_TOLERANCE = 3600 + 5;

    private static String history(String sli) {
        return "{\"data\":{\"from_ts\":100,\"to_ts\":200,\"type\":\"metric\",\"overall\":{\"sli_value\":%s,\"errors\":[]}},\"errors\":[]}".formatted(sli);
    }

    private Check.CheckBuilder<?, ?> check() {
        return Check.builder().id(IdUtils.create()).type(Check.class.getName())
            .apiKey(Property.ofValue(API_KEY)).appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url()))
            .sloId(Property.ofValue("abc123")).from(Property.ofValue(100L)).to(Property.ofValue(200L)).target(Property.ofValue(99.9));
    }

    private History.HistoryBuilder<?, ?> history() {
        return History.builder().id(IdUtils.create()).type(History.class.getName())
            .apiKey(Property.ofValue(API_KEY)).appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url()))
            .sloId(Property.ofValue("abc123")).from(Property.ofValue(100L)).to(Property.ofValue(200L));
    }

    @Test
    void checkComputesTheRemainingBudgetFromTheOverallSli() throws Exception {
        server.reply("GET", "/api/v1/slo/abc123/history", 200, history("99.95"));
        var output = check().build().run(runContext());
        assertEquals(50.0, output.getRemainingBudget());
        assertEquals(99.95, output.getSli());
        assertEquals(99.9, output.getTarget());
        assertTrue(output.getPassed());
        assertEquals("from_ts=100&to_ts=200&target=99.9&apply_correction=true", server.only().query());
        assertEquals(API_KEY, server.only().header("DD-API-KEY"));
    }

    @Test
    void checkPassesExactlyAtTheMinimum() throws Exception {
        server.reply("GET", "/api/v1/slo/abc123/history", 200, history("99.92"));
        var output = check().minRemainingBudget(Property.ofValue(20.0)).build().run(runContext());
        assertEquals(20.0, output.getRemainingBudget());
        assertTrue(output.getPassed());
    }

    @Test
    void checkFailsOnALowBudgetOrReportsItWhenFailOnBreachIsOff() throws Exception {
        server.reply("GET", "/api/v1/slo/abc123/history", 200, history("99.8"));
        var error = assertThrows(IllegalStateException.class, () -> check().build().run(runContext()));
        assertTrue(error.getMessage().contains("below the 20.0% minimum"));

        var output = check().failOnBreach(Property.ofValue(false)).applyCorrections(Property.ofValue(false)).build().run(runContext());
        assertFalse(output.getPassed());
        assertEquals(-100.0, output.getRemainingBudget());
        assertTrue(server.requests.getLast().query().contains("apply_correction=false"));
    }

    @Test
    void checkNeverPassesOnDataThatIsMissingInvalidOrNotFinal() {
        for (var response : List.of(
            history("null"),
            history("101"),
            history("-1"),
            "{\"data\":{}}",
            "{\"data\":{\"overall\":{\"sli_value\":100,\"preview\":true}}}",
            "{\"data\":{\"overall\":{\"sli_value\":100,\"errors\":[{\"error_type\":\"query\"}]}}}"
        )) {
            server.reply("GET", "/api/v1/slo/abc123/history", 200, response);
            assertThrows(IllegalStateException.class, () -> check().failOnBreach(Property.ofValue(false)).build().run(runContext()), response);
        }
    }

    @Test
    void checkAndHistoryFailOnTheTopLevelErrorsOfDatadogButNotOnEmptyOnes() throws Exception {
        for (var errors : List.of("[{\"error\":\"query failed\"}]", "\"query failed\"", "{\"query\":\"failed\"}")) {
            server.reply("GET", "/api/v1/slo/abc123/history", 200, "{\"data\":{\"overall\":{\"sli_value\":100,\"errors\":[]}},\"errors\":%s}".formatted(errors));
            var error = assertThrows(IllegalStateException.class, () -> check().failOnBreach(Property.ofValue(false)).build().run(runContext()), errors);
            assertTrue(error.getMessage().contains("abc123"));
            server.reply("GET", "/api/v1/slo/abc123/history", 200, "{\"data\":{\"overall\":{\"sli_value\":100,\"errors\":[]}},\"errors\":%s}".formatted(errors));
            assertThrows(IllegalStateException.class, () -> history().build().run(runContext()), errors);
        }
        for (var errors : List.of("[]", "\"\"", "null", "{}")) {
            server.reply("GET", "/api/v1/slo/abc123/history", 200, "{\"data\":{\"overall\":{\"sli_value\":100,\"errors\":[]}},\"errors\":%s}".formatted(errors));
            assertTrue(check().build().run(runContext()).getPassed(), errors);
        }
    }

    @Test
    void theTimeWindowOfEveryExampleRendersAsEpochSeconds() throws Exception {
        var before = System.currentTimeMillis() / 1000;
        for (var task : List.of(Check.class, History.class)) {
            var code = String.join("\n", task.getAnnotation(io.kestra.core.models.annotations.Plugin.class).examples()[0].code());
            @SuppressWarnings("unchecked")
            var flow = (Map<String, Object>) io.kestra.core.serializers.JacksonMapper.ofYaml().readValue(code, Map.class);
            @SuppressWarnings("unchecked")
            var step = (Map<String, Object>) ((List<?>) flow.get("tasks")).getFirst();
            var from = Long.parseLong(runContext().render((String) step.get("from")));
            var to = Long.parseLong(runContext().render((String) step.get("to")));
            assertTrue(to >= before, task.getName());
            assertTrue(Math.abs(to - from - WEEK) <= CLOCK_TOLERANCE, task.getName());
        }
    }

    @Test
    void checkRejectsAnInvertedWindowAndATargetOutsideZeroAndOneHundredBeforeAnyRequest() {
        assertThrows(IllegalArgumentException.class, () -> check().to(Property.ofValue(100L)).build().run(runContext()));
        for (var target : new double[]{0, 100, 101}) {
            var task = check().target(Property.ofValue(target)).build();
            assertThrows(Exception.class, () -> task.run(runContextFactory.of(task, Map.of())), "target %s".formatted(target));
        }
        assertTrue(server.requests.isEmpty());
    }

    @Test
    void checkAndHistoryPassOnTheHttpStatusOfDatadog() {
        for (var status : new int[]{403, 404, 429, 503}) {
            server.reply("GET", "/api/v1/slo/abc123/history", status, "{\"errors\":[\"failed\"]}");
            assertEquals(status, assertThrows(DatadogClient.DatadogException.class, () -> check().build().run(runContext())).getStatus());
            server.reply("GET", "/api/v1/slo/abc123/history", status, "{\"errors\":[\"failed\"]}");
            assertEquals(status, assertThrows(DatadogClient.DatadogException.class, () -> history().build().run(runContext())).getStatus());
        }
    }

    @Test
    void historyReturnsTheDataObjectAndSendsOnlyTheOptionsThatAreSet() throws Exception {
        server.reply("GET", "/api/v1/slo/abc123/history", 200, history("99.95"));
        var output = history().build().run(runContext());
        assertEquals("abc123", output.getSloId());
        assertEquals(99.95, ((Number) ((Map<?, ?>) output.getHistory().get("overall")).get("sli_value")).doubleValue());
        assertEquals("from_ts=100&to_ts=200", server.only().query());

        server.requests.clear();
        server.reply("GET", "/api/v1/slo/abc123/history", 200, history("99.95"));
        history().target(Property.ofValue(99.5)).applyCorrections(Property.ofValue(false)).build().run(runContext());
        assertEquals("from_ts=100&to_ts=200&target=99.5&apply_correction=false", server.only().query());
    }

    @Test
    void historyFailsWithoutADataObject() {
        server.reply("GET", "/api/v1/slo/abc123/history", 200, "{\"errors\":[\"x\"]}");
        assertThrows(IllegalStateException.class, () -> history().build().run(runContext()));
    }
}
