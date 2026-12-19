package io.esphub.app.ui.nav

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import io.esphub.app.R
import io.esphub.app.data.prefs.AppSettings
import io.esphub.app.data.prefs.SettingsRepository
import io.esphub.app.core.linux.LinuxRuntime
import io.esphub.app.ui.diagnostics.DiagnosticsScreen
import io.esphub.app.ui.flash.FlashScreen
import io.esphub.app.ui.flash.FlashViewModel
import io.esphub.app.ui.monitor.MonitorScreen
import io.esphub.app.ui.monitor.MonitorViewModel
import io.esphub.app.ui.project.ProjectEditorScreen
import io.esphub.app.ui.project.ProjectsScreen
import io.esphub.app.ui.linux.LinuxCommandTestScreen
import io.esphub.app.ui.linux.LinuxTerminalScreen
import io.esphub.app.ui.linux.WorkspaceFilesScreen
import io.esphub.app.ui.settings.LicensesScreen
import io.esphub.app.ui.settings.SettingsScreen
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

private data class MainDestination(val labelRes: Int, val icon: ImageVector)

private val MainDestinations = listOf(
    MainDestination(R.string.label_flash, Icons.Filled.Download),
    MainDestination(R.string.label_projects, Icons.Filled.FolderOpen),
    MainDestination(R.string.label_monitor, Icons.Filled.Terminal),
)

@Serializable
private sealed interface AppRoute : NavKey {
    @Serializable data object Home : AppRoute
    @Serializable data object Options : AppRoute
    @Serializable data object Diagnostics : AppRoute
    @Serializable data object Licenses : AppRoute
    @Serializable data object LinuxTerminal : AppRoute
    @Serializable data object LinuxCommandTest : AppRoute
    @Serializable data object WorkspaceFiles : AppRoute
    @Serializable data class ProjectFiles(val path: String) : AppRoute
}

@Composable
fun AppNav(settingsRepository: SettingsRepository) {
    val context = LocalContext.current
    val backStack = rememberNavBackStack(AppRoute.Home)
    val scope = rememberCoroutineScope()
    val settings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())

    // ViewModel 提到这一层，页面切换与返回时串口状态、烧录进度都不会丢
    val flashViewModel: FlashViewModel = viewModel()
    val monitorViewModel: MonitorViewModel = viewModel()

    androidx.compose.runtime.LaunchedEffect(settings) {
        flashViewModel.setUseStub(settings.useStub)
        flashViewModel.setCompress(settings.useStub && settings.compressFirmware)
        flashViewModel.setResetStrategy(
            if (settings.resetStrategy == "No") io.esphub.app.core.model.ResetStrategy.Manual
            else io.esphub.app.core.model.ResetStrategy.Classic,
        )
    }

    val back: () -> Unit = { if (backStack.size > 1) backStack.removeLastOrNull() }

    NavDisplay(
        backStack = backStack,
        onBack = back,
        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
        entryProvider = entryProvider {
            entry(AppRoute.Home) {
                HomeScreen(
                    flashViewModel,
                    monitorViewModel,
                    onOpenSettings = { backStack.add(AppRoute.Options) },
                    onOpenProject = { path -> backStack.add(AppRoute.ProjectFiles(path)) },
                )
            }
            entry(AppRoute.Options) {
                SubScreen(titleRes = R.string.label_options, onBack = back) { modifier ->
                    SettingsScreen(
                        modifier = modifier,
                        settings = settings,
                        onThemeMode = { scope.launch { settingsRepository.setThemeMode(it) } },
                        onAccentKey = { scope.launch { settingsRepository.setAccentKey(it) } },
                        onAutoReset = { scope.launch { settingsRepository.setResetStrategy(if (it) "Classic" else "No") } },
                        onUseStub = { scope.launch { settingsRepository.setUseStub(it) } },
                        onCompressFirmware = { scope.launch { settingsRepository.setCompressFirmware(it) } },
                        onOpenDiagnostics = { backStack.add(AppRoute.Diagnostics) },
                        onOpenLicenses = { backStack.add(AppRoute.Licenses) },
                        onOpenLinuxTerminal = { backStack.add(AppRoute.LinuxTerminal) },
                        onOpenLinuxCommandTest = { backStack.add(AppRoute.LinuxCommandTest) },
                        onOpenWorkspaceFiles = { backStack.add(AppRoute.WorkspaceFiles) },
                        onDeleteLinuxEnvironment = { LinuxRuntime(context).removeEnvironment() },
                    )
                }
            }
            entry(AppRoute.Diagnostics) {
                // 诊断页自带标题栏，刷新、自检和清空操作放在栏内。
                DiagnosticsScreen(onBack = back)
            }
            entry(AppRoute.Licenses) {
                SubScreen(titleRes = R.string.label_licenses, onBack = back) { modifier ->
                    LicensesScreen(modifier = modifier)
                }
            }
            entry(AppRoute.LinuxTerminal) {
                LinuxTerminalScreen(modifier = Modifier.fillMaxSize(), onExit = back)
            }
            entry(AppRoute.LinuxCommandTest) {
                SubScreen(titleRes = R.string.label_linux_command_test, onBack = back) { modifier ->
                    LinuxCommandTestScreen(modifier = modifier)
                }
            }
            entry(AppRoute.WorkspaceFiles) {
                SubScreen(titleRes = R.string.workspace_title, onBack = back) { modifier ->
                    WorkspaceFilesScreen(modifier = modifier)
                }
            }
            entry<AppRoute.ProjectFiles> { route ->
                ProjectEditorScreen(route.path, onBack = back)
            }
        },
    )
}

/** 主页脚手架：标题栏 + 底部导航 + 三个可左右滑动的功能页。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeScreen(
    flashViewModel: FlashViewModel,
    monitorViewModel: MonitorViewModel,
    onOpenSettings: () -> Unit,
    onOpenProject: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { MainDestinations.size })
    val flashState by flashViewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    // USB 状态指示灯：枚举到设备时高亮，点一下重新枚举
                    val hasDevice = flashState.devices.isNotEmpty()
                    SmallFloatingActionButton(
                        onClick = { flashViewModel.refreshDevices() },
                        containerColor = if (hasDevice) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (hasDevice) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    ) { Icon(Icons.Filled.Usb, contentDescription = stringResource(R.string.label_select_device)) }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.label_options))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.background, tonalElevation = 0.dp) {
                MainDestinations.forEachIndexed { index, dest ->
                    val selected = pagerState.currentPage == index
                    NavigationBarItem(
                        selected = selected,
                        onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                        icon = { Icon(dest.icon, contentDescription = stringResource(dest.labelRes)) },
                        label = { if (selected) Text(stringResource(dest.labelRes)) else {} },
                        alwaysShowLabel = false,
                    )
                }
            }
        },
    ) { padding ->
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize().padding(padding)) { page ->
            when (page) {
                0 -> FlashScreen(flashViewModel, monitorViewModel)
                1 -> ProjectsScreen(onManage = { onOpenProject(it.directory.absolutePath) })
                else -> MonitorScreen(monitorViewModel, flashViewModel)
            }
        }
    }
}

/**
 * 子页面脚手架：每个子页都是独立目的地，自带标题栏与返回入口，
 * 不再复用主页的标题栏和底部导航。
 */
@Composable
fun SubScreen(
    titleRes: Int,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(titleRes)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.label_back))
                    }
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) { content(Modifier.fillMaxSize()) }
    }
}
