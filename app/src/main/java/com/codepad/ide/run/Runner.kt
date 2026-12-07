package com.codepad.ide.run

import com.codepad.ide.Loc

import android.util.Log
import com.codepad.ide.App
import com.codepad.ide.ext.LangSpec
import com.codepad.ide.ext.RunKind
import com.codepad.ide.term.ConsoleInput
import com.codepad.ide.term.Pty
import com.codepad.ide.term.PtyJob
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 运行器：按语言把源码交给对应的运行时，输出直接汇入底部终端。
 *
 * 编译类语言（C / C++ / Rust / Shell）最终都跑在独立 PTY 上，
 * 这样程序的 stdin 是真正的终端：scanf/fgets 能等到键盘输入，
 * 没有换行的提示符也会立即显示。Python 走 Java 桥接的 stdin/stdout。
 */
class Runner(
    private val sink: (String) -> Unit,
    private val sinkBytes: (ByteArray) -> Unit = { sink(String(it, Charsets.UTF_8)) },
    /** 前台任务开始/结束时通知 UI（用于把 ▶ 换成 ■ 停止按钮） */
    private val onJobChanged: (Boolean) -> Unit = {},
    /** 一次运行结束时通知外层（用于让交互 shell 重新打印提示符） */
    private val onRunFinished: () -> Unit = {},
) {

    private val cyan = "\u001b[38;5;39m"
    private val green = "\u001b[38;5;41m"
    private val red = "\u001b[38;5;203m"
    private val dim = "\u001b[38;5;244m"
    private val reset = "\u001b[0m"

    @Volatile
    private var shellProcess: Process? = null

    /** 当前正在运行的前台任务（PTY）；终端输入优先转给它 */
    @Volatile
    private var job: PtyJob? = null

    /** 当前在跑的 Python / JavaScript 任务；stdin 通过 Java 桥接 */
    @Volatile
    internal var pyJob: LineJob? = null

    @Volatile
    internal var jsJob: LineJob? = null

    val currentJob: PtyJob? get() = job

    /** 当前应该接收键盘输入的任务 */
    val currentInput: ConsoleInput?
        get() = job ?: pyJob ?: jsJob

    /** 终端当前行列，任务 PTY 启动时按这个尺寸建 */
    @Volatile
    var jobCols: Int = 80

    @Volatile
    var jobRows: Int = 24

    val canStop: Boolean
        get() = shellProcess?.isAlive == true || job != null || pyJob != null || jsJob != null

    fun stop() {
        try {
            shellProcess?.destroyForcibly()
        } catch (_: Throwable) {
        }
        shellProcess = null
        val j = job
        job = null
        try {
            j?.close(kill = true)
        } catch (_: Throwable) {
        }
        val p = pyJob
        pyJob = null
        try {
            p?.endInput()
        } catch (_: Throwable) {
        }
        if (p != null && PyIoBridge.job === p) PyIoBridge.job = null
        val js = jsJob
        jsJob = null
        try {
            js?.endInput()
        } catch (_: Throwable) {
        }
        if (js != null && JsIoBridge.job === js) JsIoBridge.job = null
        if (j != null || p != null || js != null) onJobChanged(false)
    }

    fun resizeJob(cols: Int, rows: Int) {
        if (cols < 10 || rows < 2) return
        jobCols = cols
        jobRows = rows
        job?.resize(cols, rows)
    }

    fun run(file: File, lang: LangSpec, content: String) {
        // 一次只保留一个前台任务：旧任务还在跑就先结束，避免两个程序抢终端输入
        stop()
        sink("$cyan▶ ${lang.name} · ${file.name}$reset\r\n")

        when (lang.runKind) {
            RunKind.PYTHON -> runPython(file)
            RunKind.JAVASCRIPT -> runJs(content, file)
            RunKind.C -> runC(content, file)
            RunKind.CPP -> runCpp(file)
            RunKind.RUST -> runRust(file)
            RunKind.SHELL -> runShell("sh " + shq(file.absolutePath), file.parentFile, file)
            RunKind.COMMAND -> {
                val template = lang.command
                if (template.isNullOrBlank()) {
                    unavailable(lang)
                } else {
                    val cmd = template
                        .replace("\$FILE", shq(file.absolutePath))
                        .replace("\$DIR", shq((file.parentFile ?: App.ctx.filesDir).absolutePath))
                        .replace("\$NAME", file.nameWithoutExtension)
                    runShell(cmd, file.parentFile, file)
                }
            }
            RunKind.WEB -> sink("${dim}" + Loc.t("HTML 请在编辑器里点 ▶ 预览") + "$reset\r\n")
            RunKind.NONE -> unavailable(lang)
        }
    }

    fun runShellCommand(cmd: String, cwd: File) {
        runShell(cmd, cwd, null)
    }

    // ---------------------------------------------------------------- Python

    private val pythonStarted = AtomicBoolean(false)

    fun ensurePython(): Python {
        if (!pythonStarted.get()) {
            synchronized(pythonStarted) {
                if (!pythonStarted.get()) {
                    if (!Python.isStarted()) {
                        Python.start(AndroidPlatform(App.ctx))
                    }
                    pythonStarted.set(true)
                }
            }
        }
        return Python.getInstance()
    }

    private fun runPython(file: File) {
        Thread({
            val start = System.currentTimeMillis()
            val pyTask = LineJob { text -> sink(text) }
            pyJob = pyTask
            PyIoBridge.job = pyTask
            onJobChanged(true)
            try {
                val py = ensurePython()
                // 让运行时安装的第三方包（files/py-site）进入 sys.path
                try {
                    py.getModule("pyinstaller").callAttr("ensure_on_path")
                } catch (_: Throwable) {
                }
                val json = py.getModule("runner")
                    .callAttr("run_file", file.absolutePath, pyTask.token)
                    .toString()
                val o = JSONObject(json)
                // 正常情况输出已经实时写进终端，out 只作为兜底
                val out = o.optString("out", "")
                if (out.isNotEmpty()) sink(out.replace("\n", "\r\n"))
                val code = o.optInt("code", 0)
                finish(code, System.currentTimeMillis() - start)
            } catch (t: Throwable) {
                Log.w("CodePad", "python failed", t)
                sink("$red${t.javaClass.simpleName}: ${t.message ?: ""}$reset\r\n")
                finish(1, System.currentTimeMillis() - start)
            } finally {
                if (PyIoBridge.job === pyTask) PyIoBridge.job = null
                if (pyJob === pyTask) pyJob = null
                pyTask.close()
                onJobChanged(false)
            }
        }, "run-python").start()
    }

    // ------------------------------------------------------------ JavaScript

    private fun runJs(content: String, file: File) {
        Thread({
            val start = System.currentTimeMillis()
            val task = LineJob { text -> sink(text) }
            jsJob = task
            JsIoBridge.job = task
            onJobChanged(true)
            try {
                if (!QuickJs.loaded) {
                    sink("${red}" + Loc.t("JavaScript 运行时未加载 (libquickjsbridge.so)") + "$reset\r\n")
                    finish(1, 0)
                    return@Thread
                }
                val json = QuickJs.eval(content, file.name)
                val o = JSONObject(json)
                // 正常情况已经通过 __cp_emit 实时输出，out 只作为兜底
                val out = o.optString("out", "")
                if (out.isNotEmpty()) sink(out.replace("\n", "\r\n"))
                val err = o.optString("error", "")
                if (err.isNotEmpty()) {
                    sink("$red$err$reset\r\n")
                    finish(1, System.currentTimeMillis() - start)
                } else {
                    finish(0, System.currentTimeMillis() - start)
                }
            } catch (t: Throwable) {
                sink("$red${t.message ?: t.javaClass.simpleName}$reset\r\n")
                finish(1, System.currentTimeMillis() - start)
            } finally {
                if (JsIoBridge.job === task) JsIoBridge.job = null
                if (jsJob === task) jsJob = null
                task.close()
                onJobChanged(false)
            }
        }, "run-js").start()
    }

    // ------------------------------------------------------------------- C

    private fun runC(content: String, file: File) {
        val cmakeRoot = CToolchain.cmakeRootOf(file)
        if (cmakeRoot != null) {
            runCmakeProject(file, cmakeRoot)
            return
        }
        Thread({
            val start = System.currentTimeMillis()
            try {
                if (!CToolchain.isReady() && !CToolchain.ensure { m -> sink("$dim$m$reset\r\n") }) {
                    // 仓库不含 assets/*.zip 时仍然让单文件 C 能跑；TCC 在 App 进程内执行，
                    // 没有 tty，所以这条兜底路径读不到键盘输入。
                    sink("${dim}" + Loc.t("C 工具链不可用，退回内置 TCC（该模式不支持 scanf 等终端输入）") + "$reset\r\n")
                    runCTcc(content, file, start)
                    return@Thread
                }
                val buildDir = File(App.ctx.filesDir, "build").apply { mkdirs() }
                val exe = File(buildDir, file.nameWithoutExtension + ".c.bin")
                val (ok, out) = CToolchain.compile(file, exe)
                if (out.isNotBlank()) sink(out.replace("\n", "\r\n"))
                if (!ok || !exe.isFile) {
                    finish(1, System.currentTimeMillis() - start)
                    return@Thread
                }
                exe.setExecutable(true, false)
                val rc = runInPty(listOf(exe.absolutePath), file.parentFile, CToolchain.cmakeEnv())
                finish(rc, System.currentTimeMillis() - start)
            } catch (t: Throwable) {
                Log.w("CodePad", "run C failed", t)
                sink("$red${t.message ?: t.javaClass.simpleName}$reset\r\n")
                finish(1, System.currentTimeMillis() - start)
            } finally {
                shellProcess = null
            }
        }, "run-c").start()
    }

    /** 没有内置 clang 工具链时的兜底：进程内 TCC JIT（无 tty，仅适合不需要输入的程序） */
    private fun runCTcc(content: String, file: File, start: Long) {
        try {
            if (!Tcc.loaded) {
                sink("${red}" + Loc.t("C 运行时未加载 (libtccbridge.so)。") + "$reset\r\n")
                finish(1, System.currentTimeMillis() - start)
                return
            }
            val json = Tcc.compileAndRun(content, file.name, App.tccIncludeDir().absolutePath)
            val o = JSONObject(json)
            val out = o.optString("out", "")
            if (out.isNotEmpty()) sink(out.replace("\n", "\r\n"))
            val err = o.optString("error", "")
            if (err.isNotEmpty()) sink("$red$err$reset\r\n")
            finish(o.optInt("code", 0), System.currentTimeMillis() - start)
        } catch (t: Throwable) {
            sink("$red${t.message ?: t.javaClass.simpleName}$reset\r\n")
            finish(1, System.currentTimeMillis() - start)
        }
    }

    /** 有 CMakeLists.txt 的工程：cmake 配置 + 构建，然后运行产物 */
    private fun runCmakeProject(file: File, root: File) {
        Thread({
            val start = System.currentTimeMillis()
            try {
                val exe = CToolchain.buildCmake(root) { line -> sink(line + "\r\n") }
                if (exe == null) {
                    finish(1, System.currentTimeMillis() - start)
                    return@Thread
                }
                val rc = runInPty(listOf(exe.absolutePath), root, CToolchain.cmakeEnv())
                finish(rc, System.currentTimeMillis() - start)
            } catch (t: Throwable) {
                sink("$red${t.message ?: t.javaClass.simpleName}$reset\r\n")
                finish(1, System.currentTimeMillis() - start)
            } finally {
                shellProcess = null
            }
        }, "run-cmake").start()
    }
    private fun runCpp(file: File) {
        val cmakeRoot = CToolchain.cmakeRootOf(file)
        if (cmakeRoot != null) {
            runCmakeProject(file, cmakeRoot)
            return
        }
        Thread({
            val start = System.currentTimeMillis()
            try {
                if (!CToolchain.isReady() && !CToolchain.ensure { m -> sink("$dim$m$reset\r\n") }) {
                    finish(1, System.currentTimeMillis() - start)
                    return@Thread
                }
                val buildDir = File(App.ctx.filesDir, "build").apply { mkdirs() }
                val exe = File(buildDir, file.nameWithoutExtension + ".cpp.bin")
                val (ok, out) = CToolchain.compileCpp(file, exe)
                if (out.isNotBlank()) sink(out.replace("\n", "\r\n"))
                if (!ok || !exe.isFile) {
                    finish(1, System.currentTimeMillis() - start)
                    return@Thread
                }
                exe.setExecutable(true, false)
                val rc = runInPty(listOf(exe.absolutePath), file.parentFile, CToolchain.cmakeEnv())
                finish(rc, System.currentTimeMillis() - start)
            } catch (t: Throwable) {
                sink("$red${t.message ?: t.javaClass.simpleName}$reset\r\n")
                finish(1, System.currentTimeMillis() - start)
            } finally {
                shellProcess = null
            }
        }, "run-cpp").start()
    }
    // ----------------------------------------------------------------- Rust

    private fun cargoProjectRoot(file: File): File? {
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

    /** 跑一个进程并把输出实时灌进终端，返回退出码 */
    private fun streamProcess(cmd: List<String>, cwd: File?, env: Map<String, String>): Int {
        val pb = ProcessBuilder(cmd)
        if (cwd != null) pb.directory(cwd)
        pb.redirectErrorStream(true)
        pb.environment().putAll(env)
        val p = pb.start()
        shellProcess = p
        p.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line -> sink(line + "\r\n") }
        }
        return p.waitFor()
    }

    private fun runRust(file: File) {
        Thread({
            val start = System.currentTimeMillis()
            try {
                if (!CToolchain.isReady()) {
                    sink("${dim}" + Loc.t("准备 C 工具链（Rust 链接复用 clang/lld）…") + "$reset\r\n")
                    if (!CToolchain.ensure { msg -> sink("$dim$msg$reset\r\n") }) {
                        finish(1, System.currentTimeMillis() - start)
                        return@Thread
                    }
                }
                if (!CToolchain.isRustReady()) {
                    if (!CToolchain.ensureRust { msg -> sink("$dim$msg$reset\r\n") }) {
                        finish(1, System.currentTimeMillis() - start)
                        return@Thread
                    }
                }
                val env = CToolchain.toolEnv()

                // 有 Cargo.toml 就走 cargo，否则单文件 rustc
                val cargoRoot = cargoProjectRoot(file)
                if (cargoRoot != null) {
                    val rc = runInPty(
                        listOf(File(CToolchain.root, "bin/cargo").absolutePath, "run", "--quiet"),
                        cargoRoot,
                        env,
                    )
                    finish(rc, System.currentTimeMillis() - start)
                    return@Thread
                }

                val buildDir = File(App.ctx.filesDir, "build").apply { mkdirs() }
                val exe = File(buildDir, file.nameWithoutExtension + ".rs.bin")
                buildDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith(exe.name + ".")) f.deleteRecursively()
                }
                file.parentFile?.listFiles()?.forEach { f ->
                    if (f.name.startsWith(file.nameWithoutExtension + "_rs")) f.deleteRecursively()
                }
                val code = streamProcess(
                    listOf(
                        File(CToolchain.root, "bin/rustc").absolutePath,
                        "--edition", "2021",
                        "-C", "linker=" + CToolchain.rustLinkerScript().absolutePath,
                        "-o", exe.absolutePath,
                        file.absolutePath,
                    ),
                    file.parentFile,
                    env,
                )
                if (code != 0 || !exe.isFile) {
                    sink("${red}" + Loc.t("编译失败（退出码 %s）", code) + "$reset\r\n")
                    finish(1, System.currentTimeMillis() - start)
                    return@Thread
                }
                exe.setExecutable(true, false)
                val rc = runInPty(listOf(exe.absolutePath), file.parentFile, env)
                finish(rc, System.currentTimeMillis() - start)
            } catch (t: Throwable) {
                sink("$red${t.message ?: t.javaClass.simpleName}$reset\r\n")
                finish(1, System.currentTimeMillis() - start)
            } finally {
                shellProcess = null
            }
        }, "run-rust").start()
    }

    // --------------------------------------------------------------- Shell

    private fun runShell(cmd: String, cwd: File?, file: File?) {
        Thread({
            val start = System.currentTimeMillis()
            try {
                val env = mapOf(
                    "HOME" to App.ctx.filesDir.absolutePath,
                    "PATH" to "${App.ctx.filesDir.absolutePath}/bin:${CToolchain.root.absolutePath}/bin:/system/bin:/system/xbin",
                    "TMPDIR" to App.ctx.cacheDir.absolutePath,
                    "TERM" to "xterm-256color",
                    "LANG" to "C.UTF-8",
                )
                val code = runInPty(listOf("/system/bin/sh", "-c", cmd), cwd, env)
                finish(code, System.currentTimeMillis() - start)
            } catch (t: Throwable) {
                sink("$red${t.message ?: t.javaClass.simpleName}$reset\r\n")
                finish(1, System.currentTimeMillis() - start)
            } finally {
                shellProcess = null
            }
        }, "run-shell").start()
    }

    // -------------------------------------------------------------- helpers

    /** 环境变量合并成 PTY 需要的 "K=V" 数组 */
    private fun envArray(extra: Map<String, String>): Array<String> {
        val env = LinkedHashMap<String, String>()
        env["HOME"] = App.ctx.filesDir.absolutePath
        env["PATH"] = "${App.ctx.filesDir.absolutePath}/bin:${CToolchain.root.absolutePath}/bin:/system/bin:/system/xbin"
        // 终端里直接调 clang / cargo / gdbserver 时也要找得到工具链的 so
        env["LD_LIBRARY_PATH"] = CToolchain.libPath()
        env["TMPDIR"] = App.ctx.cacheDir.absolutePath
        env["TERM"] = "xterm-256color"
        env["LANG"] = "C.UTF-8"
        env.putAll(extra)
        return env.map { (k, v) -> "$k=$v" }.toTypedArray()
    }

    /** 在独立 PTY 里 fork/exec 一个程序，返回 fd + pid */
    private fun startJob(cmd: List<String>, cwd: File?, env: Map<String, String>): PtyJob? {
        if (!Pty.loaded || cmd.isEmpty()) return null
        val argv = cmd.toTypedArray()
        val res = try {
            Pty.start(
                argv[0],
                argv,
                (cwd ?: App.ctx.filesDir).absolutePath,
                envArray(env),
                jobRows,
                jobCols,
            )
        } catch (t: Throwable) {
            Log.w("CodePad", "pty start failed", t)
            null
        } ?: return null
        val parts = res.split(":")
        val fd = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val pid = parts.getOrNull(1)?.toIntOrNull() ?: return null
        return PtyJob(fd, pid) { bytes -> sinkBytes(bytes) }
    }

    /**
     * 把一个可执行文件跑在 PTY 上：输出实时进终端，键盘输入转给程序（scanf 能用了）。
     * PTY 不可用时退回原来的管道方式，程序照常跑，只是读不到键盘输入。
     */
    private fun runInPty(cmd: List<String>, cwd: File?, env: Map<String, String>): Int {
        val t = startJob(cmd, cwd, env)
        if (t == null) {
            sink("${dim}" + Loc.t("PTY 不可用，程序将以无终端方式运行（scanf 等输入不可用）") + "$reset\r\n")
            return streamProcess(cmd, cwd, env)
        }
        job = t
        onJobChanged(true)
        return try {
            val code = t.waitForExit()
            // 进程退出后 tty 里可能还有一点尾巴，等读取线程收完再打印结束行
            t.joinReader(600)
            if (!t.endsWithNewline()) sink("\r\n")
            code
        } finally {
            if (job === t) job = null
            onJobChanged(false)
            t.close()
        }
    }

    private fun finish(code: Int, ms: Long) {
        val color = if (code == 0) green else red
        sink("$color" + Loc.t("● 进程结束，退出码 %s", code) + "$reset$dim  (${ms}ms)$reset\r\n")
        // 程序是在独立 PTY / 进程内跑的，交互 shell 的提示符不会自己回来；
        // 这里让 shell 重新打印一次 PS1，终端看起来才像“跑完回到提示符”。
        try {
            onRunFinished()
        } catch (_: Throwable) {
        }
    }

    private fun unavailable(lang: LangSpec) {
        sink("$red" + Loc.t("%s 暂无可用的内置运行时。", lang.name) + "$reset\r\n")
        when (lang.id) {

            else -> sink("${dim}" + Loc.t("可以为该语言编写扩展 manifest，指定 run 命令。") + "$reset\r\n")
        }
    }

    private fun shq(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
