package com.codepad.ide

import android.content.res.Configuration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Input
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.Popup
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.codepad.ide.fs.FileNode
import com.codepad.ide.fs.Project
import com.codepad.ide.fs.Templates
import com.codepad.ide.fs.Workspace
import com.codepad.ide.run.PkgSource
import java.io.File

private val Bg = Color(0xFF12141A)
private val Panel = Color(0xFF171A21)
private val PanelAlt = Color(0xFF1C2029)
private val Stroke = Color(0xFF262B36)
private val Accent = Color(0xFF4EA1FF)
private val Green = Color(0xFF7CE38B)
private val Muted = Color(0xFF8B95A5)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun IdeScreen(c: IdeController) {
    val imeVisible = WindowInsets.isImeVisible
    // 外接键盘（蓝牙/USB）已连接时，输入法往往只剩一条很小的悬浮工具条，
    // 此时不能再按“软键盘占用屏幕”的逻辑把终端面板收起来，否则终端会“弹不出来”。
    val hardKeyboard = LocalConfiguration.current.keyboard != Configuration.KEYBOARD_NOKEYS
    val dockHiddenByIme = imeVisible && !hardKeyboard && (c.editorFocused || c.searchOpen)
    val terminalVisible = c.showTerminal && !dockHiddenByIme
    // 终端真正挂到界面上后再把焦点交给它，避免在面板刚恢复显示时 focus 落空
    LaunchedEffect(terminalVisible, c.terminalFocusRequested) {
        if (terminalVisible && c.terminalFocusRequested) {
            c.terminalFocusRequested = false
            c.applyTerminalFocus()
        }
    }
    val snackbar = remember { SnackbarHostState() }
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(c.toast) {
        val t = c.toast
        if (t != null) {
            c.toast = null
            snackbar.showSnackbar(t)
        }
    }

    Scaffold(
        containerColor = Bg,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                expandedHeight = 48.dp,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Panel,
                    titleContentColor = Color(0xFFD7DCE5),
                ),
                title = {
                    if (c.searchOpen) {
                        val searchFocus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { searchFocus.requestFocus() }
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .width(320.dp)
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(17.dp))
                                    .background(Color(0xFF262B36))
                                    .padding(start = 11.dp, end = 3.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Search,
                                    contentDescription = null,
                                    tint = Green,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(7.dp))
                                BasicTextField(
                                    value = c.searchQuery,
                                    onValueChange = {
                                        c.searchQuery = it
                                        c.scheduleSearch()
                                    },
                                    singleLine = true,
                                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp, color = Color(0xFFE6EAF2)),
                                    cursorBrush = SolidColor(Green),
                                    modifier = Modifier.weight(1f).focusRequester(searchFocus),
                                    decorationBox = { inner ->
                                        if (c.searchQuery.isEmpty()) {
                                            Text(Loc.t("在工程中搜索…"), fontSize = 13.sp, color = Color(0xFF7A8494))
                                        }
                                        inner()
                                    },
                                )
                                Text(
                                    text = if (c.searchBusy) "…" else c.searchResults.size.toString(),
                                    fontSize = 10.sp,
                                    color = Muted,
                                    modifier = Modifier.padding(horizontal = 5.dp),
                                )
                                IconButton(onClick = { c.closeSearch() }, modifier = Modifier.size(24.dp)) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = Loc.t("关闭搜索"),
                                        tint = Muted,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                            if (c.searchResults.isNotEmpty()) {
                                val gapPx = with(LocalDensity.current) { 40.dp.roundToPx() }
                                Popup(
                                    alignment = Alignment.TopEnd,
                                    offset = IntOffset(0, gapPx),
                                    properties = PopupProperties(focusable = false),
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = Color(0xFF1B2029),
                                        border = BorderStroke(1.dp, Color(0xFF2E3542)),
                                        shadowElevation = 14.dp,
                                        modifier = Modifier.width(340.dp),
                                    ) {
                                        Column(
                                            Modifier
                                                .heightIn(max = 300.dp)
                                                .verticalScroll(rememberScrollState())
                                                .padding(vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = c.searchResults.size.toString() + Loc.t(" 个结果") +
                                                    (if (c.searchSummary.isNotBlank()) " · " + c.searchSummary else ""),
                                                fontSize = 10.sp,
                                                color = Muted,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp),
                                            )
                                            val root = c.project?.dir ?: File("/")
                                            c.searchResults.take(200).forEach { h ->
                                                val rel = Workspace.relativePath(root, File(h.path))
                                                Row(
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .clickable {
                                                            c.openHit(h)
                                                            c.closeSearch()
                                                        }
                                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = rel + ":" + h.line,
                                                        fontSize = 10.5.sp,
                                                        color = Accent,
                                                        maxLines = 1,
                                                    )
                                                    Spacer(Modifier.width(10.dp))
                                                    Text(
                                                        text = h.text.trim(),
                                                        fontSize = 10.5.sp,
                                                        color = Color(0xFFC7CEDA),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = c.active?.name ?: (c.project?.name ?: "CodePad"),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (c.dirty) {
                                Box(
                                    Modifier
                                        .padding(start = 6.dp)
                                        .size(7.dp)
                                        .background(Accent, RoundedCornerShape(50))
                                )
                            }
                            if (c.active != null && !c.project?.name.isNullOrBlank()) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = c.project?.name ?: "",
                                    fontSize = 11.sp,
                                    color = Color(0xFF5C6773),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { c.showSidebar = !c.showSidebar }) {
                        Icon(Icons.Filled.Folder, contentDescription = Loc.t("资源管理器"), tint = Muted)
                    }
                },
                actions = {
                    IconButton(onClick = { c.toggleSearch() }) {
                        Icon(
                            Icons.Filled.Search,
                            contentDescription = Loc.t("搜索"),
                            tint = if (c.searchOpen) Green else Muted,
                        )
                    }
                    Box {
                        var projectOpen by remember { mutableStateOf(false) }
                        IconButton(onClick = { projectOpen = true }) {
                            Icon(
                                Icons.Filled.FolderOpen,
                                contentDescription = Loc.t("工程"),
                                tint = if (projectOpen) Green else Muted,
                            )
                        }
                        DropdownMenu(expanded = projectOpen, onDismissRequest = { projectOpen = false }) {
                            c.projects.forEach { p ->
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                if (p.id == c.project?.id) Icons.Filled.FolderOpen else Icons.Filled.Folder,
                                                null,
                                                tint = if (p.id == c.project?.id) Green else Muted,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(p.name, fontSize = 13.sp)
                                        }
                                    },
                                    onClick = {
                                        projectOpen = false
                                        if (p.id != c.project?.id) c.switchProject(p)
                                    },
                                )
                            }
                            HorizontalDivider(color = Stroke)
                            DropdownMenuItem(
                                text = { Text(Loc.t("新建工程…")) },
                                onClick = { projectOpen = false; c.openDialog("newProject") },
                            )
                            DropdownMenuItem(
                                text = { Text(Loc.t("导入工程（zip）")) },
                                onClick = { projectOpen = false; c.startImport() },
                            )
                            DropdownMenuItem(
                                text = { Text(Loc.t("导出当前工程（zip）")) },
                                onClick = { projectOpen = false; c.startExport() },
                            )
                            DropdownMenuItem(
                                text = { Text(Loc.t("导出当前工程（含构建产物）")) },
                                onClick = { projectOpen = false; c.startExport(includeProducts = true) },
                            )
                            DropdownMenuItem(
                                text = { Text(Loc.t("清理构建产物…")) },
                                onClick = { projectOpen = false; c.openDialog("cleanProducts") },
                            )
                            DropdownMenuItem(
                                text = { Text(Loc.t("重命名当前工程…")) },
                                onClick = { projectOpen = false; c.openDialog("renameProject") },
                            )
                            DropdownMenuItem(
                                text = { Text(Loc.t("删除当前工程…")) },
                                onClick = { projectOpen = false; c.openDialog("deleteProject") },
                            )
                        }
                    }
                    // 包管理：Python 包 / Rust 依赖 合成一个入口，点开再选
                    Box {
                        var pkgOpen by remember { mutableStateOf(false) }
                        IconButton(onClick = { pkgOpen = true }) {
                            Icon(
                                Icons.Filled.Inventory2,
                                contentDescription = Loc.t("包管理"),
                                tint = if (pkgOpen) Green else Muted,
                            )
                        }
                        DropdownMenu(expanded = pkgOpen, onDismissRequest = { pkgOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(Loc.t("Python 包管理…")) },
                                onClick = { pkgOpen = false; c.openPackages() },
                            )
                            DropdownMenuItem(
                                text = { Text(Loc.t("Rust 依赖…")) },
                                onClick = { pkgOpen = false; c.openCargoDeps() },
                            )
                        }
                    }
                    IconButton(onClick = { c.js("CP.requestSave()") }) {
                        Icon(Icons.Filled.Save, contentDescription = Loc.t("保存"), tint = Muted)
                    }
                    IconButton(onClick = { c.toggleTerminal(terminalVisible) }) {
                        Icon(
                            Icons.Filled.Terminal,
                            contentDescription = Loc.t("终端"),
                            tint = if (terminalVisible) Green else Muted,
                        )
                    }
                    IconButton(onClick = { c.startDebug() }) {
                        Icon(
                            Icons.Filled.BugReport,
                            contentDescription = Loc.t("调试"),
                            tint = if (c.debugActive) Green else Muted,
                        )
                    }
                    if (c.runningTask) {
                        IconButton(onClick = { c.stopRun() }) {
                            Icon(Icons.Filled.Stop, contentDescription = Loc.t("停止"), tint = Green)
                        }
                    } else {
                        IconButton(onClick = { c.js("CP.requestRun()") }) {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = Loc.t("运行"),
                                tint = Muted,
                            )
                        }
                    }

                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                Icons.Filled.MoreVert,
                                contentDescription = Loc.t("更多"),
                                tint = if (menuOpen) Green else Muted,
                            )
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(Loc.t("跳转到定义（F12）")) },
                                onClick = { menuOpen = false; c.js("CP.gotoDefinition()") },
                            )
                            HorizontalDivider(color = Stroke)
                            DropdownMenuItem(
                                text = { Text(Loc.t("选择运行目标…")) },
                                onClick = { menuOpen = false; c.chooseRunTarget() },
                            )
                            DropdownMenuItem(
                                text = { Text(if (c.webPreviewVisible) Loc.t("收起网页预览") else Loc.t("网页预览（实时）")) },
                                onClick = { menuOpen = false; c.toggleWebPreviewMenu() },
                            )
                            DropdownMenuItem(
                                text = { Text(Loc.t("设置…")) },
                                onClick = { menuOpen = false; c.openDialog("settings") },
                            )
                            DropdownMenuItem(
                                text = { Text(Loc.t("重载扩展")) },
                                onClick = { menuOpen = false; c.reloadExtensions() },
                            )
                            DropdownMenuItem(
                                text = { Text(Loc.t("关于 CodePad")) },
                                onClick = { menuOpen = false; c.openDialog("about") },
                            )
                        }
                    }
                },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .imePadding()
        ) {
            TabStrip(c)
            HorizontalDivider(color = Stroke)
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (c.showSidebar) {
                    ExplorerPanel(c, Modifier.width(250.dp).fillMaxHeight())
                    Box(Modifier.width(1.dp).fillMaxHeight().background(Stroke))
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxHeight()) { EditorPane(c) }
                        if (c.webPreviewVisible && c.webPreviewPath != null) {
                            Box(Modifier.width(1.dp).fillMaxHeight().background(Stroke))

                        }
                    }
                }
            }
            // 软键盘弹出时把底部面板整个收起来，把空间还给编辑区；
            // 但连接了蓝牙/USB 键盘时输入法不占空间，终端面板必须保持可见
            if (c.showTerminal && !dockHiddenByIme) {
                HorizontalDivider(color = Stroke)
                BottomDock(c, c.terminalHeight)
            }
            StatusBar(c)
        }
        }
    }

    IdeDialogs(c)
}

@Composable
private fun TabStrip(c: IdeController) {
    if (c.tabs.isEmpty()) return
    Row(
        Modifier
            .fillMaxWidth()
            .height(36.dp)
            .background(Panel)
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        c.tabs.forEach { f ->
            val selected = f == c.active
            Row(
                Modifier
                    .padding(horizontal = 2.dp, vertical = 3.dp)
                    .background(
                        if (selected) PanelAlt else Color.Transparent,
                        RoundedCornerShape(6.dp),
                    )
                    .clickable { c.openFile(f) }
                    .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FileTypeIcon(f.name, false, false, 12.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = f.name,
                    color = if (selected) Color(0xFFE6EAF2) else Muted,
                    maxLines = 1,
                    style = LocalTextStyle.current.merge(
                        TextStyle(
                            fontSize = 12.sp,
                            lineHeight = 12.sp,
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                        )
                    ),
                )
                IconButton(
                    onClick = { c.closeTab(f) },
                    modifier = Modifier.size(20.dp),
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = null,
                        tint = Muted,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

private class DragHost {
    var node: FileNode? by mutableStateOf(null)
    var pos: Offset by mutableStateOf(Offset.Zero)
    var travelled: Float by mutableStateOf(0f)
    var panelOrigin: Offset by mutableStateOf(Offset.Zero)
    val rects = HashMap<String, Rect>()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExplorerPanel(c: IdeController, modifier: Modifier) {
    var menuFor by remember { mutableStateOf<File?>(null) }
    val host = remember { DragHost() }

    val hoverPath = if (host.node != null) {
        host.rects.entries.firstOrNull { it.value.contains(host.pos) }?.key
    } else null

    Column(modifier.background(Panel)) {
        // 工具条
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                Loc.t("资源管理器"),
                fontSize = 10.sp,
                color = Color(0xFF5C6773),
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { c.refreshTree() }, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Filled.Refresh, null, tint = Muted, modifier = Modifier.size(14.dp))
            }
            IconButton(onClick = { c.openDialog("newFile", c.project?.dir) }, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Filled.Add, null, tint = Muted, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = { c.openDialog("newFolder", c.project?.dir) }, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Filled.CreateNewFolder, null, tint = Muted, modifier = Modifier.size(15.dp))
            }
            // 导入：文件和文件夹合成一个入口，点开再选
            Box {
                var importOpen by remember { mutableStateOf(false) }
                IconButton(onClick = { importOpen = true }, modifier = Modifier.size(28.dp)) {
                    Icon(
                        Icons.Filled.Input,
                        contentDescription = Loc.t("导入"),
                        tint = if (importOpen) Green else Muted,
                        modifier = Modifier.size(15.dp),
                    )
                }
                DropdownMenu(expanded = importOpen, onDismissRequest = { importOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(Loc.t("导入文件…")) },
                        onClick = { importOpen = false; c.startImportFiles() },
                    )
                    DropdownMenuItem(
                        text = { Text(Loc.t("导入文件夹到当前工程…")) },
                        onClick = { importOpen = false; c.startImportFolder() },
                    )
                }
            }
        }
        HorizontalDivider(color = Stroke)

        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { host.panelOrigin = it.positionInRoot() }
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                userScrollEnabled = host.node == null,
            ) {
                items(c.files, key = { it.file.absolutePath }) { node ->
                    TreeRow(
                        c = c,
                        host = host,
                        node = node,
                        menuOpen = menuFor == node.file,
                        onMenu = { menuFor = it },
                        isDropTarget = hoverPath == node.file.absolutePath,
                        onDropFinished = { n, moved ->
                            if (moved < 26f) {
                                menuFor = n.file
                            } else {
                                val key = host.rects.entries.firstOrNull { it.value.contains(host.pos) }?.key
                                val t = key?.let { p -> c.files.firstOrNull { it.file.absolutePath == p } }
                                if (t != null) {
                                    val dest = if (t.isDir) t.file else t.file.parentFile
                                    if (dest != null && dest.absolutePath != n.file.parentFile?.absolutePath) {
                                        c.moveNode(n.file, dest)
                                    }
                                }
                            }
                        },
                    )
                }
                if (c.files.isEmpty()) {
                    item {
                        Text(
                            Loc.t("空工程 · 点右上角 + 新建文件"),
                            fontSize = 11.sp,
                            color = Color(0xFF4A5261),
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
                item {
                    Text(
                        Loc.t("长按拖动文件到文件夹，或松手打开菜单"),
                        fontSize = 10.sp,
                        color = Color(0xFF3E4552),
                        modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 14.dp),
                    )
                }
            }

            val drag = host.node
            if (drag != null) {
                val p = host.pos - host.panelOrigin
                Row(
                    Modifier
                        .offset { IntOffset(p.x.toInt() + 14, p.y.toInt() - 34) }
                        .background(Color(0xFF2B3A55), RoundedCornerShape(7.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FileTypeIcon(drag.name, drag.isDir, false, 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(drag.name, fontSize = 11.sp, color = Color(0xFFE6EAF2))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeRow(
    c: IdeController,
    host: DragHost,
    node: FileNode,
    menuOpen: Boolean,
    onMenu: (File?) -> Unit,
    isDropTarget: Boolean,
    onDropFinished: (FileNode, Float) -> Unit,
) {
    val selected = node.file == c.active
    val isOpen = c.expanded.contains(node.file.absolutePath)

    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .height(34.dp)
                .onGloballyPositioned { host.rects[node.file.absolutePath] = it.boundsInRoot() }
                .background(
                    when {
                        isDropTarget -> Color(0xFF24405F)
                        selected -> Color(0xFF1F2937)
                        else -> Color.Transparent
                    }
                )
                .clickable {
                    if (node.isDir) c.toggleFolder(node) else c.openFile(node.file)
                }
                .pointerInput(node.file.absolutePath) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { local ->
                            val b = host.rects[node.file.absolutePath]
                            host.node = node
                            host.pos = (b?.topLeft ?: Offset.Zero) + local
                            host.travelled = 0f
                        },
                        onDrag = { change, delta ->
                            change.consume()
                            host.pos += delta
                            host.travelled += delta.getDistance()
                        },
                        onDragEnd = {
                            val n = host.node
                            val moved = host.travelled
                            host.node = null
                            host.travelled = 0f
                            if (n != null) onDropFinished(n, moved)
                        },
                        onDragCancel = {
                            host.node = null
                            host.travelled = 0f
                        },
                    )
                }
                .padding(start = (6 + node.depth * 14).dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (node.isDir) {
                Icon(
                    imageVector = if (isOpen) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = Muted,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(3.dp))
                FileTypeIcon(node.name, true, isOpen, 15.dp)
            } else {
                Spacer(Modifier.width(17.dp))
                FileTypeIcon(node.name, false, false, 15.dp)
            }
            Spacer(Modifier.width(7.dp))
            Text(
    node.name,
    color = if (node.isDir) Color(0xFFD7DCE5) else Color(0xFFC2C9D6),
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.weight(1f),
    style = LocalTextStyle.current.merge(
        TextStyle(
            fontSize = 12.sp,
            lineHeight = 12.sp,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
        )
    ),
)
            IconButton(onClick = { onMenu(node.file) }, modifier = Modifier.size(22.dp)) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = Loc.t("文件操作"),
                    tint = Color(0xFF5C6773),
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenu(null) }) {
            val parent = if (node.isDir) node.file else (node.file.parentFile ?: c.project!!.dir)
            DropdownMenuItem(
                text = { Text(Loc.t("新建文件")) },
                onClick = { onMenu(null); c.openDialog("newFile", parent) },
            )
            DropdownMenuItem(
                text = { Text(Loc.t("新建文件夹")) },
                onClick = { onMenu(null); c.openDialog("newFolder", parent) },
            )
            if (node.isDir) {
                DropdownMenuItem(
                    text = { Text(Loc.t("展开 / 折叠")) },
                    onClick = { onMenu(null); c.toggleFolder(node) },
                )
            }
            DropdownMenuItem(
                text = { Text(Loc.t("移动到文件夹…")) },
                onClick = { onMenu(null); c.openDialog("moveNode", node.file) },
            )
            if (node.file.parentFile?.absolutePath != c.project?.dir?.absolutePath) {
                DropdownMenuItem(
                    text = { Text(Loc.t("移到上一层")) },
                    onClick = {
                        onMenu(null)
                        node.file.parentFile?.parentFile?.let { up -> c.moveNode(node.file, up) }
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(Loc.t("重命名")) },
                onClick = { onMenu(null); c.openDialog("renameNode", node.file) },
            )
            DropdownMenuItem(
                text = { Text(Loc.t("删除"), color = Color(0xFFFF8A80)) },
                onClick = { onMenu(null); c.openDialog("deleteNode", node.file) },
            )
        }
    }
}

@Composable
private fun EditorPane(c: IdeController) {
    Box(Modifier.fillMaxSize().background(Bg)) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (c.active == null) 0f else 1f),
            factory = { ctx -> createEditorWebView(ctx, c) },
        )
        if (c.active == null) {
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    c.project?.name ?: "CodePad",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF3C4454),
                )
                Spacer(Modifier.height(8.dp))
                Text(Loc.t("从左侧选择文件，或长按文件夹新建"), fontSize = 12.sp, color = Muted)
            }
        }
    }
}

@Composable
private fun BottomDock(c: IdeController, panelHeight: Int) {
    val density = LocalDensity.current
    Column(
        Modifier
            .fillMaxWidth()
            .height(panelHeight.dp)
            .background(Color(0xFF0E1015))
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(32.dp)
                .background(Panel)
                .pointerInput(Unit) {
                    detectVerticalDragGestures { change, dragAmount ->
                        change.consume()
                        val deltaDp = with(density) { dragAmount.toDp().value }
                        c.terminalHeight = (c.terminalHeight - deltaDp).toInt().coerceIn(140, 640)
                    }
                }
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockTab(Loc.t("终端"), c.bottomTab == TERMINAL_TAB) { c.bottomTab = TERMINAL_TAB }
            Spacer(Modifier.width(4.dp))
            DockTab(
                if (c.debugActive && c.debugPaused) Loc.t("调试 ●") else Loc.t("调试"),
                c.bottomTab == DEBUG_TAB,
            ) { c.bottomTab = DEBUG_TAB }
            Spacer(Modifier.width(4.dp))
            DockTab("Git", c.bottomTab == GIT_TAB) {
                c.bottomTab = GIT_TAB
                c.gitRefresh()
            }

            Spacer(Modifier.weight(1f))

            if (c.bottomTab == TERMINAL_TAB) {
                IconButton(onClick = { c.ensureTerminal(); c.clearTerminal() }, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = Loc.t("清屏"), tint = Muted, modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = { c.restartTerminal() }, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Filled.RestartAlt, contentDescription = Loc.t("重启终端"), tint = Muted, modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = { c.showTerminal = false }, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = Loc.t("收起终端"), tint = Muted, modifier = Modifier.size(15.dp))
                }
            } else {
                if (c.debugActive) {
                    // 调试相关的设置放到面板右上角，不用再翻 ⋮ 菜单
                    DebugTextBtn(Loc.t("断点")) { c.js("CP.toggleBreakpointAtCursor()") }
                    DebugTextBtn(
                        Loc.t("条件"),
                        if (c.debugPaused) Muted else Muted.copy(alpha = 0.35f),
                    ) { c.openBreakpointCondition() }
                    DebugTextBtn(Loc.t("监视")) { c.openWatchExpression() }
                    Box(Modifier.width(1.dp).height(14.dp).background(Stroke))
                    Spacer(Modifier.width(4.dp))
                    // 按钮位置固定：单步时整个面板不会因为按钮消失/挪位而跳一下。
                    // 单步按钮一直可点：连点几下会把命令排队，程序一条条走完，不会漏掉点击。
                    val on = c.debugPaused
                    DebugBtn(Icons.Filled.PlayArrow, Loc.t("继续"), if (on) Green else Muted.copy(alpha = 0.35f), enabled = on) { c.debugContinue() }
                    DebugBtn(Icons.Filled.SkipNext, Loc.t("单步跳过"), Muted) { c.debugStepOver() }
                    DebugBtn(Icons.Filled.ArrowDownward, Loc.t("单步进入"), Muted) { c.debugStepInto() }
                    DebugBtn(Icons.Filled.ArrowUpward, Loc.t("跳出"), Muted) { c.debugStepOut() }
                    DebugBtn(Icons.Filled.Stop, Loc.t("停止"), Color(0xFFFF8A80)) { c.debugStop() }
                }
            }
        }
        HorizontalDivider(color = Stroke)
        Box(Modifier.fillMaxSize()) {
            // 终端 WebView 始终存在，切换 Tab 不会丢会话
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                // 复用已有 WebView：键盘弹出时会把它从组合里摘掉再挂回来，不能重建，否则会话丢失
                factory = { ctx ->
                    val existing = c.terminalView
                    if (existing != null) {
                        (existing.parent as? android.view.ViewGroup)?.removeView(existing)
                        existing
                    } else {
                        createTerminalWebView(ctx, c)
                    }
                },
            )
            if (c.bottomTab == DEBUG_TAB) {
                DebugContent(c)
            }
            if (c.bottomTab == GIT_TAB) {
                GitContent(c)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DockTab(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = 11.sp,
        color = if (active) Color(0xFFE6EAF2) else Muted,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (active) PanelAlt else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun DebugBtn(
    icon: ImageVector,
    label: String,
    tint: Color = Muted,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(28.dp)) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(16.dp))
    }
}

/** 调试面板右上角的小文字按钮（断点 / 条件 / 监视） */
@Composable
private fun DebugTextBtn(label: String, tint: Color = Muted, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
        modifier = Modifier.height(26.dp),
    ) {
        Text(label, fontSize = 11.sp, color = tint)
    }
}

@Composable
private fun GitContent(c: IdeController) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF141821))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (c.gitRepo) {
                Text(
                    "⎇ ${c.gitBranch.ifBlank { "?" }}",
                    fontSize = 11.sp,
                    color = Color(0xFF4EA1FF),
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.width(8.dp))
                DockTab("改动 ${c.gitStatus.size}", c.gitTab == "changes") {
                    c.gitTab = "changes"
                    c.gitRefresh()
                }
                DockTab(Loc.t("历史"), c.gitTab == "history") { c.gitShowHistory() }
            } else {
                Text(Loc.t("这个工程还不是 git 仓库"), fontSize = 11.sp, color = Muted)
            }
            Spacer(Modifier.weight(1f))
            if (c.gitRepo && c.gitTab == "changes" && c.gitStatus.isNotEmpty()) {
                TextButton(onClick = { c.gitStageAll() }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(Loc.t("全部暂存"), fontSize = 11.sp)
                }
            }
            TextButton(onClick = { c.gitRefresh() }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(if (c.gitBusy) Loc.t("刷新中…") else Loc.t("刷新"), fontSize = 11.sp)
            }
            if (!c.gitRepo) {
                TextButton(onClick = { c.gitInit() }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(Loc.t("初始化"), fontSize = 11.sp)
                }
            }
        }
        if (!c.gitRepo) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(Loc.t("点右上「初始化」把这个工程变成 git 仓库"), fontSize = 11.sp, color = Muted)
            }
            return@Column
        }
        HorizontalDivider(color = Stroke)
        Row(Modifier.weight(1f)) {
            if (c.gitTab == "history") {
                LazyColumn(Modifier.fillMaxWidth().fillMaxHeight().padding(top = 2.dp)) {
                    items(c.gitHistory.size) { i ->
                        Text(
                            c.gitHistory[i],
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFC2C9D6),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(vertical = 3.dp),
                        )
                    }
                }
            } else {
                LazyColumn(Modifier.weight(0.5f).fillMaxHeight().padding(top = 2.dp)) {
                    items(c.gitStatus.size) { i ->
                        val line = c.gitStatus[i]
                        val xy = line.take(2)
                        val path = line.drop(3).trim()
                        val staged = xy[0] != ' ' && xy[0] != '?'
                        val untracked = xy == "??"
                        val color = when {
                            untracked || xy[0] == 'A' -> Color(0xFF7CE38B)
                            xy.contains('D') -> Color(0xFFFF8A80)
                            xy.contains('M') -> Color(0xFFE0B25C)
                            else -> Color(0xFFC2C9D6)
                        }
                        val selected = c.gitSelected == path
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    if (selected) Color(0xFF1B202B) else Color.Transparent,
                                    RoundedCornerShape(4.dp),
                                )
                                .clickable { c.gitSelectFile(path) }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(xy, fontSize = 10.sp, color = color, fontFamily = FontFamily.Monospace)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                path,
                                fontSize = 10.sp,
                                color = Color(0xFFC2C9D6),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (staged) {
                                SmallAction("－") { c.gitUnstage(path) }
                            } else {
                                SmallAction("＋") { c.gitStage(path) }
                            }
                            SmallAction("↺") {
                                c.gitDiscardPath = path
                                c.openDialog("gitDiscard")
                            }
                        }
                    }
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(Stroke))
                Box(
                    Modifier
                        .weight(0.5f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 6.dp, top = 2.dp)
                ) {
                    Text(
                        when {
                            c.gitSelected != null && c.gitDiff.isBlank() -> "（${c.gitSelected} 没有文本差异）"
                            c.gitDiff.isNotBlank() -> c.gitDiff
                            c.gitLastCommit.isNotBlank() -> "最近提交：${c.gitLastCommit}\n\n点左边的文件看 diff；＋ 暂存，－ 取消暂存，↺ 丢弃"
                            else -> Loc.t("还没有任何提交")
                        },
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF9AA4B2),
                    )
                }
            }
        }
        if (c.gitTab == "changes") {
            HorizontalDivider(color = Stroke)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFF1B202B),
                    border = BorderStroke(1.dp, Stroke),
                ) {
                    BasicTextField(
                        value = c.gitCommitMsg,
                        onValueChange = { c.gitCommitMsg = it },
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, color = Color(0xFFE6EAF2)),
                        cursorBrush = SolidColor(Color(0xFF4EA1FF)),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                        decorationBox = { inner ->
                            Box(Modifier.heightIn(min = 18.dp)) {
                                if (c.gitCommitMsg.isEmpty()) {
                                    Text(Loc.t("提交信息（提交已暂存的改动）"), fontSize = 11.sp, color = Muted)
                                }
                                inner()
                            }
                        },
                    )
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { c.gitCommit() },
                    modifier = Modifier.height(36.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Text(Loc.t("提交"), fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun SmallAction(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(24.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 12.sp, color = Color(0xFF9AA4B2))
    }
}
@Composable
private fun DebugContent(c: IdeController) {
    if (!c.debugActive) {
        Box(
            Modifier.fillMaxSize().background(Color(0xFF141821)),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    Loc.t("点顶栏 🐞 开始调试"),
                    fontSize = 12.sp,
                    color = Color(0xFFC2C9D6),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    Loc.t("Python / JavaScript / C / Rust · 点行号设断点"),
                    fontSize = 11.sp,
                    color = Muted,
                )
                val name = c.active?.name ?: ""
                if (name.endsWith(".c") || name.endsWith(".rs")) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        Loc.t("C / Rust 首次调试要解压工具链，需要稍等一下"),
                        fontSize = 10.sp,
                        color = Muted,
                    )
                }
            }
        }
        return
    }
    if (!c.debugStarted) {
        Box(
            Modifier.fillMaxSize().background(Color(0xFF141821)),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(Loc.t("正在准备调试…"), fontSize = 12.sp, color = Color(0xFFC2C9D6))
                Spacer(Modifier.height(6.dp))
                Text(
                    if (c.debugPrep.isBlank()) c.debugReason else c.debugPrep,
                    fontSize = 11.sp,
                    color = Color(0xFF82AAFF),
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    Loc.t("首次调试需要解压工具链（约 230MB），几十秒内完成"),
                    fontSize = 10.sp,
                    color = Muted,
                )
            }
        }
        return
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF141821))) {
        // 一行状态：单步跳过 · main.c:6（停在库里时后面还会跟一句说明）
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                c.debugWhere,
                fontSize = 10.sp,
                color = Color(0xFF82AAFF),
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(color = Stroke)
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 8.dp, vertical = 6.dp)) {
                Text(Loc.t("变量"), fontSize = 10.sp, color = Muted, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                LazyColumn {
                    items(c.debugVars) { pair ->
                        Row {
                            Text(
                                pair.first,
                                fontSize = 11.sp,
                                color = Color(0xFF82AAFF),
                                fontFamily = FontFamily.Monospace,
                            )
                            Text(" = ", fontSize = 11.sp, color = Muted)
                            Text(
                                pair.second,
                                fontSize = 11.sp,
                                color = Color(0xFFC2C9D6),
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (pair.second.trim().matches(Regex("^-?\\d{7,}$"))) {
                                Text(Loc.t("(可能未初始化) "), fontSize = 9.sp, color = Color(0xFF6B7280))
                            }
                        }
                    }
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Stroke))
            Column(Modifier.weight(1.2f).fillMaxHeight().padding(horizontal = 8.dp, vertical = 6.dp)) {
                Text(Loc.t("输出"), fontSize = 10.sp, color = Muted, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                val scroll = rememberScrollState()
                LaunchedEffect(c.debugOut) { scroll.animateScrollTo(scroll.maxValue) }
                Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    Text(
                        c.debugOut.ifBlank { "（程序没有输出）" },
                        fontSize = 11.sp,
                        color = Color(0xFFC2C9D6),
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusBar(c: IdeController) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(22.dp)
            .background(Color(0xFF0E1015))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).background(if (c.dirty) Color(0xFFE0B25C) else Green, RoundedCornerShape(50)))
        Spacer(Modifier.width(6.dp))
        Text(c.statusLine, fontSize = 10.sp, color = Muted, maxLines = 1)
        Spacer(Modifier.weight(1f))
        Text(c.project?.name ?: "", fontSize = 10.sp, color = Color(0xFF4A5261), maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Text(c.activeLang?.name ?: "—", fontSize = 10.sp, color = Color(0xFF4A5261))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchPanel(c: IdeController, modifier: Modifier = Modifier) {
    Column(modifier.background(Panel).padding(horizontal = 8.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(Loc.t("全局搜索"), fontSize = 11.sp, color = Muted, modifier = Modifier.weight(1f))
            TextButton(onClick = { c.searchOpen = false }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(Loc.t("关闭"), fontSize = 10.sp)
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            color = Color(0xFF1B202B),
            border = BorderStroke(1.dp, Stroke),
        ) {
            BasicTextField(
                value = c.searchQuery,
                onValueChange = { c.searchQuery = it },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, color = Color(0xFFE6EAF2)),
                cursorBrush = SolidColor(Color(0xFF4EA1FF)),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                decorationBox = { inner ->
                    Box(Modifier.heightIn(min = 18.dp)) {
                        if (c.searchQuery.isEmpty()) Text(Loc.t("要搜什么？"), fontSize = 12.sp, color = Muted)
                        inner()
                    }
                },
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { c.runSearch() }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(if (c.searchBusy) Loc.t("搜索中…") else Loc.t("搜索"), fontSize = 11.sp)
            }
            TextButton(
                onClick = {
                    c.searchCase = !c.searchCase
                    if (c.searchQuery.isNotBlank()) c.runSearch()
                },
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(if (c.searchCase) Loc.t("Aa 区分大小写") else Loc.t("Aa 忽略大小写"), fontSize = 10.sp, color = Muted)
            }
        }
        if (c.searchSummary.isNotBlank()) {
            Text(c.searchSummary, fontSize = 10.sp, color = Muted, modifier = Modifier.padding(vertical = 2.dp))
        }
        HorizontalDivider(color = Stroke)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(c.searchResults.size) { i ->
                val h = c.searchResults[i]
                val rel = h.path.removePrefix((c.project?.dir?.absolutePath ?: "") + "/")
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { c.openHit(h) }
                        .padding(vertical = 4.dp, horizontal = 2.dp)
                ) {
                    Text(
                        rel + ":" + h.line,
                        fontSize = 10.sp,
                        color = Color(0xFF4EA1FF),
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        h.text,
                        fontSize = 10.sp,
                        color = Color(0xFFC2C9D6),
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingStepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.sp, color = Color(0xFFD7DCE5), modifier = Modifier.weight(1f))
        TextButton(onClick = onMinus, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("−", fontSize = 16.sp) }
        Text(value, fontSize = 12.sp, color = Color(0xFF4EA1FF), fontFamily = FontFamily.Monospace)
        TextButton(onClick = onPlus, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("+", fontSize = 16.sp) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdeDialogs(c: IdeController) {
    val d = c.dialog ?: return

    var field by remember(d, c.dialogTarget, c.project?.id) {
        val initial = when (d) {
            "renameNode" -> c.dialogTarget?.name ?: ""
            "renameProject" -> c.project?.name ?: ""
            "bpCondition" -> c.currentConditionText()
            "watch" -> c.currentWatchText()
            else -> ""
        }
        mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length)))
    }
    var template by remember(d) { mutableStateOf(if (d == "newProject") Templates.MULTI else Templates.EMPTY) }

    when (d) {
        "settings" -> AlertDialog(
            onDismissRequest = { c.closeDialog() },
            title = { Text(Loc.t("设置")) },
            text = {
                Column {
                    SettingStepper(
                        Loc.t("编辑器字号"),
                        c.editorFontSize.toString(),
                        { c.changeEditorFontSize(c.editorFontSize - 1) },
                        { c.changeEditorFontSize(c.editorFontSize + 1) },
                    )
                    Text(Loc.t("缩进宽度"), fontSize = 12.sp, color = Color(0xFFD7DCE5))
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        listOf(2, 4, 8).forEach { n ->
                            FilterChip(
                                selected = c.editorTabSize == n,
                                onClick = { c.changeTabSize(n) },
                                label = { Text("$n", fontSize = 11.sp) },
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(Loc.t("自动换行"), fontSize = 12.sp, color = Color(0xFFD7DCE5), modifier = Modifier.weight(1f))
                        Switch(checked = c.editorWordWrap, onCheckedChange = { c.changeWordWrap(it) })
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(Loc.t("自动保存"), fontSize = 12.sp, color = Color(0xFFD7DCE5), modifier = Modifier.weight(1f))
                        Switch(checked = c.autoSaveEnabled, onCheckedChange = { c.changeAutoSave(it) })
                    }
                    if (c.autoSaveEnabled) {
                        SettingStepper(
                            Loc.t("自动保存间隔"),
                            if (Loc.isEn()) "${c.autoSaveSeconds}s" else "${c.autoSaveSeconds} 秒",
                            { c.stepAutoSaveSeconds(-1) },
                            { c.stepAutoSaveSeconds(1) },
                        )
                    }
                    Text(Loc.t("语言"), fontSize = 12.sp, color = Color(0xFFD7DCE5))
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        listOf("zh" to Loc.t("中文"), "en" to "English").forEach { (code, label) ->
                            FilterChip(
                                selected = Loc.lang == code,
                                onClick = { c.setLang(code) },
                                label = { Text(label, fontSize = 11.sp) },
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }
                    SettingStepper(
                        Loc.t("终端字号"),
                        c.terminalFontSize.toString(),
                        { c.changeTerminalFontSize(c.terminalFontSize - 0.5f) },
                        { c.changeTerminalFontSize(c.terminalFontSize + 0.5f) },
                    )
                    Text(Loc.t("软件源"), fontSize = 12.sp, color = Color(0xFFD7DCE5))
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        listOf(
                            PkgSource.AUTO to Loc.t("自动"),
                            PkgSource.MIRROR to Loc.t("镜像"),
                            PkgSource.DIRECT to Loc.t("直连"),
                        ).forEach { (code, label) ->
                            FilterChip(
                                selected = c.pkgSource == code,
                                onClick = { c.choosePkgSource(code) },
                                label = { Text(label, fontSize = 11.sp) },
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }
                    Text(
                        Loc.t("镜像：rsproxy / 清华源；直连：crates.io / pypi.org；自动按界面语言选"),
                        fontSize = 10.sp,
                        color = Muted,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("完成")) } },
        )

        "bpCondition" -> AlertDialog(
            onDismissRequest = { c.closeDialog() },
            title = { Text(Loc.t("断点条件")) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        Loc.t("作用于当前停住的第 %s 行断点", c.currentDebugLine()),
                        fontSize = 11.sp,
                        color = Muted,
                    )
                    OutlinedTextField(
                        value = field,
                        onValueChange = { field = it },
                        singleLine = true,
                        placeholder = { Text("i > 3  或  a == 0 && b != 1", fontSize = 11.sp) },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                    Text(
                        Loc.t("表达式为真才停下；留空表示取消条件。支持 + - * /、> >= < <= == !=、&& || !、括号"),
                        fontSize = 10.sp,
                        color = Muted,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    c.applyBreakpointConditionText(field.text)
                    c.closeDialog()
                }) { Text(Loc.t("应用")) }
            },
            dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("取消")) } },
        )

        "watch" -> AlertDialog(
            onDismissRequest = { c.closeDialog() },
            title = { Text(Loc.t("监视表达式")) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = field,
                        onValueChange = { field = it },
                        singleLine = true,
                        placeholder = { Text("i * i 或 total", fontSize = 11.sp) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        Loc.t("每次暂停都会求值并显示在变量列表顶部；留空表示取消"),
                        fontSize = 10.sp,
                        color = Muted,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    c.applyWatchExpressionText(field.text)
                    c.closeDialog()
                }) { Text(Loc.t("应用")) }
            },
            dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("取消")) } },
        )

        "cargoDeps" -> {
            var query by remember(d) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { c.closeDialog() },
                title = { Text(Loc.t("Rust 依赖")) },
                text = {
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            Loc.t("读写 Cargo.toml 的 [dependencies]，走 cargo add / remove"),
                            fontSize = 11.sp,
                            color = Muted,
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                placeholder = { Text("rand 或 rand 0.8", fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    val s = query.trim()
                                    if (s.isNotEmpty()) {
                                        query = ""
                                        c.addCargoDep(s)
                                    }
                                },
                                enabled = !c.cargoDepsLoading,
                                modifier = Modifier.padding(start = 4.dp),
                            ) { Text(Loc.t("添加")) }
                        }
                        if (c.cargoDepsMessage.isNotEmpty()) {
                            Text(
                                c.cargoDepsMessage,
                                fontSize = 10.sp,
                                color = Muted,
                                modifier = Modifier.padding(top = 4.dp).heightIn(max = 90.dp),
                            )
                        }
                        HorizontalDivider(color = Stroke, modifier = Modifier.padding(vertical = 6.dp))
                        Text(
                            Loc.t("依赖 %d 个", c.cargoDeps.size),
                            fontSize = 12.sp,
                            color = Color(0xFFD7DCE5),
                        )
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 190.dp).padding(top = 2.dp)) {
                            items(c.cargoDeps) { row ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 1.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        row.first,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color(0xFFD7DCE5),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        row.second,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = Muted,
                                        modifier = Modifier.padding(end = 6.dp),
                                    )
                                    IconButton(
                                        onClick = { c.removeCargoDep(row.first) },
                                        enabled = !c.cargoDepsLoading,
                                        modifier = Modifier.size(26.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = Loc.t("移除"),
                                            tint = Muted,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                        if (c.cargoDeps.isEmpty() && !c.cargoDepsLoading) {
                            Text(
                                Loc.t("还没有依赖，试试 rand"),
                                fontSize = 11.sp,
                                color = Muted,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { c.refreshCargoDeps() }, enabled = !c.cargoDepsLoading) {
                        Text(Loc.t("刷新"))
                    }
                },
                dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("关闭")) } },
            )
        }

        "packages" -> {
            var query by remember(d) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { c.closeDialog() },
                title = { Text(Loc.t("包管理")) },
                text = {
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            Loc.t("Python 第三方包 · 纯 Python wheel，装到 py-site，运行时自动 import"),
                            fontSize = 11.sp,
                            color = Muted,
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                placeholder = { Text("requests 或 requests==2.32.3", fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    val s = query.trim()
                                    if (s.isNotEmpty()) {
                                        query = ""
                                        c.installPackage(s)
                                    }
                                },
                                enabled = !c.packagesLoading,
                                modifier = Modifier.padding(start = 4.dp),
                            ) { Text(Loc.t("安装")) }
                        }
                        if (c.packagesMessage.isNotEmpty()) {
                            Text(
                                c.packagesMessage,
                                fontSize = 10.sp,
                                color = Muted,
                                modifier = Modifier.padding(top = 4.dp).heightIn(max = 90.dp),
                            )
                        }
                        HorizontalDivider(color = Stroke, modifier = Modifier.padding(vertical = 6.dp))
                        Text(
                            Loc.t("已安装 %d 个", c.packages.size),
                            fontSize = 12.sp,
                            color = Color(0xFFD7DCE5),
                        )
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 190.dp).padding(top = 2.dp)) {
                            items(c.packages) { row ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 1.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        if (row.second.isEmpty()) row.first else "${row.first} ${row.second}",
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color(0xFFD7DCE5),
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = { c.uninstallPackage(row.first) },
                                        enabled = !c.packagesLoading,
                                        modifier = Modifier.size(26.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = Loc.t("卸载"),
                                            tint = Muted,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                        if (c.packages.isEmpty() && !c.packagesLoading) {
                            Text(
                                Loc.t("还没有安装第三方包，试试 requests"),
                                fontSize = 11.sp,
                                color = Muted,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { c.refreshPackages() }, enabled = !c.packagesLoading) {
                        Text(Loc.t("刷新"))
                    }
                },
                dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("关闭")) } },
            )
        }

        "gitDiscard" -> AlertDialog(
            onDismissRequest = { c.closeDialog() },
            title = { Text(Loc.t("丢弃改动")) },
            text = { Text("确定丢弃「${c.gitDiscardPath}」的改动吗？未跟踪的文件会被删除，不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    val p = c.gitDiscardPath
                    c.closeDialog()
                    if (p != null) c.gitDiscard(p)
                }) { Text(Loc.t("丢弃"), color = Color(0xFFFF6B6B)) }
            },
            dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("取消")) } },
        )

        "runTarget" -> AlertDialog(
            onDismissRequest = { c.closeDialog() },
            title = { Text(Loc.t("选择运行目标")) },
            text = {
                val projectPath = c.active?.let { com.codepad.ide.run.CToolchain.cmakeRootOf(it) }?.absolutePath
                    ?: (c.project?.dir?.absolutePath ?: "")
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(Loc.t("build 目录里的可执行文件："), fontSize = 11.sp, color = Muted)
                    Spacer(Modifier.height(6.dp))
                    com.codepad.ide.run.CToolchain.lastCmakeTargets.forEach { f ->
                        val selected = com.codepad.ide.run.CToolchain.preferredTarget(projectPath) == f.name
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    c.setRunTarget(f.name)
                                    c.closeDialog()
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = {
                                c.setRunTarget(f.name)
                                c.closeDialog()
                            })
                            Spacer(Modifier.width(4.dp))
                            Text(f.name, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("关闭")) } },
        )

        "about" -> AlertDialog(
            onDismissRequest = { c.closeDialog() },
            title = { Text(Loc.t("关于 CodePad")) },
            text = {
                Column {
                    Text("CodePad ${c.appVersion}", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        Loc.t("口袋里的 Android IDE：") + "\n" +
                            Loc.t("· 工程 = 文件夹，支持整包 zip 导入导出") + "\n" +
                            Loc.t("· 代码编辑器：语法高亮、多光标、查找替换") + "\n" +
                            Loc.t("· clangd 补全 + 原生 PTY 终端") + "\n" +
                            Loc.t("· C / C++ / Rust / Python / JavaScript / Shell 运行") + "\n" +
                            Loc.t("· C / C++ / Rust / Python / JS 断点调试") + "\n" +
                            Loc.t("· 内置 clang、rustc+cargo、cmake、git"),
                        fontSize = 12.sp,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("好")) } },
        )

        "cleanProducts" -> AlertDialog(
            onDismissRequest = { c.closeDialog() },
            title = { Text(Loc.t("清理构建产物")) },
            text = { Text(Loc.t("将删除当前工程内 build/ 与 target/ 下的全部生成物，源码和 .gitignore 不受影响，重新运行时会再次生成。")) },
            confirmButton = {
                TextButton(onClick = {
                    c.cleanProducts()
                    c.closeDialog()
                }) { Text(Loc.t("清理"), color = Color(0xFFFF6B6B)) }
            },
            dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("取消")) } },
        )

        "deleteProject" -> AlertDialog(
            onDismissRequest = { c.closeDialog() },
            title = { Text(Loc.t("删除工程")) },
            text = { Text("确定删除工程「${c.project?.name}」及其全部文件吗？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    c.deleteCurrentProject()
                    c.closeDialog()
                }) { Text(Loc.t("删除"), color = Color(0xFFFF6B6B)) }
            },
            dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("取消")) } },
        )

        "deleteNode" -> AlertDialog(
            onDismissRequest = { c.closeDialog() },
            title = { Text(Loc.t("删除")) },
            text = {
                val target = c.dialogTarget
                Text(
                    if (target?.isDirectory == true)
                        "确定删除文件夹「${target.name}」及其中所有文件吗？"
                    else
                        "确定删除「${target?.name ?: "文件"}」吗？"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    c.dialogTarget?.let { c.deleteNode(it) }
                    c.closeDialog()
                }) { Text(Loc.t("删除"), color = Color(0xFFFF6B6B)) }
            },
            dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("取消")) } },
        )

        "newProject" -> AlertDialog(
            onDismissRequest = { c.closeDialog() },
            title = { Text(Loc.t("新建工程")) },
            text = {
                Column {
                    OutlinedTextField(
                        value = field,
                        onValueChange = { field = it },
                        singleLine = true,
                        label = { Text(Loc.t("工程名称")) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(Loc.t("模板"), fontSize = 11.sp, color = Muted)
                    // 模板多了，自动换行比横向滚动好——不然 Shell / Web 藏在右边看不见
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        TemplateChip(Loc.t("空工程"), template == Templates.EMPTY) { template = Templates.EMPTY }
                        TemplateChip("C", template == Templates.C) { template = Templates.C }
                        TemplateChip("Python", template == Templates.PYTHON) { template = Templates.PYTHON }
                TemplateChip("Rust", template == Templates.RUST) { template = Templates.RUST }
                TemplateChip("C/CMake", template == Templates.CMAKE) { template = Templates.CMAKE }
                TemplateChip("C++/CMake", template == Templates.CPP) { template = Templates.CPP }
                TemplateChip("JavaScript", template == Templates.JS) { template = Templates.JS }
                TemplateChip("Shell", template == Templates.SHELL) { template = Templates.SHELL }
                TemplateChip("Web", template == Templates.WEB) { template = Templates.WEB }
                        TemplateChip(Loc.t("多语言"), template == Templates.MULTI) { template = Templates.MULTI }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    c.createProject(field.text, template)
                    c.closeDialog()
                }) { Text(Loc.t("创建")) }
            },
            dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("取消")) } },
        )

        "renameProject" -> AlertDialog(
            onDismissRequest = { c.closeDialog() },
            title = { Text(Loc.t("重命名工程")) },
            text = {
                OutlinedTextField(
                    value = field,
                    onValueChange = { field = it },
                    singleLine = true,
                    label = { Text(Loc.t("工程名称")) },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    c.renameCurrentProject(field.text)
                    c.closeDialog()
                }) { Text(Loc.t("确定")) }
            },
            dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("取消")) } },
        )

        "moveNode" -> {
            val root = c.project?.dir
            val folders = c.allFolders()
            var selected by remember(d, c.dialogTarget, c.project?.id) {
                mutableStateOf(
                    folders.firstOrNull { it != c.dialogTarget?.parentFile } ?: folders.firstOrNull()
                )
            }
            AlertDialog(
                onDismissRequest = { c.closeDialog() },
                title = { Text(Loc.t("移动到文件夹")) },
                text = {
                    Column(
                        Modifier
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        folders.forEach { f ->
                            val label = if (f == root) Loc.t("/ · 工程根目录") else Workspace.relativePath(root ?: f, f)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { selected = f }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = selected == f, onClick = { selected = f })
                                Spacer(Modifier.width(4.dp))
                                Text(label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val dst = selected
                        val src = c.dialogTarget
                        if (dst != null && src != null) c.moveNode(src, dst)
                        c.closeDialog()
                    }) { Text(Loc.t("移动")) }
                },
                dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("取消")) } },
            )
        }

        else -> {
            val title = when (d) {
                "newFile" -> Loc.t("新建文件")
                "newFolder" -> Loc.t("新建文件夹")
                "renameNode" -> Loc.t("重命名")
                else -> Loc.t("输入")
            }
            val label = when (d) {
                "newFolder" -> Loc.t("文件夹名称")
                else -> Loc.t("名称")
            }
            AlertDialog(
                onDismissRequest = { c.closeDialog() },
                title = { Text(title) },
                text = {
                    OutlinedTextField(
                        value = field,
                        onValueChange = { field = it },
                        singleLine = true,
                        label = { Text(label) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            applyNodeDialog(c, d, field.text)
                        }),
                    )
                },
                confirmButton = {
                    TextButton(onClick = { applyNodeDialog(c, d, field.text) }) { Text(Loc.t("确定")) }
                },
                dismissButton = { TextButton(onClick = { c.closeDialog() }) { Text(Loc.t("取消")) } },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TemplateChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label, fontSize = 11.sp) })
}

private fun applyNodeDialog(c: IdeController, dialog: String, text: String) {
    when (dialog) {
        "newFile" -> c.createNode(c.dialogTarget ?: c.project?.dir ?: return, text, false)
        "newFolder" -> c.createNode(c.dialogTarget ?: c.project?.dir ?: return, text, true)
        "renameNode" -> c.dialogTarget?.let { c.renameNode(it, text) }
    }
    c.closeDialog()
}