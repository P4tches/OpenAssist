package dev.openassist.ui

import android.os.Looper
import dev.openassist.OpenAssistApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ChatViewModelTest {
    private val app: OpenAssistApp
        get() = RuntimeEnvironment.getApplication() as OpenAssistApp

    @After
    fun clearConversations() = runBlocking {
        app.repo.clearConversations()
    }

    @Test
    fun `send rejects blank text and reports a missing profile`() {
        val model = ChatViewModel(app)
        try {
            model.send("   ", null)
            assertNull(model.error)
            assertFalse(model.streaming)

            model.send("hello", null)
            assertEquals("Add a provider profile in the OpenAssist app first.", model.error)
            assertFalse(model.streaming)
        } finally {
            model.stop()
        }
    }

    @Test
    fun `loadThread renders stored messages and newChat clears state`() {
        val thread = runBlocking {
            val created = app.repo.conversations.createThread("profile-1")
            app.repo.conversations.addMessage(created.id, "user", "What time is it?")
            app.repo.conversations.addMessage(created.id, "assistant", "It is noon.")
            created
        }
        val model = ChatViewModel(app)
        try {
            model.loadThread(thread.id)
            awaitUntil { model.threadId == thread.id && model.messages.size == 2 }
            assertEquals("user", model.messages[0].role)
            assertEquals("What time is it?", model.messages[0].content)
            assertEquals("assistant", model.messages[1].role)
            assertEquals("It is noon.", model.messages[1].content)
            assertEquals("It is noon.", model.lastAssistantText)

            model.newChat()
            assertNull(model.threadId)
            assertNull(model.threadActivityAtMs)
            assertTrue(model.messages.isEmpty())
            assertEquals("", model.lastAssistantText)
            assertNull(model.error)
        } finally {
            model.stop()
        }
    }

    @Test
    fun `wakeWordActivated resumes the most recent thread and increments activation count`() {
        val thread = runBlocking {
            val created = app.repo.conversations.createThread("profile-1")
            app.repo.conversations.addMessage(created.id, "user", "Hello")
            app.repo.conversations.addMessage(created.id, "assistant", "Hi there")
            created
        }
        val model = ChatViewModel(app)
        try {
            model.wakeWordActivated()
            awaitUntil { model.voiceActivationCount == 1 && model.threadId == thread.id }
            assertEquals(2, model.messages.size)
            assertEquals("Hello", model.messages[0].content)
            assertEquals("Hi there", model.messages[1].content)
            assertEquals("Hi there", model.lastAssistantText)
        } finally {
            model.stop()
        }
    }

    @Test
    fun `clearNoFollowUpExpected resets follow-up state`() {
        val model = ChatViewModel(app)
        try {
            model.clearNoFollowUpExpected()
            assertFalse(model.noFollowUpExpected)
        } finally {
            model.stop()
        }
    }

    private fun awaitUntil(timeoutMs: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("condition was not met within ${timeoutMs}ms", condition())
    }
}
