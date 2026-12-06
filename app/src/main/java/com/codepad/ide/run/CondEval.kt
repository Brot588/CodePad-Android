package com.codepad.ide.run

/**
 * 断点条件 / 监视表达式的迷你求值器。
 *
 * 只做整数域：变量、十进制/十六进制数字、`+ - * /`、比较 `> >= < <= == !=`、
 * 逻辑 `&& || !`、括号。写 `i > 3`、`a == 0 && b != 1`、`(n % 2) == 0` 都够用。
 *
 * 变量值由调用方从 DWARF 变量表里数值化后传入；遇到未知变量返回 null，
 * 调用方按「条件不成立」处理（宁可不误停，也不要拦截用户）。
 */
object CondEval {

    fun eval(expr: String, vars: Map<String, Long>): Long? {
        if (expr.isBlank()) return null
        return try {
            val p = Parser(expr, vars)
            val v = p.orExpr()
            p.skipWs()
            if (p.atEnd()) v else null
        } catch (_: Throwable) {
            null
        }
    }

    /** 布尔语义：非 0 为真；无法求值返回 null */
    fun truth(expr: String, vars: Map<String, Long>): Boolean? {
        val v = eval(expr, vars) ?: return null
        return v != 0L
    }

    private class Parser(val s: String, val vars: Map<String, Long>) {
        var i = 0

        fun atEnd(): Boolean = i >= s.length

        fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun match(t: String): Boolean {
            skipWs()
            if (s.startsWith(t, i)) {
                i += t.length
                return true
            }
            return false
        }

        fun orExpr(): Long {
            var v = andExpr()
            while (match("||")) {
                val r = andExpr()
                v = if (v != 0L || r != 0L) 1 else 0
            }
            return v
        }

        fun andExpr(): Long {
            var v = cmpExpr()
            while (match("&&")) {
                val r = cmpExpr()
                v = if (v != 0L && r != 0L) 1 else 0
            }
            return v
        }

        fun cmpExpr(): Long {
            val a = addExpr()
            // 先匹配两字符运算符，避免 ">=" 被 ">" 吃掉
            for (op in listOf(">=", "<=", "==", "!=", ">", "<")) {
                if (match(op)) {
                    val b = addExpr()
                    return when (op) {
                        ">=" -> if (a >= b) 1L else 0L
                        "<=" -> if (a <= b) 1L else 0L
                        "==" -> if (a == b) 1L else 0L
                        "!=" -> if (a != b) 1L else 0L
                        ">" -> if (a > b) 1L else 0L
                        else -> if (a < b) 1L else 0L
                    }
                }
            }
            return a
        }

        fun addExpr(): Long {
            var v = mulExpr()
            while (true) {
                if (match("+")) v += mulExpr()
                else if (match("-")) v -= mulExpr()
                else break
            }
            return v
        }

        fun mulExpr(): Long {
            var v = unary()
            while (true) {
                if (match("*")) {
                    v *= unary()
                } else if (match("/")) {
                    val d = unary()
                    if (d == 0L) throw IllegalStateException("div0")
                    v /= d
                } else break
            }
            return v
        }

        fun unary(): Long {
            if (match("!")) return if (unary() == 0L) 1L else 0L
            if (match("-")) return -unary()
            return atom()
        }

        fun atom(): Long {
            skipWs()
            if (match("(")) {
                val v = orExpr()
                match(")")
                return v
            }
            val c = if (i < s.length) s[i] else throw IllegalStateException("eof")
            if (c.isDigit()) {
                val start = i
                while (i < s.length && (s[i].isLetterOrDigit() || s[i] == 'x' || s[i] == 'X')) i++
                val tok = s.substring(start, i)
                return if (tok.startsWith("0x", true)) {
                    tok.drop(2).toLongOrNull(16) ?: throw IllegalStateException("num")
                } else {
                    tok.toLongOrNull() ?: throw IllegalStateException("num")
                }
            }
            if (c.isLetter() || c == '_') {
                val start = i
                while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_' || s[i] == '.' || s[i] == '[')) i++
                val name = s.substring(start, i)
                // 直接命中；退一步去掉 Rust/C++ 命名空间前缀再试
                return vars[name]
                    ?: vars[name.substringAfterLast('.')]
                    ?: throw IllegalStateException("var")
            }
            throw IllegalStateException("token")
        }
    }
}
