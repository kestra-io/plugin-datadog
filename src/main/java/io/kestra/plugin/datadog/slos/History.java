package io.kestra.plugin.datadog.slos;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.datadog.AbstractDatadogTask;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Builder;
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
    title = "Read the history of a Datadog SLO",
    description = """
        Returns the SLI history of one SLO over a window, as Datadog sends it: the overall SLI, the groups, the monitors and the series.
        Needs slos_read.
        """
)
@Plugin(examples = @Example(title = "Read the last week of an SLO", full = true, code = """
    id: slo_history
    namespace: company.observability
    tasks:
      - id: history
        type: io.kestra.plugin.datadog.slos.History
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        sloId: 0123456789abcdef0123456789abcdef
        from: "{{ now() | dateAdd(-7, 'DAYS') | timestamp }}"
        to: "{{ now() | timestamp }}"
    """))
public class History extends AbstractDatadogTask implements RunnableTask<History.Output> {
    @NotNull
    @Schema(title = "SLO id")
    @PluginProperty(group = "main")
    private Property<@Pattern(regexp = Slos.ID_PATTERN) String> sloId;

    @NotNull
    @Schema(title = "Window start", description = """
        Start of the window in Unix epoch seconds.
        """)
    @PluginProperty(group = "main")
    private Property<@Min(0) Long> from;

    @NotNull
    @Schema(title = "Window end", description = """
        End of the window in Unix epoch seconds. It must be later than `from`.
        """)
    @PluginProperty(group = "main")
    private Property<@Min(1) Long> to;

    @Schema(title = "Target", description = """
        A target percentage to evaluate for this window, above 0 and below 100.
        """)
    @PluginProperty(group = "processing")
    private Property<@DecimalMin(value = "0", inclusive = false) @DecimalMax(value = "100", inclusive = false) Double> target;

    @Schema(title = "Apply status corrections", description = """
        Whether the SLI takes the status corrections into account. Datadog applies them when this is not set.
        """)
    @PluginProperty(group = "processing")
    private Property<Boolean> applyCorrections;

    @Override
    public Output run(RunContext context) throws Exception {
        var rId = context.render(sloId).as(String.class).orElseThrow(() -> new IllegalArgumentException("sloId is required"));
        var rFrom = context.render(from).as(Long.class).orElseThrow(() -> new IllegalArgumentException("from is required"));
        var rTo = context.render(to).as(Long.class).orElseThrow(() -> new IllegalArgumentException("to is required"));
        Slos.window(rFrom, rTo);

        try (var client = client(context, true)) {
            var rTarget = context.render(target).as(Double.class).orElse(null);
            var rCorrections = context.render(applyCorrections).as(Boolean.class).orElse(null);
            return Output.builder().sloId(rId).history(Slos.history(client, rId, rFrom, rTo, rTarget, rCorrections)).build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "SLO id")
        private final String sloId;
        @Schema(title = "History", description = "The `data` object of the Datadog answer.")
        private final Map<String, Object> history;
    }
}
