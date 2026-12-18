package io.kestra.plugin.datadog.slos;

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
    title = "List Datadog SLOs",
    description = """
        Lists the SLO definitions of the organization page by page, with the filters of the Datadog list call.
        Needs slos_read.
        """
)
@Plugin(examples = @Example(title = "Store the production SLO inventory", full = true, code = """
    id: list_slos
    namespace: company.observability
    tasks:
      - id: list
        type: io.kestra.plugin.datadog.slos.List
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        tagsQuery: env:prod
        fetchType: STORE
    """))
public class List extends AbstractDatadogTask implements RunnableTask<List.Output> {
    private static final int DEFAULT_MAX = 1000;

    @Schema(title = "SLO ids", description = """
        Comma-separated ids of the SLOs to return.
        """)
    @PluginProperty(group = "main")
    private Property<String> ids;

    @Schema(title = "Text query", description = """
        Keeps the SLOs whose name or description match this text.
        """)
    @PluginProperty(group = "main")
    private Property<String> query;

    @Schema(title = "Tags query", description = """
        Keeps the SLOs that match this tag query, for example `env:prod`.
        """)
    @PluginProperty(group = "main")
    private Property<String> tagsQuery;

    @Schema(title = "Metrics query", description = """
        Keeps the metric SLOs whose numerator or denominator contains this text.
        """)
    @PluginProperty(group = "main")
    private Property<String> metricsQuery;

    @Schema(title = "Deleted SLOs filter", description = """
        True returns only the deleted SLOs.
        """)
    @PluginProperty(group = "processing")
    private Property<Boolean> deleted;

    @Schema(title = "Maximum number of SLOs", description = """
        Stops after this many SLOs, between 1 and 10000.
        """, defaultValue = "1000")
    @PluginProperty(group = "processing")
    private Property<@Min(1) @Max(10000) Integer> maxSlos;

    @Builder.Default
    @Schema(
        title = "How to return the SLOs",
        description = """
            `FETCH` returns all the SLOs in the output, `FETCH_ONE` the first one only, `STORE` writes them to internal storage as an Ion file and returns its `uri`, `NONE` returns only `size`.
            Use `STORE` for a large result: the output of a task is kept in the execution.""",
        defaultValue = "FETCH"
    )
    @PluginProperty(group = "processing")
    private Property<FetchType> fetchType = Property.ofValue(FetchType.FETCH);

    @Override
    public Output run(RunContext context) throws Exception {
        var rLimit = context.render(maxSlos).as(Integer.class).orElse(DEFAULT_MAX);
        var params = DatadogClient.query();
        context.render(ids).as(String.class).ifPresent(value -> params.put("ids", value));
        context.render(query).as(String.class).ifPresent(value -> params.put("query", value));
        context.render(tagsQuery).as(String.class).ifPresent(value -> params.put("tags_query", value));
        context.render(metricsQuery).as(String.class).ifPresent(value -> params.put("metrics_query", value));
        context.render(deleted).as(Boolean.class).ifPresent(value -> params.put("is_deleted", value));

        try (var client = client(context, true)) {
            var rows = Slos.collect(client, params, rLimit);
            var result = DatadogFetch.apply(context, context.render(fetchType).as(FetchType.class).orElse(FetchType.FETCH), rows);
            return Output.builder().slos(result.rows()).row(result.row()).uri(result.uri()).size(result.size()).build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "SLOs", description = "Present with FETCH.")
        private final java.util.List<Map<String, Object>> slos;
        @Schema(title = "First SLO", description = "Present with FETCH_ONE.")
        private final Map<String, Object> row;
        @Schema(title = "Ion file URI", description = "Present with STORE.")
        private final URI uri;
        @Schema(title = "Number of SLOs")
        private final Integer size;
    }
}
