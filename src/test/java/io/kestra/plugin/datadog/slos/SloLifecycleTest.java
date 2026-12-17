package io.kestra.plugin.datadog.slos;

import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.common.FetchType;
import io.kestra.core.serializers.JacksonMapper;
import io.kestra.core.utils.IdUtils;
import io.kestra.plugin.datadog.AbstractDatadogTest;
import io.kestra.plugin.datadog.DatadogClient;
import org.junit.jupiter.api.Test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class SloLifecycleTest extends AbstractDatadogTest {
    static Map<String, Object> definition() {
        return new LinkedHashMap<>(Map.of(
            "name", "Orders availability",
            "type", "metric",
            "query", Map.of("numerator", "sum:orders.good{*}.as_count()", "denominator", "sum:orders.total{*}.as_count()"),
            "thresholds", List.of(Map.of("timeframe", "7d", "target", 99.9))
        ));
    }

    private static String json(Object value) throws Exception {
        return JacksonMapper.ofJson().writeValueAsString(value);
    }

    private static String slo(String id) throws Exception {
        var result = definition();
        result.put("id", id);
        return json(Map.of("data", List.of(result), "errors", ""));
    }

    private Get.GetBuilder<?, ?> get() {
        return Get.builder().id(IdUtils.create()).type(Get.class.getName()).apiKey(Property.ofValue(API_KEY))
            .appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url())).sloId(Property.ofValue("abc123"));
    }

    private Create.CreateBuilder<?, ?> create() {
        return Create.builder().id(IdUtils.create()).type(Create.class.getName()).apiKey(Property.ofValue(API_KEY))
            .appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url())).definition(Property.ofValue(definition()));
    }

    private Update.UpdateBuilder<?, ?> update() {
        return Update.builder().id(IdUtils.create()).type(Update.class.getName()).apiKey(Property.ofValue(API_KEY))
            .appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url())).sloId(Property.ofValue("abc123"))
            .definition(Property.ofValue(definition()));
    }

    private Delete.DeleteBuilder<?, ?> delete() {
        return Delete.builder().id(IdUtils.create()).type(Delete.class.getName()).apiKey(Property.ofValue(API_KEY))
            .appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url())).sloId(Property.ofValue("abc123"));
    }

    private io.kestra.plugin.datadog.slos.List.ListBuilder<?, ?> list() {
        return io.kestra.plugin.datadog.slos.List.builder().id(IdUtils.create()).type(io.kestra.plugin.datadog.slos.List.class.getName())
            .apiKey(Property.ofValue(API_KEY)).appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url()));
    }

    @Test
    void getReturnsTheSloAsDatadogSentItAndAsksForTheAlertIds() throws Exception {
        var response = definition();
        response.put("id", "abc123");
        server.reply("GET", "/api/v1/slo/abc123", 200, json(Map.of("data", response, "errors", "")));
        var output = get().withConfiguredAlertIds(Property.ofValue(true)).build().run(runContext());
        assertEquals("abc123", output.getSloId());
        assertEquals(response, output.getSlo());
        assertEquals("with_configured_alert_ids=true", server.only().query());
        assertEquals(APP_KEY, server.only().header("DD-APPLICATION-KEY"));
    }

    @Test
    void getFailsOnAMissingSloAndOnAnIdThatLeavesThePath() throws Exception {
        server.reply("GET", "/api/v1/slo/abc123", 404, "{\"errors\":[\"SLO not found\"]}");
        var error = assertThrows(DatadogClient.DatadogException.class, () -> get().build().run(runContext()));
        assertEquals(404, error.getStatus());

        server.requests.clear();
        var bad = get().sloId(Property.ofValue("../monitor")).build();
        assertThrows(Exception.class, () -> bad.run(runContextFactory.of(bad, Map.of())));
        assertTrue(server.requests.isEmpty());
    }

    @Test
    void createSendsTheWritableFieldsAndReturnsTheId() throws Exception {
        server.reply("POST", "/api/v1/slo", 200, slo("abc123"));
        var sent = definition();
        sent.put("id", "ignored");
        sent.put("created_at", 1700000000);
        sent.put("creator", Map.of("handle", "someone@example.org"));
        var output = create().definition(Property.ofValue(sent)).build().run(runContext());
        assertEquals("abc123", output.getSloId());
        assertFalse(output.getDryRun());
        assertEquals(definition(), server.only().json());
    }

    @Test
    void createDryRunSendsNothingAndAnEmptyDefinitionIsRefused() {
        var output = assertDoesNotThrow(() -> create().dryRun(Property.ofValue(true)).build().run(runContext()));
        assertTrue(output.getDryRun());
        assertNull(output.getSloId());
        assertEquals(definition(), output.getSlo());
        assertTrue(server.requests.isEmpty());
        var empty = create().definition(Property.ofValue(Map.of("id", "only-server-fields"))).build();
        var error = assertThrows(IllegalArgumentException.class, () -> empty.run(runContext()));
        assertTrue(error.getMessage().contains("name"));
    }

    @Test
    void updateReplacesTheSloAndItsDryRunOnlyReadsIt() throws Exception {
        server.reply("PUT", "/api/v1/slo/abc123", 200, slo("abc123"));
        assertEquals("abc123", update().build().run(runContext()).getSloId());
        assertEquals(definition(), server.only().json());

        server.requests.clear();
        server.reply("GET", "/api/v1/slo/abc123", 200, "{\"data\":{\"id\":\"abc123\"}}");
        var dry = update().dryRun(Property.ofValue(true)).build().run(runContext());
        assertTrue(dry.getDryRun());
        assertEquals(definition(), dry.getSlo());
        assertEquals(List.of("GET"), server.requests.stream().map(r -> r.method()).toList());
    }

    @Test
    void deleteRemovesOnlyTheSloAndAPlainFailureIsNotIgnored() throws Exception {
        server.reply("DELETE", "/api/v1/slo/abc123", 200, "{\"data\":[\"abc123\"],\"errors\":null}");
        var output = delete().build().run(runContext());
        assertTrue(output.getDeleted());
        assertEquals("/api/v1/slo/abc123", server.only().path());
        assertTrue(server.only().query() == null || server.only().query().isEmpty());

        server.requests.clear();
        server.reply("DELETE", "/api/v1/slo/abc123", 409, "{\"errors\":[\"The SLO is used by a monitor\"]}");
        var error = assertThrows(DatadogClient.DatadogException.class, () -> delete().ignoreNotFound(Property.ofValue(true)).build().run(runContext()));
        assertEquals(409, error.getStatus());
    }

    @Test
    void deleteIgnoresOnlyAMissingSloAndItsDryRunOnlyReads() throws Exception {
        server.reply("DELETE", "/api/v1/slo/abc123", 404, "{\"errors\":[\"not found\"]}");
        var ignored = delete().ignoreNotFound(Property.ofValue(true)).build().run(runContext());
        assertFalse(ignored.getDeleted());
        assertThrows(DatadogClient.DatadogException.class, () -> delete().build().run(runContext()));

        server.requests.clear();
        server.reply("GET", "/api/v1/slo/abc123", 200, "{\"data\":{\"id\":\"abc123\"}}");
        server.reply("GET", "/api/v1/slo/can_delete", 200, "{\"data\":{\"ok\":[\"abc123\"]},\"errors\":null}");
        var dry = delete().dryRun(Property.ofValue(true)).build().run(runContext());
        assertTrue(dry.getDryRun());
        assertFalse(dry.getDeleted());
        assertEquals(List.of("/api/v1/slo/abc123", "/api/v1/slo/can_delete"), server.requests.stream().map(r -> r.path()).toList());
        assertEquals("ids=abc123", server.requests.getLast().query());
        assertTrue(server.requests.stream().noneMatch(r -> r.method().equals("DELETE")));
    }

    @Test
    void deleteDryRunFailsWithTheUsagesThatBlockTheDeletion() throws Exception {
        server.reply("GET", "/api/v1/slo/abc123", 200, "{\"data\":{\"id\":\"abc123\"}}");
        server.reply("GET", "/api/v1/slo/can_delete", 409, "{\"data\":{\"ok\":[]},\"errors\":{\"abc123\":\"Used by the dashboard Orders\"}}");
        var error = assertThrows(IllegalStateException.class, () -> delete().dryRun(Property.ofValue(true)).build().run(runContext()));
        assertTrue(error.getMessage().contains("abc123"));
        assertTrue(error.getMessage().contains("Used by the dashboard Orders"));
        assertTrue(server.requests.stream().noneMatch(r -> r.method().equals("DELETE")));
    }

    @Test
    void listFollowsPagesUntilAShortOneAndSendsTheFilters() throws Exception {
        var first = IntStream.range(0, 1000).mapToObj(i -> Map.of("id", "id-%d".formatted(i), "name", "SLO %d".formatted(i))).toList();
        server.reply("GET", "/api/v1/slo", 200, json(Map.of("data", first)));
        server.reply("GET", "/api/v1/slo", 200, json(Map.of("data", List.of(Map.of("id", "last", "name", "Last")))));
        var output = list().tagsQuery(Property.ofValue("env:prod")).deleted(Property.ofValue(false)).maxSlos(Property.ofValue(1500)).build().run(runContext());
        assertEquals(1001, output.getSize());
        assertEquals(1001, output.getSlos().size());
        assertEquals(2, server.requests.size());
        var query = URLDecoder.decode(server.requests.getFirst().query(), StandardCharsets.UTF_8);
        assertTrue(query.contains("tags_query=env:prod"));
        assertTrue(query.contains("is_deleted=false"));
        assertTrue(query.contains("limit=1000"));
        assertTrue(query.contains("offset=0"));
        var last = URLDecoder.decode(server.requests.getLast().query(), StandardCharsets.UTF_8);
        assertTrue(last.contains("offset=1000"));
        assertTrue(last.contains("limit=500"));
    }

    @Test
    void listStopsAtMaxSlosStoresIonAndFailsWithoutTheDataArray() throws Exception {
        var context = runContext();
        var page = IntStream.range(0, 5).mapToObj(i -> Map.of("id", "id-%d".formatted(i), "name", "SLO %d".formatted(i))).toList();
        server.reply("GET", "/api/v1/slo", 200, json(Map.of("data", page)));
        var output = list().maxSlos(Property.ofValue(3)).fetchType(Property.ofValue(FetchType.STORE)).build().run(context);
        assertEquals(3, output.getSize());
        assertNull(output.getSlos());
        assertTrue(URLDecoder.decode(server.only().query(), StandardCharsets.UTF_8).contains("limit=3"));
        try (var input = context.storage().getFile(output.getUri())) {
            assertEquals("id-0", JacksonMapper.ofIon().readValue(input, Map.class).get("id"));
        }

        server.requests.clear();
        server.reply("GET", "/api/v1/slo", 200, "{}");
        assertThrows(IllegalStateException.class, () -> list().build().run(runContext()));
    }
}
