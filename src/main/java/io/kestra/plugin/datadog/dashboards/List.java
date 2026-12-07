package io.kestra.plugin.datadog.dashboards;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.common.FetchType;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.datadog.AbstractDatadogTask;
import io.kestra.plugin.datadog.DatadogClient;
import io.kestra.plugin.datadog.DatadogFetch;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.net.URI;
import java.util.Map;

@SuperBuilder
@Getter
@NoArgsConstructor
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Schema(
    title = "List Datadog dashboards",
    description = """
        Lists the dashboard summaries of the organization page by page. Needs dashboards_read.
        A summary has the id, the title, the author and the dates. Use Get for the widgets.
        """
)
@Plugin(examples = @Example(title = "Store the dashboard inventory", full = true, code = """
    id: list_dashboards
    namespace: company.observability
    tasks:
      - id: list
        type: io.kestra.plugin.datadog.dashboards.List
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        fetchType: STORE
    """))
public class List extends AbstractDatadogTask implements RunnableTask<List.Output> {
    private static final int DEFAULT_MAX = 1000;

    @Schema(title = "Shared dashboards filter", description = """
        True returns only the shared dashboards, false only the others.
        """)
    @PluginProperty(group = "processing")
    private Property<Boolean> shared;

    @Schema(title = "Deleted dashboards filter", description = """
        True returns only the deleted dashboards.
        """)
    @PluginProperty(group = "processing")
    private Property<Boolean> deleted;

    @Schema(title = "Maximum number of dashboards", description = """
        Stops after this many dashboards, between 1 and 10000.
        """, defaultValue = "1000")
    @PluginProperty(group = "processing")
    private Property<@Min(1) @Max(10000) Integer> maxDashboards;

    @Builder.Default
    @Schema(
        title = "How to return the dashboards",
        description = """
            `FETCH` returns all the dashboards in the output, `FETCH_ONE` the first one only, `STORE` writes them to internal storage as an Ion file and returns its `uri`, `NONE` returns only `size`. \
            Use `STORE` for a large result: the output of a task is kept in the execution.""",
        defaultValue = "FETCH"
    )
    @PluginProperty(group = "processing")
    private Property<FetchType> fetchType = Property.ofValue(FetchType.FETCH);

    @Override
    public Output run(RunContext context) throws Exception {
        var rLimit = context.render(maxDashboards).as(Integer.class).orElse(DEFAULT_MAX);
        var params = DatadogClient.query();
        context.render(shared).as(Boolean.class).ifPresent(value -> params.put("filter[shared]", value));
        context.render(deleted).as(Boolean.class).ifPresent(value -> params.put("filter[deleted]", value));

        try (var client = client(context, true)) {
            var rows = Dashboards.collect(client, params, rLimit);
            var result = DatadogFetch.apply(context, context.render(fetchType).as(FetchType.class).orElse(FetchType.FETCH), rows);
            return Output.builder().dashboards(result.rows()).row(result.row()).uri(result.uri()).size(result.size()).build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Dashboard summaries", description = "Present with FETCH.")
        private final java.util.List<Map<String, Object>> dashboards;
        @Schema(title = "First dashboard", description = "Present with FETCH_ONE.")
        private final Map<String, Object> row;
        @Schema(title = "Ion file URI", description = "Present with STORE.")
        private final URI uri;
        @Schema(title = "Number of dashboards")
        private final Integer size;
    }
}
