package io.kestra.plugin.datadog.dashboards;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.common.FetchType;
import io.kestra.core.runners.RunContext;
import io.kestra.core.serializers.JacksonMapper;
import io.kestra.plugin.datadog.AbstractDatadogTask;
import io.kestra.plugin.datadog.DatadogFetch;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@SuperBuilder
@Getter
@NoArgsConstructor
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@Schema(
    title = "Export Datadog dashboard definitions",
    description = """
        Reads the dashboards in dashboardIds and writes their definitions to ION or YAML in internal storage,
        removing the fields that only Datadog sets. Needs dashboards_read. ION has one definition per row and
        feeds Apply. YAML is for editing or version control.
        """
)
@Plugin(examples = @Example(title = "Export two dashboards to YAML", full = true, code = """
    id: export_dashboards
    namespace: company.observability
    tasks:
      - id: export
        type: io.kestra.plugin.datadog.dashboards.Export
        apiKey: "{{ secret('DATADOG_API_KEY') }}"
        appKey: "{{ secret('DATADOG_APP_KEY') }}"
        dashboardIds:
          - abc-def-ghi
          - jkl-mno-pqr
        format: YAML
    """))
public class Export extends AbstractDatadogTask implements RunnableTask<Export.Output> {
    private static final int MAX_DASHBOARDS = 100;

    @NotNull
    @Schema(title = "Dashboard ids", description = """
        Between 1 and 100 ids.
        """)
    @PluginProperty(group = "main")
    private Property<List<@Pattern(regexp = Dashboards.ID_PATTERN) String>> dashboardIds;

    @Schema(title = "File format", description = """
        ION by default, with one definition per row for Apply. YAML writes one document for editing.
        """)
    @PluginProperty(group = "processing")
    private Property<Format> format;

    @Schema(title = "Fetch type", description = """
        STORE writes the definitions in format. FETCH returns definitions, FETCH_ONE returns row and NONE returns only size.
        """, defaultValue = "STORE")
    @PluginProperty(group = "processing")
    private Property<FetchType> fetchType;

    @Override
    public Output run(RunContext context) throws Exception {
        var rIds = context.render(dashboardIds).asList(String.class);
        if (rIds.isEmpty() || rIds.size() > MAX_DASHBOARDS) {
            throw new IllegalArgumentException("Give between 1 and %d dashboard ids".formatted(MAX_DASHBOARDS));
        }
        var rFormat = context.render(format).as(Format.class).orElse(Format.ION);
        var rFetchType = context.render(fetchType).as(FetchType.class).orElse(FetchType.STORE);
        if (rFetchType != FetchType.STORE && format != null) {
            throw new IllegalArgumentException("`format` is only used with fetchType STORE");
        }

        var rows = new ArrayList<Map<String, Object>>();
        try (var client = client(context, true)) {
            for (var id : rIds) {
                rows.add(Dashboards.writable(client.get(Dashboards.path(id), Map.of()).map()));
            }
        }
        var yaml = rFetchType == FetchType.STORE && rFormat == Format.YAML;
        var result = DatadogFetch.apply(context, yaml ? FetchType.NONE : rFetchType, rows);
        return Output.builder().definitions(result.rows()).row(result.row())
            .uri(yaml ? storeYaml(context, rows) : result.uri()).size(result.size()).build();
    }

    private URI storeYaml(RunContext context, List<Map<String, Object>> rows) throws IOException {
        var path = context.workingDir().createTempFile(".yaml");
        try {
            JacksonMapper.ofYaml().writeValue(path.toFile(), rows);
            return context.storage().putFile(path.toFile());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    public enum Format { YAML, ION }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Dashboard definitions", description = "Present with FETCH.")
        private final List<Map<String, Object>> definitions;
        @Schema(title = "First definition", description = "Present with FETCH_ONE.")
        private final Map<String, Object> row;
        @Schema(title = "Export file URI", description = "Present with STORE.")
        private final URI uri;
        @Schema(title = "Number of dashboards")
        private final Integer size;
    }
}
