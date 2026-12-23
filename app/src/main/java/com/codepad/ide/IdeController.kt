package com.codepad.ide

import android.annotation.SuppressLint
import android.net.Uri
import android.util.Base64
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.codepad.ide.editor.EditorBridge
import com.codepad.ide.ext.LangSpec
import com.codepad.ide.ext.Languages
import com.codepad.ide.fs.FileNode
import com.codepad.ide.fs.Project
import com.codepad.ide.fs.Projects
import com.codepad.ide.fs.Workspace
import com.codepad.ide.run.Products
import com.codepad.ide.run.CDebugger
import com.codepad.ide.run.PkgSource
import com.codepad.ide.run.CToolchain
import com.codepad.ide.run.DebugBridge
import com.codepad.ide.run.QuickJs
import com.codepad.ide.run.Runner
import com.codepad.ide.term.TerminalSession
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

const val TERMINAL_TAB = "terminal"
const val GIT_TAB = "git"
const val DEBUG_TAB = "debug"

/** zip 导入的护栏：条目数与解压后总量上限，避免压缩炸弹打满存储 */
private const val MAX_ZIP_ENTRIES = 5000
private const val MAX_UNZIPPED_BYTES = 512L * 1024 * 1024

/** 进编辑器的文件体积上限：再大就只读打开，避免 OOM/ANR 和被误写回 */
private const val MAX_EDIT_BYTES = 8L * 1024 * 1024

/** 自动保存间隔（秒）：设置里按 5 秒步进 */
private const val AUTO_SAVE_STEP = 5
private const val AUTO_SAVE_MIN = 5
private const val AUTO_SAVE_MAX = 300

@SuppressLint("SetJavaScriptEnabled")
class IdeController(private val activity: MainActivity) {

    // ---------------------------------------------------------------- 工程
    var project by mutableStateOf<Project?>(null)
        private set
    var projects by mutableStateOf<List<Project>>(emptyList())
        private set
    var expanded by mutableStateOf<Set<String>>(emptySet())
        private set

    // ---------------------------------------------------------------- 文件
    var files by mutableStateOf<List<FileNode>>(emptyList())
        private set
    var tabs by mutableStateOf<List<File>>(emptyList())
        private set
    var active by mutableStateOf<File?>(null)
        private set
    var activeLang by mutableStateOf<LangSpec?>(null)
        private set
    var dirty by mutableStateOf(false)
        private set

    /** 当前标签是否只读打开（二进制 / 超大 / 读取失败）：只读时禁止写回磁盘 */
    private var readOnlyOpen = false
    private var readOnlyNotice = ""

    // ---------------------------------------------------------------- UI
    var showTerminal by mutableStateOf(true)
    var showSidebar by mutableStateOf(true)

    /** 编辑区是否持有焦点：键盘弹出时只有编辑区需要让位，终端里输入时不能把终端藏起来 */
    var editorFocused by mutableStateOf(false)
    var bottomTab by mutableStateOf(TERMINAL_TAB)
    var terminalHeight by mutableStateOf(260)
    var statusLine by mutableStateOf(Loc.t("就绪"))
    var dialog by mutableStateOf<String?>(null)
    var dialogTarget by mutableStateOf<File?>(null)
    var toast by mutableStateOf<String?>(null)

    var pendingExport: File? = null

    var editorView: WebView? = null
    var terminalView: WebView? = null
    /** 请求在终端面板重新挂到界面后把焦点交给终端 */
    var terminalFocusRequested by mutableStateOf(false)
    private var editorReady = false
    private var terminalReady = false
    private var savedText: String = ""
    private var liveText: String = ""

    private val pendingTerminal = ByteArrayOutputStream()

    /** 有前台任务跑在 PTY 上（▶ 会换成 ■）；Compose 需要它是 state 才会刷新 */
    var runningTask by mutableStateOf(false)
        private set

    val runner = Runner(
        { text -> appendTerminal(text) },
        { bytes -> appendTerminalBytes(bytes) },
        { running ->
            ui {
                runningTask = running
                // 编译产物现在落在工程的 build/ 或 target/ 下；程序一开始跑就刷新资源管理器让它显示出来
                if (running) refreshTree()
            }
        },
        { refreshShellPrompt() },
    )

    lateinit var session: TerminalSession
        private set

    val editorBridge = EditorBridge(object : EditorBridge.Host {
        override fun onEditorReady() {
            ui {
                editorReady = true
                sendActiveToEditor()
                ensureWebPreview(active)
                applyEditorSettings()
                statusLine = Loc.t("编辑器就绪")
            }
        }

        override fun onEditorChange(text: String) {
            ui {
                liveText = text
                dirty = text != savedText
                schedulePreviewPush()
            }
        }

        override fun onSave(text: String) {
            ui { saveBuffer(text) }
        }

        override fun onRun(text: String) {
            ui {
                saveBuffer(text)
                runActive()
            }
        }

        override fun onLog(message: String) {
            android.util.Log.i("CodePadJS", "js: $message")
            ui { statusLine = message }
        }

        override fun onCommand(id: String) {
            ui { handleCommand(id) }
        }

        override fun onRequestIme() {
            ui { showIme() }
        }

        override fun onLspRequest(payload: String) {
            this@IdeController.onLspRequest(payload)
        }

        override fun webPreviewUrl(): String = this@IdeController.webPreviewUrl()

        override fun openPathAt(path: String, line: Int, col: Int) {
            ui {
                val f = File(path)
                if (!f.isFile) {
                    toast = Loc.t("定义所在文件打不开: ") + path
                    return@ui
                }
                open(f)
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    js("CP.gotoLine($line,$col)")
                }, 260)
            }
        }

        override fun status(message: String) {
            ui { statusLine = message }
        }

        override fun setPreviewVisible(visible: Boolean) {
            ui { webPreviewVisible = visible }
        }

        override fun openPath(path: String) {
            ui {
                val f = File(path)
                if (f.isFile) open(f)
            }
        }
    })


    // --------------------------------------------------------------- 工程

    fun refreshProjects() {
        projects = Projects.list()
    }

    fun switchProject(p: Project, persist: Boolean = true) {
        if (dirty) saveBuffer(null)
        // 切工程时把还在跑/还在调的东西收掉
        if (debugActive) endDebug(Loc.t("已切换工程"))
        lsp?.stop()
        lsp = null
        lspProject = ""
        raLsp?.stop()
        raLsp = null
        runner.stop()
        project = p
        PreviewFiles.setRoot(p.dir)
        if (persist) Projects.setCurrent(p.id)
        expanded = setOf(p.dir.absolutePath)
        tabs = emptyList()
        active = null
        activeLang = null
        dirty = false
        savedText = ""
        liveText = ""
        js("CP.clear()")
        refreshProjects()
        refreshTree()
        // 终端切到新工程目录
        restartTerminal(p.dir)
        statusLine = Loc.t("工程：%s", p.name)
    }

    fun createProject(name: String, template: String) {
        val p = Projects.create(name.ifBlank { Loc.t("未命名工程") }, template)
        refreshProjects()
        switchProject(p)
        if (template == com.codepad.ide.fs.Templates.RUST) {
            val main = File(p.dir, "src/main.rs")
            if (main.isFile) open(main)
        }
        toast = Loc.t("已创建工程 %s", p.name)
    }

    fun renameCurrentProject(name: String) {
        val p = project ?: return
        val oldPath = p.dir.absolutePath
        val updated = Projects.renameProject(p, name)
        val newPath = updated.dir.absolutePath
        project = updated
        if (oldPath != newPath) {
            // 用规范路径 + 分隔符边界判断，避免工程名互为前缀时误改（/Proj 与 /ProjA）
            val oldDir = p.dir
            fun remap(f: File): File =
                if (Workspace.isUnder(f, oldDir)) File(updated.dir, f.relativeTo(oldDir).path) else f

            tabs = tabs.map { remap(it) }
            active = active?.let { remap(it) }
            expanded = expanded.map {
                val ef = File(it)
                if (Workspace.isUnder(ef, oldDir)) File(updated.dir, ef.relativeTo(oldDir).path).absolutePath else it
            }.toSet()
            restartTerminal(updated.dir)
        }
        refreshProjects()
        refreshTree()
        toast = Loc.t("工程已重命名")
    }

    fun deleteCurrentProject() {
        val p = project ?: return
        Projects.delete(p)
        Projects.setCurrent(null)
        expanded = emptySet()
        tabs = emptyList()
        active = null
        refreshProjects()
        val next = projects.firstOrNull() ?: Projects.create(Loc.t("示例工程"), com.codepad.ide.fs.Templates.MULTI)
        switchProject(next)
        toast = Loc.t("工程已删除")
    }

    /**
     * 界面销毁时统一收尾：停原生调试、停运行中的程序与 shell、停 clangd、关终端 PTY。
     * 只关终端会话会留下 gdbserver / clangd / 用户程序这些孤儿进程。
     */
    fun shutdown() {
        autoSaveClosed = true
        autoSaveHandler.removeCallbacks(autoSaveTask)
        try {
            CDebugger.stop()
        } catch (_: Throwable) {
        }
        try {
            DebugBridge.reset()
        } catch (_: Throwable) {
        }
        try {
            runner.stop()
        } catch (_: Throwable) {
        }
        try {
            lsp?.stop()
        } catch (_: Throwable) {
        }
        lsp = null
        try {
            if (::session.isInitialized) session.close()
        } catch (_: Throwable) {
        }
    }

    // --------------------------------------------------------------- 文件树

    fun refreshTree() {
        val p = project ?: return
        files = Workspace.visibleTree(p.dir, expanded)
    }

    fun toggleFolder(node: FileNode) {
        if (!node.isDir) return
        val path = node.file.absolutePath
        expanded = if (expanded.contains(path)) expanded - path else expanded + path
        refreshTree()
    }

    fun expandFolder(file: File) {
        expanded = expanded + file.absolutePath
        refreshTree()
    }

    private fun open(file: File) {
        if (file.isDirectory) return
        if (active == file) return
        if (dirty) saveBuffer(null)
        if (!tabs.contains(file)) tabs = tabs + file
        active = file
        activeLang = Languages.forFile(file)
        ensureWebPreview(file)
        when (val r = Workspace.readTextChecked(file, MAX_EDIT_BYTES)) {
            is Workspace.TextRead.Ok -> {
                readOnlyOpen = false
                readOnlyNotice = ""
                savedText = r.text
                liveText = r.text
            }

            is Workspace.TextRead.Rejected -> {
                // 只读打开：把原因写进编辑器，同时禁止保存，避免把提示文本覆盖回原文件
                readOnlyOpen = true
                readOnlyNotice = when (r.reason) {
                    "too-large" -> Loc.t("文件过大（%s），已只读打开", humanSize(r.size))
                    "binary" -> Loc.t("二进制文件（%s），已只读打开", humanSize(r.size))
                    else -> Loc.t("无法读取，已只读打开")
                }
                val notice = "// " + readOnlyNotice + "\n"
                savedText = notice
                liveText = notice
            }
        }
        dirty = false
        // 展开父目录链
        var parent = file.parentFile
        val root = project?.dir
        if (root != null) {
            var add = expanded
            while (parent != null && parent.absolutePath.startsWith(root.absolutePath)) {
                add = add + parent.absolutePath
                parent = parent.parentFile
            }
            if (add != expanded) {
                expanded = add
                refreshTree()
            }
        }
        sendActiveToEditor()
    }

    fun openFile(file: File) = open(file)

    fun closeTab(file: File) {
        // 关掉正在编辑且有改动的标签前先落盘，别把改动丢了
        if (file == active && dirty) saveBuffer(null)
        tabs = tabs.filter { it != file }
        if (active == file) {
            val next = tabs.lastOrNull()
            active = null
            if (next != null) open(next) else {
                activeLang = null
                js("CP.clear()")
            }
        }
    }

    private fun sendActiveToEditor() {
        val f = active ?: return
        val lang = activeLang ?: Languages.forFile(f)
        val text = liveText.takeIf { dirty } ?: savedText
        if (!editorReady) return
        val root = project?.dir ?: f.parentFile
        val payload = JSONObject()
            .put("path", Workspace.relativePath(root, f))
            .put("language", lang.monaco)
            .put("content", text)
            .put("absPath", f.absolutePath)
        js("CP.load($payload)")
        js("CP.setReadOnly(" + readOnlyOpen + ")")
        statusLine = if (readOnlyOpen) readOnlyNotice else "${lang.name} · ${f.name}"
    }

    private fun humanSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(java.util.Locale.US, "%.1f GB", bytes / 1073741824.0)
        bytes >= 1L shl 20 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
        bytes >= 1L shl 10 -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun saveBuffer(text: String?, auto: Boolean = false) {
        val f = active ?: return
        if (readOnlyOpen) {
            toast = Loc.t("该文件为只读打开，已阻止写入")
            return
        }
        val content = text ?: liveText
        try {
            Workspace.writeText(f, content)
            savedText = content
            liveText = content
            dirty = false
            statusLine = if (auto) Loc.t("已自动保存 %s", f.name) else Loc.t("已保存 %s", f.name)
        } catch (t: Throwable) {
            toast = Loc.t("保存失败: %s", t.message)
        }
    }

    // --------------------------------------------------------------- 节点操作

    fun createNode(parent: File, name: String, isDir: Boolean) {
        if (name.isBlank()) return
        if (!Workspace.validName(name)) {
            toast = Loc.t("名称不能包含路径分隔符，也不能是 . 或 ..")
            return
        }
        try {
            val root = project?.dir ?: return
            if (!Workspace.isUnder(parent, root)) return
            if (isDir) {
                val d = Workspace.createDir(parent, name)
                expandFolder(d)
            } else {
                val f = Workspace.createFile(parent, name)
                expandFolder(parent)
                refreshTree()
                open(f)
            }
            refreshTree()
            statusLine = Loc.t("已创建 %s", name)
        } catch (t: Throwable) {
            toast = Loc.t("创建失败: %s", t.message)
        }
    }

    fun renameNode(file: File, newName: String) {
        try {
            val renamed = Workspace.rename(file, newName)
            if (renamed == null) {
                toast = Loc.t("重命名失败：名称重复或非法")
                return
            }
            // 重命名文件夹时，里面的已打开文件也要跟着改路径
            fun remap(f: File): File =
                if (Workspace.isUnder(f, file)) File(renamed, f.relativeTo(file).path) else f

            tabs = tabs.map { remap(it) }
            active = active?.let { remap(it) }
            activeLang = active?.let { Languages.forFile(it) } ?: activeLang
            expanded = expanded.map {
                if (it == file.absolutePath || Workspace.isUnder(File(it), file)) {
                    renamed.absolutePath + it.removePrefix(file.absolutePath)
                } else it
            }.toSet()
            refreshTree()
            statusLine = Loc.t("已重命名为 %s", renamed.name)
        } catch (t: Throwable) {
            toast = Loc.t("重命名失败: %s", t.message)
        }
    }

    fun deleteNode(file: File) {
        try {
            Workspace.deleteRecursively(file)
            tabs = tabs.filter { !Workspace.isUnder(it, file) }
            if (active != null && Workspace.isUnder(active!!, file)) {
                active = null
                activeLang = null
                js("CP.clear()")
                dirty = false
                savedText = ""
                liveText = ""
            }
            refreshTree()
            statusLine = Loc.t("已删除 %s", file.name)
        } catch (t: Throwable) {
            toast = Loc.t("删除失败: %s", t.message)
        }
    }

    // --------------------------------------------------------------- 移动

    /** 工程内所有文件夹（含根目录），用于Loc.t("移动到文件夹")选择器 */
    fun allFolders(): List<File> {
        val root = project?.dir ?: return emptyList()
        val out = ArrayList<File>()
        fun walk(dir: File, depth: Int) {
            out.add(dir)
            if (depth >= 6) return
            Workspace.children(dir).filter { it.isDirectory }.forEach { walk(it, depth + 1) }
        }
        walk(root, 0)
        return out
    }

    fun moveNode(src: File, destDir: File) {
        val root = project?.dir ?: return
        if (!destDir.isDirectory) {
            toast = Loc.t("目标不是文件夹")
            return
        }
        if (!Workspace.isUnder(src, root) || !Workspace.isUnder(destDir, root)) {
            toast = Loc.t("只能在当前工程内移动")
            return
        }
        if (Workspace.isUnder(destDir, src)) {
            toast = Loc.t("不能移动到自身或自己的子文件夹里")
            return
        }
        if (src.parentFile?.absolutePath == destDir.absolutePath) return

        val target = File(destDir, src.name)
        if (target.exists()) {
            toast = Loc.t("目标文件夹里已有同名项")
            return
        }
        var ok = false
        try {
            ok = src.renameTo(target)
        } catch (_: Throwable) {
        }
        if (!ok) {
            try {
                copyRecursive(src, target)
                Workspace.deleteRecursively(src)
                ok = true
            } catch (t: Throwable) {
                toast = Loc.t("移动失败: %s", t.message)
                return
            }
        }
        if (!ok) {
            toast = Loc.t("移动失败")
            return
        }

        fun remap(f: File): File =
            if (Workspace.isUnder(f, src)) File(target, f.relativeTo(src).path) else f

        tabs = tabs.map { remap(it) }
        active = active?.let { remap(it) }
        activeLang = active?.let { Languages.forFile(it) } ?: activeLang
        expanded = expanded.map {
            if (it == src.absolutePath || Workspace.isUnder(File(it), src)) {
                target.absolutePath + it.removePrefix(src.absolutePath)
            } else it
        }.toSet()
        expandFolder(destDir)
        refreshTree()
        toast = Loc.t("已移动到 ") + (if (destDir == root) Loc.t("工程根目录") else destDir.name)
    }

    private fun copyRecursive(src: File, dst: File) {
        if (src.isDirectory) {
            dst.mkdirs()
            src.listFiles()?.forEach { copyRecursive(it, File(dst, it.name)) }
        } else {
            dst.parentFile?.mkdirs()
            src.copyTo(dst, overwrite = false)
        }
    }

    // --------------------------------------------------------------- 运行

    fun runActive() {
        val f = active ?: return
        val lang = activeLang ?: Languages.forFile(f)
        if (lang.runKind == com.codepad.ide.ext.RunKind.WEB) {
            saveBuffer(null)
            previewHtml(f)
            return
        }
        showTerminal = true
        bottomTab = TERMINAL_TAB
        ensureTerminal()
        focusTerminal()
        runner.run(f, lang, liveText)
    }

    fun stopRun() {
        runner.stop()
        appendTerminal("\u001b[38;5;244m" + Loc.t("■ 已终止") + "\u001b[0m\r\n")
    }

    // --------------------------------------------------------------- 调试

    var debugActive by mutableStateOf(false)
        private set
    var debugPaused by mutableStateOf(false)
        private set
    /** 是否已经停过至少一次（决定面板显示「准备中」还是变量/调用栈） */
    var debugStarted by mutableStateOf(false)
        private set
    var debugReason by mutableStateOf("")
    var debugPrep by mutableStateOf("")
        private set
    var debugLine by mutableStateOf(0)
        private set
    /** 暂停点的补充说明：停在库里、停在其他文件、收到信号等 */
    var debugNote by mutableStateOf("")
        private set
    /** 当前帧的函数名（没有源码行时也能量出「停在哪」） */
    var debugFunc by mutableStateOf("")
        private set
    /** 暂停点所在的源文件名（防止用户切了标签页后状态栏显示错文件） */
    var debugFile by mutableStateOf("")
        private set
    var debugVars by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set
    var debugOut by mutableStateOf("")
        private set

    /** 调试面板顶栏的一行状态：单步跳过 · main.c:6 */
    val debugWhere: String
        get() {
            val name = debugFile.ifBlank { active?.name ?: "" }
            val at = when {
                debugLine > 0 -> "$name:$debugLine"
                debugFunc.isNotBlank() -> debugFunc
                else -> ""
            }
            return listOf(debugReason, at, debugNote)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
        }

    fun startDebug() {
        val f = active ?: run {
            toast = Loc.t("先打开一个文件")
            return
        }
        val debugExt = listOf(".py", ".js", ".c", ".cpp", ".cc", ".cxx", ".rs")
        if (debugExt.none { f.name.endsWith(it) }) {
            toast = Loc.t("目前支持 Python / JavaScript / C / Rust 调试")
            return
        }
        if (debugActive) {
            toast = Loc.t("已经在调试中")
            return
        }
        saveBuffer(null)
        DebugBridge.reset()
        debugOut = ""
        CDebugger.onOutput = { line ->
            ui {
                if (debugOut.length > 6000) debugOut = debugOut.takeLast(3000)
                debugOut = debugOut + line + "\n"
            }
        }
        showTerminal = true
        bottomTab = DEBUG_TAB
        revealBottomPanel()
        debugActive = true
        debugPaused = false
        debugStarted = false
        debugReason = Loc.t("启动中…")
        debugLine = 0
        debugNote = ""
        debugFunc = ""
        debugFile = ""
        debugVars = emptyList()
        debugOut = ""
        DebugBridge.listener = { json ->
            ui { onDebugState(json) }
        }

        val path = f.absolutePath
        editorView?.evaluateJavascript("CP.getBreakpoints()") { raw ->
            val bps = try {
                val v = org.json.JSONTokener(raw ?: "[]").nextValue()
                if (v is String) v else "[]"
            } catch (t: Throwable) {
                "[]"
            }
            if (listOf(".c", ".cpp", ".cc", ".cxx", ".rs").any { f.name.endsWith(it) }) {
                startCDebug(f, parseLines(bps), rust = f.name.endsWith(".rs"))
            } else if (f.name.endsWith(".js")) {
                debugKind = "js"
                debugThread = Thread({ runJsDebug(f, bps) }, "debug-js").also { it.start() }
            } else {
                debugKind = "py"
                debugThread = Thread({ runPyDebug(path, bps) }, "debug-python").also { it.start() }
            }
        }
    }

    private fun parseLines(json: String): List<Int> {
        val out = ArrayList<Int>()
        try {
            val arr = org.json.JSONArray(json)
            for (i in 0 until arr.length()) out.add(arr.getInt(i))
        } catch (_: Throwable) {
        }
        return out
    }

    private fun startCDebug(file: File, breakpoints: List<Int>, rust: Boolean = false) {
        debugKind = if (rust) "rust" else "c"
        DebugBridge.reset()
        showTerminal = true
        bottomTab = DEBUG_TAB
        revealBottomPanel()
        debugActive = true
        debugPaused = false
        debugStarted = false
        debugReason = Loc.t("准备中…")
        debugLine = 0
        debugNote = ""
        debugFunc = ""
        debugFile = ""
        debugVars = emptyList()
        DebugBridge.listener = { json -> ui { onDebugState(json) } }
        CDebugger.start(
            file,
            breakpoints,
            rust,
            publish = { json -> DebugBridge.publish(json) },
            log = { msg ->
                appendTerminal(msg + "\r\n")
                ui { if (!debugPaused) debugPrep = msg }
            },
        )
    }
    private fun runPyDebug(path: String, bps: String) {
        var outText = ""
        var code = 0
        try {
            val py = runner.ensurePython()
            val json = py.getModule("debugger").callAttr("debug_file", path, bps).toString()
            val o = JSONObject(json)
            outText = o.optString("out", "")
            code = o.optInt("code", 0)
        } catch (t: Throwable) {
            outText = Loc.t("调试器启动失败: ") + (t.message ?: t.javaClass.simpleName)
            code = 1
        } finally {
            val text = outText
            val exitCode = code
            ui {
                if (text.isNotEmpty()) appendTerminal(text.replace("\n", "\r\n"))
                appendTerminal("\u001b[38;5;244m" + Loc.t("● 调试结束，退出码 %s", exitCode) + "\u001b[0m\r\n")
                endDebug(Loc.t("已结束"))
            }
        }
    }

    private fun runJsDebug(file: File, bps: String) {
        var outText = ""
        var code = 0
        try {
            val json = QuickJs.evalDebug(Workspace.readText(file), file.name, bps)
            val o = JSONObject(json)
            outText = o.optString("out", "")
            val err = o.optString("error", "")
            if (err.isNotEmpty()) {
                outText = outText + err
                code = 1
            }
        } catch (t: Throwable) {
            outText = Loc.t("调试器启动失败: ") + (t.message ?: t.javaClass.simpleName)
            code = 1
        } finally {
            val text = outText
            val exitCode = code
            ui {
                if (text.isNotEmpty()) appendTerminal(text.replace("\n", "\r\n"))
                appendTerminal("\u001b[38;5;244m● 调试结束，退出码 $exitCode\u001b[0m\r\n")
                endDebug(Loc.t("已结束"))
            }
        }
    }
    private var debugThread: Thread? = null

    private var debugKind = ""

    private fun onDebugState(json: String) {
        debugPrep = ""
        android.util.Log.i("CodePadDbg", "onDebugState: " + json.take(200))
        val o = try {
            JSONObject(json)
        } catch (t: Throwable) {
            return
        }
        when (o.optString("type")) {
            "pause" -> {
                debugPaused = true
                // 编译/调试产物落进工程 build/ 后，首次停下时刷新资源管理器让它可见
                if (!debugStarted) refreshTree()
                debugStarted = true
                debugReason = when (o.optString("reason")) {
                    "breakpoint" -> Loc.t("断点")
                    "step" -> Loc.t("单步进入")
                    "next" -> Loc.t("单步跳过")
                    "return" -> Loc.t("跳出")
                    "signal" -> Loc.t("信号")
                    else -> o.optString("reason")
                }
                debugLine = o.optInt("line", 0)
                debugNote = o.optString("note", "")
                debugFunc = o.optString("func", "")
                debugFile = o.optString("file", "").substringAfterLast('/')
                val vars = ArrayList<Pair<String, String>>()
                o.optJSONArray("vars")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        vars.add(item.optString("name") to item.optString("value"))
                    }
                }
                debugVars = vars
                if (debugLine > 0) js("CP.setDebugLine($debugLine)")
            }
            "exit" -> {
                debugPaused = false
                if (isNativeDebug()) {
                    refreshTree()
                    endDebug(Loc.t("已结束"))
                }
            }
        }
    }

    fun debugContinue() {
        if (isNativeDebug()) {
            cCommand("c")
        } else {
            debugSend("continue")
        }
    }

    fun debugStepOver() {
        if (isNativeDebug()) cCommand("n") else debugSend("next")
    }

    fun debugStepInto() {
        if (isNativeDebug()) cCommand("s") else debugSend("step")
    }

    fun debugStepOut() {
        if (isNativeDebug()) cCommand("u") else debugSend("return")
    }

    fun debugStop() {
        if (isNativeDebug()) {
            CDebugger.stop()
        } else {
            DebugBridge.send("stop")
        }
        endDebug(Loc.t("已停止"))
    }

    private fun isNativeDebug(): Boolean = debugKind == "c" || debugKind == "rust"

    private fun cCommand(cmd: String) {
        debugPaused = false
        debugReason = Loc.t("运行中…")
        js("CP.clearDebugLine()")
        CDebugger.command(cmd)
    }

    private fun debugSend(cmd: String) {
        if (!debugActive) return
        debugPaused = false
        debugReason = Loc.t("运行中…")
        js("CP.clearDebugLine()")
        DebugBridge.send(cmd)
    }

    private fun endDebug(message: String) {
        android.util.Log.i("CodePadDbg", "endDebug: " + message + " kind=" + debugKind)
        if (isNativeDebug()) CDebugger.stop()
        bottomTab = TERMINAL_TAB
        debugActive = false
        debugPaused = false
        debugStarted = false
        debugReason = message
        debugVars = emptyList()
        debugLine = 0
        debugNote = ""
        debugFunc = ""
        debugFile = ""
        js("CP.clearDebugLine()")
        DebugBridge.reset()
    }

    // --------------------------------------------------------------- 终端

    // --------------------------------------------------------- 网页实时预览

    var webPreviewVisible by mutableStateOf(false)
    var webPreviewPath by mutableStateOf<String?>(null)

    private fun isWebFile(f: File?): Boolean {
        if (f == null) return false
        return f.extension.lowercase() in setOf("html", "htm", "css", "js", "mjs", "svg")
    }

    private fun resolvePreviewHtml(f: File): File? {
        if (f.extension.lowercase() in setOf("html", "htm")) return f
        var dir: File? = f.parentFile
        var guard = 0
        while (dir != null && guard++ < 8) {
            val idx = File(dir, "index.html")
            if (idx.isFile) return idx
            dir = dir.parentFile
        }
        return null
    }

    /** 生成 iframe 用的 /preview/ URL */
    private fun previewRelUrl(f: File): String? {
        val root = PreviewFiles.dir ?: project?.dir ?: return null
        val html = resolvePreviewHtml(f) ?: return null
        if (!Workspace.isUnder(html, root)) return null
        val rel = Workspace.relativePath(root, html)
        val enc = rel.split('/').joinToString("/") {
            java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        return "https://appassets.androidplatform.net/preview/" + enc
    }

    fun webPreviewUrl(): String {
        val f = active ?: return ""
        if (!isWebFile(f)) return ""
        return previewRelUrl(f) ?: ""
    }

    fun ensureWebPreview(f: File?) {
        if (f == null) return
        if (!isWebFile(f)) {
            js("CP.hidePreview()")
            return
        }
        val html = resolvePreviewHtml(f)
        val url = previewRelUrl(f)
        if (url == null || html == null) {
            js("CP.hidePreview()")
            return
        }
        webPreviewVisible = true
        webPreviewPath = html.absolutePath
        js("CP.setPreview(" + org.json.JSONObject.quote(url) + ", " + org.json.JSONObject.quote(html.name) + ")")
    }

    private val previewHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var previewPush: Runnable? = null

    /** 编辑网页文件时，把未保存的内容推给预览 iframe */
    private fun schedulePreviewPush() {
        if (!webPreviewVisible) return
        val f = active ?: return
        if (!isWebFile(f)) return
        previewPush?.let { previewHandler.removeCallbacks(it) }
        val r = Runnable {
            val file = active ?: return@Runnable
            if (!isWebFile(file)) return@Runnable
            PreviewFiles.putOverride(file.absolutePath, liveText)
            js("CP.reloadPreview()")
        }
        previewPush = r
        previewHandler.postDelayed(r, 450)
    }

    fun toggleWebPreviewMenu() {
        val f = active
        if (f == null || !isWebFile(f)) {
            toast = Loc.t("当前文件不是网页（html/css/js）")
            return
        }
        js("CP.togglePreview()")
    }

    fun reloadWebPreview() {
        js("CP.reloadPreview()")
    }

    // ------------------------------------------------------------- HTML 预览

    var htmlPreviewPath by mutableStateOf<String?>(null)

    fun previewHtml(file: File) {
        try {
            val i = android.content.Intent(activity, HtmlPreviewActivity::class.java)
            i.putExtra("path", file.absolutePath)
            activity.startActivity(i)
        } catch (t: Throwable) {
            toast = Loc.t("预览失败: %s", t.message)
        }
    }

    fun closeHtmlPreview() {
        htmlPreviewPath = null
        closeDialog()
    }

    // ------------------------------------------------------------------ git

    var gitRepo by mutableStateOf(false)
    var gitBranch by mutableStateOf("")
    var gitStatus by mutableStateOf<List<String>>(emptyList())
    var gitDiff by mutableStateOf("")
    var gitCommitMsg by mutableStateOf("")
    var gitBusy by mutableStateOf(false)
    var gitSelected by mutableStateOf<String?>(null)
    var gitLastCommit by mutableStateOf("")
    var gitTab by mutableStateOf("changes")
    var gitHistory by mutableStateOf<List<String>>(emptyList())
    var gitDiscardPath by mutableStateOf<String?>(null)

    fun gitRefresh() {
        val dir = project?.dir ?: return
        gitBusy = true
        Thread({
            try {
                if (!com.codepad.ide.run.CToolchain.ensureGit { m -> ui { appendTerminal(m + "\r\n") } }) {
                    ui { toast = Loc.t("git 不可用"); gitBusy = false }
                    return@Thread
                }
                val repo = com.codepad.ide.run.GitUtil.hasRepo(dir)
                val st = if (repo) com.codepad.ide.run.GitUtil.status(dir) else emptyList()
                val diff = if (repo) com.codepad.ide.run.GitUtil.diff(dir) else ""
                val br = if (repo) com.codepad.ide.run.GitUtil.branch(dir) else ""
                val last = if (repo) com.codepad.ide.run.GitUtil.lastCommit(dir) else ""
                ui {
                    gitRepo = repo
                    gitStatus = st
                    gitDiff = diff
                    gitBranch = br
                    gitLastCommit = last
                    gitSelected = null
                    gitBusy = false
                }
            } catch (t: Throwable) {
                ui {
                    toast = Loc.t("git 刷新失败: %s", t.message)
                    gitBusy = false
                }
            }
        }, "git-refresh").start()
    }

    fun gitSelectFile(path: String) {
        val dir = project?.dir ?: return
        gitSelected = path
        Thread({
            try {
                val d = com.codepad.ide.run.GitUtil.diffFor(dir, path)
                ui { gitDiff = d }
            } catch (_: Throwable) {
            }
        }, "git-diff").start()
    }

    fun gitStage(path: String) = gitAction("git-add") {
        com.codepad.ide.run.GitUtil.add(it, path)
    }

    fun gitUnstage(path: String) = gitAction("git-unstage") {
        com.codepad.ide.run.GitUtil.unstage(it, path)
    }

    fun gitStageAll() = gitAction("git-add-all") {
        com.codepad.ide.run.GitUtil.addAll(it)
    }

    fun gitDiscard(path: String) {
        val dir = project?.dir ?: return
        Thread({
            try {
                val tracked = com.codepad.ide.run.GitUtil.status(dir).none { it.drop(3).trim() == path && it.startsWith("??") }
                if (tracked) {
                    com.codepad.ide.run.GitUtil.discard(dir, path)
                } else {
                    com.codepad.ide.fs.Workspace.deleteRecursively(File(dir, path))
                }
                ui {
                    gitDiscardPath = null
                    toast = Loc.t("已丢弃 %s", path)
                }
                gitRefresh()
            } catch (t: Throwable) {
                ui { toast = Loc.t("丢弃失败: %s", t.message) }
            }
        }, "git-discard").start()
    }

    fun gitShowHistory() {
        val dir = project?.dir ?: return
        Thread({
            try {
                val lines = com.codepad.ide.run.GitUtil.logLines(dir)
                ui {
                    gitHistory = lines
                    gitTab = "history"
                }
            } catch (t: Throwable) {
                ui { toast = Loc.t("读取历史失败: %s", t.message) }
            }
        }, "git-log").start()
    }

    private fun gitAction(name: String, op: (File) -> Unit) {
        val dir = project?.dir ?: return
        Thread({
            try {
                op(dir)
                gitRefresh()
            } catch (t: Throwable) {
                ui { toast = Loc.t("git 操作失败: %s", t.message) }
            }
        }, name).start()
    }

    fun gitInit() {
        val dir = project?.dir ?: return
        Thread({
            try {
                com.codepad.ide.run.CToolchain.ensureGit { m -> ui { appendTerminal(m + "\r\n") } }
                val out = com.codepad.ide.run.GitUtil.run(dir, listOf("init"))
                ui {
                    appendTerminal(out.replace("\n", "\r\n"))
                    toast = Loc.t("已初始化 git 仓库")
                }
                gitRefresh()
            } catch (t: Throwable) {
                ui { toast = Loc.t("git init 失败: %s", t.message) }
            }
        }, "git-init").start()
    }

    fun gitCommit() {
        val dir = project?.dir ?: return
        val msg = gitCommitMsg.trim()
        if (msg.isEmpty()) {
            toast = Loc.t("先写提交信息")
            return
        }
        Thread({
            try {
                val out = com.codepad.ide.run.GitUtil.run(dir, listOf("commit", "-m", msg))
                ui {
                    appendTerminal(out.replace("\n", "\r\n"))
                    if (out.contains("nothing to commit") || out.contains("no changes added")) {
                        toast = Loc.t("没有暂存的改动（先点 ＋ 或「全部暂存」）")
                    } else {
                        gitCommitMsg = ""
                        toast = Loc.t("已提交")
                    }
                }
                gitRefresh()
            } catch (t: Throwable) {
                ui { toast = Loc.t("提交失败: %s", t.message) }
            }
        }, "git-commit").start()
    }

    // ---------------------------------------------------------------- clangd

    private var lsp: com.codepad.ide.lsp.LspClient? = null
    private var lspProject: String = ""

    private fun ensureLsp(): com.codepad.ide.lsp.LspClient? {
        val p = project ?: return null
        val existing = lsp
        if (existing != null && existing.isRunning() && lspProject == p.dir.absolutePath) return existing
        existing?.stop()
        if (!CToolchain.ensureClangd { msg -> ui { appendTerminal(msg + "\r\n") } }) return null
        val dir = CToolchain.writeCompileCommands(p.dir)
        val client = com.codepad.ide.lsp.LspClient(
            p.dir,
            File(CToolchain.root, "bin/clangd").absolutePath,
            listOf(
                "--background-index=false",
                "--pch-storage=memory",
                "--log=error",
                "--header-insertion=never",
            ),
        )
        if (!client.start(dir) { line -> android.util.Log.i("CodePadLsp", line) }) return null
        lsp = client
        lspProject = p.dir.absolutePath
        android.util.Log.i("CodePadLsp", "clangd started for " + p.dir.name)
        return client
    }

    private var raLsp: com.codepad.ide.lsp.LspClient? = null
    private var raRoot: String = ""

    private fun cargoRootOf(file: File): File? {
        var dir: File? = file.parentFile
        val stop = App.ctx.filesDir.absolutePath
        var guard = 0
        while (dir != null && guard++ < 12) {
            if (File(dir, "Cargo.toml").isFile) return dir
            if (dir.absolutePath == stop) break
            dir = dir.parentFile
        }
        return null
    }

    private fun ensureRaLsp(root: File): com.codepad.ide.lsp.LspClient? {
        val existing = raLsp
        if (existing != null && existing.isRunning() && raRoot == root.absolutePath) return existing
        existing?.stop()
        if (!CToolchain.ensureRustAnalyzer { msg -> ui { appendTerminal(msg + "\r\n") } }) return null
        val client = com.codepad.ide.lsp.LspClient(
            root,
            File(CToolchain.root, "bin/rust-analyzer").absolutePath,
            emptyList(),
            CToolchain.rustAnalyzerEnv(),
        )
        if (!client.start(null) { line -> android.util.Log.i("CodePadRa", line) }) return null
        raLsp = client
        raRoot = root.absolutePath
        android.util.Log.i("CodePadRa", "rust-analyzer started for " + root.name)
        // 预热：rust-analyzer 首次加载工作区要几十秒，先打开当前文件并发一个无害请求
        val f = active
        if (f != null) {
            client.didOpenOrChange(f.absolutePath, "rust", liveText)
            try {
                client.request(
                    "textDocument/documentSymbol",
                    JSONObject().put("textDocument", JSONObject().put("uri", client.uriFor(f.absolutePath))),
                ) { }
            } catch (_: Throwable) {
            }
        }
        return client
    }

    fun onLspRequest(payload: String) {
        val o = try {
            JSONObject(payload)
        } catch (_: Throwable) {
            return
        }
        val id = o.optInt("id")
        val method = o.optString("method")
        val lang = o.optString("lang")
        val params = o.optJSONObject("params") ?: JSONObject()
        Thread({
            val file = active
            val client = if (lang == "rust") {
                val cargoRoot = file?.let { cargoRootOf(it) }
                if (cargoRoot == null) {
                    replyLsp(id, null)
                    return@Thread
                }
                ensureRaLsp(cargoRoot)
            } else {
                ensureLsp()
            }
            if (client == null) {
                replyLsp(id, null)
                return@Thread
            }
            val f = active
            if (f != null) {
                val langId = when {
                    f.name.endsWith(".rs") -> "rust"
                    f.name.endsWith(".c") -> "c"
                    else -> "cpp"
                }
                client.didOpenOrChange(f.absolutePath, langId, liveText)
            }
            client.request(method, params) { resp -> replyLsp(id, resp) }
        }, "lsp-req").start()
    }

    private fun replyLsp(id: Int, resp: Any?) {
        val json = if (resp == null) "null" else resp.toString()
        ui {
            editorView?.evaluateJavascript("CP.lspDone($id, " + JSONObject.quote(json) + ")", null)
        }
    }
    // ------------------------------------------------------- 导出 / 导入

    /** 打包当前工程到缓存，然后让用户选保存位置。[includeProducts] 为 false 时跳过 build/ 与 target/ */
    fun startExport(includeProducts: Boolean = false) {
        val p = project ?: return
        Thread({
            try {
                val zip = File(App.ctx.cacheDir, "${p.dir.name}.zip")
                zipDir(p.dir, zip, includeProducts)
                ui {
                    pendingExport = zip
                    activity.launchExport("${p.dir.name}.zip")
                }
            } catch (t: Throwable) {
                ui { toast = Loc.t("导出失败: %s", t.message) }
            }
        }, "export").start()
    }

    fun finishExport(uri: Uri) {
        val src = pendingExport ?: return
        try {
            App.ctx.contentResolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { it.copyTo(out) }
            }
            toast = Loc.t("已导出 %s", src.name)
        } catch (t: Throwable) {
            toast = Loc.t("写出失败: %s", t.message)
        } finally {
            src.delete()
            pendingExport = null
        }
    }

    fun startImport() {
        activity.launchImport()
    }

    fun finishImport(uri: Uri) {
        Thread({
            try {
                val tmp = File(App.ctx.cacheDir, "import.zip")
                App.ctx.contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                }
                val display = queryDisplayName(uri)?.removeSuffix(".zip")
                val tmpDir = File(App.ctx.cacheDir, "import-tmp")
                tmpDir.deleteRecursively()
                tmpDir.mkdirs()
                unzipInto(tmp, tmpDir)
                tmp.delete()
                // 优先用包里的工程名
                val metaName = try {
                    JSONObject(File(tmpDir, ".codepad.json").readText()).optString("name")
                } catch (_: Throwable) {
                    ""
                }
                val name = metaName.ifBlank { display ?: Loc.t("导入工程") }
                val p = com.codepad.ide.fs.Projects.create(name, com.codepad.ide.fs.Templates.EMPTY)
                tmpDir.copyRecursively(p.dir, overwrite = true)
                tmpDir.deleteRecursively()
                ui {
                    refreshProjects()
                    switchProject(p)
                    toast = Loc.t("已导入 %s", p.name)
                }
            } catch (t: Throwable) {
                ui { toast = Loc.t("导入失败: %s", t.message) }
            }
        }, "import").start()
    }

    // ------------------------------------------------------- 从系统导入文件

    fun startImportFiles() {
        activity.launchImportFiles()
    }

    fun startImportFolder() {
        activity.launchImportFolder()
    }

    /** 把系统里选中的文件夹复制到当前工程根目录（保留子目录结构） */
    fun finishImportFolder(treeUri: Uri) {
        val root = project?.dir
        if (root == null) {
            toast = Loc.t("先打开一个工程")
            return
        }
        toast = Loc.t("正在导入文件夹…")
        Thread({
            var target: File? = null
            var created: File? = null
            var stats = ImportStats()
            var err: String? = null
            try {
                val rootId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
                var name = (queryTreeName(treeUri, rootId) ?: "imported").trim()
                    .replace('/', '-')
                    .replace('\u0000', '-')
                if (name.isBlank() || name == "." || name == "..") name = "imported"
                // 同名目录已存在时用 name (1)、name (2)…，绝不覆盖工程里现有的东西
                var dst = File(root, name)
                var i = 1
                while (dst.exists()) {
                    dst = File(root, "$name ($i)")
                    i++
                }
                if (!dst.mkdirs() && !dst.isDirectory) {
                    throw java.io.IOException(Loc.t("无法创建目录"))
                }
                created = dst
                copyDocumentTree(treeUri, rootId, dst, stats)
                target = dst
            } catch (t: Throwable) {
                err = t.message ?: t.javaClass.simpleName
                created?.let { Workspace.deleteRecursively(it) }
            }
            val d = target
            val st = stats
            ui {
                if (d != null) {
                    refreshTree()
                    expandFolder(d)
                    toast = if (st.failed == 0) {
                        Loc.t("已导入文件夹 %s（%s 个文件）", d.name, st.files)
                    } else {
                        Loc.t("已导入文件夹 %s（%s 个文件，%s 个失败）", d.name, st.files, st.failed)
                    }
                } else {
                    toast = Loc.t("导入失败：%s", err ?: "?")
                }
            }
        }, "import-folder").start()
    }

    private class ImportStats(
        var files: Int = 0,
        var failed: Int = 0,
    )

    /** 用 DocumentsContract 递归：目录建文件夹、文件拷字节；失败数记在 stats 里 */
    private fun copyDocumentTree(treeUri: Uri, parentId: String, dst: File, stats: ImportStats) {
        val resolver = App.ctx.contentResolver
        val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val projection = arrayOf(
            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        resolver.query(children, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val raw = c.getString(1) ?: continue
                val name = raw.replace('/', '-').replace('\u0000', '-')
                if (name.isBlank() || name == "." || name == "..") continue
                val mime = c.getString(2)
                if (mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) {
                    val sub = File(dst, name)
                    if (sub.mkdirs() || sub.isDirectory) {
                        copyDocumentTree(treeUri, id, sub, stats)
                    } else {
                        stats.failed++
                    }
                } else {
                    try {
                        val docUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                        val input = resolver.openInputStream(docUri)
                        if (input == null) {
                            stats.failed++
                        } else {
                            input.use { src ->
                                File(dst, name).outputStream().use { out -> src.copyTo(out) }
                            }
                            stats.files++
                        }
                    } catch (_: Throwable) {
                        // 单个文件失败不影响其它文件
                        stats.failed++
                    }
                }
            }
        } ?: throw java.io.IOException(Loc.t("无法读取所选文件夹"))
    }

    private fun queryTreeName(treeUri: Uri, rootId: String): String? = try {
        val docUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        App.ctx.contentResolver.query(docUri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    } catch (_: Throwable) {
        null
    }

    /** 把系统里选中的文件逐个拷进当前工程根目录；重名自动加 -2 / -3 */
    fun finishImportFiles(uris: List<Uri>) {
        val target = project?.dir
        if (target == null) {
            toast = Loc.t("先打开一个工程")
            return
        }
        toast = Loc.t("正在导入 %d 个文件…", uris.size)
        Thread({
            var ok = 0
            var failed = 0
            for (u in uris) {
                try {
                    val name = queryDisplayName(u)?.takeIf { it.isNotBlank() } ?: "imported"
                    val dst = uniqueFile(target, name)
                    App.ctx.contentResolver.openInputStream(u)?.use { input ->
                        dst.outputStream().use { out -> input.copyTo(out) }
                    } ?: throw IllegalStateException("open failed")
                    ok++
                } catch (_: Throwable) {
                    failed++
                }
            }
            val n = ok
            val f = failed
            ui {
                refreshTree()
                toast = if (f == 0) Loc.t("已导入 %d 个文件", n) else Loc.t("导入 %d 个，失败 %d 个", n, f)
            }
        }, "import-files").start()
    }

    private fun uniqueFile(dir: File, name: String): File {
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var f = File(dir, name)
        var i = 2
        while (f.exists()) {
            f = File(dir, "$base-$i$ext")
            i++
        }
        return f
    }

    private fun queryDisplayName(uri: Uri): String? = try {
        App.ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    } catch (_: Throwable) {
        null
    }

    /** 清理当前工程里的构建产物（build/ 与 target/），源码与 .gitignore 不受影响 */
    fun cleanProducts() {
        val p = project ?: return
        if (runningTask || debugActive) {
            toast = Loc.t("先停止运行或调试再清理")
            return
        }
        val dirs = Products.productDirs(p.dir).filter { it.exists() }
        if (dirs.isEmpty()) {
            toast = Loc.t("没有可清理的构建产物")
            return
        }
        try {
            dirs.forEach { Workspace.deleteRecursively(it) }
            tabs = tabs.filter { t -> dirs.none { Workspace.isUnder(t, it) } }
            if (active != null && tabs.none { it == active }) {
                active = null
                activeLang = null
                js("CP.clear()")
                dirty = false
                savedText = ""
                liveText = ""
            }
            refreshTree()
            toast = Loc.t("已清理构建产物")
        } catch (t: Throwable) {
            toast = Loc.t("清理失败: %s", t.message)
        }
    }

    private fun zipDir(dir: File, out: File, includeProducts: Boolean = false) {
        com.codepad.ide.fs.ZipExport.zipDir(dir, out, includeProducts)
    }

    private fun unzipInto(zip: File, dir: File) {
        val rootPath = try {
            dir.canonicalPath
        } catch (_: Throwable) {
            dir.absolutePath
        }
        val base = if (rootPath.endsWith("/")) rootPath else "$rootPath/"
        var entries = 0
        var total = 0L
        java.util.zip.ZipInputStream(zip.inputStream().buffered()).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                if (++entries > MAX_ZIP_ENTRIES) throw java.io.IOException(Loc.t("压缩包条目过多"))
                // 规范化后再判断归属：`a/../../x` 这类条目 canonicalPath 会解析到工程外，直接跳过
                val name = e.name.replace('\\', '/').trim().trimStart('/')
                val target = if (name.isEmpty()) null else File(dir, name)
                val canon = try {
                    target?.canonicalPath ?: ""
                } catch (_: Throwable) {
                    ""
                }
                if (target == null || canon.isEmpty() || !canon.startsWith(base)) {
                    zis.closeEntry()
                    e = zis.nextEntry
                    continue
                }
                if (e.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_UNZIPPED_BYTES) throw java.io.IOException(Loc.t("压缩包解压后过大"))
                            out.write(buf, 0, n)
                        }
                    }
                }
                zis.closeEntry()
                e = zis.nextEntry
            }
        }
    }
    /** CMake 多目标：选择一个默认运行的可执行文件 */
    fun chooseRunTarget() {
        if (CToolchain.lastCmakeTargets.isEmpty()) {
            toast = Loc.t("先运行一次 CMake 工程，再选目标")
            return
        }
        openDialog("runTarget", null)
    }

    fun setRunTarget(name: String) {
        val f = active
        val root = if (f != null) CToolchain.cmakeRootOf(f) else null
        val key = root?.absolutePath ?: project?.dir?.absolutePath ?: return
        CToolchain.setPreferredTarget(key, name)
        toast = Loc.t("运行目标：%s", name)
    }

    fun ensureTerminal() {
        if (::session.isInitialized && session.running) return
        session = newSession()
        if (terminalReady) startSessionIn(null)
    }

    private fun newSession(): TerminalSession = TerminalSession(
        onOutput = { bytes -> appendTerminalBytes(bytes) },
        onExit = { code ->
            ui {
                appendTerminal("\r\n\u001b[38;5;244m[shell exited: $code]\u001b[0m\r\n")
            }
        }
    )

    /** 生成终端初始化脚本：彩色提示符、别名、欢迎横幅 */
    private fun shellInitFile(): File {
        val dir = File(App.ctx.filesDir, "terminal")
        dir.mkdirs()
        val f = File(dir, "init.sh")
        val script = """
            |# CodePad shell init (auto-generated)
            |__esc=${'$'}(printf '\033')
            |
            |__cp_path() {
            |  __p="${'$'}PWD"
            |  case "${'$'}__p" in
            |    /data/data/com.codepad.ide/files*) __p="${'$'}{__p#/data/data/com.codepad.ide/files}" ;;
            |    /data/user/0/com.codepad.ide/files*) __p="${'$'}{__p#/data/user/0/com.codepad.ide/files}" ;;
            |  esac
            |  case "${'$'}__p" in
            |    "") printf '~' ;;
            |    *) printf '~%s' "${'$'}__p" ;;
            |  esac
            |}
            |
            |__cp_git() {
            |  [ -f .git/HEAD ] || return
            |  __h=${'$'}(cat .git/HEAD 2>/dev/null)
            |  case "${'$'}__h" in
            |    ref:*) printf ' %s' "${'$'}{__h#ref: refs/heads/}" ;;
            |    *) printf ' %s' "${'$'}(printf '%s' "${'$'}__h" | cut -c1-7)" ;;
            |  esac
            |}
            |
            |PS1="${'$'}{__esc}[38;5;41m❯${'$'}{__esc}[0m ${'$'}{__esc}[38;5;250m\${'$'}(__cp_path)${'$'}{__esc}[0m${'$'}{__esc}[38;5;36m\${'$'}(__cp_git)${'$'}{__esc}[0m "
            |
            |alias ls='ls --color=auto'
            |alias ll='ls -l'
            |alias la='ls -la'
            |alias cls='clear'
            |alias ..='cd ..'
            |alias ...='cd ../..'
            |
        """.trimMargin()
        f.writeText(script)
        return f
    }
    private fun prepareCargo() {
        try {
            // 只要内置工具链目录在，就把 cargo 配置（链接器 + 国内镜像）写好；
            // 不要求 rustc 已经解压，否则终端里第一次用 cargo 会读到旧配置
            if (File(com.codepad.ide.run.CToolchain.root, "bin").isDirectory) {
                com.codepad.ide.run.CToolchain.cargoHome()
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * 终端里的 `pip` 壳命令：shell 没有 Python 运行时，只能把请求广播给 App 进程，
     * 由 PipReceiver 用 ChaquoPy 真正安装，结果写到 files/pip.log 再读回来。
     */
    private fun ensurePipScript() {
        try {
            val bin = File(App.ctx.filesDir, "bin").apply { mkdirs() }
            val f = File(bin, "pip")
            val script = """
                |#!/system/bin/sh
                |# CodePad pip wrapper — 实际安装由 App 进程里的 ChaquoPy 完成
                |FILES=/data/data/com.codepad.ide/files
                |LOG="${'$'}FILES/pip.log"
                |ACTION=com.codepad.ide.PIP
                |# --user 0 避免跨用户权限拒绝；--receiver-foreground 绕过后台广播限制；
                |# -n 显式指定组件，隐式广播会被 Android 8+ 的后台限制拦掉
                |BCAST="am broadcast --user 0 --receiver-foreground -n com.codepad.ide/.run.PipReceiver -a ${'$'}ACTION"
                |
                |case "${'$'}1" in
                |  install)
                |    shift
                |    if [ -z "${'$'}1" ]; then echo "用法: pip install <包名>"; exit 1; fi
                |    rm -f "${'$'}LOG"
                |    ${'$'}BCAST --es cmd install --es spec "${'$'}*" >/dev/null 2>&1
                |    ;;
                |  list)
                |    rm -f "${'$'}LOG"
                |    ${'$'}BCAST --es cmd list >/dev/null 2>&1
                |    ;;
                |  *)
                |    echo "CodePad pip: 支持  pip install <包名[:版本]>  /  pip list"
                |    exit 1
                |    ;;
                |esac
                |
                |i=0
                |while [ ${'$'}i -lt 300 ]; do
                |  if [ -f "${'$'}LOG" ] && grep -q "__DONE__" "${'$'}LOG" 2>/dev/null; then break; fi
                |  sleep 1
                |  i=${'$'}((i + 1))
                |done
                |
                |if [ -f "${'$'}LOG" ]; then
                |  awk '/^__OUT__${'$'}/{f=1;next} /^__DONE__/{f=0} f' "${'$'}LOG"
                |else
                |  echo "pip 请求超时：请确认 CodePad 在前台运行"
                |fi
            """.trimMargin()
            val changed = !f.isFile || f.readText() != script
            if (changed) f.writeText(script)
            if (changed || !f.canExecute()) f.setExecutable(true, false)
        } catch (_: Throwable) {
        }
    }

    fun onTerminalReady() {
        terminalReady = true
        applyTerminalSettings()
        ui {
            val pending = pendingTerminal.toByteArray()
            pendingTerminal.reset()
            if (pending.isNotEmpty()) {
                termJs("CP.term.write('" + Base64.encodeToString(pending, Base64.NO_WRAP) + "')")
            }
            ensureTerminal()
        }
    }

    fun appendTerminal(text: String) {
        appendTerminalBytes(text.toByteArray(Charsets.UTF_8))
    }

    private fun appendTerminalBytes(bytes: ByteArray) {
        ui {
            if (!terminalReady) {
                pendingTerminal.write(bytes)
                return@ui
            }
            termJs("CP.term.write('" + Base64.encodeToString(bytes, Base64.NO_WRAP) + "')")
        }
    }

    fun terminalInput(bytes: ByteArray) {
        // 有程序在跑时，键盘输入先给它（PTY 程序或 Python 桥）；否则交给交互 shell
        val input = runner.currentInput
        if (input != null) input.write(bytes) else if (::session.isInitialized) session.write(bytes)
    }

    /**
     * 程序跑完后让交互 shell 重新打印提示符。
     * 运行程序用的是独立 PTY（或进程内桥），shell 自己并不知道“命令结束了”，
     * 所以 PS1 不会自动出现；这里清掉半行再送一个空命令，shell 就会重新画提示符。
     */
    private fun refreshShellPrompt() {
        if (!::session.isInitialized || !session.running) return
        try {
            // Ctrl+U 会清掉当前行并让 shell 的行编辑器重绘 PS1；
            // 不要再补回车，否则会多打印一次提示符。
            session.write("\u0015")
        } catch (_: Throwable) {
        }
    }

    fun terminalResize(cols: Int, rows: Int) {
        if (cols < 10 || rows < 2) return
        runner.resizeJob(cols, rows)
        if (::session.isInitialized && session.running) session.resizeCols(cols, rows)
    }

    fun clearTerminal() = termJs("CP.term.clear()")

    /** 整屏重置（滚屏、字符属性、alt screen 一起清掉）。重启终端必须用这个：
     *  清屏用的 CP.term.clear() 会保留当前提示符那一行，新 shell 的提示符会接在旧行后面 */
    fun resetTerminal() = termJs("CP.term.reset()")

    fun restartTerminal(cwd: java.io.File? = null) {
        try {
            session.close()
        } catch (_: Throwable) {
        }
        session = newSession()
        terminalWorkingDir = cwd
        resetTerminal()
        if (terminalReady) startSessionIn(cwd)
    }

    private var terminalWorkingDir: File? = null

    private fun startSessionIn(cwd: File?) {
        prepareCargo()
        ensurePipScript()
        val dir = cwd ?: terminalWorkingDir ?: project?.dir ?: App.ctx.filesDir
        terminalWorkingDir = dir
        val env = arrayOf(
            "HOME=" + dir.absolutePath,
            "PATH=" + App.ctx.filesDir.absolutePath + "/bin:" + com.codepad.ide.run.CToolchain.root.absolutePath + "/bin:/system/bin:/system/xbin",
            // rustc / cargo / gdbserver 都依赖 tc/lib 下的 libLLVM、libffi 等，缺了会报 CANNOT LINK EXECUTABLE
            "LD_LIBRARY_PATH=" + com.codepad.ide.run.CToolchain.libPath(),
            // OpenSSL 系工具（cargo/git）读不到 Android 的 CA 目录，给它一个合并好的 bundle
            "SSL_CERT_FILE=" + com.codepad.ide.run.CToolchain.caBundle().absolutePath,
            "CARGO_HOME=" + java.io.File(App.ctx.filesDir, "cargo-home").apply { mkdirs() }.absolutePath,
            "TERM=xterm-256color",
            "LANG=C.UTF-8",
            "TMPDIR=" + App.ctx.cacheDir.absolutePath,
            "ENV=" + shellInitFile().absolutePath,
            "CODEPAD_PROJECT=" + (project?.name ?: "CodePad"),
        )
        if (!session.start(dir.absolutePath, 24, 80, env)) {
            val msg = if (com.codepad.ide.term.Pty.loaded) Loc.t("终端启动失败") else Loc.t("PTY 启动失败 (libptybridge.so)")
            appendTerminal("\u001b[31m" + msg + "\u001b[0m\r\n")
        } else {
            // 新 PTY 默认 24x80，按终端实际行列再同步一次（长命令换行才不会错位）
            termJs("CP.term.fit()")
        }
    }

    // --------------------------------------------------------------- 编辑器

    // ---------------------------------------------------------------- 设置

    private val settingsPrefs
        get() = App.ctx.getSharedPreferences("codepad-settings", android.content.Context.MODE_PRIVATE)

    var editorFontSize by mutableStateOf(13)
    var editorTabSize by mutableStateOf(4)
    var editorWordWrap by mutableStateOf(false)
    var terminalFontSize by mutableStateOf(12.5f)
    var settingsOpen by mutableStateOf(false)

    /** 自动保存：默认开启，30 秒一次；可在设置里关闭或改成 5–300 秒 */
    var autoSaveEnabled by mutableStateOf(true)
        private set
    var autoSaveSeconds by mutableStateOf(30)
        private set

    private var autoSaveClosed = false
    private val autoSaveHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val autoSaveTask = object : Runnable {
        override fun run() {
            if (autoSaveClosed || !autoSaveEnabled) return
            autoSaveIfDirty()
            if (!autoSaveClosed && autoSaveEnabled) {
                autoSaveHandler.postDelayed(this, autoSaveSeconds * 1000L)
            }
        }
    }

    /** 从 PackageManager 读真实版本号，避免硬编码落后 */
    val appVersion: String by lazy {
        try {
            val pi = App.ctx.packageManager.getPackageInfo(App.ctx.packageName, 0)
            pi.versionName ?: "?"
        } catch (_: Throwable) {
            "?"
        }
    }

    private fun loadSettings() {
        val sp = settingsPrefs
        Loc.lang = sp.getString("lang", "zh") ?: "zh"
        editorFontSize = sp.getInt("editorFont", 13)
        editorTabSize = sp.getInt("tabSize", 4)
        editorWordWrap = sp.getBoolean("wordWrap", false)
        terminalFontSize = sp.getFloat("terminalFont", 12.5f)
        autoSaveEnabled = sp.getBoolean("autoSave", true)
        autoSaveSeconds = sp.getInt("autoSaveSec", 30).coerceIn(AUTO_SAVE_MIN, AUTO_SAVE_MAX)
        scheduleAutoSave()
    }

    fun applyEditorSettings() {
        js(
            "CP.applySettings({fontSize:" + editorFontSize +
                ",tabSize:" + editorTabSize +
                ",wordWrap:" + editorWordWrap + "})"
        )
    }

    fun applyTerminalSettings() {
        termJs("CP.setFontSize(" + terminalFontSize + ")")
    }

    fun setLang(v: String) {
        Loc.lang = v
        settingsPrefs.edit().putString("lang", v).apply()
    }

    fun changeEditorFontSize(v: Int) {
        editorFontSize = v.coerceIn(9, 28)
        settingsPrefs.edit().putInt("editorFont", editorFontSize).apply()
        applyEditorSettings()
    }

    fun changeTabSize(v: Int) {
        editorTabSize = v.coerceIn(1, 8)
        settingsPrefs.edit().putInt("tabSize", editorTabSize).apply()
        applyEditorSettings()
    }

    fun changeWordWrap(v: Boolean) {
        editorWordWrap = v
        settingsPrefs.edit().putBoolean("wordWrap", v).apply()
        applyEditorSettings()
    }

    fun changeTerminalFontSize(v: Float) {
        terminalFontSize = v.coerceIn(9f, 26f)
        settingsPrefs.edit().putFloat("terminalFont", terminalFontSize).apply()
        applyTerminalSettings()
    }

    fun changeAutoSave(v: Boolean) {
        autoSaveEnabled = v
        settingsPrefs.edit().putBoolean("autoSave", v).apply()
        scheduleAutoSave()
    }

    fun changeAutoSaveSeconds(v: Int) {
        autoSaveSeconds = v.coerceIn(AUTO_SAVE_MIN, AUTO_SAVE_MAX)
        settingsPrefs.edit().putInt("autoSaveSec", autoSaveSeconds).apply()
        scheduleAutoSave()
    }

    /** 设置里"自动保存间隔"的 −/+ 按钮：按 5 秒步进，夹在 5–300 秒 */
    fun stepAutoSaveSeconds(dir: Int) {
        changeAutoSaveSeconds(autoSaveSeconds + dir * AUTO_SAVE_STEP)
    }

    /** 重排下一次自动保存；关闭开关或已销毁时不再调度 */
    private fun scheduleAutoSave() {
        autoSaveHandler.removeCallbacks(autoSaveTask)
        if (autoSaveEnabled && !autoSaveClosed) {
            autoSaveHandler.postDelayed(autoSaveTask, autoSaveSeconds * 1000L)
        }
    }

    /**
     * 把当前未保存的改动落盘：定时触发与切后台（onStop）共用。
     * 只读打开、没有改动、文件已不存在时都不动磁盘。
     */
    fun autoSaveIfDirty() {
        if (!autoSaveEnabled || !dirty || readOnlyOpen) return
        val f = active ?: return
        if (!f.isFile) return
        saveBuffer(null, auto = true)
    }

    // ------------------------------------------------------------ 全局搜索

    var searchOpen by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var searchCase by mutableStateOf(false)
    var searchBusy by mutableStateOf(false)
    var searchResults by mutableStateOf<List<com.codepad.ide.fs.SearchService.Hit>>(emptyList())
    var searchSummary by mutableStateOf("")

    fun toggleSearch() {
        searchOpen = !searchOpen
        if (searchOpen) showSidebar = true
    }

    private val searchHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var searchRunnable: Runnable? = null

    /** 输入时防抖：250ms 无输入才真正扫盘 */
    fun scheduleSearch() {
        searchRunnable?.let { searchHandler.removeCallbacks(it) }
        val r = Runnable { runSearch() }
        searchRunnable = r
        searchHandler.postDelayed(r, 250)
    }

    fun closeSearch() {
        searchOpen = false
        searchQuery = ""
        searchResults = emptyList()
        searchSummary = ""
    }

    fun runSearch() {
        val root = project?.dir ?: return
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            searchResults = emptyList()
            searchSummary = ""
            return
        }
        searchBusy = true
        Thread({
            val hits = try {
                com.codepad.ide.fs.SearchService.search(root, q, searchCase)
            } catch (t: Throwable) {
                emptyList()
            }
            ui {
                searchResults = hits
                searchSummary = when {
                    hits.isEmpty() -> Loc.t("没有匹配")
                    hits.size >= 300 -> Loc.t("300+ 处（已截断）")
                    else -> "${hits.size} 处匹配"
                }
                searchBusy = false
            }
        }, "search").start()
    }

    fun openHit(h: com.codepad.ide.fs.SearchService.Hit) {
        val f = File(h.path)
        if (!f.isFile) {
            toast = Loc.t("文件不存在了")
            return
        }
        open(f)
        val line = h.line
        val col = h.col
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            js("CP.gotoLine($line,$col)")
        }, 220)
    }

    fun showIme() {
        try {
            val imm = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            editorView?.let { imm.showSoftInput(it, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) }
        } catch (_: Throwable) {
        }
    }

    /**
     * 让底部面板（终端/调试/Git）真正显示出来：
     * 收起输入法并清掉编辑区焦点，否则“输入法可见 + 编辑区聚焦”会把面板藏起来，
     * 连接蓝牙键盘时输入法只剩悬浮工具条，也仍会被误判成占屏的软键盘。
     */
    fun revealBottomPanel() {
        showTerminal = true
        try {
            editorView?.clearFocus()
        } catch (_: Throwable) {
        }
        try {
            val imm = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            val token = editorView?.windowToken ?: terminalView?.windowToken
            if (token != null) imm.hideSoftInputFromWindow(token, 0)
        } catch (_: Throwable) {
        }
    }

    /** 显示终端并把键盘焦点交给终端（用于运行程序、点顶栏终端按钮） */
    fun focusTerminal() {
        revealBottomPanel()
        ensureTerminal()
        terminalFocusRequested = true
        // 面板已经可见时不等重组，立刻尝试一次
        applyTerminalFocus()
    }

    fun applyTerminalFocus() {
        try {
            terminalView?.requestFocus()
        } catch (_: Throwable) {
        }
        termJs("CP.term.focus()")
    }

    /** 顶栏终端按钮：不可见时（含被输入法挤掉的情况）要负责重新弹出并聚焦 */
    fun toggleTerminal(visibleNow: Boolean = showTerminal) {
        if (visibleNow) {
            showTerminal = false
        } else {
            focusTerminal()
        }
    }

    fun js(code: String) {
        evalOn(editorView, code)
    }

    fun termJs(code: String) {
        evalOn(terminalView, code)
    }

    /** WebView 的方法只能在主线程调；从 JS 桥线程直接调会抛 Java 异常，
     *  而异常会中断调用方（例如终端 ready 回调），导致 PTY 会话起不来。 */
    private fun evalOn(view: WebView?, code: String) {
        if (view == null) return
        val run = {
            try {
                view.evaluateJavascript(code, null)
            } catch (_: Throwable) {
            }
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            run()
        } else {
            activity.runOnUiThread(run)
        }
    }

    fun ui(block: () -> Unit) {
        activity.runOnUiThread {
            try {
                block()
            } catch (_: Throwable) {
            }
        }
    }

    // --------------------------------------------------------------- 命令

    private fun handleCommand(id: String) {
        when (id) {
            "save" -> js("CP.requestSave()")
            "toggleBreakpoint" -> js("CP.toggleBreakpointAtCursor()")
            "run" -> js("CP.requestRun()")
            "newProject" -> openDialog("newProject")
            "newFile" -> openDialog("newFile", project?.dir)
            "newFolder" -> openDialog("newFolder", project?.dir)
            "rename" -> active?.let { openDialog("renameNode", it) }
            "delete" -> active?.let { openDialog("deleteNode", it) }
            "renameProject" -> openDialog("renameProject")
            "deleteProject" -> openDialog("deleteProject")
            "toggleTerminal" -> toggleTerminal()
            "toggleSidebar" -> showSidebar = !showSidebar
            "reloadExtensions" -> reloadExtensions()
            "about" -> openDialog("about")
        }
    }

    fun openDialog(name: String, target: File? = null) {
        dialogTarget = target
        dialog = name
    }

    // ---------------------------------------------------------- Rust 依赖

    /** 当前 Cargo 工程的依赖：名称 to 版本（只解析 [dependencies] 段） */
    var cargoDeps by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var cargoDepsLoading by mutableStateOf(false)
    var cargoDepsMessage by mutableStateOf("")

    private fun cargoToml(): File? {
        val dir = project?.dir ?: return null
        val f = File(dir, "Cargo.toml")
        return if (f.isFile) f else null
    }

    fun openCargoDeps() {
        if (cargoToml() == null) {
            toast = Loc.t("当前工程没有 Cargo.toml")
            return
        }
        openDialog("cargoDeps")
        refreshCargoDeps()
    }

    private fun readCargoDeps(): List<Pair<String, String>> {
        val f = cargoToml() ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        var inDeps = false
        for (raw in f.readLines()) {
            val line = raw.trim()
            if (line.startsWith("[") && line.endsWith("]")) {
                inDeps = line == "[dependencies]"
                continue
            }
            if (!inDeps || line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val name = line.substring(0, eq).trim().trim('"')
            val ver = line.substring(eq + 1).trim().trim('"')
            if (name.isNotEmpty()) out.add(name to ver)
        }
        return out
    }

    fun refreshCargoDeps() {
        cargoDepsLoading = true
        cargoDepsMessage = ""
        Thread({
            var list: List<Pair<String, String>> = emptyList()
            var msg = ""
            try {
                list = readCargoDeps()
            } catch (t: Throwable) {
                msg = Loc.t("读取失败：") + (t.message ?: t.javaClass.simpleName)
            }
            ui {
                cargoDeps = list
                cargoDepsMessage = msg
                cargoDepsLoading = false
            }
        }, "cargo-list").start()
    }

    /** 跑 cargo 子命令（cargo add / remove 会自己改 Cargo.toml 并校验版本） */
    private fun cargoRun(args: List<String>): String {
        val dir = project?.dir ?: return "no project"
        val cmd = listOf(File(CToolchain.root, "bin/cargo").absolutePath) + args
        val pb = ProcessBuilder(cmd)
        pb.directory(dir)
        pb.redirectErrorStream(true)
        pb.environment().putAll(CToolchain.toolEnv())
        val p = pb.start()
        val text = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        return text.trim() + if (code != 0) "\n(exit $code)" else ""
    }

    fun addCargoDep(spec: String) {
        val want = spec.trim()
        if (want.isEmpty() || cargoDepsLoading) return
        cargoDepsLoading = true
        cargoDepsMessage = Loc.t("正在添加 %s …", want)
        Thread({
            var msg = ""
            try {
                // 支持 "rand" / "rand 0.8" / "rand 0.8 --features small_rng"
                val parts = want.split(Regex("\\s+"))
                val name = parts[0]
                val rest = parts.drop(1)
                val args = ArrayList<String>()
                args.add("add")
                args.add(name)
                var i = 0
                while (i < rest.size) {
                    val t = rest[i]
                    if (t == "--features" && i + 1 < rest.size) {
                        args.add("--features")
                        args.add(rest[i + 1])
                        i += 2
                        continue
                    }
                    if (t.startsWith("--")) {
                        args.add(t)
                    } else if (args.size == 2) {
                        args.add("--vers")
                        args.add(t)
                    }
                    i++
                }
                msg = cargoRun(args)
            } catch (t: Throwable) {
                msg = Loc.t("添加失败：") + (t.message ?: t.javaClass.simpleName)
            }
            val list = try {
                readCargoDeps()
            } catch (_: Throwable) {
                cargoDeps
            }
            ui {
                cargoDeps = list
                cargoDepsMessage = msg.takeLast(800)
                cargoDepsLoading = false
            }
        }, "cargo-add").start()
    }

    fun removeCargoDep(name: String) {
        if (cargoDepsLoading) return
        cargoDepsLoading = true
        cargoDepsMessage = Loc.t("正在移除 %s …", name)
        Thread({
            var msg = ""
            try {
                msg = cargoRun(listOf("remove", name))
            } catch (t: Throwable) {
                msg = Loc.t("移除失败：") + (t.message ?: t.javaClass.simpleName)
            }
            val list = try {
                readCargoDeps()
            } catch (_: Throwable) {
                cargoDeps
            }
            ui {
                cargoDeps = list
                cargoDepsMessage = msg.takeLast(800)
                cargoDepsLoading = false
            }
        }, "cargo-rm").start()
    }

    // ------------------------------------------------------- 条件断点 / watch

    fun openBreakpointCondition() {
        if (!isNativeDebug()) {
            toast = Loc.t("条件断点仅支持 C/C++/Rust 调试")
            return
        }
        if (!debugPaused) {
            toast = Loc.t("先让程序停在断点上，再设置条件")
            return
        }
        openDialog("bpCondition")
    }

    fun openWatchExpression() {
        if (!isNativeDebug()) {
            toast = Loc.t("监视表达式仅支持 C/C++/Rust 调试")
            return
        }
        openDialog("watch")
    }

    fun currentConditionText(): String = if (isNativeDebug()) CDebugger.conditionHere() else ""

    fun currentWatchText(): String = if (isNativeDebug()) CDebugger.currentWatch() else ""

    fun currentDebugLine(): Int = if (isNativeDebug()) CDebugger.currentLine() else 0

    fun applyBreakpointConditionText(expr: String) {
        if (CDebugger.setConditionHere(expr)) {
            toast = if (expr.isBlank()) Loc.t("已清除断点条件") else Loc.t("断点条件：%s", expr)
        } else {
            toast = Loc.t("当前行没有断点，先在这里打个断点")
        }
    }

    fun applyWatchExpressionText(expr: String) {
        CDebugger.setWatchExpression(expr)
        toast = if (expr.isBlank()) Loc.t("已清除监视表达式") else Loc.t("监视：%s", expr)
    }

    // ------------------------------------------------------------- 包管理

    /** 软件源：auto / mirror / direct */
    var pkgSource by mutableStateOf(PkgSource.get())

    fun choosePkgSource(v: String) {
        pkgSource = v
        PkgSource.set(v)
        toast = Loc.t("软件源已切换")
    }

    /** 已安装的 Python 包（名称 to 版本） */
    var packages by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var packagesLoading by mutableStateOf(false)
    var packagesMessage by mutableStateOf("")

    fun openPackages() {
        openDialog("packages")
        refreshPackages()
    }

    /** ChaquoPy 只能在 App 进程里初始化，UI 线程首次调用前确保已 start */
    private fun ensurePy() {
        if (!com.chaquo.python.Python.isStarted()) {
            com.chaquo.python.Python.start(com.chaquo.python.android.AndroidPlatform(App.ctx))
        }
    }

    /** 读已安装列表：pyinstaller.list_json() -> {"packages":["requests-2.32.3",...]} */
    private fun readPackages(): List<Pair<String, String>> {
        val text = com.chaquo.python.Python.getInstance()
            .getModule("pyinstaller").callAttr("list_json").toString()
        val arr = org.json.JSONObject(text).optJSONArray("packages") ?: return emptyList()
        val out = ArrayList<Pair<String, String>>(arr.length())
        for (i in 0 until arr.length()) {
            val raw = arr.optString(i)
            val cut = raw.lastIndexOf('-')
            // dist-info 目录名形如 name-1.2.3，最后一段以数字开头才当版本号
            if (cut > 0 && raw.getOrNull(cut + 1)?.isDigit() == true) {
                out.add(raw.substring(0, cut) to raw.substring(cut + 1))
            } else {
                out.add(raw to "")
            }
        }
        return out
    }

    fun refreshPackages() {
        packagesLoading = true
        packagesMessage = ""
        Thread({
            var list: List<Pair<String, String>> = emptyList()
            var msg = ""
            try {
                ensurePy()
                list = readPackages()
            } catch (t: Throwable) {
                msg = Loc.t("读取失败：") + (t.message ?: t.javaClass.simpleName)
            }
            ui {
                packages = list
                packagesMessage = msg
                packagesLoading = false
            }
        }, "pkg-list").start()
    }

    fun installPackage(spec: String) {
        val want = spec.trim()
        if (want.isEmpty() || packagesLoading) return
        packagesLoading = true
        packagesMessage = Loc.t("正在安装 %s …", want)
        Thread({
            var msg = ""
            try {
                ensurePy()
                // 源由设置决定（自动 = 中文走清华、其它走 pypi.org）
                val out = com.chaquo.python.Python.getInstance()
                    .getModule("pyinstaller").callAttr("install", want, PkgSource.pipIndex()).toString()
                msg = org.json.JSONObject(out).optString("out", "").trim()
            } catch (t: Throwable) {
                msg = Loc.t("安装失败：") + (t.message ?: t.javaClass.simpleName)
            }
            val list = try {
                readPackages()
            } catch (_: Throwable) {
                packages
            }
            ui {
                packages = list
                packagesMessage = msg
                packagesLoading = false
            }
        }, "pkg-install").start()
    }

    fun uninstallPackage(name: String) {
        if (packagesLoading) return
        packagesLoading = true
        packagesMessage = Loc.t("正在卸载 %s …", name)
        Thread({
            var msg = ""
            try {
                ensurePy()
                com.chaquo.python.Python.getInstance()
                    .getModule("pyinstaller").callAttr("uninstall", name)
                msg = Loc.t("已卸载 %s", name)
            } catch (t: Throwable) {
                msg = Loc.t("卸载失败：") + (t.message ?: t.javaClass.simpleName)
            }
            val list = try {
                readPackages()
            } catch (_: Throwable) {
                packages
            }
            ui {
                packages = list
                packagesMessage = msg
                packagesLoading = false
            }
        }, "pkg-uninstall").start()
    }

    fun reloadExtensions() {
        Languages.reload()
        refreshTree()
        toast = Loc.t("扩展已重新加载")
    }

    fun closeDialog() {
        dialog = null
        dialogTarget = null
    }

    fun handleBack(): Boolean {
        if (dialog != null) {
            closeDialog()
            return true
        }
        if (showTerminal) {
            showTerminal = false
            return true
        }
        return false
    }

    // 放到最后：确保所有 Compose 状态属性都已初始化，避免 init 里访问到 null 委托
    init {
        session = newSession()
        loadSettings()
        val p = Projects.bootstrap()
        switchProject(p, persist = false)
    }
}