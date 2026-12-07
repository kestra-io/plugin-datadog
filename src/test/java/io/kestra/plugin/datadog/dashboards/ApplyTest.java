package io.kestra.plugin.datadog.dashboards;

import io.kestra.core.models.executions.LogEntry;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.common.FetchType;
import io.kestra.core.serializers.JacksonMapper;
import io.kestra.core.queues.QueueFactoryInterface;
import io.kestra.core.queues.QueueInterface;
import io.kestra.core.utils.IdUtils;
import io.kestra.core.utils.TestsUtils;
import io.kestra.plugin.datadog.AbstractDatadogTest;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.junit.jupiter.api.Test;
import org.slf4j.event.Level;

import java.time.Duration;
import java.util.concurrent.CopyOnWriteArrayList;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ApplyTest extends AbstractDatadogTest {
    static final String TAG = "team:platform";

    @Inject
    @Named(QueueFactoryInterface.WORKERTASKLOG_NAMED)
    private QueueInterface<LogEntry> logQueue;

    static Map<String, Object> definition() {
        var widget = new LinkedHashMap<String, Object>(Map.of("definition", new LinkedHashMap<>(Map.of("type", "note", "content", "Orders"))));
        return new LinkedHashMap<>(Map.of("title", "Orders", "layout_type", "ordered", "tags", List.of(TAG), "widgets", List.of(widget)));
    }

    private Apply.ApplyBuilder<?, ?> task() {
        return Apply.builder().id(IdUtils.create()).type(Apply.class.getName())
            .apiKey(Property.ofValue(API_KEY)).appKey(Property.ofValue(APP_KEY)).apiUrl(Property.ofValue(server.url()))
            .managingTag(Property.ofValue(TAG)).from(definition());
    }

    private static String json(Object value) throws Exception {
        return JacksonMapper.ofJson().writeValueAsString(value);
    }

    /** What Datadog returns for the dashboard: server fields, a widget id and a default the definition never set. */
    private static Map<String, Object> stored(String id) {
        var result = definition();
        result.put("id", id);
        result.put("url", "/dashboard/%s/orders".formatted(id));
        result.put("created_at", "2026-01-01T00:00:00Z");
        result.put("is_read_only", false);
        @SuppressWarnings("unchecked")
        var widget = (Map<String, Object>) ((List<Object>) result.get("widgets")).getFirst();
        var widgets = new LinkedHashMap<>(widget);
        widgets.put("id", 4242L);
        @SuppressWarnings("unchecked")
        var inner = new LinkedHashMap<>((Map<String, Object>) widgets.get("definition"));
        inner.put("background_color", "white");
        widgets.put("definition", inner);
        result.put("widgets", List.of(widgets));
        return result;
    }

    private void existing(String id) throws Exception {
        server.reply("GET", "/api/v1/dashboard", 200, json(Map.of("dashboards", List.of(Map.of("id", id, "title", "Orders")))));
        server.reply("GET", "/api/v1/dashboard/%s".formatted(id), 200, json(stored(id)));
    }

    @Test
    void createsWhenNothingMatchesThenAnExistingOneIsUnchanged() throws Exception {
        server.reply("GET", "/api/v1/dashboard", 200, "{\"dashboards\":[]}");
        server.reply("POST", "/api/v1/dashboard", 200, json(stored("abc-def-ghi")));
        var first = task().build().run(runContext());
        assertEquals(Apply.Action.CREATED, first.getResults().getFirst().getAction());
        assertEquals("abc-def-ghi", first.getResults().getFirst().getDashboardId());
        assertFalse(first.getResults().getFirst().getDiff().isEmpty());
        assertEquals(List.of("GET", "POST"), server.requests.stream().map(r -> r.method()).toList());
        assertEquals(definition(), server.requests.getLast().json());

        server.requests.clear();
        existing("abc-def-ghi");
        var second = task().build().run(runContext());
        assertEquals(Apply.Action.UNCHANGED, second.getResults().getFirst().getAction());
        assertTrue(second.getResults().getFirst().getDiff().isEmpty());
        assertTrue(server.requests.stream().noneMatch(r -> r.method().equals("PUT") || r.method().equals("POST")));
    }

    @Test
    void updatesTheChangedFieldsAndKeepsTheOnesNotSupplied() throws Exception {
        existing("abc-def-ghi");
        var desired = definition();
        desired.put("description", "New description");
        server.reply("PUT", "/api/v1/dashboard/abc-def-ghi", 200, json(stored("abc-def-ghi")));
        var result = task().from(desired).build().run(runContext()).getResults().getFirst();
        assertEquals(Apply.Action.UPDATED, result.getAction());
        assertEquals("/description", result.getDiff().getFirst().getField());
        var body = server.requests.getLast().json();
        assertEquals("New description", body.get("description"));
        assertEquals(false, body.get("is_read_only"));
        assertFalse(body.containsKey("id"));
        assertFalse(body.containsKey("url"));
    }

    @Test
    void aChangedWidgetIsAChangeButAServerAddedDefaultIsNot() throws Exception {
        existing("abc-def-ghi");
        var desired = definition();
        @SuppressWarnings("unchecked")
        var widget = (Map<String, Object>) ((List<Object>) desired.get("widgets")).getFirst();
        @SuppressWarnings("unchecked")
        var inner = (Map<String, Object>) widget.get("definition");
        inner.put("content", "Changed");
        server.reply("PUT", "/api/v1/dashboard/abc-def-ghi", 200, json(stored("abc-def-ghi")));
        var result = task().from(desired).build().run(runContext()).getResults().getFirst();
        assertEquals(Apply.Action.UPDATED, result.getAction());
        assertEquals(List.of("/widgets/0/definition/content"), result.getDiff().stream().map(Dashboards.Change::getField).toList());
    }

    @Test
    void dryRunWritesNothing() throws Exception {
        server.reply("GET", "/api/v1/dashboard", 200, "{\"dashboards\":[]}");
        var output = task().dryRun(Property.ofValue(true)).build().run(runContext());
        assertTrue(output.getDryRun());
        assertEquals(Apply.Action.CREATED, output.getResults().getFirst().getAction());
        assertNull(output.getResults().getFirst().getDashboardId());
        assertEquals(List.of("GET"), server.requests.stream().map(r -> r.method()).toList());
    }

    @Test
    void sameTitleWithoutTheManagingTagIsNotAMatch() throws Exception {
        server.reply("GET", "/api/v1/dashboard", 200, json(Map.of("dashboards", List.of(Map.of("id", "other", "title", "Orders")))));
        var other = stored("other");
        other.put("tags", List.of("team:other"));
        server.reply("GET", "/api/v1/dashboard/other", 200, json(other));
        server.reply("POST", "/api/v1/dashboard", 200, json(stored("new-one")));
        assertEquals(Apply.Action.CREATED, task().build().run(runContext()).getResults().getFirst().getAction());
    }

    @Test
    void refusesTwoDashboardsWithTheSameTitleAndTag() throws Exception {
        server.reply("GET", "/api/v1/dashboard", 200, json(Map.of("dashboards", List.of(Map.of("id", "one", "title", "Orders"), Map.of("id", "two", "title", "Orders")))));
        server.reply("GET", "/api/v1/dashboard/one", 200, json(stored("one")));
        server.reply("GET", "/api/v1/dashboard/two", 200, json(stored("two")));
        var error = assertThrows(IllegalStateException.class, () -> task().build().run(runContext()));
        assertTrue(error.getMessage().contains("Update with a dashboardId"));
        assertTrue(server.requests.stream().noneMatch(r -> r.method().equals("PUT") || r.method().equals("POST")));
    }

    @Test
    void checksTheWholeBatchBeforeTheFirstWrite() throws Exception {
        var second = definition();
        second.put("title", "Payments");
        server.reply("GET", "/api/v1/dashboard", 200, json(Map.of("dashboards", List.of(Map.of("id", "p1", "title", "Payments"), Map.of("id", "p2", "title", "Payments")))));
        server.reply("GET", "/api/v1/dashboard/p1", 200, json(stored("p1")));
        server.reply("GET", "/api/v1/dashboard/p2", 200, json(stored("p2")));
        assertThrows(IllegalStateException.class, () -> task().from(List.of(definition(), second)).build().run(runContext()));
        assertTrue(server.requests.stream().noneMatch(r -> r.method().equals("PUT") || r.method().equals("POST")));
    }

    @Test
    void rejectsInputsThatCannotBeAppliedBeforeAnyRequest() throws Exception {
        var untagged = definition();
        untagged.put("tags", List.of("team:other"));
        var error = assertThrows(IllegalArgumentException.class, () -> task().from(untagged).build().run(runContext()));
        assertTrue(error.getMessage().contains("managingTag"));

        var untitled = definition();
        untitled.remove("title");
        assertThrows(IllegalArgumentException.class, () -> task().from(untitled).build().run(runContext()));

        var twins = List.of(definition(), definition());
        assertTrue(assertThrows(IllegalArgumentException.class, () -> task().from(twins).build().run(runContext())).getMessage().contains("unique title"));

        assertThrows(IllegalArgumentException.class, () -> task().from(List.of()).build().run(runContext()));
        var badTag = task().managingTag(Property.ofValue("platform")).build();
        assertThrows(Exception.class, () -> badTag.run(runContextFactory.of(badTag, Map.of())));
        var notAFile = assertThrows(IllegalArgumentException.class, () -> task().from("{ not json").build().run(runContext()));
        assertNotNull(notAFile.getCause());
        assertTrue(server.requests.isEmpty());
    }

    @Test
    void readsIonFromInternalStorageAndStoresIonResults() throws Exception {
        var context = runContext();
        var file = context.workingDir().createTempFile(".ion");
        JacksonMapper.ofIon().writeValue(file.toFile(), definition());
        var uri = context.storage().putFile(file.toFile());
        server.reply("GET", "/api/v1/dashboard", 200, "{\"dashboards\":[]}");
        var output = task().from(uri.toString()).dryRun(Property.ofValue(true)).fetchType(Property.ofValue(FetchType.STORE)).build().run(context);
        assertNull(output.getResults());
        assertEquals(1, output.getSize());
        try (var input = context.storage().getFile(output.getUri())) {
            var row = JacksonMapper.ofIon().readValue(input, Map.class);
            assertEquals("CREATED", row.get("action"));
            assertEquals("Orders", row.get("title"));
        }
    }

    @Test
    void anExportedDefinitionAppliesBackAsUnchanged() throws Exception {
        var context = runContext();
        existing("abc-def-ghi");
        var exported = Export.builder().id(IdUtils.create()).type(Export.class.getName()).apiKey(Property.ofValue(API_KEY)).appKey(Property.ofValue(APP_KEY))
            .apiUrl(Property.ofValue(server.url())).dashboardIds(Property.ofValue(java.util.List.of("abc-def-ghi"))).build().run(context);
        var output = task().from(exported.getUri().toString()).build().run(context);
        assertEquals(Apply.Action.UNCHANGED, output.getResults().getFirst().getAction());
    }

    @Test
    void logsEachDashboardActionWithoutDefinitionContentOrKeys() throws Exception {
        var logs = new CopyOnWriteArrayList<LogEntry>();
        var receive = TestsUtils.receive(logQueue, either -> logs.add(either.getLeft()));
        server.reply("GET", "/api/v1/dashboard", 200, "{\"dashboards\":[]}");
        server.reply("POST", "/api/v1/dashboard", 200, json(stored("abc-def-ghi")));
        var apply = task().build();

        apply.run(TestsUtils.mockRunContext(runContextFactory, apply, Map.of()));

        var line = TestsUtils.awaitLog(logs, l -> apply.getId().equals(l.getTaskId()) && l.getLevel() == Level.INFO && l.getMessage().contains("dashboard `Orders`"));
        receive.blockLast(Duration.ofMillis(100));
        assertEquals("CREATED dashboard `Orders` (abc-def-ghi)", line.getMessage());
        assertTrue(logs.stream().noneMatch(l -> l.getMessage().contains(API_KEY) || l.getMessage().contains(APP_KEY) || l.getMessage().contains("layout_type")));
    }

    @Test
    void aDryRunLogsTheProposedActionAndWritesNothing() throws Exception {
        var logs = new CopyOnWriteArrayList<LogEntry>();
        var receive = TestsUtils.receive(logQueue, either -> logs.add(either.getLeft()));
        existing("abc-def-ghi");
        var desired = definition();
        desired.put("description", "changed");
        var apply = task().from(desired).dryRun(Property.ofValue(true)).build();

        apply.run(TestsUtils.mockRunContext(runContextFactory, apply, Map.of()));

        var line = TestsUtils.awaitLog(logs, l -> apply.getId().equals(l.getTaskId()) && l.getMessage().contains("dashboard `Orders`"));
        receive.blockLast(Duration.ofMillis(100));
        assertEquals("Dry run: UPDATED dashboard `Orders` (abc-def-ghi)", line.getMessage());
        assertTrue(server.requests.stream().noneMatch(r -> r.method().equals("PUT") || r.method().equals("POST")));
    }

    @Test
    void aNestedKeyRemovedFromTheDefinitionIsNotReportedAsAChange() throws Exception {
        existing("abc-def-ghi");
        var desired = definition();
        @SuppressWarnings("unchecked")
        var widget = (Map<String, Object>) ((List<Object>) desired.get("widgets")).getFirst();
        @SuppressWarnings("unchecked")
        var inner = (Map<String, Object>) widget.get("definition");
        inner.remove("content");

        var output = task().from(desired).build().run(runContext());

        assertEquals(Apply.Action.UNCHANGED, output.getResults().getFirst().getAction());
        assertTrue(server.requests.stream().noneMatch(r -> r.method().equals("PUT")));
    }
}
