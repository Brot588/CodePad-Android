package com.codepad.ide.fs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 文件系统层的边界行为。这些断言对应曾经出现过的真实缺陷：
 * 符号链接被跟随删除、同前缀目录误判、名称里的 ".." 越界、读取失败被当正文。
 */
class WorkspaceTest {

    private fun tempRoot(): File =
        File(System.getProperty("java.io.tmpdir"), "cpad-ws-" + System.nanoTime()).apply { mkdirs() }

    @Test
    fun validName_acceptsNormalNames() {
        assertTrue(Workspace.validName("main.c"))
        assertTrue(Workspace.validName("My Dir"))
        assertTrue(Workspace.validName("v1..2.txt"))
    }

    @Test
    fun validName_rejectsTraversalAndSeparators() {
        assertFalse(Workspace.validName(""))
        assertFalse(Workspace.validName("   "))
        assertFalse(Workspace.validName("."))
        assertFalse(Workspace.validName(".."))
        assertFalse(Workspace.validName("../evil"))
        assertFalse(Workspace.validName("a/b"))
        assertFalse(Workspace.validName("a\\b"))
    }

    @Test
    fun isUnder_doesNotConfuseSiblingWithSamePrefix() {
        val base = tempRoot()
        val root = File(base, "proj").apply { mkdirs() }
        val sibling = File(base, "projA").apply { mkdirs() }
        File(sibling, "keep.txt").writeText("keep")
        try {
            assertTrue(Workspace.isUnder(File(root, "sub/x.txt"), root))
            assertTrue(Workspace.isUnder(root, root))
            assertFalse(Workspace.isUnder(File(sibling, "keep.txt"), root))
            assertFalse(Workspace.relativePath(root, File(sibling, "keep.txt")) == "A/keep.txt")
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun createFile_rejectsTraversalName() {
        val base = tempRoot()
        val root = File(base, "proj").apply { mkdirs() }
        try {
            assertTrue(Workspace.createFile(root, "ok.txt").isFile)
            var threw = false
            try {
                Workspace.createFile(root, "../escape.txt")
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("越界名称必须被拒绝", threw)
            assertFalse(File(base, "escape.txt").exists())
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun rename_rejectsTraversalName() {
        val base = tempRoot()
        val root = File(base, "proj").apply { mkdirs() }
        val f = File(root, "a.txt").apply { writeText("a") }
        try {
            assertNull(Workspace.rename(f, "../moved.txt"))
            assertTrue(f.exists())
            assertEquals("b.txt", Workspace.rename(f, "b.txt")?.name)
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun deleteRecursively_removesTreeButKeepsSiblings() {
        val base = tempRoot()
        val root = File(base, "proj").apply { mkdirs() }
        val sibling = File(base, "projA").apply { mkdirs() }
        File(root, "sub").mkdirs()
        File(root, "sub/y.txt").writeText("y")
        File(sibling, "keep.txt").writeText("keep")
        try {
            Workspace.deleteRecursively(root)
            assertFalse(root.exists())
            assertTrue("删除工程不能波及同前缀的兄弟目录", File(sibling, "keep.txt").exists())
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun readTextChecked_okForNormalSource() {
        val base = tempRoot()
        val f = File(base, "main.c")
        f.writeText("int main(void) { return 0; }\n")
        try {
            val r = Workspace.readTextChecked(f, 8L * 1024 * 1024)
            assertTrue(r is Workspace.TextRead.Ok)
            assertTrue((r as Workspace.TextRead.Ok).text.contains("int main"))
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun readTextChecked_rejectsTooLarge() {
        val base = tempRoot()
        val f = File(base, "big.log")
        f.writeText("x".repeat(2048))
        try {
            val r = Workspace.readTextChecked(f, 1024)
            assertTrue(r is Workspace.TextRead.Rejected)
            assertEquals("too-large", (r as Workspace.TextRead.Rejected).reason)
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun hasIgnoreRule_recognizesDirectoryPatterns() {
        assertTrue(Workspace.hasIgnoreRule(listOf("/build"), "build"))
        assertTrue(Workspace.hasIgnoreRule(listOf("build/"), "build"))
        assertTrue(Workspace.hasIgnoreRule(listOf("  build  "), "build"))
        assertTrue(Workspace.hasIgnoreRule(listOf("**/target"), "target"))
        assertTrue(Workspace.hasIgnoreRule(listOf("build/**"), "build"))
        assertFalse(Workspace.hasIgnoreRule(listOf("# /build"), "build"))
        assertFalse(Workspace.hasIgnoreRule(listOf("!build"), "build"))
        assertFalse(Workspace.hasIgnoreRule(listOf("/build2"), "build"))
        assertFalse(Workspace.hasIgnoreRule(emptyList(), "build"))
    }

    @Test
    fun ensureIgnored_appendsOnceAndPreservesExistingRules() {
        val base = tempRoot()
        try {
            val proj = File(base, "proj").apply { mkdirs() }
            Workspace.ensureIgnored(proj, "build")
            val gi = File(proj, ".gitignore")
            assertEquals("/build\n", gi.readText())
            Workspace.ensureIgnored(proj, "build")
            assertEquals("/build\n", gi.readText())

            val proj2 = File(base, "proj2").apply { mkdirs() }
            File(proj2, ".gitignore").writeText("*.o")
            Workspace.ensureIgnored(proj2, "target")
            assertEquals("*.o\n/target\n", File(proj2, ".gitignore").readText())

            val proj3 = File(base, "proj3").apply { mkdirs() }
            File(proj3, ".gitignore").writeText("/build\n")
            Workspace.ensureIgnored(proj3, "build")
            assertEquals("/build\n", File(proj3, ".gitignore").readText())
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun readTextChecked_rejectsBinary() {
        val base = tempRoot()
        val f = File(base, "lib.so")
        val bytes = ByteArray(64) { 0x7f }
        bytes[10] = 0
        f.writeBytes(bytes)
        try {
            val r = Workspace.readTextChecked(f, 8L * 1024 * 1024)
            assertTrue(r is Workspace.TextRead.Rejected)
            assertEquals("binary", (r as Workspace.TextRead.Rejected).reason)
        } finally {
            base.deleteRecursively()
        }
    }
}
