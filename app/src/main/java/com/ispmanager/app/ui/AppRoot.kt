package com.ispmanager.app.ui

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.launch
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ispmanager.app.data.Lang
import com.ispmanager.app.data.tr

sealed interface Screen {
    data object Home : Screen
    data object List : Screen
    data object Network : Screen
    data object Billing : Screen
    data object Settings : Screen
    data class Detail(val id: String) : Screen
    data class Form(val id: String?) : Screen
    data class SectorDetail(val id: String) : Screen
    data class SectorForm(val id: String?) : Screen
    data object Speeds : Screen
    data object Hotspot : Screen
    data object Sales : Screen
    data object DishTools : Screen
    data object RouterSettings : Screen
    data object Activity : Screen
    data object ApiGuide : Screen
    data object AddRouter : Screen
    data object Routers : Screen
    data class RouterScript(val id: Int) : Screen
    data object RemoteAccess : Screen
}

@Composable
fun AppRoot(vm: AppViewModel = viewModel()) {
    val connections by vm.connections.collectAsStateWithLifecycle()
    val language by vm.language.collectAsStateWithLifecycle()
    val themeSetting by vm.theme.collectAsStateWithLifecycle()
    val fontSetting by vm.fontSize.collectAsStateWithLifecycle()
    val lockEnabled by vm.lockEnabled.collectAsStateWithLifecycle()
    var screen by remember {
        mutableStateOf<Screen>(if (connections.isEmpty()) Screen.RouterSettings else Screen.Home)
    }
    var netTab by remember { mutableStateOf(0) }
    var locked by remember { mutableStateOf(lockEnabled) }

    // Lock again when the app was in the background for a while.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, lockEnabled) {
        var stoppedAt = 0L
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) stoppedAt = System.currentTimeMillis()
            if (e == Lifecycle.Event.ON_START && lockEnabled && stoppedAt > 0 &&
                System.currentTimeMillis() - stoppedAt > 30_000
            ) locked = true
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    // Hide the app in the recent-apps list while the lock is on.
    val context = LocalContext.current
    DisposableEffect(lockEnabled) {
        val window = (context as? android.app.Activity)?.window
        if (lockEnabled) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { }
    }

    val dark = when (themeSetting) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    val factor = when (fontSetting) { 0 -> 0.9f; 2 -> 1.15f; else -> 1f }
    val direction = if (language == Lang.AR) LayoutDirection.Rtl else LayoutDirection.Ltr
    val base = LocalDensity.current

    CompositionLocalProvider(
        LocalLang provides language,
        LocalLayoutDirection provides direction,
        LocalDensity provides Density(base.density, base.fontScale * factor)
    ) {
        // Re-create the screens when language or theme change so every text and color is read again.
        key(language, dark, fontSetting) {
            IspTheme(dark) {
                if (locked && lockEnabled) {
                    LockScreen(onUnlocked = { locked = false })
                } else {
                    Content(vm, screen, { screen = it }, netTab, { netTab = it })
                }
            }
        }
    }
}

@Composable
private fun Content(vm: AppViewModel, screen: Screen, go: (Screen) -> Unit, netTab: Int, setNetTab: (Int) -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    // Where Hotspot and Sales go back to: Home when opened from there, Settings otherwise.
    val backTo = remember { mutableStateOf<Screen>(Screen.Settings) }
    val message by vm.message.collectAsStateWithLifecycle()
    val sectors by vm.sectors.collectAsStateWithLifecycle()
    val dishes by vm.dishes.collectAsStateWithLifecycle()

    // The snackbar runs in its own scope: clearing the message must not cancel the one being shown.
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(message) {
        message?.let {
            val canUndo = vm.undo.value != null
            vm.message.value = null
            scope.launch {
                val result = snackbar.showSnackbar(
                    it,
                    actionLabel = if (canUndo) tr("Undo") else null,
                    duration = if (canUndo) SnackbarDuration.Long else SnackbarDuration.Short
                )
                if (result == SnackbarResult.ActionPerformed) vm.undoLast() else vm.dismissUndo()
            }
        }
    }

    val isTab = screen is Screen.Home || screen is Screen.List || screen is Screen.Network ||
        screen is Screen.Billing || screen is Screen.Settings
    val incidents = sectors.count { it.isDown } + dishes.count { it.isDown }

    BackHandler(enabled = screen !is Screen.Home) {
        go(
            when (val s = screen) {
                is Screen.Form -> if (s.id != null) Screen.Detail(s.id) else Screen.List
                is Screen.SectorForm -> if (s.id != null) Screen.SectorDetail(s.id) else Screen.Network
                is Screen.SectorDetail -> Screen.Network
                Screen.DishTools -> Screen.Network
                is Screen.Detail -> Screen.List
                Screen.Hotspot, Screen.Sales -> backTo.value
                is Screen.RouterScript -> Screen.Routers
                Screen.Speeds, Screen.RouterSettings, Screen.Activity, Screen.ApiGuide, Screen.AddRouter, Screen.Routers, Screen.RemoteAccess -> Screen.Settings
                else -> Screen.Home
            }
        )
    }

    Scaffold(
        containerColor = Ui.Page,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (isTab) {
                NavigationBar(
                    containerColor = Ui.Card,
                    tonalElevation = 0.dp
                ) {
                    TabItem(screen is Screen.Home, Icons.Filled.Home, "Home") { go(Screen.Home) }
                    TabItem(screen is Screen.List, Icons.Filled.People, "Clients") { go(Screen.List) }
                    TabItem(screen is Screen.Network, Icons.Filled.Wifi, "Network", incidents) {
                        vm.refreshEvents()
                        go(Screen.Network)
                    }
                    TabItem(screen is Screen.Billing, Icons.Filled.AttachMoney, "Billing") { go(Screen.Billing) }
                    TabItem(screen is Screen.Settings, Icons.Filled.Settings, "Settings") { go(Screen.Settings) }
                }
            }
        }
    ) { padding ->
        val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        androidx.compose.animation.AnimatedContent(
            targetState = screen,
            modifier = Modifier.padding(padding),
            transitionSpec = {
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)).togetherWith(
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
                )
            },
            label = "screen"
        ) { target ->
          // Each screen keeps its scroll position and typed text while you visit another one.
          holder.SaveableStateProvider(target.toString()) {
            when (val s = target) {
                Screen.Home -> DashboardScreen(
                    vm,
                    onOpenClients = { go(Screen.List) },
                    onOpenSub = { go(Screen.Detail(it)) },
                    onOpenSector = { go(Screen.SectorDetail(it)) },
                    onAdd = { go(Screen.Form(null)) },
                    onOpenAlerts = { setNetTab(4); go(Screen.Network) },
                    onOpenSettings = { go(Screen.Settings) },
                    onOpenHotspot = { backTo.value = Screen.Home; go(Screen.Hotspot) },
                    onOpenSales = { backTo.value = Screen.Home; go(Screen.Sales) }
                )
                Screen.List -> SubscribersScreen(
                    vm,
                    onOpen = { go(Screen.Detail(it)) },
                    onAdd = { go(Screen.Form(null)) }
                )
                Screen.Network -> NetworkScreen(
                    vm, netTab, setNetTab, incidents,
                    onOpenSector = { go(Screen.SectorDetail(it)) },
                    onOpenSub = { go(Screen.Detail(it)) },
                    onAddSector = { go(Screen.SectorForm(null)) },
                    onOpenSettings = { go(Screen.Settings) },
                    onOpenDishTools = { go(Screen.DishTools) }
                )
                Screen.DishTools -> DishToolsScreen(
                    vm, onBack = { go(Screen.Network) },
                    onOpenSector = { go(Screen.SectorDetail(it)) }
                )
                Screen.Billing -> PaymentsScreen(vm, onOpenSub = { go(Screen.Detail(it)) })
                Screen.Settings -> SettingsScreen(
                    vm,
                    onRouter = { go(Screen.RouterSettings) },
                    onSpeeds = { go(Screen.Speeds) },
                    onHotspot = { backTo.value = Screen.Settings; go(Screen.Hotspot) },
                    onSales = { backTo.value = Screen.Settings; go(Screen.Sales) },
                    onActivity = { go(Screen.Activity) },
                    onApiGuide = { go(Screen.ApiGuide) },
                    onAddRouter = { go(Screen.AddRouter) },
                    onRouters = { go(Screen.Routers) },
                    onRemoteAccess = { go(Screen.RemoteAccess) }
                )
                is Screen.Detail -> DetailScreen(
                    vm, s.id,
                    onBack = { go(Screen.List) },
                    onEdit = { go(Screen.Form(s.id)) }
                )
                is Screen.Form -> FormScreen(
                    vm, s.id,
                    onBack = { go(if (s.id != null) Screen.Detail(s.id) else Screen.List) },
                    onSaved = { go(if (s.id != null) Screen.Detail(s.id) else Screen.List) },
                    presetSector = null
                )
                is Screen.SectorDetail -> SectorDetailScreen(
                    vm, s.id,
                    onBack = { go(Screen.Network) },
                    onEdit = { go(Screen.SectorForm(s.id)) }
                )
                is Screen.SectorForm -> SectorFormScreen(
                    vm, s.id,
                    onBack = { go(if (s.id != null) Screen.SectorDetail(s.id) else Screen.Network) },
                    onSaved = { go(if (s.id != null) Screen.SectorDetail(s.id) else Screen.Network) }
                )
                Screen.Speeds -> SpeedsScreen(vm, onBack = { go(Screen.Settings) })
                Screen.Hotspot -> HotspotScreen(vm, onBack = { go(backTo.value) })
                Screen.Sales -> SalesScreen(vm, onBack = { go(backTo.value) })
                Screen.RouterSettings -> RouterScreen(
                    vm,
                    onConnected = { go(Screen.Home) },
                    onBack = { go(Screen.Settings) }
                )
                Screen.Activity -> ActivityScreen(vm, onBack = { go(Screen.Settings) })
                Screen.ApiGuide -> ApiGuideScreen(onBack = { go(Screen.Settings) })
                Screen.AddRouter -> AddRouterScreen(onDone = { go(Screen.Routers) })
                Screen.RemoteAccess -> RemoteAccessScreen(onBack = { go(Screen.Settings) })
                Screen.Routers -> RoutersScreen(
                    onBack = { go(Screen.Settings) },
                    onAdd = { go(Screen.AddRouter) },
                    onScript = { go(Screen.RouterScript(it)) }
                )
                is Screen.RouterScript -> RouterScriptScreen(s.id, onBack = { go(Screen.Routers) })
            }
          }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TabItem(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    badge: Int = 0,
    onClick: () -> Unit
) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = {
            if (badge > 0) BadgedBox(badge = { Badge { androidx.compose.material3.Text(badge.toString()) } }) { Icon(icon, contentDescription = null) }
            else Icon(icon, contentDescription = null)
        },
        label = { Text(label, fontSize = 11.sp, maxLines = 1) },
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = Ui.Primary,
            selectedTextColor = Ui.Primary,
            indicatorColor = if (Ui.dark) Color(0xFF1A3A80) else Color(0xFFE6EEFF),
            unselectedIconColor = Ui.Muted,
            unselectedTextColor = Ui.Muted
        )
    )
}
