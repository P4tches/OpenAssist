package dev.openassist

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.openassist.core.data.SettingsRepository
import dev.openassist.wake.WakeWordRuntime
import dev.openassist.ui.OnboardingScreen

class OnboardingActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        WakeWordRuntime.foregroundPageBlocked = true
    }

    override fun onPause() {
        WakeWordRuntime.foregroundPageBlocked = false
        super.onPause()
    }

    companion object {
        const val EXTRA_FROM_SETTINGS = "from_settings"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val fromSettings = intent?.getBooleanExtra(EXTRA_FROM_SETTINGS, false) == true
        val repo = (application as OpenAssistApp).repo
        setContent {
            val themeMode by repo.settings.themeMode.collectAsStateWithLifecycle(
                initialValue = SettingsRepository.THEME_MODE_AUTO
            )
            val dynamicColor by repo.settings.dynamicColorEnabled.collectAsStateWithLifecycle(
                initialValue = true
            )
            OpenAssistTheme(themeMode, dynamicColor) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(openAssistBackgroundGradient())
                ) {
                    OnboardingScreen(
                        onFinish = {
                            if (fromSettings) {
                                finish()
                            } else {
                                startActivity(Intent(this@OnboardingActivity, AssistActivity::class.java))
                                finish()
                            }
                        }
                    )
                }
            }
        }
    }
}
