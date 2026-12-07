package com.codepad.ide.run

/** QuickJS 的 C 侧通过 JNI 回调这里，实现 readline() 和实时输出 */
object JsIoBridge {

    @Volatile
    var job: LineJob? = null

    @JvmStatic
    fun write(text: String) {
        job?.writeOutput(text)
    }

    @JvmStatic
    fun readLine(): String? {
        val line = job?.readLine()
        // Ctrl+C 在 Python 侧是中断标记；JS 里按 EOF 处理，别把控制字符当输入
        return if (line == LineJob.CTRL_C) null else line
    }
}
