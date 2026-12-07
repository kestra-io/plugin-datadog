package io.kestra.plugin.datadog.dashboards;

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

import java.util.Map;

@SuperBuilder
@Getter
@NoArgsConstructor
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Schema(
    title = "Delete one Datadog dashboard",
    description = """
        Deletes the dashboard identified by dashboardId. Needs dashboards_write.
        ignoreNotFound treats only HTTP 404 as a no-op.
        """
)
@Plugin(examples = @Example(title = "Remove a retired dashboard", full = true, code = """
    id: delete_dashboard
    namespace: company.observability
    tasks:
      - id: delete
        type: io.kestra.plugin.datadog.dashboards.Delete
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        dashboardId: abc-def-ghi
        ignoreNotFound: true
    """))
public class Delete extends AbstractDatadogTask implements RunnableTask<Delete.Output> {
    @NotNull
    @Schema(title = "Dashboard id")
    @PluginProperty(group = "main")
    private Property<@Pattern(regexp = Dashboards.ID_PATTERN) String> dashboardId;

    @Schema(title = "Ignore a missing dashboard", description = """
        False by default.
        """)
    @PluginProperty(group = "reliability")
    private Property<Boolean> ignoreNotFound;

    @Schema(title = "Dry run", description = """
        False by default. Reads the dashboard to check that it exists without deleting it.
        Needs dashboards_read instead of dashboards_write.
        """)
    @PluginProperty(group = "advanced")
    private Property<Boolean> dryRun;

    @Override
    public Output run(RunContext context) throws Exception {
        try (var client = client(context, true)) {
            var rId = context.render(dashboardId).as(String.class).orElseThrow(() -> new IllegalArgumentException("dashboardId is required"));
            var rIgnore = context.render(ignoreNotFound).as(Boolean.class).orElse(false);
            var rDryRun = context.render(dryRun).as(Boolean.class).orElse(false);
            try {
                if (rDryRun) {
                    client.get(Dashboards.path(rId), Map.of());
                    return Output.builder().dashboardId(rId).deleted(false).dryRun(true).build();
                }
                client.delete(Dashboards.path(rId));
                return Output.builder().dashboardId(rId).deleted(true).dryRun(false).build();
            } catch (DatadogClient.DatadogException e) {
                if (e.getStatus() == 404 && rIgnore) {
                    return Output.builder().dashboardId(rId).deleted(false).dryRun(rDryRun).build();
                }
                throw e;
            }
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Dashboard id")
        private final String dashboardId;
        @Schema(title = "Deleted", description = "False during a dry run or when the dashboard was absent and ignoreNotFound was true.")
        private final Boolean deleted;
        @Schema(title = "Dry run")
        private final Boolean dryRun;
    }
}
