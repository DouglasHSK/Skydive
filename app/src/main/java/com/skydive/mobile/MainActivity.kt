package com.skydive.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.skydive.mobile.accessibility.SkydiveAccessibilityService
import com.skydive.mobile.data.RedactingLogger
import com.skydive.mobile.overlay.SkydiveOverlayService
import com.skydive.mobile.ui.ControlsTab
import com.skydive.mobile.ui.HomeTab
import com.skydive.mobile.ui.ProviderTab
import com.skydive.mobile.ui.SkyBg
import com.skydive.mobile.ui.SkyCyan
import com.skydive.mobile.ui.SkySurface
import com.skydive.mobile.ui.SkyTextMuted
import com.skydive.mobile.ui.SkydiveTheme
import com.skydive.mobile.ui.TyplessTab

class MainActivity : ComponentActivity() {

    private val overlayGrantedState = mutableStateOf(false)
    private val micGrantedState = mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshPermissions()

        setContent {
            SkydiveTheme {
                val app = SkydiveApp.instance
                val settings by app.settingsStore.settings.collectAsState()
                val agentState by app.agentEngine.uiState.collectAsState()
                val typlessState by app.typlessEngine.state.collectAsState()
                val usageSummary by app.usageTracker.summary.collectAsState()
                val diagnosticLogs by RedactingLogger.lines.collectAsState()
                val accessibilityConnected by SkydiveAccessibilityService.isConnected.collectAsState()
                val overlayRunning by SkydiveOverlayService.isRunning.collectAsState()

                var selectedTab by remember { mutableIntStateOf(0) }

                Scaffold(
                    containerColor = SkyBg,
                    bottomBar = {
                        NavigationBar(containerColor = SkySurface) {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                                label = { Text("Skydive") },
                                colors = navColors()
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                label = { Text("Typless") },
                                colors = navColors()
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Default.Cloud, contentDescription = null) },
                                label = { Text("Provider") },
                                colors = navColors()
                            )
                            NavigationBarItem(
                                selected = selectedTab == 3,
                                onClick = { selectedTab = 3 },
                                icon = { Icon(Icons.Default.Tune, contentDescription = null) },
                                label = { Text("設定/用量") },
                                colors = navColors()
                            )
                        }
                    }
                ) { padding ->
                    Box(modifier = Modifier.padding(padding)) {
                        when (selectedTab) {
                            0 -> HomeTab(
                                settings = settings,
                                agentState = agentState,
                                usageSummary = usageSummary,
                                accessibilityReady = accessibilityConnected,
                                overlayPermissionReady = overlayGrantedState.value,
                                micPermissionReady = micGrantedState.value,
                                overlayRunning = overlayRunning,
                                onRequestAccessibility = {
                                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                },
                                onOpenAppInfo = {
                                    startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:$packageName")
                                        )
                                    )
                                },
                                onRequestOverlayPermission = {
                                    startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:$packageName")
                                        )
                                    )
                                },
                                onRequestMicPermission = {
                                    requestRuntimePermissions()
                                },
                                onToggleOverlay = {
                                    if (overlayRunning) {
                                        SkydiveOverlayService.stop(this@MainActivity)
                                    } else {
                                        ensureOverlayAndRun {
                                            SkydiveOverlayService.start(this@MainActivity)
                                        }
                                    }
                                },
                                onLaunchQuickGoal = { goal ->
                                    ensureOverlayAndRun {
                                        if (!overlayRunning) {
                                            SkydiveOverlayService.start(this@MainActivity)
                                        }
                                        moveTaskToBack(true)
                                        app.agentEngine.startGoal(goal)
                                    }
                                },
                                onStopAgent = {
                                    app.agentEngine.stop()
                                },
                                onSwitchToProviderTab = { selectedTab = 2 },
                                onSwitchToControlsTab = { selectedTab = 3 },
                                onSwitchToTyplessTab = { selectedTab = 1 }
                            )

                            1 -> TyplessTab(
                                settings = settings,
                                settingsStore = app.settingsStore,
                                typlessState = typlessState,
                                typlessEngine = app.typlessEngine,
                                onStartFloatingTypless = {
                                    if (!micGrantedState.value) {
                                        requestRuntimePermissions()
                                        Toast.makeText(
                                            this@MainActivity,
                                            "請先允許麥克風權限",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        return@TyplessTab
                                    }
                                    ensureOverlayAndRun {
                                        SkydiveOverlayService.startTypless(this@MainActivity)
                                        moveTaskToBack(true)
                                    }
                                }
                            )

                            2 -> ProviderTab(
                                settings = settings,
                                settingsStore = app.settingsStore,
                                usageTracker = app.usageTracker,
                                llmClient = app.llmClient
                            )

                            3 -> ControlsTab(
                                settings = settings,
                                settingsStore = app.settingsStore,
                                agentState = agentState,
                                usageSummary = usageSummary,
                                diagnosticLogs = diagnosticLogs,
                                onResetUsage = { app.usageTracker.resetAll() },
                                onClearLogs = { RedactingLogger.clear() },
                                onTestTts = {
                                    if (overlayRunning) {
                                        SkydiveOverlayService.testTts(this@MainActivity)
                                    } else {
                                        ensureOverlayAndRun {
                                            SkydiveOverlayService.testTts(this@MainActivity)
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }

    private fun ensureOverlayAndRun(block: () -> Unit) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "請先開啟懸浮視窗權限 (Draw over other apps)",
                Toast.LENGTH_SHORT
            ).show()
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }
        requestNotificationIfNeeded()
        block()
    }

    private fun refreshPermissions() {
        overlayGrantedState.value = Settings.canDrawOverlays(this)
        micGrantedState.value = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestRuntimePermissions() {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun requestNotificationIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    @androidx.compose.runtime.Composable
    private fun navColors() = NavigationBarItemDefaults.colors(
        selectedIconColor = SkyCyan,
        selectedTextColor = SkyCyan,
        unselectedIconColor = SkyTextMuted,
        unselectedTextColor = SkyTextMuted,
        indicatorColor = SkyCyan.copy(alpha = 0.16f)
    )
}
