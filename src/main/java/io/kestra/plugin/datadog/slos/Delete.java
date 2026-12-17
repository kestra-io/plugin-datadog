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
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.util.List;
import java.util.Map;

@SuperBuilder
@Getter
@NoArgsConstructor
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Schema(
    title = "Delete one Datadog SLO",
    description = """
        Deletes the SLO identified by sloId. Needs slos_write.
        Datadog refuses to delete an SLO that a monitor or a dashboard still uses, and this task does not force it.
        ignoreNotFound treats only HTTP 404 as a no-op.
        """
)
@Plugin(examples = @Example(title = "Remove a retired SLO", full = true, code = """
    id: delete_slo
    namespace: company.observability
    tasks:
      - id: delete
        type: io.kestra.plugin.datadog.slos.Delete
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        sloId: 0123456789abcdef0123456789abcdef
        ignoreNotFound: true
    """))
public class Delete extends AbstractDatadogTask implements RunnableTask<Delete.Output> {
    @NotNull
    @Schema(title = "SLO id")
    @PluginProperty(group = "main")
    private Property<@Pattern(regexp = Slos.ID_PATTERN) String> sloId;

    @Schema(title = "Ignore a missing SLO", description = """
        False by default.
        """)
    @PluginProperty(group = "reliability")
    private Property<Boolean> ignoreNotFound;

    @Schema(title = "Dry run", description = """
        False by default. Checks that the SLO exists and that Datadog allows deleting it, because no monitor or dashboard uses it, without deleting it.
        Needs slos_read instead of slos_write.
        """)
    @PluginProperty(group = "advanced")
    private Property<Boolean> dryRun;

    @Override
    public Output run(RunContext context) throws Exception {
        var rId = context.render(sloId).as(String.class).orElseThrow(() -> new IllegalArgumentException("sloId is required"));
        var rIgnore = context.render(ignoreNotFound).as(Boolean.class).orElse(false);
        var rDryRun = context.render(dryRun).as(Boolean.class).orElse(false);
        try (var client = client(context, true)) {
            try {
                if (rDryRun) {
                    client.get(Slos.path(rId), Map.of());
                    var check = client.get("%s/can_delete".formatted(Slos.PATH), Map.of("ids", rId), 409).map();
                    if (!(check.get("data") instanceof Map<?, ?> data && data.get("ok") instanceof List<?> ok && ok.contains(rId))) {
                        var usage = check.get("errors") instanceof Map<?, ?> errors && errors.get(rId) != null ? errors.get(rId) : check.get("errors");
                        throw new IllegalStateException("Datadog would refuse to delete the SLO %s: %s. Remove its usages first".formatted(rId, usage));
                    }
                    return Output.builder().sloId(rId).deleted(false).dryRun(true).build();
                }
                client.delete(Slos.path(rId));
                return Output.builder().sloId(rId).deleted(true).dryRun(false).build();
            } catch (DatadogClient.DatadogException e) {
                if (e.getStatus() == 404 && rIgnore) {
                    return Output.builder().sloId(rId).deleted(false).dryRun(rDryRun).build();
                }
                throw e;
            }
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "SLO id")
        private final String sloId;
        @Schema(title = "Deleted", description = "False during a dry run or when the SLO was absent and ignoreNotFound was true.")
        private final Boolean deleted;
        @Schema(title = "Dry run")
        private final Boolean dryRun;
    }
}
