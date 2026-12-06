"""运行时 Python 包安装：从 PyPI 镜像下载纯 Python wheel 并解压到可写目录。

为什么不用 pip：Chaquopy 的 site-packages 挂在 APK 的只读 AssetFinder 上，
pip 的 importlib.metadata 会去遍历它们，碰到 AssetPath 没有 parent 属性直接崩。
这里自己做「查 JSON → 下 wheel → 解压 → 递归装依赖」，只支持纯 Python 包
（py3-none-any），对 requests / flask / rich 这类完全够用。
"""

import io
import json
import os
import ssl
import sys
import zipfile

SITE = "py-site"
MIRROR = "https://pypi.tuna.tsinghua.edu.cn"
UA = {"User-Agent": "CodePad/4.8 (Android; python-wheel-installer)"}


def _ctx():
    from java import jclass

    try:
        return jclass("com.chaquo.python.Python").getPlatform().getApplication()
    except BaseException:
        pass
    try:
        return jclass("com.codepad.ide.App").Companion.getCtx()
    except BaseException:
        return None


def files_dir():
    files = ""
    try:
        ctx = _ctx()
        if ctx is not None:
            files = str(ctx.getFilesDir())
    except BaseException:
        files = ""
    if not files:
        files = os.environ.get("CODEPAD_FILES", "")
    if not files:
        for cand in ("/data/data/com.codepad.ide/files", "/data/user/0/com.codepad.ide/files"):
            if os.path.isdir(cand):
                files = cand
                break
    return files


def site_dir():
    base = files_dir()
    return os.path.join(base, SITE) if base else ""


def _ssl_context():
    """优先用 App 合并好的系统 CA（cargo 那份同源），否则交给 Python 默认"""
    base = files_dir()
    ca = os.path.join(base, "ssl", "cacert.pem") if base else ""
    if ca and os.path.isfile(ca):
        os.environ.setdefault("SSL_CERT_FILE", ca)
        try:
            return ssl.create_default_context(cafile=ca)
        except BaseException:
            pass
    try:
        return ssl.create_default_context()
    except BaseException:
        return None


def ensure_on_path():
    d = site_dir()
    if d and os.path.isdir(d) and d not in sys.path:
        sys.path.insert(0, d)
    return d


def installed():
    d = site_dir()
    names = []
    if not d or not os.path.isdir(d):
        return names
    for entry in sorted(os.listdir(d)):
        if entry.endswith(".dist-info"):
            names.append(entry[: -len(".dist-info")])
    return names


def _http_get(url, timeout=30):
    import urllib.request

    ctx = _ssl_context()
    req = urllib.request.Request(url, headers=UA)
    kwargs = {"timeout": timeout}
    if ctx is not None:
        kwargs["context"] = ctx
    with urllib.request.urlopen(req, **kwargs) as r:
        return r.read()


def _pypi_json(name, version=None):
    base = MIRROR.rstrip("/")
    url = base + "/pypi/" + name + ("/" + version if version else "") + "/json"
    return json.loads(_http_get(url).decode("utf-8", "replace"))


def _pick_wheel(urls):
    """只挑纯 Python wheel：xxx-py3-none-any.whl / py2.py3-none-any.whl"""
    for u in urls:
        fn = u.get("filename", "")
        if fn.endswith(".whl") and "none-any" in fn:
            return u.get("url"), fn
    return None, None


def _parse_spec(spec):
    spec = spec.strip()
    for sep in ("==", ">=", "~=", "<="):
        if sep in spec:
            name, ver = spec.split(sep, 1)
            return name.strip(), (ver.strip() if sep == "==" else None)
    return spec, None


def _reqs_from_metadata(text):
    """从 METADATA 里抠 Requires-Dist 的包名（忽略版本约束与环境标记）"""
    out = []
    for line in text.splitlines():
        if not line.startswith("Requires-Dist:"):
            continue
        body = line.split(":", 1)[1].strip()
        if "extra ==" in body:
            continue
        name = ""
        for ch in body:
            if ch.isalnum() or ch in "-_.":
                name += ch
            else:
                break
        name = name.strip()
        if name and name.lower() != "python":
            out.append(name)
    return out


def _extract_wheel(data, dest):
    """解压 wheel，返回该包的运行依赖名列表"""
    deps = []
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        meta = ""
        for n in z.namelist():
            if n.endswith(".dist-info/METADATA"):
                try:
                    meta = z.read(n).decode("utf-8", "replace")
                except BaseException:
                    meta = ""
        for n in z.namelist():
            # 跳过 wheel 的安装元数据与 scripts，只取代码和数据文件
            if n.endswith("/"):
                continue
            if ".data/" in n:
                continue
            if n.startswith("__pycache__"):
                continue
            target = os.path.join(dest, n)
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with z.open(n) as src, open(target, "wb") as out:
                out.write(src.read())
        deps = _reqs_from_metadata(meta)
    return deps


def install(spec, mirror=None):
    """安装一个包（支持 name 或 name==version）。返回 {"out": 日志, "code": 退出码}"""
    global MIRROR
    if mirror:
        MIRROR = mirror
    d = ensure_on_path()
    if not d:
        return json.dumps({"out": "找不到可写目录\n", "code": 1})
    os.makedirs(d, exist_ok=True)

    log = []
    code = 0
    try:
        name, ver = _parse_spec(spec)
        queue = [(name, ver)]
        seen = set()
        ok_count = 0
        while queue:
            nm, vr = queue.pop(0)
            key = nm.lower()
            if key in seen:
                continue
            seen.add(key)
            try:
                data = _pypi_json(nm, vr)
            except BaseException as e:
                log.append("查询 %s 失败: %s" % (nm, e))
                code = 1
                continue
            urls = data.get("urls") or []
            url, fn = _pick_wheel(urls)
            if not url:
                # 指定版本时 urls 在 "releases" 里
                rel = (data.get("releases") or {}).get(data.get("info", {}).get("version", "")) or []
                url, fn = _pick_wheel(rel)
            if not url:
                log.append("跳过 %s：没有可用的纯 Python wheel（可能是 C 扩展包）" % nm)
                continue
            log.append("下载 %s" % fn)
            try:
                blob = _http_get(url, timeout=60)
            except BaseException as e:
                log.append("下载 %s 失败: %s" % (fn, e))
                code = 1
                continue
            deps = _extract_wheel(blob, d)
            ok_count += 1
            log.append("  已解压到 %s" % SITE)
            for dep in deps:
                if dep.lower() not in seen:
                    queue.append((dep, None))
        import importlib

        importlib.invalidate_caches()
        log.append("完成：安装 %d 个包，共 %d 个文件目录" % (ok_count, len(installed())))
    except BaseException:
        import traceback

        log.append(traceback.format_exc())
        code = 1
    return json.dumps({"out": "\n".join(log) + "\n", "code": code})


def uninstall(name):
    d = site_dir()
    if not d or not os.path.isdir(d):
        return json.dumps({"out": "没有已安装的包\n", "code": 0})
    target = name.replace("-", "_").lower()
    removed = 0
    import shutil

    for entry in list(os.listdir(d)):
        low = entry.lower()
        base = low.split("-")[0]
        if low == target or base == target:
            try:
                path = os.path.join(d, entry)
                if os.path.isdir(path):
                    shutil.rmtree(path)
                else:
                    os.remove(path)
                removed += 1
            except BaseException:
                pass
    return json.dumps({"out": "已移除 %d 项\n" % removed, "code": 0})


def list_json():
    return json.dumps({"packages": installed()})
