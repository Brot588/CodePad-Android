package com.codepad.ide.fs

import com.codepad.ide.run.Products
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 工程导出打包。
 * 默认跳过可重建的构建产物目录（build/、target/），避免一个 zip 被中间文件撑到几百 MB；
 * 用户明确选择“含构建产物”时才原样打包。
 */
object ZipExport {

    fun zipDir(dir: File, out: File, includeProducts: Boolean = false) {
        ZipOutputStream(out.outputStream().buffered()).use { zos ->
            val root = dir.toPath()
            dir.walkTopDown().forEach { f ->
                val rel = root.relativize(f.toPath()).toString().replace('\\', '/')
                if (rel.isEmpty()) return@forEach
                if (!includeProducts && Products.isProductPath(rel, f.isDirectory)) return@forEach
                if (f.isDirectory) {
                    zos.putNextEntry(ZipEntry("$rel/"))
                    zos.closeEntry()
                } else {
                    zos.putNextEntry(ZipEntry(rel))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }
    }
}
