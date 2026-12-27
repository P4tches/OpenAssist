package dev.openassist

import android.app.Application
import dev.openassist.core.data.OpenAssistRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class OpenAssistApp : Application() {
    val repo: OpenAssistRepository by lazy { OpenAssistRepository(this) }
    val mcpAuth: McpAuthManager by lazy { McpAuthManager(this, repo) }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            repo.settings.migrateLegacyHeaders()
            repo.settings.migrateLegacyMaxTokens()
            repo.settings.migrateTtsDefaults()
        }
    }
}
