package dev.openassist.ui

import dev.openassist.core.model.ProviderConfig

internal fun activeProfilesFirst(
    profiles: List<ProviderConfig>,
    activeId: String?
): List<ProviderConfig> {
    if (activeId == null) return profiles
    return profiles.sortedBy { if (it.id == activeId) 0 else 1 }
}
