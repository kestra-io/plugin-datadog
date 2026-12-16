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
import jakarta.validation.constraints.Pattern;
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
    title = "Update a Datadog SLO",
    description = """
        Replaces the SLO identified by sloId with the definition, as Datadog does for a PUT.
        Give the complete definition, including the thresholds and the query or monitors. Needs slos_write.
        """
)
@Plugin(examples = @Example(title = "Replace the thresholds of an SLO", full = true, code = """
    id: update_slo
    namespace: company.observability
    tasks:
      - id: update
        type: io.kestra.plugin.datadog.slos.Update
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        sloId: 0123456789abcdef0123456789abcdef
        definition:
          name: Orders availability
          type: monitor
          monitor_ids: [12345]
          thresholds:
            - timeframe: 30d
              target: 99.9
    """))
public class Update extends AbstractDatadogTask implements RunnableTask<SloOutput> {
    @NotNull
    @Schema(title = "SLO id")
    @PluginProperty(group = "main")
    private Property<@Pattern(regexp = Slos.ID_PATTERN) String> sloId;

    @NotNull
    @Schema(title = "SLO definition", description = """
        The complete Datadog v1 SLO JSON object. Known server fields are removed.
        """)
    @PluginProperty(group = "main")
    @ToString.Exclude
    private Property<Map<String, Object>> definition;

    @Schema(title = "Dry run", description = """
        False by default. Reads the SLO to check that it exists and returns the definition that would be sent, without writing.
        Needs slos_read instead of slos_write.
        """)
    @PluginProperty(group = "advanced")
    private Property<Boolean> dryRun;

    @Override
    public SloOutput run(RunContext context) throws Exception {
        var rId = context.render(sloId).as(String.class).orElseThrow(() -> new IllegalArgumentException("sloId is required"));
        var rDefinition = Slos.definition(context.render(definition).asMap(String.class, Object.class));
        try (var client = client(context, true)) {
            if (context.render(dryRun).as(Boolean.class).orElse(false)) {
                client.get(Slos.path(rId), Map.of());
                return SloOutput.builder().sloId(rId).slo(rDefinition).dryRun(true).build();
            }
            return SloOutput.of(Slos.first(client.put(Slos.path(rId), rDefinition).map()));
        }
    }
}
