package com.codepad.ide.run

import android.util.Base64

/**
 * QuickJS 绑定：一个体积很小、启动极快、支持 ES2020 的 JS 引擎。
 */
object QuickJs {

    var loaded: Boolean = false
        private set

    init {
        loaded = try {
            System.loadLibrary("quickjsbridge")
            true
        } catch (t: Throwable) {
            false
        }
    }

    external fun nativeCreate(): Long

    external fun nativeEval(handle: Long, code: String, filename: String): String

    external fun nativeDestroy(handle: Long)

    external fun nativeDebugStart(file: String, breakpoints: String)

    external fun nativeDebugStop()

    /** 带断点执行：暂停/继续由 C 侧通过 DebugBridge 与 UI 交互 */
    fun evalDebug(code: String, filename: String, breakpoints: String): String {
        nativeDebugStart(filename, breakpoints)
        val h = nativeCreate()
        return try {
            nativeEval(h, code, filename)
        } finally {
            try {
                nativeDestroy(h)
            } catch (_: Throwable) {
            }
            nativeDebugStop()
        }
    }

    fun eval(code: String, filename: String): String {
        val h = nativeCreate()
        return try {
            if (QjsInput.loaded) {
                try {
                    QjsInput.nativeInstall(h)
                    nativeEval(h, PRELUDE, "<codepad-prelude>")
                } catch (_: Throwable) {
                }
            }
            nativeEval(h, code, filename)
        } finally {
            try {
                nativeDestroy(h)
            } catch (_: Throwable) {
            }
        }
    }

    fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    /**
     * 在用户代码之前单独 eval 一遍，这样不会改变用户文件的行号。
     * print / console.* 走 __cp_emit 实时进终端，readline / prompt 走阻塞式输入。
     */
    private const val PRELUDE = """
(function () {
  var fmt = function (a) {
    var out = [];
    for (var i = 0; i < a.length; i++) {
      var v = a[i];
      out.push(typeof v === 'string' ? v : String(v));
    }
    return out.join(' ');
  };
  globalThis.print = function () { __cp_emit(fmt(arguments) + '\n'); };
  globalThis.console = {
    log: globalThis.print,
    info: globalThis.print,
    warn: globalThis.print,
    error: globalThis.print,
    debug: globalThis.print
  };
  globalThis.readline = function () { return __cp_readline(); };
  globalThis.prompt = function (msg) {
    if (msg !== undefined && msg !== null) __cp_emit(String(msg));
    return __cp_readline();
  };
  globalThis.input = function (msg) { return globalThis.prompt(msg); };
})();
"""
}
