package io.kestra.plugin.datadog.slos;

import io.kestra.core.models.tasks.Output;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.util.Map;

@Builder
@Getter
public class SloOutput implements Output {
    @Schema(title = "SLO id", description = "Null for a dry run of a creation.")
    private final String sloId;
    @Schema(title = "SLO", description = "The SLO as Datadog returned it. In a dry run it is the definition that would be sent.")
    private final Map<String, Object> slo;
    @Schema(title = "Dry run", description = "True when nothing was written.")
    private final Boolean dryRun;

    static SloOutput of(Map<String, Object> slo) {
        if (!(slo.get("id") instanceof String id) || id.isBlank()) {
            throw new IllegalStateException("Datadog returned an SLO without an id");
        }
        return builder().sloId(id).slo(slo).dryRun(false).build();
    }
}
