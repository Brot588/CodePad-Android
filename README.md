> [!WARNING]
> **定位：Android 平板上的练习编程工具（Experimental / WIP）**
> 适合编程练习、算法刷题、课程实验与小型随身项目；**不是桌面 IDE 的替代品，不建议用于正式工程项目**。
> 行为可能随时变化，已知限制见下方「已知限制」。

# CodePad

**中文** | [English](README.en.md)

> 把桌面编辑器的体验搬进 Android 平板：语法高亮、多光标、全局搜索，内置 C/C++/Rust/Python/JS 工具链，离线编译、Git 面板、HTML 实时预览、断点调试。

一个**完全离线**的 Android 平板 IDE。不需要网络、不需要 Termux、不需要 root：
工具链随 APK 一起装好，打开就能写代码、编译、下断点、提交 Git。

**定位：练习编程工具。** 面向学习者和喜欢在平板上折腾代码的人：写完就能离线编译、运行、下断点，产物留在工程里可带走。目标平台只有 Android arm64（8.0+），产物是 Android 原生可执行文件；跨平台构建、大型工程与团队协作请用桌面 IDE（工程源码可用 zip 导出，在桌面用标准 CMake / Cargo 构建）。

![主界面](docs/screenshot-main.png)

## 它和"手机代码编辑器"的区别

| | 常见手机编辑器 | CodePad |
|---|---|---|
| 编辑器 | 简易高亮 | 语法高亮 / 多光标 / 查找替换 |
| 运行 | 只有脚本语言 | C/C++/Rust/Python/JS/Shell 都能真编译真跑 |
| 调试 | 打印日志 | gdbserver + DWARF：断点、源码级单步、变量、程序输出 |
| 补全 | 关键词 | clangd / rust-analyzer（LSP） |
| 版本控制 | 无 | 内置 git，状态/diff/暂存/提交 |

## 功能

### 编辑
- 代码编辑器：语法高亮、括号匹配、多光标、查找替换
- 多标签页；标题栏一行显示「文件名 + 工程名」，不再占两行
- **全局搜索**：顶栏 🔍 直接在标题栏输入，边打边出结果（文件:行号 + 代码片段），点一下跳到对应行；自动跳过大文件/二进制/构建目录
- **设置**：编辑器字号、缩进宽度、自动换行、终端字号、自动保存开关与间隔（默认开启、30 秒，可调 5–300 秒），改完即时生效并记住
- **自动保存**：默认每 30 秒自动保存当前有改动的文件，切后台时也会保存；可在设置里关闭或调整间隔（不含崩溃恢复）
- C/C++ 补全与悬停（clangd），Rust 补全（rust-analyzer，需 Cargo 工程）
- **跳转到定义**（F12）：⋮ 菜单触发，**支持跨文件**（从 .c 跳到 .h 的声明）

![全局搜索](docs/screenshot-search.png)

![设置](docs/screenshot-settings.png)

### 工程
- 顶栏 **工程** 菜单：切换 / 新建 / 导入 / 导出 / 重命名 / 删除，一处集中管理
- 一个工程 = 一个文件夹；资源管理器不再重复显示工程名
- 文件树支持拖拽移动、文件夹层级、Material 真实图标
- 模板：空工程 / C / C++·CMake / Rust / Python / JavaScript / Shell / Web / 多语言，每个模板自带说明与可直接运行的示例
- **整包导出/导入 zip**（走系统文件选择器，可存到下载目录）；默认导出不含 `build/`、`target/`，需要时选「导出当前工程（含构建产物）」
- **构建产物在工程里**：C/C++/CMake 产物落 `<工程>/build/`，Rust 落 `<工程>/target/`（自动写进 `.gitignore`，资源管理器可见、默认折叠）；工程菜单可「清理构建产物…」
- **从系统导入文件夹到当前工程**：选中的目录会作为子目录复制进来，保留层级；同名自动加 ` (1)`，不覆盖已有文件

![工程菜单](docs/screenshot-project-menu.png)

### 编译与运行
- **C / C++**：clang 21 + lld，CMake 工程自动 `cmake --build`，支持多 target 选择；程序跑在真实 PTY 上，`scanf` / `cin` / `fgets` 等终端输入可用
- **Rust**：rustc 1.100 + cargo，有 `Cargo.toml` 时走 `cargo run`；同样支持终端输入
- **Python**：CPython（Chaquopy 打包，支持标准库）；`input()` 交互输入，输出实时刷新
- **JavaScript**：QuickJS；`readline()` / `prompt()` / `console.log` 交互与实时输出
- **Shell**：真实 PTY（JNI forkpty），xterm.js 前端；提示符单行显示当前路径与 git 分支，面板右上可清屏 / 重启 / 收起
- **运行结束自动回到提示符**：程序等待输入时停在终端；结束（或停止）后 shell 会重新打印 `❯ 路径`，不用手动按回车

![终端](docs/screenshot-terminal.png)

### 调试

> 断点、源码级单步、变量、程序输出可用。C/C++/Rust 一次单步走一行，`}`、`for` 里的
> `i++` 这类没有语句的行不会卡住；进入 `printf` 这种没有源码的库函数时按跳过处理，
> 跳出可以直接回到调用处。

- 断点：点行号左侧红点，支持条件无、命中高亮
- **条件断点**：调试面板右上角「条件」按钮，写 `i > 3`、`a == 0 && b != 1` 这类表达式，为真才停
- **监视表达式**：调试面板右上角「监视」按钮，每次暂停都求值，显示在变量列表最上面（`★ total + i = 1`）
- 步进：继续 / 单步跳过 / 单步进入 / 跳出 / 停止
  - 单步跳过不会钻进 `printf` 之类的库函数：走到 `bl` 时用返回地址下临时断点跑过去
  - 单步进入会进到被调用函数的第一行；跳出从帧指针链取返回地址跑回调用处
  - 单步时面板保持不动（变量和输出都还在），顶栏一行显示「单步跳过 · main.c:16」
- 面板：左边局部变量，右边程序输出（printf 的实时输出）
- C/C++/Rust 走 gdbserver + 自研 DWARF 解析；Python 用 `sys.settrace`；JS 用 QuickJS 行级钩子
- Rust 能展开 `String`、`Vec<T>`、结构体字段（处理了 Rust 字段重排和指针 MTE 标记）
- 崩溃（SIGSEGV 等）会停在出错行并显示信号，按「继续」结束会话

![断点调试](docs/screenshot-debug.png)

### 包管理

- **Python**：顶栏的包管理按钮（工程图标后面）→「Python 包管理…」，输入包名点安装即可，
  依赖自动递归拉取；包装到 `files/py-site`，运行时自动加入 `sys.path`，装完直接能 `import`
  - 只装纯 Python wheel（`requests`、`rich`、`flask` 这类）；`numpy`、`pillow` 等需要编译的会提示跳过
  - 终端也可以用 `pip install <包名>` / `pip list`
- **Rust**：同一个按钮 →「Rust 依赖…」，走 `cargo add` / `cargo remove`，直接改 `Cargo.toml` 的
  `[dependencies]`。手动在 `Cargo.toml` 里写依赖、在终端 `cargo build` 同样有效

> **软件源**：设置 →「软件源」三选 —— **自动**（中文界面走镜像、其它走官方源）/ **镜像**（rsproxy + 清华源）/ **直连**（crates.io + pypi.org）。
> 切换后下次安装依赖生效；cargo 的配置会写入 `files/cargo-home/config.toml`。

### Git
- 内置 git 2.56.1，不依赖系统 git；首次使用解压约 13MB
- 改动列表按状态上色、点文件看单个 diff
- 单文件暂存 `＋` / 取消暂存 `－` / 丢弃 `↺`（带确认）
- 全部暂存、只提交已暂存、提交历史

![Git 面板](docs/screenshot-git.png)

### 网页实时预览
- 打开 `html`/`css`/`js` 时右侧自动出现预览侧边栏
- **未保存的改动也会即时反映**（内存覆盖，不落盘）
- 可「收起」，从 ⋮ 菜单重新打开；点 ▶ 可全屏预览

![实时预览](docs/screenshot-live-preview.png)

## 下载

> **练习工具的预览版，不建议用于正式项目或日常生产。** 下面的包能装能跑，但请当作实验版本。

**[⬇ 下载最新版（Releases）](https://github.com/Brot588/CodePad-Android/releases/latest)**

只提供 **arm64-v8a**，要求 Android 8.0+。

`v5.4` 的 APK 校验信息：

```
CodePad-5.4-arm64.apk   219.8 MB (230,444,675 字节)
SHA-256: 0d9e6e538870e560a9c7d90d73bdfbf55e3a2636441862c9b1cb5d185614f1c7
```

APK 约 220MB，因为内置了完整的 C/C++/Rust 工具链。

## 构建

需要 **JDK 17**、**Android SDK 35**、**Gradle 8.10.2**。

```powershell
# 方式一：已装好 JDK / SDK
$env:JAVA_HOME   = "C:\path\to\jdk17"
$env:ANDROID_HOME = "C:\path\to\android-sdk"
gradle assembleDebug

# 方式二：把工具链放进 ./toolchain（jdk17/ + android-sdk/ + gradle-8.10.2/）
pwsh -File .\build.ps1

# 方式三：指定工具链目录
$env:CODEPAD_TOOLCHAIN = "D:\path\to\toolchain"
pwsh -File .\build.ps1
```

`build.ps1` 只做两件事：找到工具链、设好环境变量后交给 Gradle，不含任何硬编码路径。

### ⚠️ 仓库不含内置工具链

`app/src/main/assets/` 下的 6 个 zip（约 200MB）**没有提交到仓库**：

```
tc.zip      clang/lld/gdbserver/llvm 工具 + sysroot
rust.zip    rustc + cargo + rustlib
cmake.zip   cmake + make
clangd.zip  clangd
git.zip     git
ra.zip      rust-analyzer + rust-src
```

没有它们也能编译通过，但运行时相关功能会提示"工具链缺失"。
生成方法见 [docs/c-toolchain.md](docs/c-toolchain.md)（从 Termux 的 aarch64 包提取，
并把 ELF 的 `DT_RUNPATH` 从 `/data/data/com.termux/files/usr/lib` 重写为 `$ORIGIN/../lib`）。

## 文档

| 文档 | 内容 |
|---|---|
| [docs/RELEASE.md](docs/RELEASE.md) | 发版流程、发版前检查清单、回滚 |
| [docs/c-toolchain.md](docs/c-toolchain.md) | 内置 C / Rust 工具链的提取与打包方法 |

## 已知限制

- **定位是练习编程工具**：面向单文件与小型工程，适合练习、刷题和课程实验；不适合大型多模块项目、团队协作，也不建议用于正式项目
- **产物仅面向 Android arm64**：编译结果是动态链接系统库的 Android 原生可执行文件，可在其它 Android 8.0+ arm64 设备运行；**不能直接在 Windows / macOS / Linux 电脑上执行**，跨平台请在桌面用导出的标准工程重新构建
- **不做崩溃恢复**：自动保存在应用运行期间与切后台时写盘；进程被系统直接杀掉且未经过 `onStop` 时不会保留未保存草稿
- **仅 arm64-v8a**；`targetSdk 28`（为了能 exec 打包的二进制），所以**无法上架 Google Play**
- 平板横屏体验最佳，手机上布局局促
- 全局搜索只按内容匹配，不支持按文件名/正则/替换
- 设置项有限：字号、缩进、换行、终端字号、自动保存开关与间隔；主题固定
- 调试器没有线程列表；断点在开始调试时读取，调试过程中增删要重新开始调试
- 条件断点 / 监视表达式只支持整数与比较、四则、`&& || !`、括号；不支持函数调用、结构体字段路径、字符串比较
- Python / JavaScript 的**调试**会话仍不支持 `input()` / `readline()` 交互（运行已支持）；停止按钮对它们只能让阻塞中的 stdin 收到 EOF，纯 CPU 死循环无法强杀
- 软件源切换在设置里（自动 / 镜像 / 直连），切换后从下一次安装依赖开始生效
- clangd 只能同文件跳转；rust-analyzer 冷启动数十秒，且可能被 Android 的 phantom process killer 回收
- 首次使用 Rust / C / Git 功能时会解压工具链，各自需要几秒到几十秒
- 不支持多窗口/分屏编辑
- 超过 8MB、含 NUL 字节（二进制）或读取失败的文件**以只读方式打开**，编辑器不接收写回——避免把整份大文件读进内存、或把提示文本覆盖回原文件

## 许可证

[GPL-3.0](LICENSE)。

APK 内含 GPL-2.0（git）、GPL-3.0（gdb/gdbserver、make）等第三方组件，
各组件版权与源码获取方式见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
