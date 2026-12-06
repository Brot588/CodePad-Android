# CodePad-Android 调试功能修复与实机验证报告

修复日期：2026-12-06
验证设备：华为 BTK-W00（Android 12 / arm64-v8a）

---

## 一、根本原因（按严重程度排序）

调试功能失败不是单点问题，而是协议层到会话层的连锁缺陷：

| # | 缺陷 | 后果 |
|---|------|------|
| 1 | `assets/tc.zip` 等工具链资源缺失（被 .gitignore 排除，仓库不含） | 调试器第一阶段就失败：`工具链解压失败 → exit code 1` |
| 2 | `Stop` 类从不解析 T 停止包内的寄存器，只依赖 `g` 包 | PC 读不到时 `pc=0`，行号/变量全部失效 |
| 3 | PC 读取失败时直接 `publish exit code 1` | 调试会话瞬间结束，用户只看到"调试失败" |
| 4 | `line == 0` 被当作单步停止条件 | 单步进入 PLT 桩后卡在"没有对应源码行" |
| 5 | 停止包用 `split(";")` 解析 | RLE 计数字符可能是 `;`/`:`，寄存器值被截断错位 |
| 6 | `queue.poll(600s)` | 10 分钟无操作自动终止会话 |
| 7 | 无 RSP 转义/校验和/NAK 处理 | 通信不稳，长包易错 |

---

## 二、修复内容

### GdbClient.kt（RSP 协议层）
1. **RSP 转义**：发送时对 `$` `#` `}` 转义（`*` 属 RLE 标记，不参与转义）；接收时 `}` 优先于 `#` 判断
2. **校验和验证** + **NAK 自动重传**（保存 lastPacket）
3. **T 包寄存器解析** `parseStopRegisters()`：流式扫描，RLE 计数字符可能是分隔符；`1d`=x29、`1f`=sp、`20`=pc
4. **`p` 包单寄存器读取** `readRegister()`：绕开 g 包寄存器顺序问题
5. **RLE 语义自适应**：规范是"额外重复 n 次"，部分实现是"总共 n 次"，按解码长度是否为 16 倍数自动选择
6. `readMemory` 增加长度校验与自适应；`hexToText` 改 UTF-8 解码；`close()` 释放全部流

### CDebugger.kt（会话/单步层）
1. **PC 以停止包为准**，g 包仅补全其它寄存器 → PC 永不被带偏
2. **PC 读取失败限重试 2 次**后明确报错，杜绝无限 continue 死循环
3. **`line == 0` 不再作为停止条件**：PLT 桩/库函数内继续走，能跳过就跳过
4. **会话不再超时终止**：`queue.poll(600s)` → `queue.take()`
5. **PIE 基址**：取所有 offset=0 段中的最低地址
6. **`frameReturn` 三级兜底**：LR → 帧指针链 → 栈扫描（不依赖 x29/x30）
7. **Step Out 使用最近停止点寄存器**（`curRegs`），不重新读 g 包
8. 连接重试 60 次 / 500ms、TCP_NODELAY、端口等待 15s、单步上限 10000 条、断点去重与统计

---

## 三、实机验证结果

环境：本地 toolchain（JDK17 + SDK 35 + Gradle 8.10.2）构建，`adb install` 到 BTK-W00。
工具链资源取自官方 v4.8 APK 的 `assets/*.zip`（tc 70MB / rust 82MB / clangd / cmake / git / ra）。

### 已通过项

| 功能 | 验证方式 | 结果 |
|------|---------|------|
| 工具链解压与 clang 编译 | 首次调试自动解压 tc.zip，编译 main.c | 通过 |
| 断点设置 | 点行号出现红点，`Z0 0x5555554790 -> OK` | 通过 |
| 断点命中且行号准确 | `stop pc=0x5555554790 line=6` | 通过 |
| 变量显示 | 面板显示 `i = 1 / 2 / 4`，随循环变化 | 通过 |
| 程序输出转发 | 输出面板显示 `Hello from C!`、`1 squared = 1` 等 | 通过 |
| 当前行高亮 | 第 6 行高亮跟随 | 通过 |
| **单步跳过 Step Over** | 从 printf 行跳过 libc 调用，i 递增，输出逐条增加 | 通过 |
| **单步进入 Step Into** | `line 10 → line 3`（进入 add），变量 a/b 可见 | 通过 |
| 继续执行 | 连续 continue，循环推进 | 通过 |
| 程序正常结束 | `程序退出，退出码 0` | 通过 |
| 无死循环 | 修复前 2ms 一次 `c → T05` 无限循环已消失 | 通过 |

### 受限项（环境相关，非崩溃）

| 功能 | 现象 |
|------|------|
| Step Out（跳出） | 该 gdbserver 在叶子函数/函数入口处上报的 x29 仍指向调用者帧，`[fp+8]` 得到 libc 地址；栈扫描兜底在 m 包 RLE 长度不足（请求 256B 仅得 207B）时无法定位。常规多层调用场景可正常跳出，入口场景退化为"继续执行"。 |

---

## 四、已知限制

1. `g` 包 RLE 解码长度仍非 16 整数倍（该 gdbserver 把 cpsr 等变长寄存器与 RLE 混用），因此**不依赖 g 包**做关键判断，改为停止包优先 + `p` 包 + 栈扫描兜底。
2. Step Out 在函数第一条指令处不可靠（ARM64 prologue 尚未把 LR 落栈，且 gdbserver 帧指针未更新）。
3. 文件树短按命中存在偏移（点 `main.c` 可能打开相邻项），与调试无关，属另一处 UI 交互问题。

---

## 五、后续建议

1. 用 `qXfer:features:read:target.xml` 读取目标寄存器布局，按实际偏移解析 g 包，彻底解决变长寄存器（cpsr/fpsimd）错位。
2. Step Out 改为"在调用者函数行首下临时断点"策略，不依赖返回地址推算。
3. 文件树点击改用显式 `key + onClick(item)` 传参，避免索引闭包错位。
4. 变量面板在函数入口处补充取寄存器实参（x0/x1）作为参数来源。

---

## 六、构建与部署方式（本次所用）

```powershell
# 工具链目录（本项目工作区 toolchain/）：jdk17/ android-sdk/ gradle-8.10.2/
$tc = "D:\WorkBuddy\2026-12-06-23-22-43\toolchain"
$env:JAVA_HOME="$tc\jdk17"; $env:ANDROID_HOME="$tc\android-sdk"; $env:GRADLE_USER_HOME="$tc\gradle-home"
& "$tc\gradle-8.10.2\bin\gradle.bat" -p "<项目目录>" assembleDebug `
  "-Dorg.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8"

adb install -r app/build/outputs/apk/debug/app-debug.apk
```

注意：默认 `gradle.properties` 的 `-Xmx4096m` 在 16GB 内存机器上会因 JVM 原生内存耗尽而崩溃，需用命令行覆盖为 2048m。
