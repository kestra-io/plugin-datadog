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
    title = "Get a Datadog SLO",
    description = """
        Reads one SLO definition: its thresholds, tags and the metric query or monitors behind it.
        Needs slos_read.
        """
)
@Plugin(examples = @Example(title = "Read an SLO definition", full = true, code = """
    id: get_slo
    namespace: company.observability
    tasks:
      - id: get
        type: io.kestra.plugin.datadog.slos.Get
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        sloId: 0123456789abcdef0123456789abcdef
    """))
public class Get extends AbstractDatadogTask implements RunnableTask<SloOutput> {
    @NotNull
    @Schema(title = "SLO id", description = """
        The identifier of the SLO, for example `0123456789abcdef0123456789abcdef`.
        """)
    @PluginProperty(group = "main")
    private Property<@Pattern(regexp = Slos.ID_PATTERN) String> sloId;

    @Schema(title = "Include the configured alert ids", description = """
        Adds the ids of the monitors that alert on this SLO. False by default.
        """)
    @PluginProperty(group = "processing")
    private Property<Boolean> withConfiguredAlertIds;

    @Override
    public SloOutput run(RunContext context) throws Exception {
        var rId = context.render(sloId).as(String.class).orElseThrow(() -> new IllegalArgumentException("sloId is required"));
        var params = DatadogClient.query();
        context.render(withConfiguredAlertIds).as(Boolean.class).ifPresent(value -> params.put("with_configured_alert_ids", value));

        try (var client = client(context, true)) {
            if (!(client.get(Slos.path(rId), params).map().get("data") instanceof Map<?, ?> data)) {
                throw new IllegalStateException("Datadog returned an unexpected answer for the SLO: a `data` object was expected");
            }
            return SloOutput.of(Slos.object(data));
        }
    }
}
