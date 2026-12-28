package dev.openassist.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.openassist.OpenAssistApp
import dev.openassist.core.engine.sanitizeChatHistory
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.provider.ProviderException
import dev.openassist.core.voice.NoFollowUpStreamFilter
import dev.openassist.core.voice.SentenceSplitter
import dev.openassist.voice.AckChime
import dev.openassist.voice.TtsSpeaker
import dev.openassist.core.wake.WakeSessionPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UiMessage(
    val id: Long,
    val role: String,
    val content: String
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    val repo = (app as OpenAssistApp).repo
    val messages = mutableStateListOf<UiMessage>()
    var threadId by mutableStateOf<String?>(null)
    var threadActivityAtMs by mutableStateOf<Long?>(null)
        private set
    var streaming by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var voiceRepliesEnabled by mutableStateOf(true)
        private set
    var allowShell by mutableStateOf(false)
        private set
    var voiceActivationCount by mutableStateOf(0)
        private set
    var replyCount by mutableStateOf(0)
        private set
    var toolCallCount by mutableStateOf(0)
        private set
    var ttsSpeaking by mutableStateOf(false)
        private set
    var lastAssistantText by mutableStateOf("")
        private set
    var noFollowUpExpected by mutableStateOf(false)
        private set
    private val tts = TtsSpeaker(app)
    private val ackChime = AckChime(app)
    private var job: Job? = null
    private var requestGeneration = 0L

    init {
        tts.onSpeakingChanged = { speaking ->
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                ttsSpeaking = speaking
            }
        }
        viewModelScope.launch {
            repo.settings.voiceReplies.collect { voiceRepliesEnabled = it }
        }
        viewModelScope.launch {
            repo.settings.allowShell.collect { allowShell = it }
        }
        viewModelScope.launch {
            repo.settings.ttsEngine.collect { tts.selectEngine(it) }
        }
        viewModelScope.launch {
            repo.settings.ttsVoiceName.collect { tts.selectSystemVoice(it) }
        }
        viewModelScope.launch {
            repo.settings.onDeviceVoiceName.collect { tts.selectOnDeviceVoice(it) }
        }
        viewModelScope.launch {
            repo.settings.chimeSound.collect { ackChime.selectSound(it) }
        }
        viewModelScope.launch {
            repo.settings.audioOutputDevice.collect {
                tts.selectOutputDevice(it)
                ackChime.selectOutputDevice(it)
            }
        }
    }

    fun toggleVoice() {
        val next = !voiceRepliesEnabled
        if (!next) stopTts()
        viewModelScope.launch { repo.settings.setVoiceReplies(next) }
    }

    fun loadThread(id: String) {
        stop()
        noFollowUpExpected = false
        viewModelScope.launch {
            val thread = repo.conversations.thread(id)
            val loaded = repo.conversations.messages(id).first()
            threadId = id
            threadActivityAtMs = thread?.updatedAt
            error = null
            messages.clear()
            loaded.forEach { messages.add(UiMessage(it.id, it.role, it.content)) }
            lastAssistantText = loaded.lastOrNull { it.role == "assistant" }?.content.orEmpty()
        }
    }

    fun newChat() {
        stop()
        noFollowUpExpected = false
        threadId = null
        threadActivityAtMs = null
        messages.clear()
        error = null
        lastAssistantText = ""
    }

    /** Home Display: restore the most recent conversation so the last reply stays on screen. */
    fun loadMostRecentThread() {
        stop()
        noFollowUpExpected = false
        viewModelScope.launch {
            val recent = repo.conversations.mostRecentThread() ?: return@launch
            threadId = recent.id
            threadActivityAtMs = recent.updatedAt
            error = null
            val loaded = repo.conversations.messages(recent.id).first()
            messages.clear()
            loaded.forEach { messages.add(UiMessage(it.id, it.role, it.content)) }
            lastAssistantText = loaded.lastOrNull { it.role == "assistant" }?.content.orEmpty()
        }
    }

    fun clearNoFollowUpExpected() {
        noFollowUpExpected = false
    }

    /** Synchronous echo reference combining active/recent TTS and the last assistant reply. */
    fun echoReferenceText(): String =
        listOf(tts.echoReferenceText(), lastAssistantText)
            .filter { it.isNotBlank() }
            .joinToString(" ")

    /** Wake word: continue the last thread if it was active within the configured window. */
    fun wakeWordActivated() {
        viewModelScope.launch {
            val recent = repo.conversations.mostRecentThread()
            val windowSeconds = repo.settings.wakeContinueWindowSeconds.first()
            if (recent != null && WakeSessionPolicy.shouldContinueConversation(
                    recent.updatedAt,
                    windowMs = windowSeconds * 1000L
                )
            ) {
                loadThread(recent.id)
            } else {
                newChat()
            }
            voiceActivationCount++
        }
    }

    fun stopTts() {
        tts.stop()
        ackChime.stop()
        ttsSpeaking = false
    }

    fun stop() {
        job?.cancel()
        job = null
        stopTts()
        streaming = false
        toolCallCount = 0
    }

    fun send(text: String, profile: ProviderConfig?) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || streaming) return
        if (profile == null) {
            error = "Add a provider profile in the OpenAssist app first."
            return
        }
        error = null
        noFollowUpExpected = false
        tts.resetEchoReference()
        lastAssistantText = ""
        toolCallCount = 0
        val generation = ++requestGeneration
        job = viewModelScope.launch {
            streaming = true
            var userMessageId: Long? = null
            var assistantId: Long? = null
            var activeThreadId: String? = null
            var wasCanceled = false
            val followUpFilter = NoFollowUpStreamFilter()
            val sb = StringBuilder()
            fun displayText(): String = sb.toString()
            var chimePlayed = false
            val splitter = if (voiceRepliesEnabled) SentenceSplitter() else null
            try {
                var currentThreadId = threadId
                if (currentThreadId == null) {
                    val created = repo.conversations.createThread(profile.id)
                    currentThreadId = created.id
                    threadId = created.id
                }
                activeThreadId = currentThreadId
                repo.conversations.renameThreadIfNeeded(currentThreadId, trimmed)
                val userEntity = repo.conversations.addMessage(currentThreadId, "user", trimmed)
                userMessageId = userEntity.id
                threadActivityAtMs = System.currentTimeMillis()
                messages.add(UiMessage(userEntity.id, "user", trimmed))
                val assistantEntity = repo.conversations.addMessage(currentThreadId, "assistant", "")
                assistantId = assistantEntity.id
                messages.add(UiMessage(assistantEntity.id, "assistant", ""))
                val history = sanitizeChatHistory(
                    repo.conversations.loadChatMessages(currentThreadId)
                )
                fun updateBubble() {
                    val index = messages.indexOfFirst { it.id == assistantEntity.id }
                    if (index >= 0) {
                        messages[index] = messages[index].copy(content = displayText())
                    }
                }
                val appendDisplay: suspend (String, Boolean) -> Unit = { delta, speak ->
                    sb.append(delta)
                    updateBubble()
                    if (speak) {
                        splitter?.append(delta)?.forEach { sentence -> tts.speak(sentence) }
                    }
                }
                repo.runChat(
                    config = profile,
                    messages = history,
                    allowShell = allowShell,
                    conversationId = currentThreadId,
                    onText = { delta ->
                        val filtered = followUpFilter.append(delta)
                        if (filtered.isNotEmpty()) appendDisplay(filtered, true)
                    },
                    onToolCall = { count ->
                        toolCallCount = count
                        updateBubble()
                    },
                    onChimeAcknowledgement = {
                        chimePlayed = true
                        ackChime.play()
                    }
                )
                val tail = followUpFilter.finish()
                if (tail.isNotEmpty()) appendDisplay(tail, true)
                splitter?.flush()?.forEach { sentence -> tts.speak(sentence) }
            } catch (e: CancellationException) {
                wasCanceled = true
                throw e
            } catch (e: ProviderException) {
                if (generation == requestGeneration) error = e.userMessage()
            } catch (e: Exception) {
                if (generation == requestGeneration) error = e.message ?: "Request failed"
            } finally {
                withContext(NonCancellable) {
                    val id = assistantId
                    val tid = activeThreadId
                    val finalContent = displayText()
                    if (id != null) {
                        if (finalContent.isEmpty()) {
                            repo.conversations.deleteMessage(id)
                            messages.removeAll { it.id == id }
                            val uid = userMessageId
                            if (uid != null) {
                                repo.conversations.deleteMessage(uid)
                                messages.removeAll { it.id == uid }
                            }
                        } else {
                            repo.conversations.updateMessage(id, finalContent)
                            if (tid != null) repo.conversations.touchThread(tid)
                        }
                    }
                    if (generation == requestGeneration) {
                        if (finalContent.isEmpty() && error == null && !wasCanceled && !chimePlayed) {
                            error = "Provider returned an empty response"
                        }
                        if (threadId == tid) {
                            lastAssistantText = finalContent
                            threadActivityAtMs = System.currentTimeMillis()
                        }
                        noFollowUpExpected = followUpFilter.noFollowUpExpected
                        streaming = false
                        toolCallCount = 0
                        replyCount++
                    }
                }
            }
        }
    }

    override fun onCleared() {
        stop()
        tts.shutdown()
        ackChime.shutdown()
        super.onCleared()
    }
}
