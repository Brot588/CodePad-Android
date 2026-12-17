package com.codepad.ide.fs

import com.codepad.ide.run.Products
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/** 导出与清理：产物在工程内后，默认打包必须跳过 build/ 与 target/，清理只删产物不动源码 */
class ZipExportTest {

    private fun tempRoot(): File =
        File(System.getProperty("java.io.tmpdir"), "cpad-zip-" + System.nanoTime()).apply { mkdirs() }

    private fun sampleProject(base: File): File {
        val root = File(base, "proj").apply { mkdirs() }
        File(root, "main.c").writeText("int main(void){return 0;}\n")
        File(root, ".gitignore").writeText("/build\n/target\n")
        File(root, "build").mkdirs()
        File(root, "build/main.c.bin").writeBytes(byteArrayOf(0x7f, 'E'.code.toByte(), 0, 1))
        File(root, "build/CMakeFiles").mkdirs()
        File(root, "build/CMakeFiles/a.o").writeBytes(byteArrayOf(1, 2, 3))
        File(root, "target").mkdirs()
        File(root, "target/app").writeBytes(byteArrayOf(4, 5))
        return root
    }

    private fun entries(zip: File): Set<String> =
        ZipFile(zip).use { z -> z.entries().toList().map { it.name }.toSet() }

    @Test
    fun defaultExport_skipsBuildAndTarget() {
        val base = tempRoot()
        val root = sampleProject(base)
        val zip = File(base, "out.zip")
        try {
            ZipExport.zipDir(root, zip)
            val names = entries(zip)
            assertTrue(names.contains("main.c"))
            assertTrue(names.contains(".gitignore"))
            assertFalse(names.any { it.startsWith("build/") || it.startsWith("target/") })
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun exportWithProducts_includesBuildAndTarget() {
        val base = tempRoot()
        val root = sampleProject(base)
        val zip = File(base, "out-all.zip")
        try {
            ZipExport.zipDir(root, zip, includeProducts = true)
            val names = entries(zip)
            assertTrue(names.contains("main.c"))
            assertTrue(names.contains("build/main.c.bin"))
            assertTrue(names.contains("build/CMakeFiles/a.o"))
            assertTrue(names.contains("target/app"))
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun clean_removesProductsButKeepsSourceAndGitignore() {
        val base = tempRoot()
        val root = sampleProject(base)
        try {
            assertTrue(Products.clean(root))
            assertFalse(File(root, "build").exists())
            assertFalse(File(root, "target").exists())
            assertTrue(File(root, "main.c").isFile)
            assertEquals("/build\n/target\n", File(root, ".gitignore").readText())
            assertFalse("没有产物时不应报告删除", Products.clean(root))
        } finally {
            base.deleteRecursively()
        }
    }
}
