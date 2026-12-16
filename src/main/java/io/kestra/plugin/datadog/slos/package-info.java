@PluginSubGroup(
    title = "Datadog SLOs",
    description = "List, read, create, update and delete service level objectives. Read their history and gate a flow on the remaining error budget.",
    categories = {
        PluginSubGroup.PluginCategory.DATA,
        PluginSubGroup.PluginCategory.INFRASTRUCTURE
    }
)
package io.kestra.plugin.datadog.slos;

import io.kestra.core.models.annotations.PluginSubGroup;
