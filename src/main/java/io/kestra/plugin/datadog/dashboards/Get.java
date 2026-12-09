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
    title = "Get one Datadog dashboard",
    description = """
        Reads a dashboard with its widgets by id. Needs dashboards_read. A missing dashboard fails the task.
        """
)
@Plugin(examples = @Example(title = "Read a dashboard", full = true, code = """
    id: get_dashboard
    namespace: company.observability
    tasks:
      - id: get
        type: io.kestra.plugin.datadog.dashboards.Get
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        dashboardId: abc-def-ghi
    """))
public class Get extends AbstractDatadogTask implements RunnableTask<DashboardOutput> {
    @NotNull
    @Schema(title = "Dashboard id", description = """
        The identifier in the dashboard URL, for example `abc-def-ghi`.
        """)
    @PluginProperty(group = "main")
    private Property<@Pattern(regexp = Dashboards.ID_PATTERN) String> dashboardId;

    @Override
    public DashboardOutput run(RunContext context) throws Exception {
        try (var client = client(context, true)) {
            var rId = context.render(dashboardId).as(String.class).orElseThrow(() -> new IllegalArgumentException("dashboardId is required"));
            return DashboardOutput.of(client.get(Dashboards.path(rId), Map.of()).map());
        }
    }
}
