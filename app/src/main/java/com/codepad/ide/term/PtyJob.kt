package com.codepad.ide.term

import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch

/**
 * 前台任务 PTY：把编译产物直接跑在伪终端上，stdin / stdout / stderr 都是真 tty。
 *
 * 这样 `scanf()` / `fgets()` / `getchar()` 会等终端输入，而不是立刻读到 EOF；
 * `printf("请输入…")` 这类没有换行的提示也会按行缓冲立刻刷出来。
 * 终端里的按键通过 [write] 送进 master，tty 行规程负责回显、退格和 Ctrl+C。
 */
class PtyJob(
    private val fd: Int,
    private val pid: Int,
    private val onOutput: (ByteArray) -> Unit,
) : ConsoleInput {
    private val pfd: ParcelFileDescriptor? = try {
        ParcelFileDescriptor.adoptFd(fd)
    } catch (_: Throwable) {
        null
    }
    private val input: FileInputStream? = try {
        pfd?.let { FileInputStream(it.fileDescriptor) }
    } catch (_: Throwable) {
        null
    }
    private val output: FileOutputStream? = try {
        pfd?.let { FileOutputStream(it.fileDescriptor) }
    } catch (_: Throwable) {
        null
    }

    private val exitLatch = CountDownLatch(1)

    @Volatile
    private var exitCode = -1

    @Volatile
    private var closed = false

    @Volatile
    private var tailWasNewline = true

    private val reader: Thread = Thread({
        val buf = ByteArray(8192)
        try {
            while (true) {
                val n = input?.read(buf) ?: break
                if (n <= 0) break
                if (n == buf.size) onOutput(buf) else onOutput(buf.copyOf(n))
                tailWasNewline = buf[n - 1] == '\n'.code.toByte()
            }
        } catch (_: Throwable) {
            // 进程退出 / 主端关闭时 read 会返回 EIO，这里就是正常的结束路径
        }
    }, "pty-job-reader").also { it.isDaemon = true; it.start() }

    private val waiter: Thread? = if (pid > 0) {
        Thread({
            val code = try {
                Pty.waitFor(pid)
            } catch (_: Throwable) {
                -1
            }
            exitCode = code
            exitLatch.countDown()
        }, "pty-job-waiter").also { it.isDaemon = true; it.start() }
    } else {
        null
    }

    val isOpen: Boolean get() = !closed

    /** 终端里按下的字节（含回车/退格/Ctrl+C），原样送给前台程序 */
    override fun write(data: ByteArray) {
        if (closed) return
        try {
            output?.write(data)
            output?.flush()
        } catch (_: Throwable) {
        }
    }

    fun resize(cols: Int, rows: Int) {
        if (closed) return
        try {
            Pty.resize(fd, rows, cols)
        } catch (_: Throwable) {
        }
    }

    /** 等进程退出并返回退出码（只对 fork/exec 出来的任务有效） */
    fun waitForExit(): Int {
        if (pid <= 0) return -1
        exitLatch.await()
        return exitCode
    }

    /** 进程退出后 tty 里可能还有没读走的尾巴，等读取线程收完 */
    fun joinReader(ms: Long) {
        try {
            reader.join(ms)
        } catch (_: Throwable) {
        }
    }

    /** 程序最后一行有没有换行：没有的话结束提示会接在输出后面 */
    fun endsWithNewline(): Boolean = tailWasNewline

    fun close(kill: Boolean = false) {
        synchronized(this) {
            if (closed) return
            closed = true
            // 已经 waitpid 回收过的 pid 不能再 kill，否则可能杀到复用了这个号的进程
            if (kill && pid > 0 && exitLatch.count > 0L) {
                try {
                    Pty.kill(pid)
                } catch (_: Throwable) {
                }
            }
            try {
                pfd?.close()
            } catch (_: Throwable) {
            }
        }
    }
}
