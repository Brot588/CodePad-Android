import json
import sys
import traceback

try:
    from java import jclass

    _Bridge = jclass("com.codepad.ide.run.PyIoBridge")
except Exception:  # 非 Android 环境（或桥未加载）时退回纯内存输出
    _Bridge = None

_TOKEN = ""


class _Out:
    """把 Python 的 stdout/stderr 实时转发到 CodePad 终端。"""

    encoding = "utf-8"
    errors = "replace"
    closed = False

    def write(self, s):
        if not s:
            return 0
        if _Bridge is not None:
            try:
                _Bridge.write(_TOKEN, s)
            except Exception:
                pass
        return len(s)

    def flush(self):
        pass

    def isatty(self):
        return True

    def fileno(self):
        # -1 让 input() 走 sys.stdin.readline()，而不是去抢 C 层 stdin
        return -1

    def writable(self):
        return True


class _InBuffer:
    """sys.stdin.buffer：返回 bytes。"""

    def __init__(self, text):
        self._text = text

    def read(self, size=-1):
        return self._text.read(size).encode("utf-8", "replace")

    def readline(self, size=-1):
        return self._text.readline(size).encode("utf-8", "replace")

    def readable(self):
        return True


class _In:
    """阻塞式 stdin：每次 readline 都等终端里敲的一行。"""

    encoding = "utf-8"
    errors = "replace"
    closed = False

    def __init__(self):
        self.buffer = _InBuffer(self)

    def readline(self, size=-1):
        if _Bridge is None:
            return ""
        line = _Bridge.readLine(_TOKEN)
        if line is None:
            return ""
        if line == "\u0003":
            raise KeyboardInterrupt
        # 桥只返回行内容，readline() 的语义要带换行
        return line + "\n"

    def read(self, size=-1):
        if size is None or size < 0:
            chunks = []
            while True:
                line = self.readline()
                if line == "":
                    break
                chunks.append(line)
            return "".join(chunks)
        chunks = []
        remaining = size
        while remaining > 0:
            line = self.readline()
            if line == "":
                break
            if len(line) > remaining:
                chunks.append(line[:remaining])
                break
            chunks.append(line)
            remaining -= len(line)
        return "".join(chunks)

    def isatty(self):
        return True

    def fileno(self):
        return -1

    def readable(self):
        return True


def run_file(path, token=""):
    global _TOKEN
    _TOKEN = token
    old_in, old_out, old_err = sys.stdin, sys.stdout, sys.stderr
    out = _Out()
    sys.stdin = _In()
    sys.stdout = out
    sys.stderr = out
    code = 0
    try:
        with open(path, "r", encoding="utf-8") as f:
            src = f.read()
        g = {"__name__": "__main__", "__file__": path, "__builtins__": __builtins__}
        sys.argv = [path]
        exec(compile(src, path, "exec"), g)
    except SystemExit as e:
        if isinstance(e.code, int):
            code = e.code
        elif e.code is None:
            code = 0
        else:
            print(e.code)
            code = 1
    except KeyboardInterrupt:
        print("KeyboardInterrupt")
        code = 130
    except BaseException:
        traceback.print_exc()
        code = 1
    finally:
        sys.stdin, sys.stdout, sys.stderr = old_in, old_out, old_err
        _TOKEN = ""
    return json.dumps({"out": "", "code": code})


def info():
    import platform
    return json.dumps({
        "version": sys.version.split()[0],
        "machine": platform.machine(),
        "executable": sys.executable,
    })
