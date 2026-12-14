package com.codepad.ide.run

import java.io.BufferedInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.Socket

/**
 * 极简 GDB Remote Serial Protocol 客户端（够用版）：
 * qSupported / ? / Z0 / z0 / c / s / g / m / k
 *
 * 单步是「一条条指令」走的，所以读寄存器（g）和读 PC 会被频繁调用，
 * 这里都按 gdbserver 的原始回包处理（含 RLE 解码）。
 */
class GdbClient(private val socket: Socket) {

    private val input = BufferedInputStream(socket.getInputStream())
    private val out: OutputStream = socket.getOutputStream()

    /** 目标进程自己往 RSP 通道写的输出（O 包），一般走 PTY，这里兜底 */
    @Volatile
    var onConsole: ((String) -> Unit)? = null

    /** 最后一次发送的包，用于 NAK 重传 */
    private var lastPacket: String = ""

    private fun checksum(s: String): Int {
        var sum = 0
        for (ch in s) sum = (sum + ch.code) and 0xff
        return sum
    }

    /** RSP 转义：$ # } 需要转义为 } + (char XOR 0x20)。'*' 是 RLE 标记，不参与转义 */
    private fun escape(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when (ch) {
                '$', '#', '}' -> {
                    sb.append('}')
                    sb.append((ch.code xor 0x20).toChar())
                }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun send(command: String): String {
        val escaped = escape(command)
        val packet = "$$escaped#%02x".format(checksum(escaped))
        lastPacket = packet
        out.write(packet.toByteArray(Charsets.US_ASCII))
        out.flush()
        return readPacket()
    }

    /** NAK 重传：重新发送上一个包 */
    private fun resend() {
        if (lastPacket.isNotEmpty()) {
            out.write(lastPacket.toByteArray(Charsets.US_ASCII))
            out.flush()
        }
    }

    /** 读一个「真正的回复」：跳过 O 包（目标输出）和 % 通知包 */
    private fun readPacket(): String {
        while (true) {
            val body = readRawPacket()
            when {
                // 注意 "OK" 是标准回复，不是 O 包（O 包后面跟的是十六进制）
                body.startsWith("O") && body != "OK" -> {
                    onConsole?.invoke(hexToText(body.substring(1)))
                }
                body.startsWith("%") -> {
                    // 通知包（例如线程创建/退出），这里不需要
                }
                else -> return body
            }
        }
    }

    private fun readRawPacket(): String {
        while (true) {
            val c = input.read()
            if (c < 0) throw IOException("gdbserver 连接已关闭")
            when (c) {
                '+'.code -> continue
                '-'.code -> {
                    // 收到 NAK，重传上一个包
                    resend()
                    continue
                }
                '$'.code -> {
                    val sb = StringBuilder()
                    var checksum = 0
                    while (true) {
                        val b = input.read()
                        if (b < 0) throw IOException("gdbserver 连接已关闭")
                        // 转义必须优先判断：} 后面跟的字节可能正好是 '#'
                        if (b == '}'.code) {
                            val next = input.read()
                            if (next < 0) throw IOException("gdbserver 连接已关闭")
                            sb.append((next xor 0x20).toChar())
                            checksum = (checksum + '}'.code + next) and 0xff
                            continue
                        }
                        if (b == '#'.code) break
                        sb.append(b.toChar())
                        checksum = (checksum + b) and 0xff
                    }
                    // 读取校验和（2 个十六进制字符）
                    val c1 = input.read()
                    val c2 = input.read()
                    if (c1 < 0 || c2 < 0) throw IOException("gdbserver 连接已关闭")
                    val expected = try {
                        ((c1.toChar().digitToInt(16) shl 4) or c2.toChar().digitToInt(16))
                    } catch (_: Throwable) {
                        -1
                    }
                    if (expected >= 0 && expected != checksum) {
                        // 校验和不匹配，发送 NAK 请求重传
                        out.write('-'.code)
                        out.flush()
                        continue
                    }
                    out.write('+'.code)
                    out.flush()
                    return sb.toString()
                }
                else -> continue
            }
        }
    }

    /** 单独读一个寄存器（p 包）。不依赖 g 包的寄存器顺序，用于拿 x30 / pc 这类关键值 */
    fun readRegister(index: Int): Long? {
        val reply = send("p%x".format(index))
        if (reply.isEmpty() || reply[0] == 'E') return null
        val hex = decodeRle(reply)
        if (hex.length < 16) return null
        val head = hex.substring(0, 16)
        val value = parseLittleEndian(head)
        // -1 既是解析失败也是全 F 的值，用原文区分
        if (value == -1L && head.lowercase() != "ffffffffffffffff") return null
        return value
    }

    /** 读全部通用寄存器（g 包，RLE 解码后前 34 个 8 字节；aarch64 顺序 x0..x30, sp, pc, cpsr） */
    fun readRegisters(): LongArray? {
        val raw = send("g")
        if (raw.isEmpty() || raw[0] == 'E') return null
        // RLE 的「重复次数是否包含原字符」在不同 gdbserver 实现上差 1，
        // 靠「解码后长度必须是 16 的整数倍」自动挑对的那个
        val a = decodeRle(raw, inclusive = false)
        val b = decodeRle(raw, inclusive = true)
        val hex = when {
            a.length % 16 == 0 && b.length % 16 != 0 -> a
            b.length % 16 == 0 && a.length % 16 != 0 -> b
            a.length == b.length -> a
            a.length % 16 == 0 -> a
            b.length % 16 == 0 -> b
            else -> a
        }
        android.util.Log.d(
            "CodePadRSP",
            "g-raw=" + raw.length + " a=" + a.length + " b=" + b.length + " use=" + hex.length,
        )
        val count = minOf(34, hex.length / 16)
        if (count == 0) return null
        val regs = LongArray(count)
        for (i in 0 until count) {
            regs[i] = parseLittleEndian(hex.substring(i * 16, (i + 1) * 16))
        }
        return regs
    }

    /**
     * 解析 T / S 停止包里附带的寄存器（`reg:value;reg:value;…`）。
     *
     * gdbserver 在断点/单步停止时已经把常用寄存器塞进停止包了，
     * 直接用可以省掉一次 `g` 往返，也避免 `g` 包失败时完全拿不到 PC。
     * value 是可能经过 RLE 压缩的小端十六进制串（例如 `d0def* 7f0*"`）。
     *
     * 注意：不能用 split(";") —— RLE 的计数字符是任意 ASCII，
     * 计数字符本身可能正好是 ';' 或 ':'，切分会把寄存器值截断。
     */
    fun parseStopRegisters(reply: String): LongArray? {
        val isStop = reply.startsWith("T") || reply.startsWith("S")
        if (!isStop || reply.length < 4) return null
        // "T05" 之后才是寄存器列表
        val body = reply.substring(3)
        if (body.isEmpty()) return null
        val values = HashMap<Int, Long>()
        var maxIndex = -1

        var i = 0
        while (i < body.length) {
            // 逐字段扫描，'*' 后面的计数字符无条件吞掉（可能是 ';' ':' 等分隔符）
            val field = StringBuilder()
            while (i < body.length) {
                val c = body[i]
                if (c == '*') {
                    field.append(c)
                    if (i + 1 < body.length) {
                        field.append(body[i + 1])
                        i += 2
                    } else {
                        i++
                    }
                    continue
                }
                if (c == ';') {
                    i++
                    break
                }
                field.append(c)
                i++
            }
            val text = field.toString()
            val colon = text.indexOf(':')
            if (colon <= 0) continue
            val index = text.substring(0, colon).toIntOrNull(16) ?: continue
            // 寄存器号有上下界：越界（例如 "ffffffff" 被解析成 -1）会让下面的数组写入越界崩溃
            if (index < 0 || index > 4095) continue
            val hex = decodeRle(text.substring(colon + 1))
            // 每个寄存器 8 字节 = 16 个十六进制字符，长度不够说明是短寄存器（如 cpsr），跳过
            if (hex.length < 16) continue
            val head = hex.substring(0, 16)
            val value = parseLittleEndian(head)
            if (value == -1L && head.lowercase() != "ffffffffffffffff") continue
            values[index] = value
            if (index > maxIndex) maxIndex = index
        }

        if (values.isEmpty()) return null
        val regs = LongArray(maxIndex + 1)
        for ((index, value) in values) regs[index] = value
        return regs
    }

    fun readMemory(addr: Long, len: Int): ByteArray? {
        if (len <= 0) return null
        // 上限护栏：异常的长度（来自损坏的 DWARF）会把缓冲区撑爆
        if (len > 1 shl 20) return null
        val reply = send("m%x,%x".format(addr, len))
        if (reply.isEmpty() || reply[0] == 'E') return null
        val want = len * 2
        // 内存回复也可能经过 RLE 压缩，用「解码后长度必须等于请求字节数的两倍」挑语义
        var hex = decodeRle(reply, inclusive = false)
        if (hex.length != want) {
            val alt = decodeRle(reply, inclusive = true)
            if (alt.length == want) hex = alt
        }
        android.util.Log.d(
            "CodePadRSP",
            "m-reply len=" + reply.length + " want=" + want + " got=" + hex.length,
        )
        val n = minOf(len, hex.length / 2)
        if (n <= 0) return null
        val out = ByteArray(n)
        for (i in 0 until n) {
            val b = hex.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null
            out[i] = b.toByte()
        }
        return out
    }

    fun readLong(addr: Long): Long? {
        val bytes = readMemory(addr, 8) ?: return null
        var v = 0L
        for (i in 0 until 8) v = v or ((bytes[i].toLong() and 0xff) shl (8 * i))
        return v
    }

    /**
     * GDB remote 的游程编码：c*<n> 表示把 c 再重复若干次，计数字符 n = 重复次数 + 29。
     *
     * inclusive = false：规范语义，计数值是「额外重复次数」（原字符已写过一次）；
     * inclusive = true：部分实现把计数值当作「总次数」，需要少重复一次。
     */
    private fun decodeRle(text: String, inclusive: Boolean = false): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '*' && sb.isNotEmpty() && i + 1 < text.length) {
                val n = text[i + 1].code - 29
                val extra = if (inclusive) n - 1 else n
                if (extra > 0) {
                    val last = sb[sb.length - 1]
                    repeat(extra) { sb.append(last) }
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun hexToText(hex: String): String {
        val bytes = ByteArray(hex.length / 2)
        var i = 0
        var n = 0
        while (i + 1 < hex.length) {
            val b = hex.substring(i, i + 2).toIntOrNull(16) ?: break
            bytes[n++] = b.toByte()
            i += 2
        }
        return String(bytes, 0, n, Charsets.UTF_8)
    }

    private fun parseLittleEndian(hex: String): Long {
        var value = 0L
        var i = 0
        var byteIndex = 0
        while (i + 1 < hex.length && byteIndex < 8) {
            val b = hex.substring(i, i + 2).toIntOrNull(16) ?: return -1
            value = value or (b.toLong() shl (8 * byteIndex))
            i += 2
            byteIndex++
        }
        return if (byteIndex == 0) -1 else value
    }

    fun close() {
        try {
            input.close()
        } catch (_: Throwable) {
        }
        try {
            out.close()
        } catch (_: Throwable) {
        }
        try {
            socket.close()
        } catch (_: Throwable) {
        }
    }
}
