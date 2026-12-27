package dev.openassist

import dev.openassist.core.data.SettingsRepository

internal enum class LaunchDestination {
    ASSISTANT,
    ONBOARDING
}

/** Returns null while the persisted onboarding flag is still loading. */
internal fun launchDestination(onboardingCompleted: Boolean?): LaunchDestination? =
    when (onboardingCompleted) {
        null -> null
        true -> LaunchDestination.ASSISTANT
        false -> LaunchDestination.ONBOARDING
    }

internal fun resolveDarkTheme(mode: String, systemInDarkTheme: Boolean): Boolean =
    when (SettingsRepository.normalizeThemeMode(mode)) {
        SettingsRepository.THEME_MODE_LIGHT -> false
        SettingsRepository.THEME_MODE_DARK -> true
        else -> systemInDarkTheme
    }
