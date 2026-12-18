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

@SuperBuilder
@Getter
@NoArgsConstructor
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Schema(
    title = "Gate a flow on the error budget of a Datadog SLO",
    description = """
        Reads the overall SLI of the SLO over a window and computes the remaining error budget as 100 * (SLI - target) / (100 - target), in percent.
        The task fails when the remaining budget is below minRemainingBudget, so the flow stops before a deployment or a risky change.
        It also fails when Datadog returns errors, preview data or no SLI, because a missing number must not open the gate. Needs slos_read.

        For a time-slice SLO, Datadog counts missing data as uptime, so the gate can pass when no data was reported.
        Check the metric itself too when that matters.
        """
)
@Plugin(examples = @Example(title = "Check the error budget before a deployment", full = true, code = """
    id: slo_gate
    namespace: company.observability
    tasks:
      - id: budget
        type: io.kestra.plugin.datadog.slos.Check
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        sloId: 0123456789abcdef0123456789abcdef
        from: "{{ now() | dateAdd(-7, 'DAYS') | timestamp }}"
        to: "{{ now() | timestamp }}"
        target: 99.9
        minRemainingBudget: 20
    """))
public class Check extends AbstractDatadogTask implements RunnableTask<Check.Output> {
    private static final double DEFAULT_MINIMUM = 20.0;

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

    @NotNull
    @Schema(title = "Target", description = """
        The target percentage to evaluate for this window, above 0 and below 100.
        Choose it explicitly: the budget depends on it.
        """)
    @PluginProperty(group = "main")
    private Property<@DecimalMin(value = "0", inclusive = false) @DecimalMax(value = "100", inclusive = false) Double> target;

    @Schema(title = "Minimum remaining budget", description = """
        The lowest remaining error budget that passes, in percent of the allowed budget. At most 100.
        A negative value lets an overspent SLO pass.
        """, defaultValue = "20")
    @PluginProperty(group = "main")
    private Property<@DecimalMax("100") Double> minRemainingBudget;

    @Schema(title = "Fail on a low budget", description = """
        True by default. When false the task succeeds with `passed: false` for a low budget.
        Invalid data from Datadog fails the task in both cases.
        """)
    @PluginProperty(group = "main")
    private Property<Boolean> failOnBreach;

    @Schema(title = "Apply status corrections", description = """
        Whether the SLI takes the status corrections into account. True by default.
        """, defaultValue = "true")
    @PluginProperty(group = "processing")
    private Property<Boolean> applyCorrections;

    @Override
    public Output run(RunContext context) throws Exception {
        var rId = context.render(sloId).as(String.class).orElseThrow(() -> new IllegalArgumentException("sloId is required"));
        var rFrom = context.render(from).as(Long.class).orElseThrow(() -> new IllegalArgumentException("from is required"));
        var rTo = context.render(to).as(Long.class).orElseThrow(() -> new IllegalArgumentException("to is required"));
        Slos.window(rFrom, rTo);
        var rTarget = context.render(target).as(Double.class).orElseThrow(() -> new IllegalArgumentException("target is required"));
        var rMinimum = context.render(minRemainingBudget).as(Double.class).orElse(DEFAULT_MINIMUM);
        var rFail = context.render(failOnBreach).as(Boolean.class).orElse(true);
        var rCorrections = context.render(applyCorrections).as(Boolean.class).orElse(true);

        try (var client = client(context, true)) {
            var budget = Slos.budget(Slos.history(client, rId, rFrom, rTo, rTarget, rCorrections), rTarget);
            var passed = budget.remaining() >= rMinimum;
            if (!passed && rFail) {
                throw new IllegalStateException("SLO %s has %s%% of its error budget left, below the %s%% minimum".formatted(rId, budget.remaining(), rMinimum));
            }
            context.logger().info("SLO {} has {}% of its error budget left over the window, minimum {}%", rId, budget.remaining(), rMinimum);
            return Output.builder().sloId(rId).sli(budget.sli()).target(rTarget).remainingBudget(budget.remaining())
                .minRemainingBudget(rMinimum).passed(passed).build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "SLO id")
        private final String sloId;
        @Schema(title = "Overall SLI", description = "The `overall.sli_value` of the history, in percent.")
        private final Double sli;
        @Schema(title = "Target", description = "The target percentage that was evaluated.")
        private final Double target;
        @Schema(title = "Remaining error budget", description = "100 * (SLI - target) / (100 - target), in percent. Negative means the budget is overspent.")
        private final Double remainingBudget;
        @Schema(title = "Minimum remaining budget", description = "The threshold the budget was compared with, in percent.")
        private final Double minRemainingBudget;
        @Schema(title = "Passed", description = "True when the remaining budget is at least the minimum.")
        private final Boolean passed;
    }
}
