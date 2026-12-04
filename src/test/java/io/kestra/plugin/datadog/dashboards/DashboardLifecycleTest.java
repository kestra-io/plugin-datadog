package io.kestra.plugin.datadog.dashboards;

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

import static org.junit.jupiter.api.Assertions.*;

class DashboardLifecycleTest extends AbstractDatadogTest {
    static Map<String, Object> definition() {
        return new LinkedHashMap<>(Map.of("title", "Orders", "layout_type", "ordered", "widgets", List.of(), "tags", List.of("team:platform")));
    }

    private static String json(Object value) throws Exception {
        return JacksonMapper.ofJson().writeValueAsString(value);
    }

    private Get.GetBuilder<?, ?> get() {
        return Get.builder().id(IdUtils.create()).type(Get.class.getName()).apiKey(Property.ofValue(API_KEY))
            .appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url())).dashboardId(Property.ofValue("abc-def-ghi"));
    }

    private Create.CreateBuilder<?, ?> create() {
        return Create.builder().id(IdUtils.create()).type(Create.class.getName()).apiKey(Property.ofValue(API_KEY))
            .appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url())).definition(Property.ofValue(definition()));
    }

    private Update.UpdateBuilder<?, ?> update() {
        return Update.builder().id(IdUtils.create()).type(Update.class.getName()).apiKey(Property.ofValue(API_KEY))
            .appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url())).dashboardId(Property.ofValue("abc-def-ghi"))
            .definition(Property.ofValue(definition()));
    }

    private Delete.DeleteBuilder<?, ?> delete() {
        return Delete.builder().id(IdUtils.create()).type(Delete.class.getName()).apiKey(Property.ofValue(API_KEY))
            .appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url())).dashboardId(Property.ofValue("abc-def-ghi"));
    }

    private io.kestra.plugin.datadog.dashboards.List.ListBuilder<?, ?> list() {
        return io.kestra.plugin.datadog.dashboards.List.builder().id(IdUtils.create()).type(io.kestra.plugin.datadog.dashboards.List.class.getName()).apiKey(Property.ofValue(API_KEY))
            .appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url()));
    }

    private Export.ExportBuilder<?, ?> export() {
        return Export.builder().id(IdUtils.create()).type(Export.class.getName()).apiKey(Property.ofValue(API_KEY))
            .appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url())).dashboardIds(Property.ofValue(java.util.List.of("abc-def-ghi")));
    }

    @Test
    void getReturnsTheDashboardAsDatadogSentIt() throws Exception {
        var response = definition();
        response.put("id", "abc-def-ghi");
        response.put("description", "Runbook https://example.org/runbook");
        server.reply("GET", "/api/v1/dashboard/abc-def-ghi", 200, json(response));
        var output = get().build().run(runContext());
        assertEquals("abc-def-ghi", output.getDashboardId());
        assertEquals(response, output.getDashboard());
        assertEquals(APP_KEY, server.only().header("DD-APPLICATION-KEY"));
    }

    @Test
    void getFailsOnAMissingDashboardAndOnAnIdThatLeavesThePath() throws Exception {
        server.reply("GET", "/api/v1/dashboard/abc-def-ghi", 404, "{\"errors\":[\"Dashboard not found\"]}");
        var error = assertThrows(DatadogClient.DatadogException.class, () -> get().build().run(runContext()));
        assertEquals(404, error.getStatus());

        server.requests.clear();
        var bad = get().dashboardId(Property.ofValue("../monitor")).build();
        assertThrows(Exception.class, () -> bad.run(runContextFactory.of(bad, Map.of())));
        assertTrue(server.requests.isEmpty());
    }

    @Test
    void createSendsTheWritableFieldsAndReturnsTheId() throws Exception {
        var response = definition();
        response.put("id", "abc-def-ghi");
        server.reply("POST", "/api/v1/dashboard", 200, json(response));
        var sent = definition();
        sent.put("id", "ignored");
        sent.put("url", "/dashboard/ignored");
        sent.put("author_handle", "someone@example.org");
        var output = create().definition(Property.ofValue(sent)).build().run(runContext());
        assertEquals("abc-def-ghi", output.getDashboardId());
        assertFalse(output.getDryRun());
        assertEquals(definition(), server.only().json());
    }

    @Test
    void createDryRunSendsNothingAndRejectsAnEmptyDefinition() throws Exception {
        var output = create().dryRun(Property.ofValue(true)).build().run(runContext());
        assertTrue(output.getDryRun());
        assertNull(output.getDashboardId());
        assertEquals(definition(), output.getDashboard());
        assertTrue(server.requests.isEmpty());
        var empty = create().definition(Property.ofValue(Map.of("id", "only-server-fields"))).build();
        var error = assertThrows(IllegalArgumentException.class, () -> empty.run(runContext()));
        assertTrue(error.getMessage().contains("title"));
    }

    @Test
    void updateReplacesTheDashboard() throws Exception {
        var response = definition();
        response.put("id", "abc-def-ghi");
        server.reply("PUT", "/api/v1/dashboard/abc-def-ghi", 200, json(response));
        assertEquals("abc-def-ghi", update().build().run(runContext()).getDashboardId());
        assertEquals(definition(), server.only().json());
    }

    @Test
    void updateDryRunReadsTheDashboardAndReportsTheDifferenceWithoutWriting() throws Exception {
        var current = definition();
        current.put("id", "abc-def-ghi");
        current.put("title", "Old title");
        server.reply("GET", "/api/v1/dashboard/abc-def-ghi", 200, json(current));
        var output = update().dryRun(Property.ofValue(true)).build().run(runContext());
        assertTrue(output.getDryRun());
        assertEquals(List.of("GET"), server.requests.stream().map(r -> r.method()).toList());
        assertEquals(1, output.getDiff().size());
        assertEquals("/title", output.getDiff().getFirst().getField());
        assertEquals("Old title", output.getDiff().getFirst().getBefore());
        assertEquals("Orders", output.getDiff().getFirst().getAfter());
    }

    @Test
    void deleteIgnoresOnlyAMissingDashboard() throws Exception {
        server.reply("DELETE", "/api/v1/dashboard/abc-def-ghi", 200, "{\"deleted_dashboard_id\":\"abc-def-ghi\"}");
        assertTrue(delete().build().run(runContext()).getDeleted());

        server.reply("DELETE", "/api/v1/dashboard/abc-def-ghi", 404, "{\"errors\":[\"not found\"]}");
        assertFalse(delete().ignoreNotFound(Property.ofValue(true)).build().run(runContext()).getDeleted());
        assertThrows(DatadogClient.DatadogException.class, () -> delete().build().run(runContext()));

        server.reply("DELETE", "/api/v1/dashboard/abc-def-ghi", 403, "{\"errors\":[\"Forbidden\"]}");
        assertThrows(DatadogClient.DatadogException.class, () -> delete().ignoreNotFound(Property.ofValue(true)).build().run(runContext()));
    }

    @Test
    void deleteDryRunOnlyReadsTheDashboard() throws Exception {
        server.reply("GET", "/api/v1/dashboard/abc-def-ghi", 200, "{\"id\":\"abc-def-ghi\"}");
        var output = delete().dryRun(Property.ofValue(true)).build().run(runContext());
        assertTrue(output.getDryRun());
        assertFalse(output.getDeleted());
        assertEquals(List.of("GET"), server.requests.stream().map(r -> r.method()).toList());
    }

    @Test
    void listFollowsPagesUntilAShortOneAndSendsTheFilters() throws Exception {
        var first = java.util.stream.IntStream.range(0, 100).mapToObj(i -> Map.of("id", "id-%d".formatted(i), "title", "Dashboard %d".formatted(i))).toList();
        server.reply("GET", "/api/v1/dashboard", 200, json(Map.of("dashboards", first)));
        server.reply("GET", "/api/v1/dashboard", 200, json(Map.of("dashboards", List.of(Map.of("id", "last", "title", "Last")))));
        var output = list().shared(Property.ofValue(true)).build().run(runContext());
        assertEquals(101, output.getSize());
        assertEquals(101, output.getDashboards().size());
        assertEquals(2, server.requests.size());
        var query = URLDecoder.decode(server.requests.getFirst().query(), StandardCharsets.UTF_8);
        assertTrue(query.contains("filter[shared]=true"));
        assertTrue(query.contains("count=100"));
        assertTrue(query.contains("start=0"));
        assertTrue(URLDecoder.decode(server.requests.getLast().query(), StandardCharsets.UTF_8).contains("start=100"));
    }

    @Test
    void listStopsAtMaxDashboardsAndStoresIon() throws Exception {
        var context = runContext();
        var page = java.util.stream.IntStream.range(0, 5).mapToObj(i -> Map.of("id", "id-%d".formatted(i), "title", "Dashboard %d".formatted(i))).toList();
        server.reply("GET", "/api/v1/dashboard", 200, json(Map.of("dashboards", page)));
        var output = list().maxDashboards(Property.ofValue(3)).fetchType(Property.ofValue(FetchType.STORE)).build().run(context);
        assertEquals(3, output.getSize());
        assertNull(output.getDashboards());
        assertTrue(URLDecoder.decode(server.only().query(), StandardCharsets.UTF_8).contains("count=3"));
        try (var input = context.storage().getFile(output.getUri())) {
            assertEquals("id-0", JacksonMapper.ofIon().readValue(input, Map.class).get("id"));
        }
    }

    @Test
    void listFailsWhenDatadogDoesNotReturnTheDashboardsArray() throws Exception {
        server.reply("GET", "/api/v1/dashboard", 200, "{}");
        assertThrows(IllegalStateException.class, () -> list().build().run(runContext()));
    }

    @Test
    void exportRemovesServerFieldsAndWritesYamlOrIon() throws Exception {
        var context = runContext();
        var response = definition();
        response.put("id", "abc-def-ghi");
        response.put("created_at", "2026-01-01T00:00:00Z");
        response.put("description", "Runbook https://example.org/runbook");
        server.reply("GET", "/api/v1/dashboard/abc-def-ghi", 200, json(response));

        var expected = new LinkedHashMap<>(response);
        expected.remove("id");
        expected.remove("created_at");
        var fetched = export().fetchType(Property.ofValue(FetchType.FETCH_ONE)).build().run(context);
        assertEquals(expected, fetched.getRow());

        var ion = export().build().run(context);
        try (var input = context.storage().getFile(ion.getUri())) {
            assertEquals(expected, JacksonMapper.ofIon().readValue(input, Map.class));
        }
        var yaml = export().format(Property.ofValue(Export.Format.YAML)).build().run(context);
        try (var input = context.storage().getFile(yaml.getUri())) {
            assertEquals(List.of(expected), JacksonMapper.ofYaml().readValue(input, List.class));
        }
        assertEquals(1, yaml.getSize());
    }

    @Test
    void exportRejectsAnEmptyIdListAndAFormatWithoutStore() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> export().dashboardIds(Property.ofValue(java.util.List.of())).build().run(runContext()));
        var error = assertThrows(IllegalArgumentException.class,
            () -> export().format(Property.ofValue(Export.Format.YAML)).fetchType(Property.ofValue(FetchType.FETCH)).build().run(runContext()));
        assertTrue(error.getMessage().contains("STORE"));

        var bad = export().dashboardIds(Property.ofValue(java.util.List.of("abc-def-ghi", "../monitor"))).build();
        assertThrows(Exception.class, () -> bad.run(runContextFactory.of(bad, Map.of())));
        assertTrue(server.requests.isEmpty());
    }
}
