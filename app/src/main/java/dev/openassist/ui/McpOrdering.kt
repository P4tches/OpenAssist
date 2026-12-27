package dev.openassist.ui

import dev.openassist.core.model.McpServerConfig

internal fun sortMcpServersAlphabetically(
    servers: List<McpServerConfig>
): List<McpServerConfig> = servers.sortedWith(
    Comparator { a, b ->
        val byName = String.CASE_INSENSITIVE_ORDER.compare(a.displayName, b.displayName)
        if (byName != 0) byName
        else String.CASE_INSENSITIVE_ORDER.compare(a.url, b.url)
    }
)
