package io.kestra.plugin.datadog.dashboards;

import io.kestra.core.models.tasks.Output;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.util.List;
import java.util.Map;

@Builder
@Getter
public class DashboardOutput implements Output {
    @Schema(title = "Dashboard id", description = "Null for a dry run of a creation.")
    private final String dashboardId;
    @Schema(title = "Dashboard", description = "The dashboard as Datadog returned it. In a dry run it is the definition that would be sent.")
    private final Map<String, Object> dashboard;
    @Schema(title = "Changed fields", description = "Set by the Update dry run: the supplied fields that differ from the current dashboard.")
    private final List<Dashboards.Change> diff;
    @Schema(title = "Dry run", description = "True when nothing was written.")
    private final Boolean dryRun;

    static DashboardOutput of(Map<String, Object> response) {
        if (!(response.get("id") instanceof String id) || id.isBlank()) {
            throw new IllegalStateException("Datadog returned a dashboard without an id");
        }
        return builder().dashboardId(id).dashboard(response).dryRun(false).build();
    }
}
