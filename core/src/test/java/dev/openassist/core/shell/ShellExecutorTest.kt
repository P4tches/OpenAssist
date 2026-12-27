package dev.openassist.core.shell

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellExecutorTest {
    @Test
    fun `uses a separate working directory per conversation and isolates relative files`() = runBlocking {
        val root = Files.createTempDirectory("openassist-shell-test").toFile()
        try {
            val executor = ShellExecutor(File(root, "workspaces"))
            val convA = executor.run("pwd; touch only_a.txt; echo \$OPENASSIST_WORKSPACE", "conv-a")
            assertEquals(0, convA.exitCode)
            assertTrue(convA.stdout.contains("conv-a"))
            assertTrue(File(executor.workspaceFor("conv-a"), "only_a.txt").exists())

            val convB = executor.run("ls -a", "conv-b")
            assertEquals(0, convB.exitCode)
            assertFalse(convB.stdout.contains("only_a.txt"))
            assertFalse(File(executor.workspaceFor("conv-b"), "only_a.txt").exists())

            val convA2 = executor.run("cat only_a.txt && echo ok 2>/dev/null || true", "conv-a")
            assertTrue(convA2.stdout.contains("ok"))

            val workspaceA = executor.workspaceFor("conv-a")
            executor.deleteWorkspace("conv-a")
            assertFalse(workspaceA.exists())

            executor.run("touch x.txt", "conv-c")
            assertTrue(File(executor.workspaceFor("conv-c"), "x.txt").exists())
            executor.deleteAllWorkspaces()
            assertFalse(File(executor.workspaceFor("conv-c"), "x.txt").exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
