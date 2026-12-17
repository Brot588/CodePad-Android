> [!WARNING]
> **Positioning: an offline practice-coding tool for Android tablets (Experimental / WIP)**
> Intended for programming practice, algorithm drills, coursework and small personal experiments; **not a replacement for a desktop IDE and not recommended for production projects**.
> Behaviour may change without notice; see **Known limitations** below.

# CodePad

> Bring a desktop-class editing experience to an Android tablet: syntax highlighting, multi-cursor, global search, built-in C/C++/Rust/Python/JS toolchains, offline builds, a Git panel, live HTML preview and source-level debugging.

A **fully offline** IDE for Android tablets. No network, no Termux, no root:
the toolchains ship inside the APK, so you can open the app and immediately write code, compile, set breakpoints and commit.

**Positioning: a practice-coding tool.** Aimed at learners and tinkerers who want to write, compile, run and debug offline on a tablet, with build outputs kept inside the project. The only target platform is Android arm64 (8.0+), and build outputs are Android native executables; for cross-platform builds, large projects or team work, use a desktop IDE (export the project as a standard CMake / Cargo source tree).

![Main window](docs/screenshot-main.png)

## How it differs from a "mobile code editor"

| | Typical mobile editor | CodePad |
|---|---|---|
| Editor | basic highlighting | syntax highlighting / multi-cursor / find & replace |
| Run | scripting languages only | C/C++/Rust/Python/JS/Shell really compile and run |
| Debug | print statements | gdbserver + DWARF: breakpoints, source-level stepping, variables, program output |
| Completion | keyword lists | clangd / rust-analyzer (LSP) |
| Version control | none | bundled git: status / diff / stage / commit |

## Features

### Editing
- Code editor: syntax highlighting, bracket matching, multi-cursor, find & replace
- Multiple tabs; the title bar shows "file + project" on a single line
- **Global search**: type in the 🔍 field in the top bar, results stream in as you type (`file:line` + snippet); tap a hit to jump there. Large files, binaries and build directories are skipped automatically
- **Settings**: editor font size, indent width, word wrap, terminal font size, auto-save toggle and interval (on by default, 30 s, adjustable 5–300 s) — applied immediately and remembered
- **Auto-save**: every 30 s by default, saves the current modified file; also saves when the app goes to the background. Can be disabled or adjusted in Settings (no crash recovery)
- C/C++ completion and hover (clangd), Rust completion (rust-analyzer, needs a Cargo project)
- **Go to definition** (F12), including **cross-file** jumps (from `.c` to the declaration in `.h`)

![Global search](docs/screenshot-search.png)

![Settings](docs/screenshot-settings.png)

### Projects
- **Project** menu in the top bar: switch / create / import / export / rename / delete, all in one place
- One project = one folder; the explorer no longer repeats the project name
- File tree with drag-to-move, nested folders and real Material icons
- Templates: Empty / C / C++·CMake / Rust / Python / JavaScript / Shell / Web / Multi-language
- **Whole-project zip import/export** through the system file picker; export excludes `build/` and `target/` by default, or use "Export project (with build products)" when needed
- **Build outputs live in the project**: C/C++/CMake outputs go to `<project>/build/`, Rust to `<project>/target/` (auto-added to `.gitignore`, visible in the explorer and collapsed by default); the project menu can "Clean build products…"
- **Import a folder into the current project** from the explorer toolbar; its hierarchy is preserved as a subfolder, and a name clash becomes `name (1)` instead of overwriting anything

![Project menu](docs/screenshot-project-menu.png)

### Build & run
- **C / C++**: clang 21 + lld; CMake projects build via `cmake --build`, with multi-target selection. Programs run on a real PTY, so `scanf` / `cin` / `fgets` work
- **Rust**: rustc 1.100 + cargo; runs `cargo run` when a `Cargo.toml` is present, with the same terminal input support
- **Python**: CPython (bundled via Chaquopy, full standard library); interactive `input()`, with live output
- **JavaScript**: QuickJS; interactive `readline()` / `prompt()` and live `console.log` output
- **Shell**: a real PTY (JNI `forkpty`) with an xterm.js front end; the prompt shows the current path and git branch on one line, and the panel can clear / restart / collapse
- **Prompt returns after every run**: a waiting program stays in the terminal; when it exits (or is stopped) the shell redraws `❯ path`, with no extra Enter needed

![Terminal](docs/screenshot-terminal.png)

### Debugging

> Breakpoints, source-level stepping, variables and program output all work. In C/C++/Rust a step
> moves one source line at a time, so lines without statements (`}`, the `i++` of a `for` header)
> never stall. Stepping into a library call such as `printf` is treated as a step-over, and stepping
> out returns to the call site.

- Breakpoints: click left of the line number; hits are highlighted
- **Conditional breakpoints**: the **Cond** button on the debug panel takes an expression such as `i > 3` or `a == 0 && b != 1`, and only stops when it evaluates to true
- **Watch expressions**: the **Watch** button; evaluated on every pause and shown at the top of the variable list (`★ total + i = 1`)
- Stepping: continue / step over / step into / step out / stop
  - Step over never enters library calls like `printf`: at the `bl` it places a temporary breakpoint at the return address and runs there
  - Step into lands on the first line of the callee; step out follows the frame-pointer chain back to the caller
  - The panel stays put while stepping (variables and output remain visible); the top bar shows `Step over · main.c:16`
- Panel: locals on the left, program output on the right (live `printf` output)
- C/C++/Rust use gdbserver plus a hand-written DWARF reader; Python uses `sys.settrace`; JS uses QuickJS line hooks
- Rust values expand properly: `String`, `Vec<T>` and struct fields (including Rust's field reordering and pointer MTE tags)
- Crashes (SIGSEGV and friends) stop on the offending line and report the signal; press continue to end the session

![Breakpoint debugging](docs/screenshot-debug.png)

### Packages

- **Python**: the package button in the top bar (right after the project icon) → *Python packages…*.
  Type a package name and install; dependencies are resolved recursively. Packages land in
  `files/py-site`, which is added to `sys.path` at run time, so `import` just works.
  - Pure-Python wheels only (`requests`, `rich`, `flask`, …); anything that needs compilation (`numpy`, `pillow`) is skipped with a message
  - The terminal works too: `pip install <name>` / `pip list`
- **Rust**: same button → *Rust dependencies…*, which drives `cargo add` / `cargo remove` and edits
  `[dependencies]` in `Cargo.toml`. You can of course edit `Cargo.toml` by hand and run `cargo build`
  in the terminal — the result is identical

> **Registry source.** Settings → **Registry** offers three choices: **Auto** (mirror in a Chinese
> UI, upstream otherwise), **Mirror** (rsproxy + Tsinghua) and **Direct** (`crates.io` + `pypi.org`).
> A change takes effect on the next package operation; cargo's configuration lives in
> `files/cargo-home/config.toml`.

### Git
- Bundled git 2.56.1, independent of the system git; ~13 MB unpacked on first use
- Changed files coloured by status; tap a file for its diff
- Per-file stage `＋` / unstage `－` / discard `↺` (with confirmation)
- Stage all, commit staged only, commit history

![Git panel](docs/screenshot-git.png)

### Live preview
- Opening an `html` / `css` / `js` file shows a preview pane on the right
- **Unsaved edits are reflected immediately** (an in-memory overlay, nothing written to disk)
- Collapsible, reopenable from the ⋮ menu; press ▶ for full-screen preview

![Live preview](docs/screenshot-live-preview.png)

## Download

> **Preview build of a practice tool — not for production or daily professional use.** It installs and runs, but treat it as experimental.

**[⬇ Download the latest release](https://github.com/Brot588/CodePad-Android/releases/latest)**

**arm64-v8a only**, Android 8.0+.

Checksums for `v5.3`:

```
CodePad-5.3-arm64.apk   219.8 MB (230,443,795 bytes)
SHA-256: 0f5149accee7c2974f45aa953debbffb0d151b7a1b94619fb394e0f46c716aa6
```

The APK is roughly 220 MB because the full C/C++/Rust toolchain is bundled.

## Building

Requires **JDK 17**, **Android SDK 35** and **Gradle 8.10.2**.

```powershell
# 1) JDK / SDK already installed
$env:JAVA_HOME   = "C:\path\to\jdk17"
$env:ANDROID_HOME = "C:\path\to\android-sdk"
gradle assembleDebug

# 2) Put the toolchain in ./toolchain (jdk17/ + android-sdk/ + gradle-8.10.2/)
pwsh -File .\build.ps1

# 3) Or point at an existing toolchain directory
$env:CODEPAD_TOOLCHAIN = "D:\path\to\toolchain"
pwsh -File .\build.ps1
```

`build.ps1` only locates the toolchain, exports the environment and hands over to Gradle — no hard-coded paths.

### ⚠️ The repository does not include the bundled toolchains

The six zips under `app/src/main/assets/` (about 200 MB) are **not committed**:

```
tc.zip      clang / lld / gdbserver / llvm + sysroot
rust.zip    rustc + cargo + rustlib
cmake.zip   cmake + make
clangd.zip  clangd
git.zip     git
ra.zip      rust-analyzer + rust-src
```

The project still builds without them, but the corresponding runtime features will report
"toolchain missing". See [docs/c-toolchain.md](docs/c-toolchain.md) for how they are produced
(extracted from Termux aarch64 packages, with the ELF `DT_RUNPATH` rewritten from
`/data/data/com.termux/files/usr/lib` to `$ORIGIN/../lib`).

## Documentation

| Document | Contents |
|---|---|
| [docs/RELEASE.md](docs/RELEASE.md) | Release process, pre-release checklist, rollback |
| [docs/c-toolchain.md](docs/c-toolchain.md) | How the bundled C / Rust toolchains are extracted and packaged |

## Known limitations

- **Positioned as a practice-coding tool**: built for single files and small projects (practice, drills, coursework); not suitable for large multi-module projects, team collaboration or production use
- **Build outputs target Android arm64 only**: they are dynamically linked Android native executables and run on other Android 8.0+ arm64 devices; they **cannot run directly on Windows / macOS / Linux computers** — for other platforms, rebuild the exported standard project on a desktop toolchain
- **No crash recovery**: auto-save writes during app runtime and when going to the background; unsaved drafts are not preserved if the process is killed directly without `onStop`
- **arm64-v8a only**; `targetSdk 28` (needed to `exec` the bundled binaries), so it **cannot be published on Google Play**
- Best in landscape on a tablet; cramped on a phone
- Global search matches file contents only — no filename / regex / replace
- Few settings: font size, indent width, word wrap, terminal font size, auto-save toggle and interval; theme is fixed
- The debugger has no thread list; breakpoints are read when a session starts, so adding or removing them mid-session requires restarting the debugger
- Conditional breakpoints and watch expressions support integers, arithmetic, `&& || !` and parentheses only — no function calls, no struct field paths, no string comparison
- Python / JavaScript **debug** sessions still do not support interactive `input()` / `readline()` (run mode does); stopping them only delivers EOF to a blocked stdin, so a pure CPU loop cannot be force-killed
- The registry can be switched in Settings (Auto / Mirror / Direct); a change applies from the next package operation onward
- clangd only jumps within one file; rust-analyzer takes tens of seconds to warm up and may be reclaimed by Android's phantom process killer
- Rust / C / Git toolchains unpack on first use, taking seconds to tens of seconds
- No multi-window or split editing
- Files over 8 MB, binary files (containing NUL bytes) or unreadable files open **read-only** and are never written back — this avoids loading huge files into memory or overwriting the original with a placeholder

## License

[GPL-3.0](LICENSE).

The APK bundles third-party components including git (GPL-2.0), gdb/gdbserver and make (GPL-3.0).
See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for copyright and source availability.
