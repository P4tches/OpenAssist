package dev.openassist.ui

internal fun filterModelNames(models: List<String>, query: String): List<String> {
    val needle = query.trim()
    if (needle.isEmpty()) return models
    return models.filter { it.contains(needle, ignoreCase = true) }
}
