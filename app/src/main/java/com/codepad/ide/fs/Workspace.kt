package com.codepad.ide.fs

import java.io.File

data class FileNode(
    val file: File,
    val name: String,
    val isDir: Boolean,
    val depth: Int,
    val hasChildren: Boolean,
)

object Workspace {

    /** 树里不显示的内部文件 */
    private fun hidden(f: File): Boolean =
        f.name.startsWith(".") || f.name == ".codepad.json"

    /**
     * .gitignore 的某一行是否已经忽略 [name] 这个目录。
     * 只认目录级写法（`build`、`build/`、`/build` 等）；注释、否定规则（`!build`）与其他名字不算。
     */
    fun hasIgnoreRule(lines: List<String>, name: String): Boolean = lines.any { raw ->
        val s = raw.trim()
        if (s.isEmpty() || s.startsWith("#") || s.startsWith("!")) return@any false
        var p = s.trimEnd('/')
        while (p.startsWith("/")) p = p.drop(1)
        while (p.startsWith("./")) p = p.drop(2)
        p == name || p == "**/$name" || p == "$name/**" || p == "**/$name/**"
    }

    /** 确保工程内的 [name] 目录被 .gitignore 忽略；文件不存在就创建，已有规则则不动 */
    fun ensureIgnored(projectDir: File, name: String) {
        try {
            val f = File(projectDir, ".gitignore")
            val text = if (f.isFile) f.readText() else ""
            if (hasIgnoreRule(text.lines(), name)) return
            val prefix = if (text.isEmpty() || text.endsWith("\n")) "" else "\n"
            f.writeText(text + prefix + "/$name\n")
        } catch (_: Throwable) {
        }
    }

    /**
     * 目录项名是否可用：只允许单个层级，不含路径分隔符与 NUL，
     * 也不允许 "." / ".."。名称里出现 ".." 但不是整个名字（如 `a..b.txt`）仍算合法。
     */
    fun validName(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty() || n == "." || n == "..") return false
        if (n.length > 255) return false
        return n.none { it == '/' || it == '\\' || it == '\u0000' }
    }

    /** 规范化绝对路径：解析 "." / ".." 与符号链接，并统一用 "/" 分隔；失败时退回 absolutePath */
    private fun norm(f: File): String = try {
        f.canonicalPath.replace('\\', '/')
    } catch (_: Throwable) {
        f.absolutePath.replace('\\', '/')
    }

    /** 是否符号链接（不跟随） */
    private fun isSymlink(f: File): Boolean = try {
        java.nio.file.Files.isSymbolicLink(f.toPath())
    } catch (_: Throwable) {
        false
    }

    fun children(dir: File): List<File> {
        val all = dir.listFiles() ?: return emptyList()
        return all.filter { !hidden(it) }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
    }

    /**
     * 把目录树拍平成可见列表：文件夹默认折叠，展开的目录（absolutePath 在 expanded 里）才递归。
     */
    fun visibleTree(root: File, expanded: Set<String>): List<FileNode> {
        val out = ArrayList<FileNode>()
        fun walk(dir: File, depth: Int) {
            children(dir).forEach { f ->
                val kids = if (f.isDirectory) children(f) else emptyList()
                out.add(FileNode(f, f.name, f.isDirectory, depth, kids.isNotEmpty()))
                if (f.isDirectory && expanded.contains(f.absolutePath)) {
                    walk(f, depth + 1)
                }
            }
        }
        walk(root, 0)
        return out
    }

    fun readText(file: File): String = try {
        file.readText()
    } catch (t: Throwable) {
        "// 无法读取: ${t.message}"
    }

    /**
     * 给"编辑并回写"场景用的读取：必须能区分"可安全编辑"和"只能只读"。
     * 超过 [maxBytes]、含 NUL（二进制）、读失败都返回 Rejected——否则会出现
     * 把错误提示当正文写回磁盘、或把上百 MB 文件读进内存的后果。
     */
    sealed class TextRead {
        data class Ok(val text: String) : TextRead()
        data class Rejected(val reason: String, val size: Long = 0L) : TextRead()
    }

    fun readTextChecked(file: File, maxBytes: Long): TextRead {
        val size = try {
            file.length()
        } catch (_: Throwable) {
            0L
        }
        if (size > maxBytes) return TextRead.Rejected("too-large", size)
        val bytes = try {
            file.readBytes()
        } catch (_: Throwable) {
            return TextRead.Rejected("unreadable", size)
        }
        if (bytes.isEmpty()) return TextRead.Ok("")
        val probe = minOf(bytes.size, 8000)
        for (i in 0 until probe) {
            if (bytes[i] == 0.toByte()) return TextRead.Rejected("binary", size)
        }
        return try {
            TextRead.Ok(String(bytes, Charsets.UTF_8))
        } catch (_: Throwable) {
            TextRead.Rejected("unreadable", size)
        }
    }

    fun writeText(file: File, text: String) {
        file.parentFile?.mkdirs()
        file.writeText(text)
    }

    fun uniqueChild(parent: File, name: String): File {
        var f = File(parent, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (f.exists()) {
            f = File(parent, "$base ($i)$ext")
            i++
        }
        return f
    }

    fun createFile(parent: File, name: String): File {
        val clean = name.trim()
        require(validName(clean)) { "invalid name" }
        val f = uniqueChild(parent, clean)
        f.parentFile?.mkdirs()
        f.createNewFile()
        return f
    }

    fun createDir(parent: File, name: String): File {
        val clean = name.trim()
        require(validName(clean)) { "invalid name" }
        val f = uniqueChild(parent, clean)
        f.mkdirs()
        return f
    }

    fun rename(file: File, newName: String): File? {
        val clean = newName.trim()
        if (!validName(clean)) return null
        if (clean == file.name) return null
        val parent = file.parentFile ?: return null
        val target = File(parent, clean)
        if (target.exists()) return null
        return if (file.renameTo(target)) target else null
    }

    /**
     * 递归删除。遇到符号链接只删链接本身，绝不跟进目标目录——
     * 工程里 `ln -s` 进来的目录被连带删除是不可逆的数据事故。
     */
    fun deleteRecursively(file: File) {
        if (isSymlink(file)) {
            file.delete()
            return
        }
        if (file.isDirectory) file.listFiles()?.forEach { deleteRecursively(it) }
        file.delete()
    }

    fun relativePath(root: File, file: File): String {
        val r = norm(root)
        val p = norm(file)
        val base = if (r.endsWith("/")) r else "$r/"
        return if (p.startsWith(base)) p.removePrefix(base) else if (p == r) "" else p
    }

    /** 文件是否在某个目录下面（用于删除后清理标签）。按规范路径 + 分隔符边界判断，避免 /a/b 误判 /a/bc */
    fun isUnder(file: File, dir: File): Boolean {
        val p = norm(file)
        val r = norm(dir)
        if (p == r) return true
        val base = if (r.endsWith("/")) r else "$r/"
        return p.startsWith(base)
    }
}
