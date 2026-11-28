package com.monish.applocker.ui.list

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monish.applocker.App
import com.monish.applocker.core.model.AppEntry
import com.monish.applocker.core.model.AppFeatures
import com.monish.applocker.core.model.AppInfo
import com.monish.applocker.core.model.SortMode
import com.monish.applocker.core.util.AppSorter
import com.monish.applocker.core.util.PermissionUtils
import com.monish.applocker.service.AppLockAccessibilityService
import com.monish.applocker.ui.detail.AppDetailSheet
import com.monish.applocker.ui.list.components.AppLockRow
import com.monish.applocker.ui.list.components.BulkActionsSheet
import com.monish.applocker.ui.list.components.GroupHeader
import com.monish.applocker.ui.list.components.ProtectionBanner
import com.monish.applocker.ui.list.components.UnlockedGuideSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** 多选按分组进行：从哪个分组长按进入，就只能选中该分组的行。 */
private enum class AppGroup {
    LOCKED,
    UNLOCKED,
}

/** 多选状态：所在分组 + 已选包名（不可变 Set，方便 rememberSaveable 保存）。 */
private data class SelectionState(
    val group: AppGroup,
    val selected: Set<String>,
)

private val SelectionStateSaver: Saver<SelectionState?, Any> = listSaver<SelectionState?, String>(
    save = { state ->
        if (state == null) {
            emptyList()
        } else {
            buildList {
                add(state.group.name)
                addAll(state.selected)
            }
        }
    },
    restore = { saved ->
        if (saved.isEmpty()) {
            null
        } else {
            SelectionState(
                group = if (saved[0] == AppGroup.UNLOCKED.name) AppGroup.UNLOCKED else AppGroup.LOCKED,
                selected = saved.drop(1).toSet(),
            )
        }
    },
)

/**
 * 主列表页：已上锁 / 未上锁两组、搜索、排序、多选批量、保护状态横幅。
 *
 * 数据直接取自 AppContainer 中的仓库（不写 ViewModel），用 StateFlow + collectAsStateWithLifecycle 订阅。
 * 列表只展示「已添加」的应用（configs 中存在且当前已安装、可启动）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainListScreen(
    onOpenSettings: () -> Unit,
    onAddApps: () -> Unit,
    onEditIndependentPassword: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val container = remember { (context.applicationContext as App).container }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle()
    val configs by container.appConfigRepository.configs.collectAsStateWithLifecycle()

    var allApps by remember { mutableStateOf<List<AppInfo>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var appsLoadedOnce by remember { mutableStateOf(false) }

    var accessibilityEnabled by remember {
        mutableStateOf(
            PermissionUtils.isAccessibilityServiceEnabled(
                context,
                AppLockAccessibilityService::class.java,
            ),
        )
    }
    var overlayGranted by remember { mutableStateOf(PermissionUtils.canDrawOverlays(context)) }
    var bannerDismissed by rememberSaveable { mutableStateOf(false) }

    var searchActive by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var selection by rememberSaveable(stateSaver = SelectionStateSaver) {
        mutableStateOf<SelectionState?>(null)
    }
    var showDetailPackage by remember { mutableStateOf<String?>(null) }
    var showGuidePackage by remember { mutableStateOf<String?>(null) }
    var showBulkSheet by remember { mutableStateOf(false) }
    var showCancelUnlockDialog by remember { mutableStateOf(false) }
    var rootAvailable by remember { mutableStateOf(container.rootBridge.lastKnown == true) }

    // 首次加载可启动应用。
    LaunchedEffect(Unit) {
        allApps = container.installedAppsRepository.loadApps(force = true)
        isLoading = false
        appsLoadedOnce = true
    }

    // 每次回到前台：刷新权限状态（横幅/常驻服务），并静默刷新应用列表。
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityEnabled = PermissionUtils.isAccessibilityServiceEnabled(
                    context,
                    AppLockAccessibilityService::class.java,
                )
                overlayGranted = PermissionUtils.canDrawOverlays(context)
                if (appsLoadedOnce) {
                    scope.launch {
                        allApps = container.installedAppsRepository.loadApps(force = true)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 安装 / 卸载 / 更新事件：1.2s 防抖后静默刷新列表。
    LaunchedEffect(Unit) {
        container.installedAppsRepository.packageChanges().collectLatest {
            delay(1_200)
            allApps = container.installedAppsRepository.loadApps(force = true)
        }
    }

    // root 能力探测（仅在设置里开启 root 相关功能后才进行）。
    LaunchedEffect(settings.rootFeatureEnabled) {
        rootAvailable = if (!settings.rootFeatureEnabled) {
            false
        } else {
            container.rootBridge.lastKnown ?: container.rootBridge.detect()
        }
    }

    // 只保留「已添加且仍安装」的应用。
    val entries = remember(allApps, configs) {
        val infoByPackage = allApps.associateBy { it.packageName }
        configs.values.mapNotNull { config ->
            infoByPackage[config.packageName]?.let { info -> AppEntry(info = info, config = config) }
        }
    }
    val lockedEntries = remember(entries, settings.sortMode) {
        AppSorter.sort(entries.filter { it.isLocked }, settings.sortMode)
    }
    val unlockedEntries = remember(entries, settings.sortMode) {
        AppSorter.sort(entries.filterNot { it.isLocked }, settings.sortMode)
    }
    val normalizedQuery = query.trim()
    val filteredLocked = remember(lockedEntries, normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            lockedEntries
        } else {
            lockedEntries.filter { it.label.contains(normalizedQuery, ignoreCase = true) }
        }
    }
    val filteredUnlocked = remember(unlockedEntries, normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            unlockedEntries
        } else {
            unlockedEntries.filter { it.label.contains(normalizedQuery, ignoreCase = true) }
        }
    }

    val currentSelection = selection
    val selectionEntries = remember(currentSelection, lockedEntries, unlockedEntries) {
        if (currentSelection == null) {
            emptyList()
        } else {
            val source = if (currentSelection.group == AppGroup.LOCKED) lockedEntries else unlockedEntries
            source.filter { it.packageName in currentSelection.selected }
        }
    }
    val selectionAllCount = if (currentSelection?.group == AppGroup.UNLOCKED) {
        unlockedEntries.size
    } else {
        lockedEntries.size
    }

    fun showSnackbar(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    fun exitSelection() {
        selection = null
    }

    fun toggleSelection(packageName: String) {
        val current = selection ?: return
        val updated = if (packageName in current.selected) {
            current.selected - packageName
        } else {
            current.selected + packageName
        }
        selection = if (updated.isEmpty()) null else current.copy(selected = updated)
    }

    fun enterSelection(group: AppGroup, packageName: String) {
        searchActive = false
        query = ""
        focusManager.clearFocus()
        selection = SelectionState(group = group, selected = setOf(packageName))
    }

    fun toggleSelectAll() {
        val current = selection ?: return
        val allPackages = if (current.group == AppGroup.LOCKED) {
            lockedEntries.map { it.packageName }.toSet()
        } else {
            unlockedEntries.map { it.packageName }.toSet()
        }
        selection = if (current.selected.size >= allPackages.size) {
            null
        } else {
            current.copy(selected = allPackages)
        }
    }

    fun applyBulkLock(locked: Boolean) {
        val current = selection ?: return
        val packages = current.selected.toList()
        if (packages.isEmpty()) return
        scope.launch {
            container.appConfigRepository.batchSetLocked(packages, locked)
            selection = null
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                if (locked) "已上锁 ${packages.size} 个应用" else "已取消 ${packages.size} 个应用的上锁",
            )
        }
    }

    fun bulkUpdateFeatures(transform: (AppFeatures) -> AppFeatures) {
        val current = selection ?: return
        val packages = current.selected.toList()
        if (packages.isEmpty()) return
        scope.launch { container.appConfigRepository.batchUpdateFeatures(packages, transform) }
    }

    fun setLockedForEntry(entry: AppEntry, locked: Boolean) {
        scope.launch {
            container.appConfigRepository.setLocked(entry.packageName, locked)
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                if (locked) "已上锁「${entry.label}」" else "已取消上锁「${entry.label}」",
            )
        }
    }

    // 多选结束后兜底关闭依赖多选态的浮层。
    LaunchedEffect(currentSelection) {
        if (currentSelection == null) {
            showBulkSheet = false
            showCancelUnlockDialog = false
        }
    }

    BackHandler(enabled = currentSelection != null) {
        exitSelection()
    }
    BackHandler(enabled = currentSelection == null && searchActive) {
        searchActive = false
        query = ""
        focusManager.clearFocus()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            if (currentSelection != null) {
                SelectionTopBar(
                    selectedCount = currentSelection.selected.size,
                    allSelected = currentSelection.selected.size >= selectionAllCount,
                    onExit = { exitSelection() },
                    onToggleSelectAll = { toggleSelectAll() },
                )
            } else {
                MainTopBar(
                    searchActive = searchActive,
                    query = query,
                    sortMode = settings.sortMode,
                    onQueryChange = { query = it },
                    onOpenSearch = { searchActive = true },
                    onCloseSearch = {
                        searchActive = false
                        query = ""
                        focusManager.clearFocus()
                    },
                    onSortModeChange = { mode ->
                        scope.launch { container.settingsRepository.setSortMode(mode) }
                    },
                    onOpenSettings = onOpenSettings,
                )
            }
        },
        bottomBar = {
            if (currentSelection != null) {
                SelectionActionBar(
                    group = currentSelection.group,
                    selectedCount = currentSelection.selected.size,
                    onCancelUnlock = { showCancelUnlockDialog = true },
                    onBulkSettings = { showBulkSheet = true },
                    onLock = { applyBulkLock(true) },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (currentSelection == null && entries.isNotEmpty()) {
                FloatingActionButton(onClick = onAddApps) {
                    Icon(imageVector = Icons.Default.Add, contentDescription = "添加应用")
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (!bannerDismissed && (!accessibilityEnabled || !overlayGranted)) {
                ProtectionBanner(
                    accessibilityEnabled = accessibilityEnabled,
                    overlayGranted = overlayGranted,
                    onOpenAccessibility = { PermissionUtils.openAccessibilitySettings(context) },
                    onOpenOverlay = { PermissionUtils.openOverlaySettings(context) },
                    onDismiss = { bannerDismissed = true },
                )
            }
            when {
                isLoading && entries.isEmpty() -> LoadingContent()
                entries.isEmpty() -> EmptyListContent(onAddApps = onAddApps)
                else -> AppListContent(
                    locked = filteredLocked,
                    unlocked = filteredUnlocked,
                    hasQuery = query.isNotBlank(),
                    query = normalizedQuery,
                    selection = currentSelection,
                    tagDisplayAll = settings.tagDisplayAll,
                    isProtected = { packageName -> container.blacklist.isProtected(packageName) },
                    onOpenDetail = { entry ->
                        if (entry.isLocked) {
                            showDetailPackage = entry.packageName
                        } else {
                            showGuidePackage = entry.packageName
                        }
                    },
                    onEnterSelection = { group, entry -> enterSelection(group, entry.packageName) },
                    onToggleSelection = { packageName -> toggleSelection(packageName) },
                    onLockedChange = { entry, locked -> setLockedForEntry(entry, locked) },
                )
            }
        }
    }

    val detailEntry = entries.firstOrNull { it.packageName == showDetailPackage }
    if (detailEntry != null) {
        AppDetailSheet(
            app = detailEntry,
            onDismiss = { showDetailPackage = null },
            onEditIndependentPassword = { packageName ->
                showDetailPackage = null
                onEditIndependentPassword(packageName)
            },
        )
    }

    val guideEntry = entries.firstOrNull { it.packageName == showGuidePackage }
    if (guideEntry != null) {
        UnlockedGuideSheet(
            entry = guideEntry,
            onDismiss = { showGuidePackage = null },
            onLock = {
                val packageName = guideEntry.packageName
                val label = guideEntry.label
                showGuidePackage = null
                scope.launch {
                    container.appConfigRepository.setLocked(packageName, true)
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar("已上锁「$label」")
                }
            },
        )
    }

    if (showBulkSheet && currentSelection != null) {
        BulkActionsSheet(
            entries = selectionEntries,
            rootAvailable = rootAvailable,
            onDismiss = { showBulkSheet = false },
            onSetInterceptNotifications = { value ->
                bulkUpdateFeatures { it.copy(interceptNotifications = value) }
            },
            onSetSkipBiometric = { value ->
                bulkUpdateFeatures { it.copy(skipBiometric = value) }
            },
            onSetAllowUninstall = { value ->
                bulkUpdateFeatures { it.copy(allowUninstall = value) }
            },
            onSetRelockMinutes = { minutes ->
                bulkUpdateFeatures { it.copy(relockMinutes = minutes.coerceIn(0, 10)) }
            },
        )
    }

    if (showCancelUnlockDialog && currentSelection != null) {
        AlertDialog(
            onDismissRequest = { showCancelUnlockDialog = false },
            title = { Text("取消 ${currentSelection.selected.size} 个应用的上锁？") },
            text = { Text("这些应用将移入未上锁，已设置的功能与独立密码会保留。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCancelUnlockDialog = false
                        applyBulkLock(false)
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("取消上锁")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelUnlockDialog = false }) {
                    Text("保持上锁")
                }
            },
        )
    }
}

/** 普通态顶栏：标题 + 搜索（切换为占位输入框）+ 排序菜单 + 设置。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainTopBar(
    searchActive: Boolean,
    query: String,
    sortMode: SortMode,
    onQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSortModeChange: (SortMode) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            if (searchActive) {
                SearchField(
                    query = query,
                    onQueryChange = onQueryChange,
                    onClose = onCloseSearch,
                )
            } else {
                Text(
                    text = "应用锁",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        actions = {
            if (!searchActive) {
                IconButton(onClick = onOpenSearch) {
                    Icon(imageVector = Icons.Default.Search, contentDescription = "搜索")
                }
                Box {
                    IconButton(onClick = { sortMenuExpanded = true }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Sort,
                            contentDescription = "排序",
                        )
                    }
                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                    ) {
                        SortMode.entries.forEach { mode ->
                            DropdownMenuItem(
                                text = { Text(mode.label) },
                                onClick = {
                                    sortMenuExpanded = false
                                    onSortModeChange(mode)
                                },
                                trailingIcon = {
                                    if (sortMode == mode) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(imageVector = Icons.Default.Settings, contentDescription = "设置")
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    )
}

/** 顶栏内嵌搜索框（约占满标题区）。 */
@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester),
        placeholder = { Text("搜索应用") },
        leadingIcon = {
            Icon(imageVector = Icons.Default.Search, contentDescription = null)
        },
        trailingIcon = {
            IconButton(onClick = onClose) {
                Icon(imageVector = Icons.Default.Close, contentDescription = "关闭搜索")
            }
        },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge,
        shape = MaterialTheme.shapes.extraLarge,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
    )
}

/** 多选态上下文顶栏（M3 无现成组件，自绘 Row 保持 64dp + 状态栏 inset）。 */
@Composable
private fun SelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    onExit: () -> Unit,
    onToggleSelectAll: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 64.dp)
                .padding(start = 4.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onExit) {
                Icon(imageVector = Icons.Default.Close, contentDescription = "退出多选")
            }
            Text(
                text = "已选择 $selectedCount 项",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onToggleSelectAll) {
                Text(if (allSelected) "取消全选" else "全选")
            }
        }
    }
}

/** 多选底部操作栏（Surface + navigationBarsPadding）。 */
@Composable
private fun SelectionActionBar(
    group: AppGroup,
    selectedCount: Int,
    onCancelUnlock: () -> Unit,
    onBulkSettings: () -> Unit,
    onLock: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (group == AppGroup.LOCKED) {
                FilledTonalButton(
                    onClick = onCancelUnlock,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text("取消上锁")
                }
                FilledTonalButton(
                    onClick = onBulkSettings,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text("批量设置")
                }
            } else {
                Button(
                    onClick = onLock,
                    enabled = selectedCount > 0,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text("上锁 $selectedCount 项")
                }
            }
        }
    }
}

/** 两组列表（搜索只过滤分组内条目，不改变分组）。 */
@Composable
private fun AppListContent(
    locked: List<AppEntry>,
    unlocked: List<AppEntry>,
    hasQuery: Boolean,
    query: String,
    selection: SelectionState?,
    tagDisplayAll: Boolean,
    isProtected: (String) -> Boolean,
    onOpenDetail: (AppEntry) -> Unit,
    onEnterSelection: (AppGroup, AppEntry) -> Unit,
    onToggleSelection: (String) -> Unit,
    onLockedChange: (AppEntry, Boolean) -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 840.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp),
        ) {
            if (hasQuery && locked.isEmpty() && unlocked.isEmpty()) {
                item(key = "search_empty") {
                    SearchEmptyHint(query = query)
                }
            } else {
                if (locked.isNotEmpty()) {
                    item(key = "header_locked") {
                        GroupHeader(title = "已上锁", count = locked.size)
                    }
                    items(
                        items = locked,
                        key = { it.packageName },
                        contentType = { "app_row" },
                    ) { entry ->
                        AppLockRow(
                            entry = entry,
                            selectionMode = selection != null,
                            selected = selection?.selected?.contains(entry.packageName) == true,
                            tagDisplayAll = tagDisplayAll,
                            isProtected = isProtected(entry.packageName),
                            interactive = selection == null || selection.group == AppGroup.LOCKED,
                            onOpenDetail = { onOpenDetail(entry) },
                            onEnterSelection = { onEnterSelection(AppGroup.LOCKED, entry) },
                            onToggleSelection = { onToggleSelection(entry.packageName) },
                            onLockedChange = { lockedNow -> onLockedChange(entry, lockedNow) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                } else if (!hasQuery) {
                    item(key = "locked_empty_hint") {
                        LockedEmptyHint()
                    }
                }

                item(key = "header_unlocked") {
                    GroupHeader(title = "未上锁", count = unlocked.size)
                }
                if (unlocked.isEmpty()) {
                    item(key = "unlocked_empty_hint") {
                        UnlockedEmptyHint()
                    }
                } else {
                    items(
                        items = unlocked,
                        key = { it.packageName },
                        contentType = { "app_row" },
                    ) { entry ->
                        AppLockRow(
                            entry = entry,
                            selectionMode = selection != null,
                            selected = selection?.selected?.contains(entry.packageName) == true,
                            tagDisplayAll = tagDisplayAll,
                            isProtected = isProtected(entry.packageName),
                            interactive = selection == null || selection.group == AppGroup.UNLOCKED,
                            onOpenDetail = { onOpenDetail(entry) },
                            onEnterSelection = { onEnterSelection(AppGroup.UNLOCKED, entry) },
                            onToggleSelection = { onToggleSelection(entry.packageName) },
                            onLockedChange = { lockedNow -> onLockedChange(entry, lockedNow) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }
}

/** 已上锁分组为空：不渲染空组，顶部给一条上锁引导提示。 */
@Composable
private fun LockedEmptyHint() {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = "还没有上锁的应用。打开右侧开关即可上锁。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun UnlockedEmptyHint() {
    Text(
        text = "暂无未上锁应用",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun LoadingContent() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(
            text = "正在读取应用…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EmptyListContent(onAddApps: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Apps,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "还没有添加应用",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "添加需要保护的应用，打开开关即可上锁。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onAddApps) {
            Text("添加应用")
        }
    }
}

@Composable
private fun SearchEmptyHint(query: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Default.SearchOff,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "未找到「$query」",
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "试试其他关键词",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
