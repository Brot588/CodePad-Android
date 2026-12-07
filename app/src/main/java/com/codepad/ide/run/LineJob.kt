package com.codepad.ide.run

import com.codepad.ide.term.ConsoleInput
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 进程内 Python / JavaScript 的终端输入/回显桥。
 *
 * 它们跑在 App 进程里，没有 tty，所以由这里模拟一行一行的终端：
 * - 键盘字节先回显到终端（否则用户看不见自己敲了什么）；
 * - 回车把整行放进队列，Python 的 `_In.readline()` / JS 的 `readline()` 从队列里取；
 * - Ctrl+D 在空行时发 EOF，Ctrl+C 发一个中断标记。
 */
class LineJob(private val onEcho: (String) -> Unit) : ConsoleInput {

    /** 每次运行一个唯一 token，避免被顶掉的旧运行继续读写新任务的 stdin/stdout */
    val token: String = java.util.UUID.randomUUID().toString()

    private val lines = LinkedBlockingQueue<String>()
    private val current = StringBuilder()
    private val eofSent = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    /** LinkedBlockingQueue 不收 null，用终端里不可能输入的串当 EOF 哨兵 */
    private val eofMarker = "\u0000__CODEPAD_EOF__\u0000"

    @Volatile
    private var eof = false

    override fun write(data: ByteArray) {
        if (closed.get()) return
        val text = try {
            String(data, Charsets.UTF_8)
        } catch (_: Throwable) {
            return
        }
        for (ch in text) {
            when (ch) {
                '\r', '\n' -> {
                    onEcho("\r\n")
                    lines.offer(current.toString())
                    current.setLength(0)
                }
                '\u0008', '\u007f' -> {
                    if (current.isNotEmpty()) {
                        current.deleteCharAt(current.length - 1)
                        onEcho("\b \b")
                    }
                }
                '\u0003' -> {
                    onEcho("^C\r\n")
                    current.setLength(0)
                    lines.offer(CTRL_C)
                }
                '\u0004' -> {
                    if (current.isNotEmpty()) {
                        onEcho("\r\n")
                        lines.offer(current.toString())
                        current.setLength(0)
                    } else {
                        onEcho("\r\n")
                        sendEof()
                    }
                }
                else -> {
                    if (!ch.isISOControl()) {
                        current.append(ch)
                        onEcho(ch.toString())
                    }
                }
            }
        }
    }

    /** Python 的 sys.stdout / sys.stderr 走这里，实时进终端 */
    fun writeOutput(text: String) {
        if (text.isEmpty() || closed.get()) return
        // Python 只写 \n；xterm 没有开 convertEol，补成 \r\n
        val t = text.replace("\r\n", "\n").replace("\n", "\r\n")
        onEcho(t)
    }

    /** 阻塞读取一行（不含行尾换行）；返回 null 表示 EOF */
    fun readLine(): String? {
        if (eof) return null
        val line = try {
            lines.take()
        } catch (_: InterruptedException) {
            return null
        }
        if (line == eofMarker) {
            eof = true
            return null
        }
        return line
    }

    fun endInput() {
        sendEof()
    }

    fun close() {
        closed.set(true)
        sendEof()
    }

    private fun sendEof() {
        if (eofSent.compareAndSet(false, true)) lines.offer(eofMarker)
    }

    companion object {
        const val CTRL_C = "\u0003"
    }
}

