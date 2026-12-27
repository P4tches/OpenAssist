package dev.openassist.ui

internal object ToolSelection {
    fun setEnabled(disabled: Set<String>, toolName: String, enabled: Boolean): Set<String> =
        if (enabled) disabled - toolName else disabled + toolName

    fun allEnabled(): Set<String> = emptySet()

    fun allDisabled(toolNames: Set<String>): Set<String> = toolNames

    fun filteredForSave(disabled: Set<String>, toolNames: Set<String>): Set<String> =
        disabled.filter { it in toolNames }.toSet()
}
