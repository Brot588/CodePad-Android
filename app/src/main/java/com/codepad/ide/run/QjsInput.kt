package com.codepad.ide.run

/**
 * 独立小库：给现有 libquickjsbridge.so 补上 __cp_readline / __cp_emit。
 *
 * 它只依赖 quickjsbridge 已经导出的 JS_* 符号，通过 DT_NEEDED 链接，
 * 所以不需要重新编译原来的 QuickJS（也就不会影响调试器）。
 */
object QjsInput {

    var loaded: Boolean = false
        private set

    init {
        loaded = try {
            // 先确保 quickjsbridge 已加载，qjsinput 的 DT_NEEDED 会复用它
            System.loadLibrary("quickjsbridge")
            System.loadLibrary("qjsinput")
            true
        } catch (t: Throwable) {
            false
        }
    }

    external fun nativeInstall(handle: Long)
}
