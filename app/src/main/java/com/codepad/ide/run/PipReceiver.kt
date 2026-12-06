package com.codepad.ide.run

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.codepad.ide.App
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject
import java.io.File

/**
 * 终端里的 `pip` 命令只是一个壳：由 shell 发广播过来，这里用 App 进程里的
 * ChaquoPy 运行时真正执行安装，结果写进 files/pip.log，shell 再读出来显示。
 *
 * 之所以要绕这一圈：终端是独立 fork 出来的 /system/bin/sh，没有 Python 运行时，
 * 而 ChaquoPy 只能在 App 进程里初始化。
 */
class PipReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val cmd = intent.getStringExtra("cmd") ?: return
        val spec = intent.getStringExtra("spec") ?: ""
        val log = File(App.ctx.filesDir, "pip.log")
        // 先把 START 标记写掉，shell 那边才知道这一次的结果是新的
        try {
            log.writeText("__START__\n__OUT__\n")
        } catch (_: Throwable) {
        }

        Thread({
            var body = "{}"
            try {
                if (!Python.isStarted()) Python.start(AndroidPlatform(App.ctx))
                val py = Python.getInstance()
                body = when (cmd) {
                    "install" -> py.getModule("pyinstaller").callAttr("install", spec).toString()
                    "uninstall" -> py.getModule("pyinstaller").callAttr("uninstall", spec).toString()
                    "list" -> py.getModule("pyinstaller").callAttr("list_json").toString()
                    else -> "{\"out\":\"未知命令\",\"code\":1}"
                }
            } catch (t: Throwable) {
                body = "{\"out\":\"" + (t.message ?: t.javaClass.simpleName).replace("\"", "'") + "\",\"code\":1}"
            }
            val o = try {
                JSONObject(body)
            } catch (_: Throwable) {
                JSONObject().put("out", body).put("code", 1)
            }
            val out = o.optString("out", "")
            var code = o.optInt("code", 1)
            val text = if (cmd == "list") {
                val arr = o.optJSONArray("packages")
                val sb = StringBuilder()
                if (arr != null && arr.length() > 0) {
                    for (i in 0 until arr.length()) sb.append(arr.optString(i)).append('\n')
                } else {
                    sb.append("（还没有安装第三方包）\n")
                }
                code = 0
                sb.toString()
            } else {
                out
            }
            try {
                log.appendText(text)
                log.appendText("\n__DONE__" + code + "\n")
            } catch (_: Throwable) {
            }
        }, "pip-bridge").start()
    }
}
