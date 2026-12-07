package com.codepad.ide.run

/**
 * Python 侧通过 Chaquopy 的 `jclass("com.codepad.ide.run.PyIoBridge")`
 * 调用这里的静态方法，实现实时 stdout 和阻塞式 stdin。
 *
 * 每个任务带一个 token：被停止/顶掉的旧 Python 线程即使还在跑，
 * 也不会再抢到新任务的输入输出。
 */
object PyIoBridge {

    @Volatile
    var job: LineJob? = null

    @JvmStatic
    fun write(token: String, text: String) {
        val j = job
        if (j != null && j.token == token) j.writeOutput(text)
    }

    @JvmStatic
    fun readLine(token: String): String? {
        val j = job
        if (j == null || j.token != token) return null
        return j.readLine()
    }
}
