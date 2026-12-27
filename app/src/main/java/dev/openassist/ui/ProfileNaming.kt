package dev.openassist.ui

import dev.openassist.core.provider.ProviderPresets

internal fun uniqueProfileName(
    desiredName: String,
    existingNames: Collection<String>
): String {
    val base = desiredName.trim().ifBlank { "Provider" }
    val used = existingNames.map { it.trim().lowercase() }.toSet()
    if (base.lowercase() !in used) return base
    var index = 1
    while ("${base.lowercase()}-$index" in used) index++
    return "$base-$index"
}

internal fun shouldAutoFillProfileName(
    currentName: String,
    previousPresetLabel: String?
): Boolean {
    val current = currentName.trim()
    if (current.isEmpty()) return true
    val previous = previousPresetLabel?.trim().orEmpty()
    if (previous.isEmpty()) return false
    if (current.equals(previous, ignoreCase = true)) return true
    return Regex("^${Regex.escape(previous)}-\\d+$", RegexOption.IGNORE_CASE)
        .matches(current)
}

internal fun autoProfileNameForPreset(
    presetId: String?,
    existingNames: Collection<String>
): String = uniqueProfileName(
    ProviderPresets.find(presetId)?.label ?: "Provider",
    existingNames
)
