package io.github.jatinrahinj.brivexa

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import io.github.jatinrahinj.brivexa.layouts.*
import io.github.jatinrahinj.brivexa.network.BrivexaNetworkClient
import io.github.jatinrahinj.brivexa.network.ConnectionUiState
import io.github.jatinrahinj.brivexa.network.DeviceIdentityStore
import io.github.jatinrahinj.brivexa.network.MdnsDiscovery
import io.github.jatinrahinj.brivexa.protocol.ProtocolConstants
import io.github.jatinrahinj.brivexa.protocol.RawInputSnapshot
import io.github.jatinrahinj.brivexa.sensors.MotionReading
import io.github.jatinrahinj.brivexa.sensors.SensorPipeline
import io.github.jatinrahinj.brivexa.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

enum class AppArea(val title: String, val subtitle: String) {
    CONTROLLER("Controller", "Equipped controller & editor"),
    CONNECT("Connect", "Wi-Fi mDNS & USB ADB pairing"),
    MOTION("Motion", "Gyroscope & drift calibration"),
    LAYOUTS("Layouts", "14 presets & custom controller builder"),
    PROFILES("Profiles", "Built-in & custom game profiles"),
    SETTINGS("Settings", "Haptics, rate & orientation"),
}

private val ALL_BINDINGS = listOf(
    "south", "east", "west", "north",
    "lb", "rb", "lt", "rt",
    "start", "select", "system", "capture",
    "left_stick", "right_stick", "dpad",
    "gyro_hold", "gyro_toggle", "dsu_touch", "shift_l1",
)

class MainActivity : ComponentActivity() {
    private lateinit var sensorPipeline: SensorPipeline
    private lateinit var mdnsDiscovery: MdnsDiscovery
    private val neutralTrigger = mutableStateOf(0)
    private var themeMode by mutableStateOf(ThemeMode.SYSTEM)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensorPipeline = SensorPipeline(this)
        mdnsDiscovery = MdnsDiscovery(this)

        themeMode = ThemeModeStore.load(this)
        applyTheme(themeMode)

        setContent {
            val dark = !BrivexaIsLight
            MaterialTheme(
                colorScheme = if (dark) {
                    darkColorScheme(
                        background = BrivexaBg,
                        surface = BrivexaSurface,
                        primary = BrivexaCrimson,
                        onBackground = BrivexaText,
                        onSurface = BrivexaText,
                    )
                } else {
                    lightColorScheme(
                        background = BrivexaBg,
                        surface = BrivexaSurface,
                        primary = BrivexaCrimson,
                        onBackground = BrivexaText,
                        onSurface = BrivexaText,
                        onPrimary = Color.White,
                    )
                }
            ) {
                BrivexaMobileApp(
                    sensorPipeline = sensorPipeline,
                    mdnsDiscovery = mdnsDiscovery,
                    neutralGeneration = neutralTrigger.value,
                    themeMode = themeMode,
                    onThemeModeChange = { changeTheme(it) },
                    onOrientationSelected = { mode ->
                        requestedOrientation = when (mode) {
                            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        }
                    },
                )
            }
        }
    }

    private fun applyTheme(mode: ThemeMode) {
        val dark = resolveDarkTheme(mode, systemDarkTheme(this))
        applyBrivexaTheme(mode, systemDarkTheme(this))
        val barColor = themeSystemBarColor(dark)
        window.decorView.setBackgroundColor(barColor)
        @Suppress("DEPRECATION")
        window.statusBarColor = barColor
        @Suppress("DEPRECATION")
        window.navigationBarColor = barColor
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    private fun changeTheme(mode: ThemeMode) {
        themeMode = mode
        ThemeModeStore.save(this, mode)
        applyTheme(mode)
    }

    override fun onResume() {
        super.onResume()
        sensorPipeline.start()
        mdnsDiscovery.start()
    }

    override fun onPause() {
        super.onPause()
        sensorPipeline.stop()
        mdnsDiscovery.stop()
        neutralTrigger.value += 1
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrivexaMobileApp(
    sensorPipeline: SensorPipeline,
    mdnsDiscovery: MdnsDiscovery,
    neutralGeneration: Int,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onOrientationSelected: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    // Track the physical display rotation. A DisplayListener is used instead of
    // configuration callbacks because 90° <-> 270° flips keep the same
    // landscape configuration but still change the sensor axes.
    var screenRotation by remember { mutableStateOf(Surface.ROTATION_0) }
    DisposableEffect(context) {
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY) {
                    screenRotation = displayManager
                        .getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
                }
            }
        }
        screenRotation = displayManager
            .getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        displayManager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        onDispose { displayManager.unregisterDisplayListener(listener) }
    }
    LaunchedEffect(screenRotation) {
        sensorPipeline.setScreenRotation(screenRotation)
    }

    val (deviceIdentity, deviceId) = remember { DeviceIdentityStore.load(context) }
    val netClient = remember { BrivexaNetworkClient(deviceIdentity, deviceId) }
    val connState by netClient.state.collectAsState()
    val rttMs by netClient.measuredRttMs.collectAsState()
    val discoveredHosts by mdnsDiscovery.hosts.collectAsState()

    var activeArea by remember { mutableStateOf(AppArea.CONTROLLER) }
    var hostAddress by remember { mutableStateOf("") }
    var hostPort by remember { mutableStateOf(42580) }
    var pairingCode by remember { mutableStateOf("") }
    var usbReverseMode by remember { mutableStateOf(false) }

    var customLayouts by remember { mutableStateOf(CustomLayoutStore.loadCustomLayouts(context)) }
    val allLayouts = remember(customLayouts) { ControllerPresetCatalog.presets + customLayouts }

    // Never force a generic controller on startup — let user choose or build their own!
    var equippedLayout by remember { mutableStateOf<ControllerLayoutConfig?>(null) }

    // Keep the desktop mirror in sync with the controller the user equipped,
    // including custom/edit-saved layouts, without requiring a re-pair.
    LaunchedEffect(equippedLayout) {
        netClient.updateEquippedLayout(
            equippedLayout?.id,
            equippedLayout?.let { buildLayoutSnapshotJson(it) },
        )
    }
    var editMode by remember { mutableStateOf(false) }
    var editingDraft by remember { mutableStateOf<ControllerLayoutConfig?>(null) }
    var selectedWidgetId by remember { mutableStateOf<String?>(null) }
    var snapToGrid by remember { mutableStateOf(false) }
    var showAddWidgetDialog by remember { mutableStateOf(false) }
    var showSaveLayoutDialog by remember { mutableStateOf(false) }

    var activeProfileId by remember { mutableStateOf<String?>(null) }
    var customProfiles by remember { mutableStateOf(CustomProfileStore.loadCustomProfiles(context)) }
    var showCustomProfileDialog by remember { mutableStateOf(false) }

    var hapticClickEnabled by remember { mutableStateOf(true) }
    var hapticIntensity by remember { mutableStateOf(0.65f) }
    var controlOpacity by remember { mutableStateOf(1.0f) }
    var streamHz by remember { mutableStateOf(125) }
    var orientationOverride by remember { mutableStateOf("auto") } // "auto" follows equipped controller

    var gyroEnabled by remember { mutableStateOf(true) }
    var gyroAlwaysOn by remember { mutableStateOf(true) }
    var gyroSensitivity by remember { mutableStateOf(1.0f) }
    var invertGyroXAxis by remember { mutableStateOf(false) }
    var invertGyroYAxis by remember { mutableStateOf(false) }
    var leftStickSensitivity by remember { mutableStateOf(1.0f) }
    var leftStickDeadzone by remember { mutableStateOf(0.05f) }
    var rightStickSensitivity by remember { mutableStateOf(1.0f) }
    var rightStickDeadzone by remember { mutableStateOf(0.05f) }
    var touchpadSensitivity by remember { mutableStateOf(1.0f) }

    var activePage by remember { mutableStateOf(0) }
    var showShareQrDialog by remember { mutableStateOf(false) }
    var showPairQrScanner by remember { mutableStateOf(false) }
    var showLayoutQrScanner by remember { mutableStateOf(false) }
    var identifyFlash by remember { mutableStateOf(false) }
    var trustedPcs by remember { mutableStateOf(TrustedPcStore.load(context)) }
    var undoStack by remember { mutableStateOf<List<ControllerLayoutConfig>>(emptyList()) }
    var redoStack by remember { mutableStateOf<List<ControllerLayoutConfig>>(emptyList()) }

    var buttonsMask by remember { mutableStateOf(0) }
    var leftStick by remember { mutableStateOf(Offset.Zero) }
    var rightStick by remember { mutableStateOf(Offset.Zero) }
    var touchActive by remember { mutableStateOf(false) }
    var touchPos by remember { mutableStateOf(Offset.Zero) }
    var gyroToggleActive by remember { mutableStateOf(false) }
    var liveMotion by remember { mutableStateOf(sensorPipeline.snapshot()) }

    fun applyOrientationFor(layout: ControllerLayoutConfig?) {
        if (orientationOverride != "auto") {
            onOrientationSelected(orientationOverride)
        } else if (layout == null || activeArea != AppArea.CONTROLLER) {
            onOrientationSelected("adaptive")
        } else {
            onOrientationSelected(if (layout.orientation == LayoutOrientation.PORTRAIT) "portrait" else "landscape")
        }
    }

    LaunchedEffect(activeArea, equippedLayout, editingDraft, orientationOverride) {
        applyOrientationFor(editingDraft ?: equippedLayout)
    }

    LaunchedEffect(neutralGeneration) {
        buttonsMask = 0
        leftStick = Offset.Zero
        rightStick = Offset.Zero
        touchActive = false
        netClient.updateSnapshot(RawInputSnapshot.neutral())
    }

    LaunchedEffect(streamHz) { netClient.targetHz = streamHz }

    LaunchedEffect(discoveredHosts) {
        if (hostAddress.isBlank() && discoveredHosts.isNotEmpty()) {
            hostAddress = discoveredHosts.first().hostAddress
        }
    }

    LaunchedEffect(connState) {
        if (connState is ConnectionUiState.Connected) {
            val st = connState as ConnectionUiState.Connected
            val updated = TrustedPcStore.rememberHost(
                context,
                hostAddress.trim(),
                hostPort,
                st.hostName,
            )
            trustedPcs = updated
        }
    }

    LaunchedEffect(Unit) {
        netClient.identifyEvents.collect {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(android.content.Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(android.content.Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createOneShot(320, 255))
            }
            identifyFlash = true
            delay(450L)
            identifyFlash = false
        }
    }

    LaunchedEffect(activeArea, connState) {
        while (true) {
            liveMotion = sensorPipeline.snapshot()
            delay(if (connState is ConnectionUiState.Connected) 16L else 120L)
        }
    }

    fun buildInputSnapshot(
        buttons: Int,
        left: Offset,
        right: Offset,
        touchOn: Boolean,
        touch: Offset,
        gyroToggle: Boolean,
        motion: MotionReading,
    ): RawInputSnapshot {
        val gyroShouldStream = gyroEnabled && motion.hasGyro &&
            (gyroAlwaysOn || gyroToggle || (buttons and ProtocolConstants.BTN_MOTION_HOLD) != 0)
        var flags = 0
        if (gyroShouldStream) flags = flags or ProtocolConstants.FLAG_HAS_MOTION
        if (touchOn) flags = flags or ProtocolConstants.FLAG_HAS_TOUCH
        // Screen orientation travels with every snapshot so the desktop can
        // label the gyro view and older phones stay backward compatible.
        if (screenRotation == Surface.ROTATION_90 || screenRotation == Surface.ROTATION_270) {
            flags = flags or ProtocolConstants.FLAG_ROTATION_LANDSCAPE
        }
        if (screenRotation == Surface.ROTATION_180 || screenRotation == Surface.ROTATION_270) {
            flags = flags or ProtocolConstants.FLAG_ROTATION_REVERSED
        }
        val finalButtons = if (gyroToggle && gyroEnabled) {
            buttons or ProtocolConstants.BTN_MOTION_HOLD
        } else {
            buttons
        }
        val ls = applyStickCalibration(left, leftStickSensitivity, leftStickDeadzone)
        val rs = applyStickCalibration(right, rightStickSensitivity, rightStickDeadzone)
        val tp = if (touchOn) applyTouchSensitivity(touch, touchpadSensitivity) else Offset.Zero
        return RawInputSnapshot(
            clientTimestampUs = System.nanoTime() / 1000L,
            flags = flags,
            buttons = finalButtons,
            lx = ls.x,
            ly = ls.y,
            rx = rs.x,
            ry = rs.y,
            touchX = tp.x,
            touchY = tp.y,
            gyroX = if (gyroShouldStream) motion.gyro[0] * gyroSensitivity * if (invertGyroXAxis) -1f else 1f else 0f,
            gyroY = if (gyroShouldStream) motion.gyro[1] * gyroSensitivity * if (invertGyroYAxis) -1f else 1f else 0f,
            gyroZ = if (gyroShouldStream) motion.gyro[2] * gyroSensitivity else 0f,
            accelX = if (gyroShouldStream) motion.accel[0] else 0f,
            accelY = if (gyroShouldStream) motion.accel[1] else 0f,
            accelZ = if (gyroShouldStream) motion.accel[2] else 0f,
        )
    }

    /**
     * Publishes an input edge to the network loop the moment it happens.
     * Waiting for recomposition + LaunchedEffect can coalesce quick taps on a
     * busy frame, which makes rapid clicking feel rate-limited.
     */
    fun publishInput(
        buttons: Int = buttonsMask,
        left: Offset = leftStick,
        right: Offset = rightStick,
        touchOn: Boolean = touchActive,
        touch: Offset = touchPos,
        gyroToggle: Boolean = gyroToggleActive,
        motion: MotionReading = liveMotion,
        preserveButtonEdge: Boolean = false,
    ) {
        netClient.updateSnapshot(
            buildInputSnapshot(buttons, left, right, touchOn, touch, gyroToggle, motion),
            preserveButtonEdge = preserveButtonEdge,
        )
    }

    val currentSnapshot = remember(
        buttonsMask, leftStick, rightStick, touchActive, touchPos, gyroToggleActive, liveMotion,
        gyroEnabled, gyroAlwaysOn, gyroSensitivity, invertGyroXAxis, invertGyroYAxis,
        leftStickSensitivity, leftStickDeadzone,
        rightStickSensitivity, rightStickDeadzone, touchpadSensitivity, screenRotation,
    ) {
        buildInputSnapshot(buttonsMask, leftStick, rightStick, touchActive, touchPos, gyroToggleActive, liveMotion)
    }

    LaunchedEffect(currentSnapshot) { netClient.updateSnapshot(currentSnapshot) }

    val statusText = when (val st = connState) {
        ConnectionUiState.Disconnected -> "Standby"
        ConnectionUiState.Pairing -> "Pairing..."
        is ConnectionUiState.Connected -> {
            val rttStr = rttMs?.let { " · ${"%.1f".format(it)} ms" } ?: ""
            "P${st.playerSlot} · ${st.hostName}$rttStr"
        }
        is ConnectionUiState.Error -> "Error"
    }

    fun pushUndoSnapshot() {
        val current = editingDraft ?: return
        undoStack = (undoStack + current.copy(widgets = current.widgets.map { it.copy() })).takeLast(20)
        redoStack = emptyList()
    }

    fun startEditing(layout: ControllerLayoutConfig) {
        editingDraft = layout.copy(widgets = layout.widgets.map { it.copy() })
        selectedWidgetId = layout.widgets.firstOrNull()?.id
        undoStack = emptyList()
        redoStack = emptyList()
        editMode = true
        activeArea = AppArea.CONTROLLER
    }

    fun startBlank(orientation: LayoutOrientation) {
        val blank = ControllerLayoutConfig(
            id = "custom_${System.currentTimeMillis()}",
            name = "My Custom Controller",
            category = "Custom",
            subtitle = "Custom layout",
            orientation = orientation,
            widgets = listOf(
                PlacedWidget("ls", WidgetKind.ANALOG_STICK, "LS", 0.25f, 0.55f, 0.22f, 1.0f, "left_stick", 0xFFE11D48),
                PlacedWidget("a", WidgetKind.FACE_BUTTON, "A", 0.78f, 0.55f, 0.12f, 1.0f, "south", 0xFF22C55E),
            ),
            isCustom = true,
        )
        startEditing(blank)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !(activeArea == AppArea.CONTROLLER && equippedLayout != null),
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = BrivexaSurface,
                modifier = Modifier.width(272.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.brivexa_mark),
                        contentDescription = "Brivexa",
                        modifier = Modifier.size(38.dp),
                    )
                    Column {
                        Text("BRIVEXA", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = BrivexaText)
                        Text(statusText, fontSize = 11.sp, color = BrivexaCyan)
                    }
                }
                HorizontalDivider(color = brivexaLine(0.08f))
                Spacer(Modifier.height(8.dp))

                AppArea.entries.forEach { area ->
                    NavigationDrawerItem(
                        label = {
                            Column {
                                Text(area.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(area.subtitle, fontSize = 11.sp, color = BrivexaMuted)
                            }
                        },
                        selected = activeArea == area,
                        onClick = {
                            editMode = false
                            editingDraft = null
                            activeArea = area
                            scope.launch { drawerState.close() }
                        },
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = BrivexaCrimson.copy(alpha = 0.16f),
                            selectedTextColor = BrivexaText,
                            unselectedTextColor = BrivexaMuted,
                        ),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                    )
                }
            }
        },
    ) {
        Surface(modifier = Modifier.fillMaxSize().safeDrawingPadding(), color = BrivexaBg) {
            if (activeArea == AppArea.CONTROLLER) {
                val activeSurfaceLayout = editingDraft ?: equippedLayout
                if (activeSurfaceLayout == null) {
                    // First-launch: NO generic controller — show visual Controller Picker!
                    Column(modifier = Modifier.fillMaxSize()) {
                        TopHeaderBar(
                            title = "Choose Controller",
                            subtitle = "Pick a preset or build your own",
                            statusText = statusText,
                            onMenuClick = { scope.launch { drawerState.open() } },
                        )
                        ControllerPickerView(
                            layouts = allLayouts,
                            equippedId = null,
                            onEquip = { chosen ->
                                equippedLayout = chosen
                                editMode = false
                                editingDraft = null
                            },
                            onEdit = { chosen -> startEditing(chosen) },
                            onCreateBlank = { orient -> startBlank(orient) },
                            onDeleteCustom = { del ->
                                val updated = customLayouts.filterNot { it.id == del.id }
                                customLayouts = updated
                                CustomLayoutStore.saveCustomLayouts(context, updated)
                            },
                        )
                    }
                } else {
                    // Dedicated slim top bar ABOVE the controller surface (prevents overlap with LT/ZL/L2)
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(BrivexaSurface)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(BrivexaElevated)
                                        .border(1.dp, brivexaLine(0.12f), CircleShape)
                                        .clickable { scope.launch { drawerState.open() } }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.Default.Menu, contentDescription = "Menu", tint = BrivexaText, modifier = Modifier.size(16.dp))
                                    Text(statusText, color = BrivexaMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }

                                if (!editMode) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        listOf(0 to "P1", 1 to "P2").forEach { (pg, lbl) ->
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(if (activePage == pg) BrivexaCrimson else BrivexaElevated)
                                                    .border(1.dp, brivexaLine(0.12f), CircleShape)
                                                    .clickable { activePage = pg }
                                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                                            ) {
                                                Text(lbl, color = BrivexaText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(BrivexaElevated)
                                                .border(1.dp, brivexaLine(0.12f), CircleShape)
                                                .clickable { showShareQrDialog = true }
                                                .padding(horizontal = 9.dp, vertical = 5.dp),
                                        ) {
                                            Text("QR", color = BrivexaCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(BrivexaElevated)
                                                .border(1.dp, brivexaLine(0.12f), CircleShape)
                                                .clickable { startEditing(activeSurfaceLayout) }
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit", tint = BrivexaCyan, modifier = Modifier.size(14.dp))
                                            Text("Edit", color = BrivexaText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(BrivexaElevated)
                                                .border(1.dp, brivexaLine(0.12f), CircleShape)
                                                .clickable {
                                                    buttonsMask = 0
                                                    leftStick = Offset.Zero
                                                    rightStick = Offset.Zero
                                                    touchActive = false
                                                    equippedLayout = null
                                                    activeArea = AppArea.LAYOUTS
                                                }
                                                .padding(horizontal = 8.dp, vertical = 5.dp),
                                        ) {
                                            Icon(Icons.Default.Close, contentDescription = "Exit Controller", tint = BrivexaCrimson, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                            }

                            if (editMode && editingDraft != null) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    SmallEditChip("+ Add", BrivexaCrimson) { showAddWidgetDialog = true }
                                    if (undoStack.isNotEmpty()) {
                                        SmallEditChip("Undo", BrivexaElevated) {
                                            val prev = undoStack.last()
                                            editingDraft?.let { cur -> redoStack = redoStack + cur }
                                            undoStack = undoStack.dropLast(1)
                                            editingDraft = prev
                                        }
                                    }
                                    if (redoStack.isNotEmpty()) {
                                        SmallEditChip("Redo", BrivexaElevated) {
                                            val next = redoStack.last()
                                            editingDraft?.let { cur -> undoStack = undoStack + cur }
                                            redoStack = redoStack.dropLast(1)
                                            editingDraft = next
                                        }
                                    }
                                    SmallEditChip(if (snapToGrid) "Snap: ON" else "Snap: OFF", BrivexaElevated) {
                                        snapToGrid = !snapToGrid
                                    }
                                    SmallEditChip(
                                        if (editingDraft!!.orientation == LayoutOrientation.PORTRAIT) "Vertical" else "Horizontal",
                                        BrivexaElevated,
                                    ) {
                                        val nextOrient = if (editingDraft!!.orientation == LayoutOrientation.PORTRAIT) {
                                            LayoutOrientation.LANDSCAPE
                                        } else {
                                            LayoutOrientation.PORTRAIT
                                        }
                                        editingDraft = editingDraft!!.copy(orientation = nextOrient)
                                    }
                                    SmallEditChip("Save", Color(0xFF16A34A)) { showSaveLayoutDialog = true }
                                    SmallEditChip("Cancel", BrivexaElevated) {
                                        editMode = false
                                        editingDraft = null
                                    }
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .then(if (identifyFlash) Modifier.border(3.dp, BrivexaCyan) else Modifier),
                        ) {
                            ControllerSurface(
                                layout = activeSurfaceLayout,
                                editMode = editMode,
                                selectedWidgetId = selectedWidgetId,
                                snapToGrid = snapToGrid,
                                controlOpacity = controlOpacity,
                                hapticEnabled = hapticClickEnabled,
                                hapticIntensity = hapticIntensity,
                                context = context,
                                gyroToggleActive = gyroToggleActive,
                                activePage = activePage,
                                onSelectWidget = { selectedWidgetId = it },
                                onMoveWidget = { id, nx, ny ->
                                    editingDraft = editingDraft?.let { draft ->
                                        draft.copy(widgets = draft.widgets.map { if (it.id == id) it.copy(x = nx, y = ny) else it })
                                    }
                                },
                                onButtonChanged = { bit, down ->
                                    val next = if (down) buttonsMask or bit else buttonsMask and bit.inv()
                                    buttonsMask = next
                                    publishInput(buttons = next, preserveButtonEdge = true)
                                },
                                onLeftStick = {
                                    leftStick = it
                                    publishInput(left = it)
                                },
                                onRightStick = {
                                    rightStick = it
                                    publishInput(right = it)
                                },
                                onTouchpad = { active, pos ->
                                    touchActive = active
                                    touchPos = pos
                                    publishInput(touchOn = active, touch = pos)
                                },
                                onToggleGyro = {
                                    val next = !gyroToggleActive
                                    gyroToggleActive = next
                                    publishInput(gyroToggle = next)
                                },
                            )
                        }

                        if (editMode && editingDraft != null) {
                            val sel = editingDraft!!.widgets.firstOrNull { it.id == selectedWidgetId }
                            if (sel != null) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(BrivexaSurface)
                                        .border(1.dp, BrivexaCyan.copy(alpha = 0.35f))
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                sel.label,
                                                color = BrivexaText,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                sel.binding,
                                                color = BrivexaCyan,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        SmallEditChip("Bind", BrivexaElevated) {
                                            pushUndoSnapshot()
                                            val idx = ALL_BINDINGS.indexOf(sel.binding)
                                            val next = ALL_BINDINGS[(idx + 1) % ALL_BINDINGS.size]
                                            editingDraft = editingDraft?.let { d ->
                                                d.copy(widgets = d.widgets.map { if (it.id == sel.id) it.copy(binding = next) else it })
                                            }
                                        }
                                        SmallEditChip("Del", Color(0xFFB91C1C)) {
                                            pushUndoSnapshot()
                                            editingDraft = editingDraft?.let { d ->
                                                d.copy(widgets = d.widgets.filterNot { it.id == sel.id })
                                            }
                                            selectedWidgetId = editingDraft?.widgets?.firstOrNull()?.id
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Size ${(sel.size * 100).toInt()}%", color = BrivexaMuted, fontSize = 10.sp)
                                            Slider(
                                                value = sel.size,
                                                onValueChange = { ns ->
                                                    editingDraft = editingDraft?.let { d ->
                                                        d.copy(widgets = d.widgets.map { if (it.id == sel.id) it.copy(size = ns) else it })
                                                    }
                                                },
                                                valueRange = 0.06f..0.40f,
                                                modifier = Modifier.height(28.dp),
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Opacity ${(controlOpacity * 100).toInt()}%", color = BrivexaMuted, fontSize = 10.sp)
                                            Slider(
                                                value = controlOpacity,
                                                onValueChange = { controlOpacity = it },
                                                valueRange = 0.2f..1.0f,
                                                modifier = Modifier.height(28.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    TopHeaderBar(
                        title = activeArea.title,
                        subtitle = activeArea.subtitle,
                        statusText = statusText,
                        onMenuClick = { scope.launch { drawerState.open() } },
                    )

                    if (activeArea == AppArea.LAYOUTS) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                OutlinedButton(onClick = { showLayoutQrScanner = true }) {
                                    Text("Scan Layout QR")
                                }
                            }
                            ControllerPickerView(
                                layouts = allLayouts,
                                equippedId = equippedLayout?.id,
                                onEquip = { chosen ->
                                    equippedLayout = chosen
                                    editMode = false
                                    editingDraft = null
                                    activeArea = AppArea.CONTROLLER
                                },
                                onEdit = { chosen -> startEditing(chosen) },
                                onCreateBlank = { orient -> startBlank(orient) },
                                onDeleteCustom = { del ->
                                    val updated = customLayouts.filterNot { it.id == del.id }
                                    customLayouts = updated
                                    CustomLayoutStore.saveCustomLayouts(context, updated)
                                },
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            when (activeArea) {
                                AppArea.CONNECT -> {
                                    CardContainer("Discovered Desktops (LAN & mDNS)") {
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                if (discoveredHosts.isEmpty()) "Probing LAN & Ethernet subnet..." else "${discoveredHosts.size} PC(s) found",
                                                color = BrivexaMuted,
                                                fontSize = 13.sp,
                                            )
                                            OutlinedButton(onClick = { mdnsDiscovery.rescan() }) {
                                                Text("Rescan")
                                            }
                                        }
                                        if (discoveredHosts.isNotEmpty()) {
                                            discoveredHosts.forEach { h ->
                                                val isSelected = hostAddress == h.hostAddress && !usbReverseMode
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(if (isSelected) BrivexaCyan.copy(alpha = 0.14f) else BrivexaElevated)
                                                        .border(
                                                            width = if (isSelected) 1.5.dp else 1.dp,
                                                            color = if (isSelected) BrivexaCyan else brivexaLine(0.08f),
                                                            shape = RoundedCornerShape(10.dp),
                                                        )
                                                        .clickable {
                                                            usbReverseMode = false
                                                            hostAddress = h.hostAddress
                                                            hostPort = h.port
                                                            if (pairingCode.length == 6 && connState !is ConnectionUiState.Pairing) {
                                                                netClient.pairAndStream(
                                                                    scope = scope,
                                                                    host = h.hostAddress,
                                                                    tcpPort = h.port,
                                                                    pairingOtp = pairingCode.trim(),
                                                                    deviceName = Build.MODEL ?: "Android Phone",
                                                                    hasGyro = sensorPipeline.hasGyro,
                                                                    hasAccel = sensorPipeline.hasAccel,
                                                                    usbReverse = false,
                                                                    layoutId = equippedLayout?.id,
                                                                    layoutJson = equippedLayout?.let { buildLayoutSnapshotJson(it) },
                                                                )
                                                            }
                                                        }
                                                        .padding(12.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            h.serviceName,
                                                            color = BrivexaText,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        Text(
                                                            if (isSelected) "Selected · enter 6-digit code below" else "Tap to select",
                                                            color = if (isSelected) BrivexaCyan else BrivexaMuted,
                                                            fontSize = 11.sp,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                    Text(
                                                        "${h.hostAddress}:${h.port}",
                                                        color = BrivexaCyan,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 12.sp,
                                                        maxLines = 1,
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    CardContainer("Manual / USB ADB / QR Pairing") {
                                        OutlinedButton(onClick = { showPairQrScanner = true }) {
                                            Text("Scan Desktop Pairing QR")
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(
                                                checked = usbReverseMode,
                                                onCheckedChange = {
                                                    usbReverseMode = it
                                                    if (it) hostAddress = "127.0.0.1"
                                                },
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                "USB ADB Reverse Mode (127.0.0.1)",
                                                color = BrivexaText,
                                                fontSize = 14.sp,
                                                lineHeight = 19.sp,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        OutlinedTextField(
                                            value = hostAddress,
                                            onValueChange = { hostAddress = it },
                                            label = { Text("Desktop IP / Host") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        OutlinedTextField(
                                            value = pairingCode,
                                            onValueChange = { pairingCode = it.take(6) },
                                            label = { Text("6-Digit Desktop Pairing Code") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        when (val st = connState) {
                                            is ConnectionUiState.Pairing -> {
                                                Text(
                                                    "Pairing requested · Approve on Desktop...",
                                                    color = BrivexaCyan,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 13.sp,
                                                )
                                            }
                                            is ConnectionUiState.Connected -> {
                                                val rttInfo = rttMs?.let { " · ${"%.1f".format(it)} ms" } ?: ""
                                                Text(
                                                    "Paired & Connected · Player ${st.playerSlot} · ${st.hostName}$rttInfo",
                                                    color = Color(0xFF22C55E),
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 13.sp,
                                                )
                                            }
                                            is ConnectionUiState.Error -> {
                                                Text(st.message, color = BrivexaCrimson, fontSize = 12.sp)
                                            }
                                            ConnectionUiState.Disconnected -> Unit
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            if (connState !is ConnectionUiState.Connected) {
                                                Button(
                                                    onClick = {
                                                        netClient.pairAndStream(
                                                            scope = scope,
                                                            host = hostAddress.trim(),
                                                            tcpPort = hostPort,
                                                            pairingOtp = pairingCode.trim(),
                                                            deviceName = Build.MODEL ?: "Android Phone",
                                                            hasGyro = sensorPipeline.hasGyro,
                                                            hasAccel = sensorPipeline.hasAccel,
                                                            usbReverse = usbReverseMode,
                                                            layoutId = equippedLayout?.id,
                                                            layoutJson = equippedLayout?.let { buildLayoutSnapshotJson(it) },
                                                        )
                                                    },
                                                    enabled = pairingCode.length == 6 &&
                                                        hostAddress.isNotBlank() &&
                                                        connState !is ConnectionUiState.Pairing,
                                                ) {
                                                    Text(
                                                        if (connState is ConnectionUiState.Pairing) "Pairing..." else "Pair & Connect",
                                                        maxLines = 1,
                                                        softWrap = false,
                                                    )
                                                }
                                            } else {
                                                Button(
                                                    onClick = { activeArea = AppArea.CONTROLLER },
                                                    modifier = Modifier.weight(1f),
                                                ) {
                                                    Text("Open Controller", maxLines = 1, softWrap = false)
                                                }
                                                OutlinedButton(
                                                    onClick = { netClient.disconnect() },
                                                    modifier = Modifier.weight(1f),
                                                ) {
                                                    Text("Disconnect", maxLines = 1, softWrap = false)
                                                }
                                            }
                                        }
                                    }

                                    if (trustedPcs.isNotEmpty()) {
                                        CardContainer("Remembered Trusted PCs") {
                                            Text(
                                                "Tap Reconnect for one-tap resume — no new 6-digit code needed.",
                                                color = BrivexaMuted,
                                                fontSize = 11.5.sp,
                                            )
                                            trustedPcs.forEach { pc ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(pc.name, color = BrivexaText, fontWeight = FontWeight.SemiBold)
                                                        Text(
                                                            "${pc.host}:${pc.port}",
                                                            color = BrivexaCyan,
                                                            fontFamily = FontFamily.Monospace,
                                                            fontSize = 11.sp,
                                                        )
                                                    }
                                                    FlowRow(
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                                    ) {
                                                        Button(
                                                            onClick = {
                                                                val isUsb = pc.host == "127.0.0.1"
                                                                hostAddress = pc.host
                                                                hostPort = pc.port
                                                                usbReverseMode = isUsb
                                                                netClient.reconnectAndStream(
                                                                    scope = scope,
                                                                    host = pc.host,
                                                                    tcpPort = pc.port,
                                                                    hasGyro = sensorPipeline.hasGyro,
                                                                    hasAccel = sensorPipeline.hasAccel,
                                                                    usbReverse = isUsb,
                                                                )
                                                            },
                                                            enabled = connState !is ConnectionUiState.Pairing &&
                                                                connState !is ConnectionUiState.Connected,
                                                        ) {
                                                            Text("Reconnect", maxLines = 1, softWrap = false)
                                                        }
                                                        OutlinedButton(onClick = {
                                                            trustedPcs = TrustedPcStore.forgetHost(context, pc.host)
                                                        }) {
                                                            Text("Forget", maxLines = 1, softWrap = false)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                AppArea.MOTION -> {
                                    CardContainer("Gyroscope Check") {
                                        GyroCheckContent(motion = liveMotion)
                                    }

                                    CardContainer("Sensor Availability & Drift Calibration") {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(checked = gyroEnabled, onCheckedChange = { gyroEnabled = it })
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                "Gyroscope Enabled",
                                                color = BrivexaText,
                                                lineHeight = 19.sp,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        Text("Gyro Sensitivity: ${"%.2f".format(gyroSensitivity)}x", color = BrivexaMuted, fontSize = 12.sp)
                                        Slider(value = gyroSensitivity, onValueChange = { gyroSensitivity = it }, valueRange = 0.2f..4.0f)
                                        Text("Gyroscope: ${if (liveMotion.hasGyro) "Available" else "Not present on this phone"}", color = BrivexaText)
                                        Text("Accelerometer: ${if (liveMotion.hasAccel) "Available" else "Not present"}", color = BrivexaText)
                                        Text(
                                            "Gyro (rad/s): X=${"%.3f".format(liveMotion.gyro[0])}  Y=${"%.3f".format(liveMotion.gyro[1])}  Z=${"%.3f".format(liveMotion.gyro[2])}",
                                            color = BrivexaCyan,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Button(onClick = { sensorPipeline.startCalibration() }) {
                                                Text(if (sensorPipeline.isCalibrating()) "Calibrating..." else "Calibrate Flat-Table Drift")
                                            }
                                            OutlinedButton(onClick = { sensorPipeline.resetBias() }) {
                                                Text("Reset Bias")
                                            }
                                        }
                                    }
                                }

                                AppArea.PROFILES -> {
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text("Saved Profiles", color = BrivexaText, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Button(onClick = { showCustomProfileDialog = true }) {
                                            Text("+ Create Custom Profile")
                                        }
                                    }

                                    val allProfiles = DEFAULT_PROFILE_PRESETS + customProfiles
                                    allProfiles.forEach { p ->
                                        val selected = activeProfileId == p.id
                                        val linkedLayout = allLayouts.firstOrNull { it.id == p.layoutId }
                                        CardContainer(if (p.isCustom) "${p.name} (Custom)" else p.name, highlighted = selected) {
                                            Text(
                                                "Controller: ${linkedLayout?.name ?: p.layoutId}",
                                                color = BrivexaMuted,
                                                fontSize = 12.sp,
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Button(onClick = {
                                                    activeProfileId = p.id
                                                    equippedLayout = linkedLayout
                                                    hapticClickEnabled = p.hapticClickEnabled
                                                    activeArea = AppArea.CONTROLLER
                                                }) {
                                                    Text(if (selected) "Active" else "Activate")
                                                }
                                                if (p.isCustom) {
                                                    OutlinedButton(onClick = {
                                                        val updated = customProfiles.filterNot { it.id == p.id }
                                                        customProfiles = updated
                                                        CustomProfileStore.saveCustomProfiles(context, updated)
                                                    }) {
                                                        Text("Delete")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                AppArea.SETTINGS -> {
                                    CardContainer("Appearance") {
                                        Text(
                                            "Theme: ${themeMode.label}",
                                            color = BrivexaText,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK).forEach { mode ->
                                                FilterChip(
                                                    selected = themeMode == mode,
                                                    onClick = { onThemeModeChange(mode) },
                                                    label = { Text(mode.label) },
                                                )
                                            }
                                        }
                                        Text(
                                            if (themeMode == ThemeMode.SYSTEM) {
                                                "Follows your phone's system dark mode setting."
                                            } else {
                                                "Always uses the ${themeMode.label.lowercase()} palette."
                                            },
                                            color = BrivexaMuted,
                                            fontSize = 12.sp,
                                        )
                                    }

                                    CardContainer("Haptics & Stream Rate") {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(checked = hapticClickEnabled, onCheckedChange = { hapticClickEnabled = it })
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                "Haptic Feedback on Button Click",
                                                color = BrivexaText,
                                                lineHeight = 19.sp,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        Text("Haptic Intensity: ${(hapticIntensity * 100).toInt()}%", color = BrivexaMuted, fontSize = 12.sp)
                                        Slider(value = hapticIntensity, onValueChange = { hapticIntensity = it }, valueRange = 0.1f..1.0f)

                                        Text("Controller Opacity: ${(controlOpacity * 100).toInt()}%", color = BrivexaMuted, fontSize = 12.sp)
                                        Slider(value = controlOpacity, onValueChange = { controlOpacity = it }, valueRange = 0.2f..1.0f)

                                        Text("Input Rate: $streamHz Hz", color = BrivexaMuted, fontSize = 12.sp)
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            listOf(125, 200, 250).forEach { hz ->
                                                FilterChip(
                                                    selected = streamHz == hz,
                                                    onClick = { streamHz = hz },
                                                    label = { Text("$hz Hz") },
                                                )
                                            }
                                        }
                                    }

                                    CardContainer("Gyroscope & Motion") {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(checked = gyroEnabled, onCheckedChange = { gyroEnabled = it })
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                "Enable Gyroscope Streaming",
                                                color = BrivexaText,
                                                lineHeight = 19.sp,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        Text("Gyro Activation Mode", color = BrivexaMuted, fontSize = 12.sp)
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            FilterChip(
                                                selected = gyroAlwaysOn,
                                                onClick = { gyroAlwaysOn = true },
                                                label = { Text("Always On") },
                                            )
                                            FilterChip(
                                                selected = !gyroAlwaysOn,
                                                onClick = { gyroAlwaysOn = false },
                                                label = { Text("Hold / Toggle GYRO") },
                                            )
                                        }
                                        Text("Gyroscope Sensitivity: ${"%.2f".format(gyroSensitivity)}x", color = BrivexaMuted, fontSize = 12.sp)
                                        Slider(value = gyroSensitivity, onValueChange = { gyroSensitivity = it }, valueRange = 0.2f..4.0f)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(checked = invertGyroXAxis, onCheckedChange = { invertGyroXAxis = it })
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                "Invert X-Axis (Gyroscope)",
                                                color = BrivexaText,
                                                lineHeight = 19.sp,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(checked = invertGyroYAxis, onCheckedChange = { invertGyroYAxis = it })
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                "Invert Y-Axis (Gyroscope)",
                                                color = BrivexaText,
                                                lineHeight = 19.sp,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }

                                    CardContainer("Stick & Touchpad Sensitivity") {
                                        Text("Left Stick Sensitivity: ${"%.2f".format(leftStickSensitivity)}x", color = BrivexaMuted, fontSize = 12.sp)
                                        Slider(value = leftStickSensitivity, onValueChange = { leftStickSensitivity = it }, valueRange = 0.3f..2.0f)

                                        Text("Left Stick Deadzone: ${(leftStickDeadzone * 100).toInt()}%", color = BrivexaMuted, fontSize = 12.sp)
                                        Slider(value = leftStickDeadzone, onValueChange = { leftStickDeadzone = it }, valueRange = 0.0f..0.35f)

                                        Text("Right Stick Sensitivity: ${"%.2f".format(rightStickSensitivity)}x", color = BrivexaMuted, fontSize = 12.sp)
                                        Slider(value = rightStickSensitivity, onValueChange = { rightStickSensitivity = it }, valueRange = 0.3f..2.0f)

                                        Text("Right Stick Deadzone: ${(rightStickDeadzone * 100).toInt()}%", color = BrivexaMuted, fontSize = 12.sp)
                                        Slider(value = rightStickDeadzone, onValueChange = { rightStickDeadzone = it }, valueRange = 0.0f..0.35f)

                                        Text("Touchpad Sensitivity: ${"%.2f".format(touchpadSensitivity)}x", color = BrivexaMuted, fontSize = 12.sp)
                                        Slider(value = touchpadSensitivity, onValueChange = { touchpadSensitivity = it }, valueRange = 0.5f..2.5f)
                                    }

                                    CardContainer("Orientation Behavior") {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            listOf("auto" to "Follow Controller", "landscape" to "Force Horizontal", "portrait" to "Force Vertical").forEach { (key, lbl) ->
                                                FilterChip(
                                                    selected = orientationOverride == key,
                                                    onClick = { orientationOverride = key },
                                                    label = { Text(lbl) },
                                                )
                                            }
                                        }
                                    }

                                    CardContainer("Legal") {
                                        Text(
                                            "Brivexa is an independent project and is not affiliated with, " +
                                                "endorsed by, or sponsored by Microsoft, Sony, Nintendo, or Sega. " +
                                                "Console and product names are trademarks of their respective owners " +
                                                "and are used only to describe compatibility or layout styles.",
                                            color = BrivexaMuted,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                        )
                                        Text(
                                            "Preset layouts are original, functional control arrangements. " +
                                                "Brivexa does not ship console ROMs, BIOS files, encryption keys, " +
                                                "or manufacturer artwork.",
                                            color = BrivexaMuted,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                        )
                                    }
                                }

                                else -> Unit
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPairQrScanner) {
        QrScannerDialog(
            title = "Scan Desktop Pairing QR",
            onDismiss = { showPairQrScanner = false },
            onDecoded = { raw ->
                val obj = runCatching { JSONObject(raw) }.getOrNull()
                if (obj == null || obj.optString("type") != "brivexa_pair") {
                    Toast.makeText(
                        context,
                        "That QR is not a Brivexa pairing code. Use the Pair screen QR on your desktop.",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    val host = obj.optString("host", "")
                    if (host.isBlank()) {
                        Toast.makeText(context, "Pairing QR is missing the desktop host address.", Toast.LENGTH_LONG).show()
                    } else {
                        val discoveredPort = obj.optInt("tcp", hostPort).takeIf { it in 1..65535 } ?: hostPort
                        val isUsb = host == "127.0.0.1"
                        hostAddress = host
                        hostPort = discoveredPort
                        usbReverseMode = isUsb
                        val code = obj.optString("code", "")
                        val hasCode = code.length == 6 && code.all { it.isDigit() }
                        if (hasCode) {
                            pairingCode = code
                        }
                        activeArea = AppArea.CONNECT
                        when {
                            connState is ConnectionUiState.Connected -> {
                                Toast.makeText(
                                    context,
                                    "Already connected. Disconnect first to switch desktops.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            connState is ConnectionUiState.Pairing -> {
                                Toast.makeText(context, "Pairing is already in progress…", Toast.LENGTH_SHORT).show()
                            }
                            hasCode -> {
                                // One scan = connect. The desktop still shows an
                                // approval prompt, matching the manual pairing flow.
                                netClient.pairAndStream(
                                    scope = scope,
                                    host = host,
                                    tcpPort = discoveredPort,
                                    pairingOtp = code,
                                    deviceName = Build.MODEL ?: "Android Phone",
                                    hasGyro = sensorPipeline.hasGyro,
                                    hasAccel = sensorPipeline.hasAccel,
                                    usbReverse = isUsb,
                                    layoutId = equippedLayout?.id,
                                    layoutJson = equippedLayout?.let { buildLayoutSnapshotJson(it) },
                                )
                                Toast.makeText(
                                    context,
                                    "Connecting to $host — approve the request on your desktop.",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                            else -> {
                                Toast.makeText(
                                    context,
                                    "Desktop found at $host:$discoveredPort. Enter the 6-digit code shown on the desktop.",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }
                    }
                }
                showPairQrScanner = false
            },
        )
    }

    if (showLayoutQrScanner) {
        QrScannerDialog(
            title = "Scan Shared Layout QR",
            onDismiss = { showLayoutQrScanner = false },
            onDecoded = { raw ->
                val parsed = runCatching { parseValidatedSharedLayout(raw) }.getOrNull()
                if (parsed == null) {
                    Toast.makeText(
                        context,
                        "That QR is not a valid Brivexa controller layout.",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    val updated = customLayouts.filterNot { it.id == parsed.id } + parsed
                    customLayouts = updated
                    CustomLayoutStore.saveCustomLayouts(context, updated)
                    equippedLayout = parsed
                    activeArea = AppArea.CONTROLLER
                }
                showLayoutQrScanner = false
            },
        )
    }

    if (showAddWidgetDialog && editingDraft != null) {
        AddWidgetDialog(
            activePage = activePage,
            onDismiss = { showAddWidgetDialog = false },
            onAdd = { newWidget ->
                pushUndoSnapshot()
                editingDraft = editingDraft?.let { d -> d.copy(widgets = d.widgets + newWidget) }
                selectedWidgetId = newWidget.id
                showAddWidgetDialog = false
            },
        )
    }

    val shareLayout = editingDraft ?: equippedLayout
    if (showShareQrDialog && shareLayout != null) {
        val qrJson = remember(shareLayout) { buildLayoutShareJson(shareLayout) }
        val qrBitmap = remember(qrJson) { renderQrBitmap(qrJson, 512) }
        AlertDialog(
            onDismissRequest = { showShareQrDialog = false },
            containerColor = BrivexaSurface,
            title = { Text("Share Layout via QR", color = BrivexaText, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (qrBitmap != null) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Layout QR Code",
                            modifier = Modifier
                                .size(220.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .padding(8.dp),
                        )
                    }
                    Text(
                        "${shareLayout.name} (${shareLayout.widgets.size} widgets)",
                        color = BrivexaMuted,
                        fontSize = 12.sp,
                    )
                }
            },
            confirmButton = {
                Button(onClick = { showShareQrDialog = false }) { Text("Done") }
            },
        )
    }

    if (showSaveLayoutDialog && editingDraft != null) {
        SaveLayoutDialog(
            initialName = if (editingDraft!!.isCustom) editingDraft!!.name else "${editingDraft!!.name} Custom",
            onDismiss = { showSaveLayoutDialog = false },
            onConfirm = { newName ->
                val saved = editingDraft!!.copy(
                    id = if (editingDraft!!.isCustom) editingDraft!!.id else "custom_${System.currentTimeMillis()}",
                    name = newName,
                    category = "Custom",
                    subtitle = "User-customized (${editingDraft!!.widgets.size} controls)",
                    isCustom = true,
                )
                val updated = customLayouts.filterNot { it.id == saved.id } + saved
                customLayouts = updated
                CustomLayoutStore.saveCustomLayouts(context, updated)
                equippedLayout = saved
                editingDraft = null
                editMode = false
                showSaveLayoutDialog = false
            },
        )
    }

    if (showCustomProfileDialog) {
        CreateCustomProfileDialog(
            layouts = allLayouts,
            onDismiss = { showCustomProfileDialog = false },
            onSave = { created ->
                val updated = customProfiles + created
                customProfiles = updated
                CustomProfileStore.saveCustomProfiles(context, updated)
                activeProfileId = created.id
                equippedLayout = allLayouts.firstOrNull { it.id == created.layoutId }
                hapticClickEnabled = created.hapticClickEnabled
                showCustomProfileDialog = false
                activeArea = AppArea.CONTROLLER
            },
        )
    }
}

@Composable
private fun TopHeaderBar(
    title: String,
    subtitle: String,
    statusText: String,
    onMenuClick: () -> Unit,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(BrivexaSurface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                IconButton(onClick = onMenuClick) {
                    Icon(Icons.Default.Menu, contentDescription = "Open Menu", tint = BrivexaText)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = BrivexaText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        subtitle,
                        fontSize = 11.5.sp,
                        color = BrivexaMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                statusText,
                color = BrivexaCyan,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(color = brivexaLine(0.08f))
    }
}

@Composable
private fun SmallEditChip(label: String, bg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, brivexaLine(0.16f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, color = BrivexaText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun AddWidgetDialog(
    activePage: Int,
    onDismiss: () -> Unit,
    onAdd: (PlacedWidget) -> Unit,
) {
    var customLabel by remember { mutableStateOf("") }
    val templates = listOf(
        Triple("Analog Stick (LS)", WidgetKind.ANALOG_STICK, "left_stick"),
        Triple("Analog Stick (RS)", WidgetKind.ANALOG_STICK, "right_stick"),
        Triple("D-Pad Cross", WidgetKind.DPAD, "dpad"),
        Triple("Face Button (A / S)", WidgetKind.FACE_BUTTON, "south"),
        Triple("Plus (+) / Start", WidgetKind.SYSTEM_PILL, "start"),
        Triple("Minus (−) / Select", WidgetKind.SYSTEM_PILL, "select"),
        Triple("Home Button", WidgetKind.SYSTEM_PILL, "system"),
        Triple("Capture / Share", WidgetKind.SYSTEM_PILL, "capture"),
        Triple("Trigger / Bumper (RT)", WidgetKind.TRIGGER_PADDLE, "rt"),
        Triple("Gyro Hold", WidgetKind.GYRO_WIDGET, "gyro_hold"),
        Triple("Gyro Toggle", WidgetKind.GYRO_WIDGET, "gyro_toggle"),
        Triple("Touchpad", WidgetKind.TOUCHPAD, "dsu_touch"),
        Triple("Radial Menu (4-Way)", WidgetKind.RADIAL_MENU, "radial_menu_4"),
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BrivexaSurface,
        title = { Text("Add Control Widget", color = BrivexaText, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = customLabel,
                    onValueChange = { customLabel = it.take(10) },
                    label = { Text("Optional Custom Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                templates.forEach { (title, kind, binding) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(BrivexaElevated)
                            .clickable {
                                val defaultLabel = when (binding) {
                                    "left_stick" -> "LS"
                                    "right_stick" -> "RS"
                                    "dpad" -> "D-PAD"
                                    "south" -> "A"
                                    "start" -> "+"
                                    "select" -> "−"
                                    "system" -> "HOME"
                                    "capture" -> "CAP"
                                    "rt" -> "RT"
                                    "gyro_hold" -> "GYRO"
                                    "gyro_toggle" -> "GYRO TOG"
                                    "radial_menu_4" -> "RADIAL"
                                    else -> "TOUCH"
                                }
                                val size = when (kind) {
                                    WidgetKind.ANALOG_STICK, WidgetKind.DPAD -> 0.19f
                                    WidgetKind.RADIAL_MENU -> 0.24f
                                    WidgetKind.TOUCHPAD -> 0.28f
                                    WidgetKind.FACE_BUTTON -> 0.10f
                                    else -> 0.10f
                                }
                                val aspect = when (kind) {
                                    WidgetKind.TOUCHPAD -> 1.45f
                                    WidgetKind.TRIGGER_PADDLE, WidgetKind.SYSTEM_PILL, WidgetKind.GYRO_WIDGET -> 1.85f
                                    else -> 1.0f
                                }
                                onAdd(
                                    PlacedWidget(
                                        id = "w_${System.currentTimeMillis()}",
                                        kind = kind,
                                        label = customLabel.trim().ifEmpty { defaultLabel },
                                        x = 0.5f,
                                        y = 0.5f,
                                        size = size,
                                        aspect = aspect,
                                        binding = binding,
                                        colorHex = if (kind == WidgetKind.GYRO_WIDGET || kind == WidgetKind.TOUCHPAD || kind == WidgetKind.RADIAL_MENU) 0xFF22D3EE else 0xFFE11D48,
                                        page = activePage,
                                    )
                                )
                            }
                            .padding(10.dp),
                    ) {
                        Text(
                            title,
                            color = BrivexaText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 18.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun SaveLayoutDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BrivexaSurface,
        title = { Text("Save Custom Layout", color = BrivexaText, fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text("Layout Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(name.trim().ifEmpty { "Custom Layout" }) }) {
                Text("Save")
            }
        },
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CreateCustomProfileDialog(
    layouts: List<ControllerLayoutConfig>,
    onDismiss: () -> Unit,
    onSave: (GameProfilePreset) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var chosenLayoutId by remember { mutableStateOf(layouts.first().id) }
    var haptics by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BrivexaSurface,
        title = { Text("Create Custom Profile", color = BrivexaText, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text("Profile Name (e.g. Zelda TotK)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Controller Layout", color = BrivexaMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                layouts.forEach { l ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (chosenLayoutId == l.id) BrivexaCrimson.copy(alpha = 0.2f) else BrivexaElevated)
                            .clickable { chosenLayoutId = l.id }
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            l.name,
                            color = BrivexaText,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(if (l.orientation == LayoutOrientation.PORTRAIT) "V" else "H", color = BrivexaCyan, fontSize = 11.sp)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = haptics, onCheckedChange = { haptics = it })
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Button Click Haptics",
                        color = BrivexaText,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = name.trim().ifEmpty { "Custom Profile" }
                    onSave(
                        GameProfilePreset(
                            id = "custom_${System.currentTimeMillis()}",
                            name = trimmed,
                            layoutId = chosenLayoutId,
                            gyroActivationHold = true,
                            hapticClickEnabled = haptics,
                            isCustom = true,
                        )
                    )
                },
            ) {
                Text("Save & Activate")
            }
        },
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CardContainer(
    title: String,
    highlighted: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(BrivexaSurface)
            .border(1.dp, if (highlighted) BrivexaCrimson else brivexaLine(0.08f), RoundedCornerShape(14.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = BrivexaText, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        content()
    }
}

private fun applyStickCalibration(raw: Offset, sensitivity: Float, deadzone: Float): Offset {
    val mag = hypot(raw.x, raw.y)
    if (mag.isNaN() || mag <= deadzone) return Offset.Zero
    val norm = ((mag - deadzone) / (1f - deadzone).coerceAtLeast(0.01f)).coerceAtLeast(0f)
    val scale = (norm * sensitivity) / mag.coerceAtLeast(1e-5f)
    return Offset(
        x = (raw.x * scale).coerceIn(-1f, 1f),
        y = (raw.y * scale).coerceIn(-1f, 1f),
    )
}

private fun applyTouchSensitivity(raw: Offset, sensitivity: Float): Offset = Offset(
    x = (0.5f + (raw.x - 0.5f) * sensitivity).coerceIn(0f, 1f),
    y = (0.5f + (raw.y - 0.5f) * sensitivity).coerceIn(0f, 1f),
)

private fun buildLayoutSnapshotJson(layout: ControllerLayoutConfig): String {
    // Compact, render-ready mirror of the equipped layout. Matches
    // brivexa_protocol::layout::LayoutSnapshot so the desktop can draw the exact
    // controller the phone is using (presets, custom and QR-imported layouts).
    val obj = JSONObject().apply {
        put("id", layout.id)
        put("name", layout.name)
        put("orientation", layout.orientation.name.lowercase())
        put("widgets", JSONArray().apply {
            layout.widgets.forEach { w ->
                put(JSONObject().apply {
                    put("id", w.id)
                    put("kind", w.kind.name)
                    put("label", w.label)
                    put("x", w.x.toDouble())
                    put("y", w.y.toDouble())
                    put("width", w.size.toDouble())
                    put("height", (w.size / w.aspect).toDouble())
                    put("binding", w.binding)
                    put("shape", w.shape.name)
                    put("color", "#%06X".format(w.colorHex and 0xFFFFFF))
                    put("page", w.page)
                })
            }
        })
    }
    return obj.toString()
}

private fun buildLayoutShareJson(layout: ControllerLayoutConfig): String {
    val obj = JSONObject().apply {
        put("v", 1)
        put("type", "brivexa_layout")
        put("name", layout.name)
        put("orientation", layout.orientation.name)
        put("widgets", JSONArray().apply {
            layout.widgets.forEach { w ->
                put(JSONObject().apply {
                    put("id", w.id)
                    put("kind", w.kind.name)
                    put("label", w.label)
                    put("x", w.x.toDouble())
                    put("y", w.y.toDouble())
                    put("size", w.size.toDouble())
                    put("binding", w.binding)
                    put("page", w.page)
                })
            }
        })
    }
    return obj.toString()
}

private fun renderQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    for (x in 0 until sizePx) {
        for (y in 0 until sizePx) {
            bmp.setPixel(x, y, if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }
    bmp
}.getOrNull()

private fun parseValidatedSharedLayout(raw: String): ControllerLayoutConfig? {
    if (raw.length > 65536) return null
    val obj = JSONObject(raw)
    if (obj.optString("type") != "brivexa_layout") return null
    val wArr = obj.optJSONArray("widgets") ?: return null
    if (wArr.length() == 0 || wArr.length() > 64) return null
    val orient = if (obj.optString("orientation") == "PORTRAIT") LayoutOrientation.PORTRAIT else LayoutOrientation.LANDSCAPE
    val widgets = buildList {
        for (i in 0 until wArr.length()) {
            val w = wArr.getJSONObject(i)
            val kind = WidgetKind.entries.firstOrNull { it.name == w.optString("kind") } ?: WidgetKind.FACE_BUTTON
            add(
                PlacedWidget(
                    id = w.optString("id", "qr_$i").take(32),
                    kind = kind,
                    label = w.optString("label", "BTN").take(16),
                    x = w.optDouble("x", 0.5).toFloat().coerceIn(0.05f, 0.95f),
                    y = w.optDouble("y", 0.5).toFloat().coerceIn(0.05f, 0.95f),
                    size = w.optDouble("size", 0.12).toFloat().coerceIn(0.05f, 0.45f),
                    binding = w.optString("binding", "south").take(32),
                    page = w.optInt("page", 0).coerceIn(0, 1),
                )
            )
        }
    }
    return ControllerLayoutConfig(
        id = "qr_${System.currentTimeMillis()}",
        name = obj.optString("name", "Shared Layout").take(40),
        category = "Custom",
        subtitle = "Imported via QR (${widgets.size} controls)",
        orientation = orient,
        widgets = widgets,
        isCustom = true,
    )
}

private data class TrustedPc(
    val host: String,
    val port: Int,
    val name: String,
)

private object TrustedPcStore {
    private const val PREFS = "brivexa_trusted_pcs"
    private const val KEY = "hosts_v2"
    private const val LEGACY_KEY = "hosts_v1"

    fun load(context: android.content.Context): List<TrustedPc> {
        val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        prefs.getString(KEY, null)?.let { raw ->
            runCatching { decode(raw) }.getOrNull()?.let { return it }
        }
        // Migrate the legacy {host, name} records (default TCP port).
        val legacy = prefs.getString(LEGACY_KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(legacy)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val host = o.optString("host", "")
                    if (host.isNotBlank()) {
                        add(TrustedPc(host, 42580, o.optString("name", host)))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun rememberHost(
        context: android.content.Context,
        host: String,
        port: Int,
        name: String,
    ): List<TrustedPc> {
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) return load(context)
        val entry = TrustedPc(cleanHost, port.takeIf { it in 1..65535 } ?: 42580, name.ifBlank { cleanHost })
        val next = (load(context).filterNot { it.host == cleanHost } + entry).takeLast(8)
        save(context, next)
        return next
    }

    fun forgetHost(context: android.content.Context, host: String): List<TrustedPc> {
        val next = load(context).filterNot { it.host == host }
        save(context, next)
        return next
    }

    private fun decode(raw: String): List<TrustedPc> {
        val arr = JSONArray(raw)
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val host = o.optString("host", "")
                if (host.isNotBlank()) {
                    add(
                        TrustedPc(
                            host = host,
                            port = o.optInt("port", 42580).takeIf { it in 1..65535 } ?: 42580,
                            name = o.optString("name", host),
                        )
                    )
                }
            }
        }
    }

    private fun save(context: android.content.Context, list: List<TrustedPc>) {
        val arr = JSONArray().apply {
            list.forEach { pc ->
                put(JSONObject().apply {
                    put("host", pc.host)
                    put("port", pc.port)
                    put("name", pc.name)
                })
            }
        }
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, arr.toString())
            .apply()
    }
}
