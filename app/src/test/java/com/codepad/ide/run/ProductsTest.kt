package com.codepad.ide.run

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 产物路径判定：导出/编译数据库要跳过 build 与 target，但不能误伤同名开头的文件名 */
class ProductsTest {

    @Test
    fun isProductPath_detectsBuildAndTargetDirectories() {
        assertTrue(Products.isProductPath("build/main.c.bin"))
        assertTrue(Products.isProductPath("src/build/foo.o"))
        assertTrue(Products.isProductPath("target/debug/app"))
        assertTrue(Products.isProductPath("build", isDirectory = true))
        assertTrue(Products.isProductPath("target", isDirectory = true))
        assertFalse(Products.isProductPath("target"))
        assertFalse(Products.isProductPath("build-notes.md"))
        assertFalse(Products.isProductPath("src/builder/x.c"))
        assertFalse(Products.isProductPath("main.c"))
    }
}
