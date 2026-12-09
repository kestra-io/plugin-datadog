package io.kestra.plugin.datadog.dashboards;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Data;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.common.FetchType;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.datadog.AbstractDatadogTask;
import io.kestra.plugin.datadog.DatadogClient;
import io.kestra.plugin.datadog.DatadogFetch;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

@SuperBuilder
@Getter
@NoArgsConstructor
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Schema(
    title = "Apply Datadog dashboards from code",
    description = """
        Finds each dashboard by its exact title and the managingTag, then creates it, updates it or leaves it as it is.
        Reports CREATED, UPDATED or UNCHANGED with a field diff. Only the supplied top-level fields are replaced,
        so the other fields keep their value. Needs dashboards_read and dashboards_write for writes.
        Dry runs need dashboards_read. Datadog has no validation call for dashboards, so a dry run
        computes the diff and cannot check widgets.
        Run serially for each title: the API has no atomic upsert. A batch is not transactional.
        """
)
@Plugin(examples = @Example(title = "Preview a team dashboard", full = true, code = """
    id: apply_dashboards
    namespace: company.observability
    tasks:
      - id: apply
        type: io.kestra.plugin.datadog.dashboards.Apply
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        managingTag: team:platform
        dryRun: true
        from:
          - title: Orders
            layout_type: ordered
            tags: ["team:platform"]
            widgets: []
    """))
public class Apply extends AbstractDatadogTask implements RunnableTask<Apply.Output>, Data.From {
    private static final int MAX_DEFINITIONS = 100;
    private static final int MAX_LOOKUP = 10000;

    @NotNull
    @Schema(title = Data.From.TITLE, description = Data.From.DESCRIPTION + """


        Each definition needs a title and must carry the managingTag in its tags. Maximum 100 definitions.
        Only the supplied fields are compared and written. A field left out of a definition is kept on the dashboard,
        and that includes a nested key such as a widget `title`, so removing a nested key is not detected.
        To remove a field from a dashboard, use Update, which replaces the whole definition.
        Use Export with format ION for a file input.
        """, anyOf = {String.class, List.class, Map.class})
    @PluginProperty(dynamic = true, group = "main")
    @ToString.Exclude
    private Object from;

    @NotNull
    @Schema(title = "Managing team tag", description = """
        A `team:<name>` tag that marks the dashboards this task owns. Every definition must have it in `tags`.
        A dashboard is matched by its exact title and this tag.
        """)
    @PluginProperty(group = "main")
    private Property<@Pattern(regexp = "team:[^\\s:]+") String> managingTag;

    @Schema(title = "Dry run", description = """
        False by default. Computes the diff and the proposed action and writes nothing.
        """)
    @PluginProperty(group = "advanced")
    private Property<Boolean> dryRun;

    @Builder.Default
    @Schema(title = "Fetch type", description = """
        FETCH returns rows, FETCH_ONE returns row, STORE returns an ION uri and NONE returns only the count.
        """, defaultValue = "FETCH")
    @PluginProperty(group = "processing")
    private Property<FetchType> fetchType = Property.ofValue(FetchType.FETCH);

    @Override
    public Output run(RunContext context) throws Exception {
        var rTag = context.render(managingTag).as(String.class).orElseThrow(() -> new IllegalArgumentException("managingTag is required"));
        var rDryRun = context.render(dryRun).as(Boolean.class).orElse(false);
        var rDefinitions = read(context, rTag);

        try (var client = client(context, true)) {
            var summaries = Dashboards.collect(client, DatadogClient.query(), MAX_LOOKUP + 1);
            if (summaries.size() > MAX_LOOKUP) {
                throw new IllegalStateException("Apply lookup exceeded %d dashboards. Use Update with a dashboardId instead".formatted(MAX_LOOKUP));
            }

            // Finish the lookup of the whole batch before any write.
            var plans = new ArrayList<Plan>();
            for (var definition : rDefinitions) {
                var title = (String) definition.get("title");
                String id = null;
                var current = Map.<String, Object>of();
                for (var summary : summaries) {
                    if (!title.equals(summary.get("title")) || !(summary.get("id") instanceof String candidateId)) {
                        continue;
                    }
                    var candidate = client.get(Dashboards.path(candidateId), Map.of()).map();
                    if (candidate.get("tags") instanceof List<?> tags && tags.contains(rTag)) {
                        if (id != null) {
                            throw new IllegalStateException("More than one dashboard is titled `%s` and tagged %s. Use Update with a dashboardId".formatted(title, rTag));
                        }
                        id = candidateId;
                        current = candidate;
                    }
                }
                var changes = Dashboards.diff(current, definition);
                var action = id == null ? Action.CREATED : changes.isEmpty() ? Action.UNCHANGED : Action.UPDATED;
                plans.add(new Plan(title, id, action, Dashboards.merge(current, definition), changes));
            }

            var logger = context.logger();
            var results = new ArrayList<Result>();
            for (var plan : plans) {
                var id = plan.id();
                if (!rDryRun && plan.action() != Action.UNCHANGED) {
                    id = DashboardOutput.of(plan.id() == null
                        ? client.post(Dashboards.PATH, plan.body()).map()
                        : client.put(Dashboards.path(plan.id()), plan.body()).map()).getDashboardId();
                }
                logger.info("{}{} dashboard `{}` ({})", rDryRun ? "Dry run: " : "", plan.action(), plan.title(), id);
                results.add(Result.builder().title(plan.title()).dashboardId(id).action(plan.action()).diff(plan.changes()).build());
            }
            var result = DatadogFetch.apply(context, context.render(fetchType).as(FetchType.class).orElse(FetchType.FETCH), results);
            return Output.builder().results(result.rows()).row(result.row()).uri(result.uri()).size(result.size()).dryRun(rDryRun).build();
        }
    }

    private List<Map<String, Object>> read(RunContext context, String tag) throws Exception {
        List<Map<String, Object>> rows;
        try {
            rows = Data.from(from).read(context).take(MAX_DEFINITIONS + 1).collectList().block(Duration.ofSeconds(30));
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot read dashboard definitions from `from`. Supply a map, a list of maps, valid JSON or an accessible ION file URI", e);
        }
        if (rows.isEmpty() || rows.size() > MAX_DEFINITIONS) {
            throw new IllegalArgumentException("Give between 1 and %d dashboard definitions".formatted(MAX_DEFINITIONS));
        }
        var result = new ArrayList<Map<String, Object>>();
        var titles = new HashSet<String>();
        for (var row : rows) {
            var definition = Dashboards.definition(row);
            if (!(definition.get("title") instanceof String title) || title.isBlank()) {
                throw new IllegalArgumentException("Each dashboard definition needs a non-blank `title`");
            }
            if (!(definition.get("tags") instanceof List<?> tags) || !tags.contains(tag)) {
                throw new IllegalArgumentException("The dashboard `%s` does not have %s in its `tags`. Add the tag to the definition or change `managingTag`".formatted(title, tag));
            }
            if (!titles.add(title)) {
                throw new IllegalArgumentException("Two definitions are titled `%s`. Give each dashboard a unique title".formatted(title));
            }
            result.add(definition);
        }
        return result;
    }

    public enum Action { CREATED, UPDATED, UNCHANGED }

    private record Plan(String title, String id, Action action, Map<String, Object> body, List<Dashboards.Change> changes) {
    }

    @Builder
    @Getter
    public static class Result {
        @Schema(title = "Dashboard title")
        private final String title;
        @Schema(title = "Dashboard id", description = "Null for a proposed creation in a dry run.")
        private final String dashboardId;
        @Schema(title = "Action")
        private final Action action;
        @Schema(title = "Changed fields", description = "JSON pointers with before and after values. Only supplied fields are compared.")
        private final List<Dashboards.Change> diff;
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Per-dashboard results", description = "Present with FETCH.")
        private final List<Result> results;
        @Schema(title = "First result", description = "Present with FETCH_ONE.")
        private final Result row;
        @Schema(title = "Result file URI", description = "Present with STORE.")
        private final URI uri;
        @Schema(title = "Number of definitions")
        private final Integer size;
        @Schema(title = "Dry run")
        private final Boolean dryRun;
    }
}
