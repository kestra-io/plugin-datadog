package io.kestra.plugin.datadog.dashboards;

import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.flows.Flow;
import io.kestra.core.serializers.YamlParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DashboardExamplesTest {
    @Test
    void everyTaskExampleParsesAsAFullFlow() {
        for (var task : java.util.List.of(Create.class, Update.class, Get.class, Delete.class, Export.class, Apply.class, List.class)) {
            for (var example : task.getAnnotation(Plugin.class).examples()) {
                assertTrue(example.full(), task.getName());
                var flow = YamlParser.parse(String.join("\n", example.code()), Flow.class);
                assertNotNull(flow.getId(), task.getName());
                assertFalse(flow.getTasks().isEmpty(), task.getName());
            }
        }
    }
}
