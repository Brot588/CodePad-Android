package com.codepad.ide.run

import com.codepad.ide.App
import com.codepad.ide.Loc

/**
 * 包管理走哪个源：镜像（rsproxy / 清华）还是直连（crates.io / pypi.org）。
 *
 * 默认「自动」——中文界面走镜像、其它走直连。但"界面语言"和"实际网络位置"
 * 经常对不上（英文界面但在国内、中文界面但挂了代理），所以设置里能手动锁定。
 */
object PkgSource {
    const val AUTO = "auto"
    const val MIRROR = "mirror"
    const val DIRECT = "direct"

    private fun prefs() = App.ctx.getSharedPreferences("codepad", 0)

    fun get(): String = prefs().getString("pkgSource", AUTO) ?: AUTO

    fun set(v: String) {
        prefs().edit().putString("pkgSource", v).apply()
    }

    /** 当前是否该走镜像 */
    fun useMirror(): Boolean = when (get()) {
        MIRROR -> true
        DIRECT -> false
        else -> Loc.lang == "zh"
    }

    /** pip 的索引地址：走镜像时返回 null，让 pyinstaller.py 用它自己的默认（清华源） */
    fun pipIndex(): String? = if (useMirror()) null else "https://pypi.org"
}
