package com.codepad.ide.fs

import java.io.File

/**
 * 新建工程时铺开的一套初始文件。
 *
 * 每个模板都带自己的 README：怎么跑、怎么调试、每个文件干什么。
 * 示例代码刻意做成「能被调试」的样子——有函数调用、循环、局部变量，
 * 建完工程直接下断点就能练单步，不用再手写测试代码。
 *
 * 另外统一附上 .gitignore / .clang-format 这类工程惯例文件，
 * 从模板出来就是个能提交、能格式化的小工程。
 */
object Templates {
    const val EMPTY = "empty"
    const val C = "c"
    const val CMAKE = "cmake"
    const val CPP = "cpp"
    const val RUST = "rust"
    const val PYTHON = "python"
    const val JS = "js"
    const val SHELL = "shell"
    const val WEB = "web"
    const val MULTI = "multi"

    /** 工程名 → 合法的 C 标识符 / crate 名 */
    private fun crateName(raw: String): String {
        var s = raw.lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_')
        while (s.contains("__")) s = s.replace("__", "_")
        if (s.isEmpty()) s = "app"
        if (!s[0].isLetter()) s = "app_$s"
        return s
    }

    private fun readme(name: String, lang: String, body: String): String =
        "# $name · $lang\n\n" +
            body.trimIndent().trim() + "\n\n" +
            "---\n\n" +
            "由 CodePad 生成。右上角 ▶ 运行，🐞 调试；行号左侧点一下下断点，\n" +
            "调试面板右上角可以设断点条件和监视表达式。\n"

    // ---------------------------------------------------------------- C / C++

    private val cMain = """
        #include <stdio.h>

        typedef struct {
            int x;
            int y;
        } Point;

        static int add(int a, int b) {
            return a + b;
        }

        int main(void) {
            Point p = {3, 4};
            int total = 0;

            printf("Hello from C\n");
            printf("point = (%d, %d)\n", p.x, p.y);

            for (int i = 1; i <= 5; i++) {
                int sum = add(p.x, i);
                total += sum;
                printf("add(%d, %d) = %d, total = %d\n", p.x, i, sum, total);
            }
            return 0;
        }
    """.trimIndent()

    /** CMake 版 C：main.c 调用 src/util.c 里的 square() */
    private val cMainCmake = """
        #include <stdio.h>

        #include "util.h"

        int main(void) {
            int total = 0;

            printf("Hello from C\n");
            for (int i = 1; i <= 5; i++) {
                int sq = square(i);
                total += sq;
                printf("%d squared = %d, total = %d\n", i, sq, total);
            }
            return 0;
        }
    """.trimIndent()

    private val cppMain = """        #include <iostream>
        #include <vector>

        #include "util.h"

        int main() {
            std::vector<int> nums{1, 2, 3, 4, 5};
            int total = 0;

            std::cout << "Hello from C++" << std::endl;
            for (int n : nums) {
                int sq = square(n);
                total += sq;
                std::cout << n << " squared = " << sq
                          << ", total = " << total << std::endl;
            }
            return 0;
        }
    """.trimIndent()

    private val utilH = """
        #ifndef UTIL_H
        #define UTIL_H

        /** 返回 x 的平方 */
        int square(int x);

        #endif
    """.trimIndent()

    private val utilC = """
        #include "util.h"

        int square(int x) {
            return x * x;
        }
    """.trimIndent()

    private val clangFormat = """
        BasedOnStyle: LLVM
        IndentWidth: 4
        ColumnLimit: 100
        SortIncludes: true
    """.trimIndent()

    private fun cMakeLists(name: String, cxx: Boolean, sources: String): String {
        val lang = if (cxx) "CXX" else "C"
        val std = if (cxx) "set(CMAKE_CXX_STANDARD 17)" else "set(CMAKE_C_STANDARD 11)"
        val req = if (cxx) "set(CMAKE_CXX_STANDARD_REQUIRED ON)" else "set(CMAKE_C_STANDARD_REQUIRED ON)"
        return """
            cmake_minimum_required(VERSION 3.20)
            project($name $lang)

            $std
            $req

            # -g：保证有调试信息，断点与变量才能用
            add_compile_options(-Wall -Wextra -g)

            include_directories(include)
            add_executable($name $sources)
        """.trimIndent() + "\n"
    }

    private fun cReadme(): String = """
        ## 运行
        右上角 ▶ 编译并运行 `main.c`（clang + lld，自动带 `-g`）。
        产物在工程内的 `build/main.c.bin`（首次生成后自动写进 `.gitignore`）。

        ## 调试
        行号左侧点一下设断点 → 点 🐞。停住后可以单步跳过 / 进入 / 跳出；
        面板右上角「条件」写 `i > 3`、「监视」写 `total + i`。

        ## 文件
        - `main.c` — 入口，含结构体 / 函数调用 / 循环，方便练断点
        - `.clang-format` — 提交前格式化用
    """

    private fun cppReadme(name: String): String = """
        ## 运行
        右上角 ▶ 走 CMake：自动 `cmake -B build && cmake --build build` 再运行。
        产物在工程内的 `build/`（被 `.gitignore` 忽略）。

        ## 调试
        行号左侧下断点 → 🐞。C++ 变量（`std::vector`、结构体）能展开看。

        ## 文件
        - `main.cpp` — 入口
        - `include/util.h` / `src/util.c`（或 `.cpp`）— 拆出来的实现
        - `CMakeLists.txt` — 目标名 `$name`，已开 `-Wall -Wextra -g`
        - `.clang-format` / `.gitignore`
    """

    // ------------------------------------------------------------------ Rust

    private val rsMain = """
        struct Point {
            x: i32,
            y: i32,
        }

        fn add(a: i32, b: i32) -> i32 {
            a + b
        }

        fn main() {
            let p = Point { x: 3, y: 4 };
            let name = String::from("hello rust");
            let nums = vec![10u32, 20, 30];
            let total: u32 = nums.iter().sum();

            println!("{} {} {} {:?} {}", p.x, p.y, name, nums, total);

            let mut acc = 0;
            for i in 1..=5 {
                acc = add(acc, i);
                println!("add({}) -> {}", i, acc);
            }
        }
    """.trimIndent()

    private fun cargoToml(crate: String): String = """
        [package]
        name = "$crate"
        version = "0.1.0"
        edition = "2021"

        [dependencies]
        # 用工具栏包管理按钮 →「Rust 依赖…」添加，等价于 cargo add rand

        # 保留调试信息：下断点、看变量都靠它
        [profile.dev]
        debug = true
    """.trimIndent() + "\n"

    private fun rustReadme(name: String): String = """
        ## 运行
        右上角 ▶ 走 `cargo run`。第一次会解压 Rust 工具链（几十秒）。
        单文件运行与 cargo 的产物都在工程内的 `target/`（被 `.gitignore` 忽略）。

        ## 依赖
        工具栏包管理按钮 →「Rust 依赖…」，或终端 `cargo add rand`。
        crates.io 默认走 rsproxy 镜像，国内可直连。

        ## 调试
        行号左侧下断点 → 🐞。`String`、`Vec<T>`、结构体都能展开。

        ## 文件
        - `src/main.rs` — 入口
        - `Cargo.toml` — 包名 `$name`，edition 2021
        - `.gitignore` — 忽略 `/target`
    """

    // ---------------------------------------------------------------- Python

    private val pyMain = """
        import platform
        import sys


        def fib(n):
            a, b = 0, 1
            for _ in range(n):
                a, b = b, a + b
            return a


        def main():
            print("Hello from Python")
            print("version:", sys.version.split()[0])
            print("machine:", platform.machine())
            for i in range(1, 6):
                print(f"fib({i}) = {fib(i)}")


        if __name__ == "__main__":
            main()
    """.trimIndent()

    private val requirements = """
        # 依赖清单：装了第三方包后记在这里，换机器时照着装。
        # CodePad 不会自动读这个文件，用工具栏的包管理按钮安装。
        # 例：requests==2.32.3
    """.trimIndent()

    private val pyReadme: String = """
        ## 运行
        右上角 ▶ 跑 `main.py`（CPython，标准库齐全）。

        ## 第三方包
        工具栏包管理按钮 →「Python 包管理…」，输入包名即可（纯 Python 包）。
        也可以在终端 `pip install requests` / `pip list`。

        ## 调试
        行号左侧下断点 → 🐞。走 `sys.settrace`，支持单步、变量、调用栈。

        ## 文件
        - `main.py` — 入口
        - `requirements.txt` — 依赖清单（需自己装）
        - `.gitignore` — 忽略 `__pycache__`
    """

    // -------------------------------------------------------------- JS / Shell

    private val jsMain = """
        function fib(n) {
          let a = 0, b = 1;
          for (let i = 0; i < n; i++) {
            const t = a + b;
            a = b;
            b = t;
          }
          return a;
        }

        console.log("Hello from JavaScript");
        for (let i = 1; i <= 5; i++) {
          console.log("fib(" + i + ") = " + fib(i));
        }

        const nums = [1, 2, 3, 4, 5];
        console.log("squares:", JSON.stringify(nums.map(n => n * n)));
    """.trimIndent()

    private val jsReadme: String = """
        ## 运行
        右上角 ▶，内置 QuickJS 直接执行 `main.js`，不需要 Node。

        ## 调试
        支持行级断点与单步（QuickJS 行钩子），没有变量面板。

        ## 限制
        只有 ECMAScript 标准库：没有 `require` / `fs` / `fetch` / `setTimeout`。
    """

    private val shMain = """
        #!/system/bin/sh
        # Android 自带的 toybox sh，不是 bash

        echo "Hello from Shell"

        total=0
        for i in 1 2 3 4 5; do
            total=${'$'}((total + i))
            echo "i=${'$'}i total=${'$'}total"
        done

        echo "pwd: ${'$'}(pwd)"
        echo "files:"
        ls
    """.trimIndent()

    private val shReadme: String = """
        ## 运行
        右上角 ▶ 执行 `sh main.sh`，输出直接进终端。

        ## 限制
        toybox 的 sh，不是 bash：`[[ ]]`、关联数组、`local -n` 都不支持。
        需要完整 shell 就在终端里手动调。

        ## 调试
        脚本不支持断点，用 `set -x` 或 `echo` 排查。
    """

    // ------------------------------------------------------------------ Web

    private val webIndex = """
        <!DOCTYPE html>
        <html lang="zh-CN">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <title>CodePad Web</title>
          <link rel="stylesheet" href="style.css">
        </head>
        <body>
          <div class="card">
            <h1>Hello Web</h1>
            <p>改 index.html / style.css / script.js，右侧实时刷新</p>
            <button id="btn">点我</button>
            <p id="out"></p>
          </div>
          <script src="script.js"></script>
        </body>
        </html>
    """.trimIndent()

    private val webCss = """
        * { box-sizing: border-box; }

        body {
          margin: 0;
          height: 100vh;
          display: flex;
          align-items: center;
          justify-content: center;
          font-family: system-ui, -apple-system, sans-serif;
          background: #0f1117;
          color: #d7dce5;
        }

        .card {
          padding: 28px 36px;
          border-radius: 14px;
          border: 1px solid #2e3440;
          background: #171a21;
          text-align: center;
        }

        h1 { margin: 0 0 8px; font-size: 22px; }
        p { margin: 0 0 16px; color: #9aa4b2; font-size: 14px; }

        button {
          padding: 8px 20px;
          border: 0;
          border-radius: 8px;
          background: #4ea1ff;
          color: #06121f;
          font-weight: 600;
          cursor: pointer;
        }

        button:active { transform: translateY(1px); }
    """.trimIndent()

    private val webJs = """
        const btn = document.getElementById('btn');
        const out = document.getElementById('out');
        let count = 0;

        btn.addEventListener('click', () => {
          count += 1;
          out.textContent = `点了 ${'$'}{count} 次`;
        });
    """.trimIndent()

    private val webReadme: String = """
        ## 预览
        打开 `index.html`，右侧自动出现预览栏；未保存的改动也会即时反映。
        点预览栏的 ▶ 可以全屏。

        ## 文件
        - `index.html` — 页面
        - `style.css` — 样式
        - `script.js` — 交互
    """

    // ------------------------------------------------------------------ Multi

    private val multiReadme: String = """
        一个工程里放了几种语言的独立小程序，用来对比语法 / 试工具链。

        ## 文件
        - `main.c` — C，▶ 运行
        - `main.py` — Python，▶ 运行
        - `main.js` — JavaScript，▶ 运行
        - `lib.rs` — Rust 单文件（无 Cargo.toml，用 rustc 直接编）
        - `src/util.c` — C 的辅助实现

        ## 调试
        C / Rust / Python 都能下断点；JS 只有行级断点。
    """

    // ----------------------------------------------------------------- apply

    fun apply(dir: File, template: String) {
        dir.mkdirs()
        val name = dir.name
        val crate = crateName(name)

        when (template) {
            EMPTY -> {
                File(dir, "README.md").writeText(
                    readme(
                        name,
                        "空工程",
                        """
                        这个目录就是工程根目录，所有文件都保存在这里。

                        ## 用法
                        - 左上角「工程」下拉：切换 / 新建 / 导入 / 导出 / 重命名 / 删除
                        - 资源管理器里长按文件或文件夹：新建、重命名、移动、删除
                        - 右上角 ▶ 运行当前文件，🐞 调试
                        """,
                    ),
                )
            }

            C -> {
                File(dir, "main.c").writeText(cMain + "\n")
                File(dir, ".clang-format").writeText(clangFormat + "\n")
                File(dir, "README.md").writeText(readme(name, "C", cReadme()))
            }

            CMAKE -> {
                File(dir, "src").mkdirs()
                File(dir, "include").mkdirs()
                File(dir, "CMakeLists.txt").writeText(cMakeLists(crate, false, "main.c src/util.c"))
                File(dir, "include/util.h").writeText(utilH + "\n")
                File(dir, "src/util.c").writeText(utilC + "\n")
                File(dir, "main.c").writeText(cMainCmake + "\n")
                File(dir, ".clang-format").writeText(clangFormat + "\n")
                File(dir, ".gitignore").writeText("/build\n")
                File(dir, "README.md").writeText(readme(name, "C · CMake", cppReadme(crate)))
            }

            CPP -> {
                File(dir, "src").mkdirs()
                File(dir, "include").mkdirs()
                File(dir, "CMakeLists.txt").writeText(cMakeLists(crate, true, "main.cpp src/util.cpp"))
                File(dir, "include/util.h").writeText(utilH + "\n")
                File(dir, "src/util.cpp").writeText(utilC + "\n")
                File(dir, "main.cpp").writeText(cppMain + "\n")
                File(dir, ".clang-format").writeText(clangFormat + "\n")
                File(dir, ".gitignore").writeText("/build\n")
                File(dir, "README.md").writeText(readme(name, "C++ · CMake", cppReadme(crate)))
            }

            RUST -> {
                File(dir, "src").mkdirs()
                File(dir, "Cargo.toml").writeText(cargoToml(crate))
                File(dir, "src/main.rs").writeText(rsMain + "\n")
                File(dir, ".gitignore").writeText("/target\n")
                File(dir, "README.md").writeText(readme(name, "Rust · Cargo", rustReadme(crate)))
            }

            PYTHON -> {
                File(dir, "main.py").writeText(pyMain + "\n")
                File(dir, "requirements.txt").writeText(requirements + "\n")
                File(dir, ".gitignore").writeText("__pycache__/\n*.pyc\n")
                File(dir, "README.md").writeText(readme(name, "Python", pyReadme))
            }

            JS -> {
                File(dir, "main.js").writeText(jsMain + "\n")
                File(dir, "README.md").writeText(readme(name, "JavaScript · QuickJS", jsReadme))
            }

            SHELL -> {
                File(dir, "main.sh").writeText(shMain + "\n")
                File(dir, "README.md").writeText(readme(name, "Shell · toybox sh", shReadme))
            }

            WEB -> {
                File(dir, "index.html").writeText(webIndex + "\n")
                File(dir, "style.css").writeText(webCss + "\n")
                File(dir, "script.js").writeText(webJs + "\n")
                File(dir, "README.md").writeText(readme(name, "Web", webReadme))
            }

            MULTI -> {
                File(dir, "main.c").writeText(cMain + "\n")
                File(dir, "main.py").writeText(pyMain + "\n")
                File(dir, "main.js").writeText(jsMain + "\n")
                File(dir, "lib.rs").writeText(rsMain + "\n")
                File(dir, "src").mkdirs()
                File(dir, "src/util.c").writeText(utilC + "\n")
                File(dir, "README.md").writeText(readme(name, "多语言", multiReadme))
            }
        }
    }
}
