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
    title = "Create a Datadog dashboard",
    description = """
        Creates a new dashboard on every run. Needs an API key and an application key with dashboards_write.
        Use Apply for an idempotent create or update.
        """
)
@Plugin(examples = @Example(title = "Create an empty dashboard", full = true, code = """
    id: create_dashboard
    namespace: company.observability
    tasks:
      - id: create
        type: io.kestra.plugin.datadog.dashboards.Create
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        definition:
          title: Orders
          layout_type: ordered
          widgets: []
    """))
public class Create extends AbstractDatadogTask implements RunnableTask<DashboardOutput> {
    @NotNull
    @Schema(title = "Dashboard definition", description = """
        Datadog v1 dashboard JSON object. Datadog requires `title`, `layout_type` and `widgets` and validates the rest.
        Known server fields are removed.
        """)
    @PluginProperty(group = "main")
    @ToString.Exclude
    private Property<Map<String, Object>> definition;

    @Schema(title = "Dry run", description = """
        False by default. Returns the definition that would be sent and creates nothing.
        Datadog has no validation call for dashboards, so a dry run cannot check widgets.
        """)
    @PluginProperty(group = "advanced")
    private Property<Boolean> dryRun;

    @Override
    public DashboardOutput run(RunContext context) throws Exception {
        var rDefinition = Dashboards.definition(context.render(definition).asMap(String.class, Object.class));
        if (context.render(dryRun).as(Boolean.class).orElse(false)) {
            return DashboardOutput.builder().dashboard(rDefinition).dryRun(true).build();
        }
        try (var client = client(context, true)) {
            return DashboardOutput.of(client.post(Dashboards.PATH, rDefinition).map());
        }
    }
}
