package com.codepad.ide.run

import com.codepad.ide.App
import com.codepad.ide.fs.Projects
import com.codepad.ide.fs.Workspace
import java.io.File

/**
 * 构建产物位置：跟着工程走，和正常 IDE 一样放在工程目录里，
 * 而不是应用私有的 files/build（那样用户在资源管理器里看不到，导出也带不走）。
 *
 * 约定：
 * - C / C++ / CMake 产物 → `<工程>/build/`
 * - Rust 产物 → `<工程>/target/`（cargo 默认，单文件 rustc 也统一到这里）
 *
 * 两者都会自动写进工程的 .gitignore，也不会被搜索、clangd 编译数据库与默认导出打包进去。
 * 源码不在任何工程内时（异常兜底）退回旧的私有目录 files/build。
 */
object Products {

    const val BUILD = "build"
    const val TARGET = "target"

    /** 当前文件所属工程的产物目录，调用后目录已存在 */
    fun dirOf(source: File, rust: Boolean = false): File {
        val projectRoot = Projects.projectDirOf(source)
        if (projectRoot == null) {
            return File(App.ctx.filesDir, BUILD).apply { mkdirs() }
        }
        val name = if (rust) TARGET else BUILD
        val dir = File(projectRoot, name)
        dir.mkdirs()
        Workspace.ensureIgnored(projectRoot, name)
        return dir
    }

    /** CMake 工程的构建目录：始终放在工程根下的 build/，与模板 .gitignore 的 `/build` 一致 */
    fun cmakeDir(cmakeRoot: File): File {
        val projectRoot = Projects.projectDirOf(cmakeRoot) ?: cmakeRoot
        val dir = File(projectRoot, BUILD)
        dir.mkdirs()
        Workspace.ensureIgnored(projectRoot, BUILD)
        return dir
    }

    /** 工程内可重建的产物目录（清理构建产物时删这两个） */
    fun productDirs(projectRoot: File): List<File> =
        listOf(File(projectRoot, BUILD), File(projectRoot, TARGET))

    /** 删掉工程里的 build/ 与 target/；有删除动作返回 true */
    fun clean(projectRoot: File): Boolean {
        var removed = false
        productDirs(projectRoot).forEach { d ->
            if (d.exists()) {
                Workspace.deleteRecursively(d)
                removed = true
            }
        }
        return removed
    }

    /**
     * 路径里是否存在构建产物目录层级（用于导出跳过、clangd 过滤）。
     * 对文件只检查它所在的目录层级，避免把 `build-notes.md` 这类文件名误判成目录。
     */
    fun isProductPath(relativePath: String, isDirectory: Boolean = false): Boolean {
        val segs = relativePath.split('/').filter { it.isNotEmpty() }
        val dirs = if (isDirectory) segs else segs.dropLast(1)
        return dirs.any { it == BUILD || it == TARGET || it.startsWith("build-") }
    }
}
