# 下一步改进计划（Roadmap）

这份文件是**施工单**，不是承诺清单：写清「为什么做、做到什么算完成、明确不做什么」，避免下次开工重新调研一遍。
最近更新：2026-12-15（v5.2 发布后）。

## 一、CMake 工程管理（下一版主线）

### 目标

现在只是「能 build」，还谈不上「会管工程」。目标验收只有一条：

> **configure 一次之后，clangd 用的是真实编译参数，用户能直接选目标运行，不用先跑一遍。**

### 现状（读代码确认，非估计）

| 事实 | 位置 | 后果 |
|---|---|---|
| configure 只有一次固定调用，只传 C/CXX 编译器与 `CMAKE_MAKE_PROGRAM` | `run/CToolchain.kt:556-560` | 没有构建类型，没有编译数据库 |
| **没有 `-DCMAKE_EXPORT_COMPILE_COMMANDS=ON`** | 同上 | clangd 只能靠猜的 flag 做补全/跳转 |
| clangd 已经支持 `--compile-commands-dir=` | `lsp/LspClient.kt:46` | 管道已通，缺生产者，等于空转 |
| target 列表来自解析构建输出 | `run/CToolchain.kt:643-660` | `chooseRunTarget()` 要求「先运行一次 CMake 工程」（`IdeController.kt:1598-1602`） |
| build 目录按**文件夹名**命名：`files/build/cmake-<name>` | `run/CToolchain.kt:540` | 工程改名或复用同名目录会命中旧 `CMakeCache.txt`（内含旧源码绝对路径），表现为 configure 报路径错误 |

### 任务（按投入产出排序）

**P0 导出编译数据库并喂给 clangd**

- configure 加 `-DCMAKE_EXPORT_COMPILE_COMMANDS=ON`
- 把该 build 目录传给 `LspClient`（参数已存在，只需接上）
- 验收：CMake 工程里 clangd 补全能给出工程内头文件里的符号；修改 `include_directories` 后重开工程生效

**P1 configure 阶段枚举 target，并支持构建类型**

- 用 `cmake --build <build> --target help`（或读 `CMakeCache.txt`）取 target 列表，去掉「先运行一次」的前置
- 增加 Debug / Release 选择，写 `-DCMAKE_BUILD_TYPE`
- 验收：新建 CMake 工程后不运行也能在「选择运行目标…」里看到全部可执行目标；切 Release 后产物带优化

**P2 支持 `CMakePresets.json`**

- 读 `configurePresets` / `buildPresets`；preset 指定了内置工具链之外的编译器时，在 UI 里明确提示而不是静默失败
- 验收：带 presets 的常见开源工程能直接 configure 起来

**P3 build 目录 key 改为源码路径哈希**

- `files/build/cmake-<folder>` → `files/build/cmake-<sha1(sourcePath).take(8)>`
- 验收：工程改名后不再出现旧 cache 引起的路径错误；同名工程互不干扰

### 明确不做（防止 `CToolchain` 变成第二个上帝对象）

- kits / 工具链切换矩阵（内置 clang 21 + lld 是固定组合）
- 状态栏变体切换、编译诊断解析、`launch.json` 集成、ctest 集成

理由：这些在桌面 IDE 背后是数万行代码与插件生态在摊平成本，本项目没有对应的维护量；照搬只会把 729 行的 `CToolchain` 变成下一个 2284 行的 `IdeController`。

## 二、已知取舍（明确不修，不要反复讨论）

- **复制路径跟随符号链接**（`IdeController.copyRecursive`、`Projects.copyRecursively`）：触发需同时满足「工程内有符号链接 + 直接移动失败 + 链接指向目录」，常规工程不出现。删除路径已修（只删链接本身，不跟进目标）。若真触发：终端里 `ls -l` 找 `l` 开头带 `->` 的条目，`rm 链接名` 只删指针即可恢复。
- **`Workspace.readText` 仍返回「// 无法读取」文本**：编辑器路径已改走 `readTextChecked`，其余调用方不会把内容写回磁盘，无需改动。

## 三、验证约定

- 文件系统类改动：先跑 `gradle :app:testDebugUnitTest`（`WorkspaceTest` 9 项覆盖名称校验、前缀边界、越界拒绝、符号链接删除、只读判定）
- C 调试类改动：真机跑一次「断点 → 单步 → 继续至退出码 0」，并确认 `ps` 无残留 `gdbserver`
- 发版流程见 [RELEASE.md](RELEASE.md)
- `docs/engineering-review.md`、`REVIEW-NOTES.md` 是本地个人笔记，已在 `.git/info/exclude`，**不要提交**
