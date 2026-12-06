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

    /** RSP 转义：$ # } * 需要转义为 } + (char XOR 0x20) */
    private fun escape(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when (ch) {
                '$', '#', '}', '*' -> {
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
                        if (b == '#'.code) break
                        // 处理 RSP 转义：} 后面跟的字符 XOR 0x20
                        if (b == '}'.code) {
                            val next = input.read()
                            if (next < 0) throw IOException("gdbserver 连接已关闭")
                            val unescaped = (next xor 0x20).toChar()
                            sb.append(unescaped)
                            checksum = (checksum + '}'.code + next) and 0xff
                        } else {
                            sb.append(b.toChar())
                            checksum = (checksum + b) and 0xff
                        }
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

    /** 读全部通用寄存器（g 包，RLE 解码后前 34 个 8 字节；aarch64 顺序 x0..x30, sp, pc, cpsr） */
    fun readRegisters(): LongArray? {
        val raw = send("g")
        if (raw.isEmpty() || raw[0] == 'E') return null
        val hex = decodeRle(raw)
        val count = minOf(34, hex.length / 16)
        if (count == 0) return null
        val regs = LongArray(count)
        for (i in 0 until count) {
            regs[i] = parseLittleEndian(hex.substring(i * 16, (i + 1) * 16))
        }
        return regs
    }

    fun readMemory(addr: Long, len: Int): ByteArray? {
        if (len <= 0) return null
        val reply = send("m%x,%x".format(addr, len))
        if (reply.isEmpty() || reply[0] == 'E') return null
        val hex = decodeRle(reply)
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

    /** GDB remote 的游程编码：c*<n> 表示把 c 再重复 (n-29) 次（c 本身已经出现一次） */
    private fun decodeRle(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '*' && sb.isNotEmpty() && i + 1 < text.length) {
                val count = text[i + 1].code - 29
                if (count > 0) {
                    val last = sb[sb.length - 1]
                    repeat(count) { sb.append(last) }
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
