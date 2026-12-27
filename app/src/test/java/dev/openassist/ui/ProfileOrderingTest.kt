package dev.openassist.ui

import dev.openassist.core.model.ProviderConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileOrderingTest {
    private val a = ProviderConfig(id = "a", name = "A")
    private val b = ProviderConfig(id = "b", name = "B")
    private val c = ProviderConfig(id = "c", name = "C")

    @Test
    fun `active profile moves to the top while preserving others`() {
        assertEquals(
            listOf(b, a, c).map { it.id },
            activeProfilesFirst(listOf(a, b, c), "b").map { it.id }
        )
    }

    @Test
    fun `unknown or missing active id leaves order unchanged`() {
        assertEquals(
            listOf(a, b, c).map { it.id },
            activeProfilesFirst(listOf(a, b, c), "missing").map { it.id }
        )
        assertEquals(
            listOf(a, b, c).map { it.id },
            activeProfilesFirst(listOf(a, b, c), null).map { it.id }
        )
    }
}
