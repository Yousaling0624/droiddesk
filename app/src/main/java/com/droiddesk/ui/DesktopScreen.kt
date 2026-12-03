package com.droiddesk.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droiddesk.DesktopUiState
import com.droiddesk.DesktopViewModel
import com.droiddesk.model.AppKind
import com.droiddesk.model.LaunchableApp
import com.droiddesk.model.WindowTask
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val Accent = Color(0xFF6EE7FF)
private val Violet = Color(0xFFA78BFA)
private val Good = Color(0xFF34D399)
private val Bad = Color(0xFFFF6B81)

@Composable
fun DesktopScreen(vm: DesktopViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var settingsOpen by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        snackbar.showSnackbar(msg)
        vm.consumeMessage()
    }

    // Re-check root/Anland state whenever the settings sheet is opened.
    LaunchedEffect(settingsOpen) {
        if (settingsOpen) vm.refreshSetup()
    }

    BackHandler(enabled = settingsOpen) { settingsOpen = false }

    Box(Modifier.fillMaxSize()) {
        Wallpaper()
        Column(Modifier.fillMaxSize()) {
            Header(
                state = state,
                onRefresh = vm::refreshAll,
                onSettings = { settingsOpen = true },
            )
            SectionRow(state.section, vm::selectSection)
            SearchRow(query, { query = it }, state)
            Box(Modifier.weight(1f)) {
                AppGrid(
                    state = state,
                    query = query,
                    onLaunch = vm::launch,
                    onStartContainer = vm::startContainer,
                    onOpenSettings = { settingsOpen = true },
                )
            }
            Taskbar(
                tasks = state.tasks,
                onFocus = vm::focus,
                onClose = vm::close,
                onSettings = { settingsOpen = true },
                container = state.activeContainer,
            )
        }

        if (state.busy) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                color = Accent,
            )
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp),
        )

        if (settingsOpen) {
            SettingsDialog(
                state = state,
                viewModel = vm,
                onDismiss = { settingsOpen = false },
            )
        }
    }
}

@Composable
private fun Wallpaper() {
    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(
                listOf(Color(0xFF050912), Color(0xFF0B1324), Color(0xFF070B12)),
            )
        )
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                color = Color(0x1F6EE7FF),
                radius = size.minDimension * 0.52f,
                center = Offset(size.width * 0.82f, size.height * 0.10f),
            )
            drawCircle(
                color = Color(0x1AA78BFA),
                radius = size.minDimension * 0.38f,
                center = Offset(size.width * 0.12f, size.height * 0.86f),
            )
            val step = 56.dp.toPx()
            var x = 0f
            while (x < size.width) {
                drawLine(
                    color = Color(0x0DFFFFFF),
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1f,
                )
                x += step
            }
            var y = 0f
            while (y < size.height) {
                drawLine(
                    color = Color(0x0DFFFFFF),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f,
                )
                y += step
            }
        }
    }
}

@Composable
private fun Header(state: DesktopUiState, onRefresh: () -> Unit, onSettings: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 24.dp, top = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(Accent))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                "DroidDesk",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                buildString {
                    append("Android + Linux 窗口桌面")
                    if (state.activeContainer.isNotBlank()) append(" · ${state.activeContainer}")
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
            )
        }
        Spacer(Modifier.width(20.dp))
        StatusPill("ROOT", state.rootOk == true)
        Spacer(Modifier.width(6.dp))
        StatusPill("ANLAND", state.setup?.daemonRunning == true)
        if (state.setup?.hookActive == true) {
            Spacer(Modifier.width(6.dp))
            StatusPill("HOOK", true)
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onRefresh) { Text("刷新") }
        TextButton(onClick = onSettings) { Text("设置") }
    }
}

@Composable
private fun StatusPill(label: String, ok: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (ok) Color(0x2234D399) else Color(0x22FF6B81))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(6.dp).clip(CircleShape)
                .background(if (ok) Good else Bad)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            color = if (ok) Good else Bad,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        )
    }
}

@Composable
private fun SectionRow(section: AppKind?, onSelect: (AppKind?) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = section == null,
            onClick = { onSelect(null) },
            label = { Text("全部应用") },
        )
        FilterChip(
            selected = section == AppKind.ANDROID,
            onClick = { onSelect(AppKind.ANDROID) },
            label = { Text("Android") },
        )
        FilterChip(
            selected = section == AppKind.LINUX,
            onClick = { onSelect(AppKind.LINUX) },
            label = { Text("Linux") },
        )
    }
}

@Composable
private fun SearchRow(query: String, onChange: (String) -> Unit, state: DesktopUiState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onChange,
            singleLine = true,
            placeholder = { Text("搜索 Android / Linux 应用", fontSize = 13.sp) },
            modifier = Modifier.widthIn(min = 240.dp, max = 420.dp),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Accent,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                focusedContainerColor = Color(0x660E1522),
                unfocusedContainerColor = Color(0x440E1522),
            ),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            "${state.androidApps.size} Android · ${state.linuxApps.size} Linux",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun AppGrid(
    state: DesktopUiState,
    query: String,
    onLaunch: (LaunchableApp) -> Unit,
    onStartContainer: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val apps = when (state.section) {
        AppKind.ANDROID -> state.androidApps
        AppKind.LINUX -> state.linuxApps
        null -> state.androidApps + state.linuxApps
    }.filter {
        query.isBlank() || it.name.contains(query, ignoreCase = true)
    }

    if (state.loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Accent)
        }
        return
    }

    if (apps.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (state.section == AppKind.LINUX) "没有可用的 Linux 应用" else "没有匹配的应用",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(8.dp))
                if (state.section == AppKind.LINUX) {
                    Text(
                        "容器未运行，或容器内没有 .desktop 文件。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onStartContainer) { Text("启动容器") }
                        TextButton(onClick = onOpenSettings) { Text("设置") }
                    }
                }
            }
        }
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(112.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 28.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(apps, key = { it.id }) { app ->
            AppTile(app) { onLaunch(app) }
        }
    }
}

@Composable
private fun AppTile(app: LaunchableApp, onLaunch: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onLaunch)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(62.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(
                    if (app.kind == AppKind.LINUX) {
                        Brush.linearGradient(listOf(Color(0xFF241A3D), Color(0xFF111827)))
                    } else {
                        Brush.linearGradient(listOf(Color(0xFF102437), Color(0xFF111827)))
                    }
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (app.icon != null) {
                Image(
                    bitmap = app.icon,
                    contentDescription = app.name,
                    modifier = Modifier.fillMaxSize().padding(9.dp),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Text(
                    if (app.kind == AppKind.LINUX) "> _" else app.name.take(1).uppercase(),
                    color = if (app.kind == AppKind.LINUX) Violet else Accent,
                    fontSize = if (app.kind == AppKind.LINUX) 15.sp else 24.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            app.name,
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 12.sp,
            lineHeight = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        if (app.kind == AppKind.LINUX) {
            Text("LINUX", color = Violet.copy(alpha = 0.75f), fontSize = 8.sp, letterSpacing = 1.sp)
        }
    }
}

@Composable
private fun Taskbar(
    tasks: List<WindowTask>,
    onFocus: (WindowTask) -> Unit,
    onClose: (WindowTask) -> Unit,
    onSettings: () -> Unit,
    container: String,
) {
    val time by produceState(initialValue = LocalTime.now()) {
        while (true) {
            value = LocalTime.now()
            delay(1_000)
        }
    }

    Surface(
        color = Color(0xE60B1220),
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        tonalElevation = 8.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(8.dp).clip(CircleShape).background(Accent)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "Apps",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onSettings)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Spacer(Modifier.width(8.dp))
            Box(Modifier.width(1.dp).height(26.dp).background(MaterialTheme.colorScheme.outline))
            Spacer(Modifier.width(10.dp))

            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tasks.isEmpty()) {
                    Text(
                        "没有运行中的窗口",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                } else {
                    tasks.forEach { task ->
                        TaskChip(task, onFocus, onClose)
                    }
                }
            }

            Spacer(Modifier.width(10.dp))
            if (container.isNotBlank()) {
                Text(
                    container,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(12.dp))
            }
            Text(
                time.format(DateTimeFormatter.ofPattern("HH:mm")),
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                "设置",
                color = Accent,
                fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onSettings)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun TaskChip(task: WindowTask, onFocus: (WindowTask) -> Unit, onClose: (WindowTask) -> Unit) {
    Row(
        modifier = Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF141E2D))
            .clickable { onFocus(task) }
            .padding(start = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(7.dp).clip(CircleShape)
                .background(if (task.isLinux) Violet else Accent)
        )
        Spacer(Modifier.width(7.dp))
        Text(
            task.label,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 130.dp),
        )
        Text(
            "×",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 15.sp,
            modifier = Modifier.clip(CircleShape).clickable { onClose(task) }
                .padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun SettingsDialog(state: DesktopUiState, viewModel: DesktopViewModel, onDismiss: () -> Unit) {
    var user by remember { mutableStateOf(viewModel.launchUser()) }
    var env by remember { mutableStateOf(viewModel.launchEnv()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("DroidDesk 设置") },
        text = {
            Column(
                Modifier.height(430.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("容器", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.containers.isEmpty()) {
                        Text("未发现 Droidspaces 容器", fontSize = 12.sp)
                    } else {
                        state.containers.forEach { c ->
                            FilterChip(
                                selected = c.name == state.activeContainer,
                                onClick = {
                                    viewModel.selectContainer(c.name)
                                    viewModel.refreshLinuxApps()
                                },
                                label = { Text("${c.name}${if (c.running()) " ●" else ""}") },
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = viewModel::startContainer) { Text("启动容器") }
                    TextButton(onClick = viewModel::refreshAll) { Text("刷新") }
                }

                Text("系统集成", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                val s = state.setup
                if (s == null) {
                    Text("正在检测…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        SetupLine("freeform 支持", s.freeform)
                        SetupLine("可缩放 Activity", s.forceResizable)
                        SetupLine("Anland 6.x APK", s.hostApk)
                        SetupLine(
                            "Anland 6.x root 模块",
                            s.moduleDir,
                            if (s.moduleDir) "已安装" else "需刷 anland-awl.zip",
                        )
                        SetupLine("Anland auto_attach", s.autoAttach)
                        SetupLine(
                            "Anland daemon",
                            s.daemonRunning,
                            if (s.daemonRunning) "运行中" else "未运行",
                        )
                        SetupLine("Wayland socket", s.socket)
                        SetupLine(
                            "Droidspaces",
                            s.droidspaces,
                            s.droidspacesPath.substringAfterLast('/').ifBlank { "未找到" },
                        )
                        SetupLine(
                            "LSPosed hook",
                            s.hookActive,
                            if (s.hookActive) "已激活" else "未检测到",
                        )
                        Text(
                            "Anland 版本：模块 ${s.moduleVersion.ifBlank { "未安装" }}" +
                                " · APK ${s.hostApkVersion.ifBlank { "未安装" }}",
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!s.daemonRunning && s.daemonLog.isNotBlank()) {
                            Text(
                                "daemon 日志：${s.daemonLog}",
                                fontSize = 9.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (s.anland5Detected) {
                            Text(
                                "检测到 Anland 5.x（com.anland.consumer / anland-daemon）。" +
                                    "5.x 输出整块 Linux 桌面，不是逐窗口；DroidDesk 的窗口化集成需要 Anland 6.x。",
                                fontSize = 10.sp,
                                color = Bad,
                            )
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = viewModel::applySetup,
                        enabled = !state.setupBusy && !state.anlandBusy,
                    ) {
                        Text(
                            when {
                                state.anlandBusy -> "安装中…"
                                state.setupBusy -> "配置中…"
                                s == null || !s.hostApk || !s.moduleDir -> "一键安装并配置"
                                else -> "一键配置"
                            }
                        )
                    }
                    TextButton(
                        onClick = viewModel::refreshSetup,
                        enabled = !state.anlandBusy,
                    ) { Text("重新检测") }
                    TextButton(
                        onClick = viewModel::installAnlandEnvironment,
                        enabled = !state.anlandBusy,
                    ) {
                        Text(
                            if (s != null && s.hostApk && s.moduleDir) {
                                "更新 Anland 组件"
                            } else {
                                "安装 Anland 组件"
                            }
                        )
                    }
                }
                if (state.anlandBusy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        buildString {
                            append(state.anlandStep ?: "正在安装 Anland 环境…")
                            state.anlandProgress?.let {
                                append("（${(it * 100).toInt()}%）")
                            }
                        },
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.anlandReboot) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(onClick = viewModel::rebootDevice) { Text("重启设备以生效") }
                        Text(
                            "Anland root 模块需要重启后加载",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                state.anlandWarning?.let { warning ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "上次 Anland 安装未完成：$warning",
                            fontSize = 10.sp,
                            color = Bad,
                        )
                        TextButton(
                            onClick = viewModel::retryContainerSession,
                            enabled = !state.anlandBusy && !state.setupBusy,
                        ) { Text("重试配置容器会话") }
                    }
                }
                Text(
                    "一键安装会使用 APK 内置的 Anland 组件（无需联网）：安装 host APK、" +
                        "刷入 root 模块并配置容器会话（需要 root + KernelSU/SukiSU/Magisk）。" +
                        "刷入模块后需要重启；不选容器时只安装主机侧组件。",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = state.autoSetup,
                        onCheckedChange = viewModel::setAutoSetup,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("启动时自动检查并修复", fontSize = 11.sp)
                }
                Text(
                    "一键配置会写入 freeform / auto_attach 并重启 Anland daemon，现有 Linux 窗口会关闭。",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "首次安装仍需在 LSPosed 中启用 DroidDesk 模块（作用域：系统框架）并重启；LSPosed 的模块授权不能由应用自身代替。",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text("启动用户（空 = 容器内第一个非 root 用户）", fontSize = 11.sp)
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("auto", fontSize = 12.sp) },
                )
                Text("额外环境变量（KEY=VALUE，每行一个）", fontSize = 11.sp)
                OutlinedTextField(
                    value = env,
                    onValueChange = { env = it },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("例如 FD_FORCE_KGSL=1", fontSize = 12.sp) },
                )
                Text(
                    "提示：Linux 窗口依赖 anland auto_attach。修改后执行 `pkill -f waylandbridge` 并重启 Anland 服务。",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    viewModel.setLaunchUser(user)
                    viewModel.setLaunchEnv(env)
                    onDismiss()
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
private fun SetupLine(label: String, ok: Boolean, detail: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(6.dp).clip(CircleShape)
                .background(if (ok) Good else Bad)
        )
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
        if (detail != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                detail,
                fontSize = 10.sp,
                color = if (ok) Good else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
