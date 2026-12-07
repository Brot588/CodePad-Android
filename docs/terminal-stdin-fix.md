# CodePad-Android：终端交互输入修复与实机验证

修复日期：2026-12-07
验证设备：华为 BTK-W00（Android 12 / arm64-v8a）
构建：本地 toolchain（JDK 17 + SDK 35 + Gradle 8.10.2），`assembleDebug`

覆盖语言：C / C++ / Rust / CMake / Shell（PTY）、Python（Chaquopy 桥）、JavaScript（QuickJS 桥）。

---

## 一、问题现象

1. C 程序里 `scanf` 不等待输入，直接跑完：

```c
int main(void) {
    int a, b;
    scanf("%d,%d", &a, &b);   // 立刻读到 EOF
    printf("%d,%d", a, b);
    return 0;
}
```

终端只出现未初始化的值（例如 `0,936`）和「进程结束，退出码 0 (1ms)」。

2. C++ / Rust / CMake / Shell 的 `cin` / `fgets` / `read` 同样读不到键盘。
3. Python 的 `input()`、JavaScript 的交互输入不可用；Python 输出要等程序结束才一次性出现。
4. 终端里每次运行还夹着灰色路径行和「clang 编译 …」等进度行。

---

## 二、根因

### 1. 进程内运行时没有 tty

- C 单文件原来走 `Tcc.compileAndRun()`，在 App 进程里 JIT 执行。
  Android App 进程的 fd 0/1/2 都指向 `/dev/null`：

  ```text
  /proc/<pid>/fd/0 -> /dev/null
  /proc/<pid>/fd/1 -> /dev/null
  /proc/<pid>/fd/2 -> /dev/null
  ```

  所以 `scanf` 立刻 EOF；stdout 重定向到 pipe 后还会全缓冲，提示符不显示。

- Python（Chaquopy）和 JavaScript（QuickJS）同样是进程内执行，
  没有终端文件描述符，Python 的 `sys.stdout` 还被 runner.py 换成了 `StringIO`。

### 2. 外部进程没有 stdin

C++ / Rust / CMake / Shell 原来统一走 `ProcessBuilder`：stdin 是一个没人写的空管道，
stdout 也是 pipe。程序读 stdin 立即 EOF，提示符被 stdio 缓冲。

---

## 三、修复方案

### 1. 编译类语言：真正跑在 PTY 上

复用项目已有的 `libptybridge.so`（`Pty.start` = fork + setsid + TIOCSCTTY + exec）：

- 新增 `term/PtyJob.kt`：master fd 的读写线程、退出码、尺寸同步、停止；
- `Runner.runInPty()` 统一执行 C / C++ / Rust / CMake / Shell 的运行阶段；
- 程序 stdin/stdout/stderr 都是 tty，`scanf`/`cin`/`fgets` 正常等待，
  没有换行的提示符也会立即刷出；
- 终端按键在 `IdeController.terminalInput()` 里优先转给当前任务，任务结束自动回到 shell；
- 新增 `runningTask` Compose state：运行时 ▶ 立刻变 ■，可以停止阻塞中的程序；
- 每次运行结束后自动让交互 shell 重绘 PS1（发 Ctrl+U 清行并重绘），
  不用再手动按回车才看到提示符；
- **C 单文件改为内置 clang 编译成 ELF 再执行**（与调试器和 C 模板 README 的
  「clang + lld」一致）；仓库不含 `assets/*.zip` 时保留 TCC 兜底，并提示该模式无终端输入。
- 没有修改任何 JNI/C 源码，也不需要 NDK。

### 2. Python：Java 桥接 stdin/stdout

- 新增 `LineJob.kt`：模拟一行一行的终端（回显、退格、回车、Ctrl+C/Ctrl+D、EOF）；
- 新增 `PyIoBridge.kt`：Chaquopy 的 Python 通过 `jclass(...)` 调用静态方法；
- `runner.py` 把 `sys.stdout` / `sys.stderr` 换成实时写终端的流，
  `sys.stdin` 换成调用 `PyIoBridge.readLine(token)` 的阻塞流；
- `input("name: ")` 的提示符立即显示，输入回显、`print` 实时输出；
- 每次运行带唯一 token，被停止的旧 Python 线程不会抢新任务的输入输出；
- EOF 用非空哨兵（`LinkedBlockingQueue` 不接受 `null`）。

### 3. JavaScript：独立小 .so 给 QuickJS 补 C 函数

QuickJS 本身没有 stdin 绑定，且原 `libquickjsbridge.so` 里没有输入函数。
新增一个独立小库 `libqjsinput.so`（源码 `jni/qjsinput.c`）：

- 通过 DT_NEEDED 链接现有 `libquickjsbridge.so`，只调用其已导出的 `JS_*` 符号，
  **不修改、不重编原 QuickJS，调试器不受影响**；
- 给每个 JSContext 注入 `__cp_readline` / `__cp_emit` 两个 C 函数；
- `QuickJs.eval()` 在用户代码前单独 eval 一段 prelude（不改变用户文件行号），提供
  `print` / `console.log/info/warn/error` / `readline()` / `prompt()` / `input()`；
- C 函数通过 JNI 回调 `JsIoBridge`，与 Python 共用同一个 `LineJob`；
- 输出实时进终端，`readline()` 阻塞等待整行输入。

产物 `app/src/main/jniLibs/arm64-v8a/libqjsinput.so` 已在设备上用 bundle 的 clang 编译
（构建命令见 `app/src/main/jni/qjsinput.c` 头部注释）。

### 4. 去掉灰色进度行

- 删除运行时的灰色文件路径行；
- 删除「clang 编译 …」「clang++ 编译 …」「rustc 编译 …」「cargo run …」
  「CMake 工程：…」「运行 …」等灰色状态行；
- 保留彩色运行标题、工具链解压提示、真实编译错误和最后的「进程结束，退出码」。

---

## 四、实机验证结果

环境：`adb install -r app-debug.apk`，设备 BTK-W00，项目 `test`。

| 功能 | 操作 | 结果 |
|------|------|------|
| C `scanf` | 输入 `7,8` | 输出 `7,8`，退出码 0；修复前 1ms 直接结束 |
| C 无换行提示 | `printf("input a,b: ")` | 提示符立即出现，输入 `7,8` 后输出 `sum = 15` |
| C 多次输入 | 再 `scanf("%63s")` | 显示 `name: `，输入 `done` 后输出 `hello, done` |
| C++ `std::cin` | 输入 `cpp` | 输出 `cpp hello, cpp` |
| Shell `read` | 输入 `neo` | 输出 `shell hi, neo` |
| CMake C 工程 | 输入 `21` | 输出 `cmake x*2=42` |
| Rust `cargo run` | 输入 `ferris` | 输出 `rust hello, ferris` |
| Python `input()` | `py name: Bob` / `py age: 40` | 输出 `py hello, Bob`、`py next year: 41`，退出码 0 |
| JavaScript `prompt()` | `js name: Neo` / `js age: 25` | 输出 `js hello, Neo`、`js next year: 26`，退出码 0 |
| 停止阻塞程序 | 程序等输入时点 ■ | 进程/输入被结束，显示「已终止 / 退出码 137」或按 EOF 继续收尾 |
| 快速输出 100 行 | C 循环打印 | 完整输出到 `line 100`，无丢尾 |
| 灰色行 | 运行任一语言 | 只剩彩色标题 + 程序输出 + 结束行 |

---

## 五、改动文件

```text
app/src/main/java/com/codepad/ide/term/PtyJob.kt          （PTY 任务）
app/src/main/java/com/codepad/ide/term/ConsoleInput.kt    （输入任务接口）
app/src/main/java/com/codepad/ide/run/LineJob.kt          （Python/JS 行输入 + 回显）
app/src/main/java/com/codepad/ide/run/PyIoBridge.kt       （Python JNI 桥）
app/src/main/java/com/codepad/ide/run/JsIoBridge.kt       （JS JNI 桥）
app/src/main/java/com/codepad/ide/run/QjsInput.kt         （libqjsinput 绑定）
app/src/main/java/com/codepad/ide/run/QuickJs.kt          （prelude / 实时输出）
app/src/main/java/com/codepad/ide/run/Runner.kt           （PTY / Python / JS 执行）
app/src/main/java/com/codepad/ide/IdeController.kt        （输入路由 + runningTask）
app/src/main/java/com/codepad/ide/Ui.kt                   （停止按钮）
app/src/main/java/com/codepad/ide/term/Pty.kt             （start 可空）
app/src/main/java/com/codepad/ide/term/TerminalSession.kt （PTY 失败分支）
app/src/main/java/com/codepad/ide/run/CDebugger.kt        （PTY 失败分支）
app/src/main/python/runner.py                             （实时 stdout / 阻塞 stdin）
app/src/main/jni/qjsinput.c                               （QuickJS 输入桥源码）
app/src/main/jniLibs/arm64-v8a/libqjsinput.so             （预编译 8KB）
```

---

## 六、已知限制

1. Python / JavaScript 仍在 App 进程内执行，**停止按钮只能让阻塞中的 stdin 收到 EOF**；
   如果程序完全不等输入、在死循环里空转，无法安全强杀线程（会继续占用 run 线程，
   但不会再抢新任务的输入输出）。C/C++/Rust/CMake/Shell 是独立进程，停止会真正 SIGKILL。
2. JavaScript 的**调试**路径仍用原来的 QuickJS 输出缓冲，不支持 `readline()`；
   本次交互输入只接在「运行」路径上。
3. `libqjsinput.so` 是设备上用 bundle clang 预编译的小库；
   以后若改 `qjsinput.c`，按文件头部注释的命令重新生成并替换。
4. C 单文件第一次运行需要解压 C 工具链（约 230MB），需要几秒到几十秒。
