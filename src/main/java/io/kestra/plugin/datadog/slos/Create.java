package io.kestra.plugin.datadog.slos;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.datadog.AbstractDatadogTask;
import io.kestra.plugin.datadog.DatadogClient;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.util.Map;

@SuperBuilder
@Getter
@NoArgsConstructor
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Schema(
    title = "Create a Datadog SLO",
    description = """
        Creates one SLO from a Datadog v1 SLO definition. Needs slos_write.
        Every run creates a new SLO, so use Update with an id to change an existing one.
        """
)
@Plugin(examples = @Example(title = "Create a metric SLO", full = true, code = """
    id: create_slo
    namespace: company.observability
    tasks:
      - id: create
        type: io.kestra.plugin.datadog.slos.Create
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        definition:
          name: Orders availability
          type: metric
          query:
            numerator: "sum:orders.good{*}.as_count()"
            denominator: "sum:orders.total{*}.as_count()"
          thresholds:
            - timeframe: 7d
              target: 99.9
    """))
public class Create extends AbstractDatadogTask implements RunnableTask<SloOutput> {
    @NotNull
    @Schema(title = "SLO definition", description = """
        Datadog v1 SLO JSON object. Datadog requires `name`, `type` and `thresholds` and validates the rest.
        Known server fields are removed.
        """)
    @PluginProperty(group = "main")
    @ToString.Exclude
    private Property<Map<String, Object>> definition;

    @Schema(title = "Dry run", description = """
        False by default. Returns the definition that would be sent and creates nothing.
        Datadog has no validation call for SLOs, so a dry run cannot check the definition.
        """)
    @PluginProperty(group = "advanced")
    private Property<Boolean> dryRun;

    @Override
    public SloOutput run(RunContext context) throws Exception {
        var rDefinition = Slos.definition(context.render(definition).asMap(String.class, Object.class));
        if (context.render(dryRun).as(Boolean.class).orElse(false)) {
            return SloOutput.builder().slo(rDefinition).dryRun(true).build();
        }
        try (var client = client(context, true)) {
            return SloOutput.of(Slos.first(client.post(Slos.PATH, rDefinition).map()));
        }
    }
}
