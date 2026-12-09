package io.kestra.plugin.datadog.dashboards;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.datadog.AbstractDatadogTask;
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
    title = "Replace one Datadog dashboard",
    description = """
        Replaces the dashboard identified by dashboardId with the supplied definition, widgets included. Datadog replaces the whole dashboard,
        so give the complete definition. Use Apply to keep the fields that are not supplied. Needs dashboards_write.
        """
)
@Plugin(examples = @Example(title = "Replace a dashboard", full = true, code = """
    id: update_dashboard
    namespace: company.observability
    tasks:
      - id: update
        type: io.kestra.plugin.datadog.dashboards.Update
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        dashboardId: abc-def-ghi
        definition:
          title: Orders
          layout_type: ordered
          widgets: []
    """))
public class Update extends AbstractDatadogTask implements RunnableTask<DashboardOutput> {
    @NotNull
    @Schema(title = "Dashboard id")
    @PluginProperty(group = "main")
    private Property<@Pattern(regexp = Dashboards.ID_PATTERN) String> dashboardId;

    @NotNull
    @Schema(title = "Dashboard definition", description = """
        The complete Datadog v1 dashboard JSON object. Known server fields are removed.
        """)
    @PluginProperty(group = "main")
    @ToString.Exclude
    private Property<Map<String, Object>> definition;

    @Schema(title = "Dry run", description = """
        False by default. Reads the dashboard and returns the supplied fields that differ, without writing.
        Needs dashboards_read instead of dashboards_write.
        """)
    @PluginProperty(group = "advanced")
    private Property<Boolean> dryRun;

    @Override
    public DashboardOutput run(RunContext context) throws Exception {
        var rId = context.render(dashboardId).as(String.class).orElseThrow(() -> new IllegalArgumentException("dashboardId is required"));
        var rDefinition = Dashboards.definition(context.render(definition).asMap(String.class, Object.class));
        try (var client = client(context, true)) {
            if (context.render(dryRun).as(Boolean.class).orElse(false)) {
                var current = client.get(Dashboards.path(rId), Map.of()).map();
                return DashboardOutput.builder().dashboardId(rId).dashboard(rDefinition).diff(Dashboards.diff(current, rDefinition)).dryRun(true).build();
            }
            return DashboardOutput.of(client.put(Dashboards.path(rId), rDefinition).map());
        }
    }
}
