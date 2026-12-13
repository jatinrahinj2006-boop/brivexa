package io.github.jatinrahinj.brivexa.layouts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class LayoutOrientation { LANDSCAPE, PORTRAIT }

enum class WidgetKind {
    ANALOG_STICK,
    DPAD,
    FACE_BUTTON,
    TRIGGER_PADDLE,
    SYSTEM_PILL,
    TOUCHPAD,
    GYRO_WIDGET,
    RADIAL_MENU,
}

enum class WidgetShape {
    CIRCLE,
    SQUARE_ROUNDED,
    PILL_SLIM,
    // Legacy names kept so layouts saved by earlier versions still parse.
    KIDNEY_X,
    KIDNEY_Y,
    BUMPER_ARC,
    TRIGGER_PADDLE,
    DPAD_CROSS,
    DPAD_SPLIT_4ARM,
    DPAD_DISH_8WAY,
    DPAD_SPLIT_4BTN,
    STICK_CONCAVE,
    STICK_OCTAGONAL,
    TOUCHPAD_BEVELED,
}

data class PlacedWidget(
    val id: String,
    val kind: WidgetKind,
    val label: String,
    val x: Float,
    val y: Float,
    val size: Float,
    val aspect: Float = 1.0f,
    val binding: String,
    val colorHex: Long = 0xFFE11D48,
    val psSymbol: String? = null,
    val shape: WidgetShape = WidgetShape.CIRCLE,
    val page: Int = 0,
)

data class ControllerLayoutConfig(
    val id: String,
    val name: String,
    val category: String,
    val subtitle: String,
    val orientation: LayoutOrientation,
    val widgets: List<PlacedWidget>,
    val isCustom: Boolean = false,
)

/**
 * Legacy custom layouts may contain console-style face-button glyphs. They are
 * normalised to neutral direction labels so imported/shared layouts never
 * reproduce third-party symbol sets.
 */
private fun neutralFaceLabel(label: String): String = when (label) {
    "△" -> "N"
    "□" -> "W"
    "○" -> "E"
    "✕", "✖", "×" -> "S"
    else -> label
}

object ControllerPresetCatalog {

    private fun face(
        id: String,
        label: String,
        x: Float,
        y: Float,
        binding: String,
        color: Long,
        size: Float = 0.095f,
        psSymbol: String? = null,
        shape: WidgetShape = WidgetShape.CIRCLE,
        aspect: Float = 1.0f,
    ) = PlacedWidget(id, WidgetKind.FACE_BUTTON, label, x, y, size, aspect, binding, color, psSymbol, shape)

    private fun stick(
        id: String,
        label: String,
        x: Float,
        y: Float,
        binding: String,
        size: Float = 0.19f,
        color: Long = 0xFFE11D48,
        shape: WidgetShape = WidgetShape.STICK_CONCAVE,
    ) = PlacedWidget(id, WidgetKind.ANALOG_STICK, label, x, y, size, 1.0f, binding, color, null, shape)

    private fun dpad(
        id: String,
        x: Float,
        y: Float,
        size: Float = 0.17f,
        shape: WidgetShape = WidgetShape.DPAD_CROSS,
    ) = PlacedWidget(id, WidgetKind.DPAD, "D-PAD", x, y, size, 1.0f, "dpad", 0xFF94A3B8, null, shape)

    private fun trigger(
        id: String,
        label: String,
        x: Float,
        y: Float,
        binding: String,
        size: Float = 0.12f,
        color: Long = 0xFF94A3B8,
        shape: WidgetShape = WidgetShape.TRIGGER_PADDLE,
    ) = PlacedWidget(id, WidgetKind.TRIGGER_PADDLE, label, x, y, size, 1.65f, binding, color, null, shape)

    private fun bumper(
        id: String,
        label: String,
        x: Float,
        y: Float,
        binding: String,
        size: Float = 0.125f,
        color: Long = 0xFF94A3B8,
    ) = PlacedWidget(id, WidgetKind.TRIGGER_PADDLE, label, x, y, size, 1.75f, binding, color, null, WidgetShape.BUMPER_ARC)

    private fun sys(
        id: String,
        label: String,
        x: Float,
        y: Float,
        binding: String,
        size: Float = 0.075f,
        color: Long = 0xFF94A3B8,
        shape: WidgetShape = WidgetShape.CIRCLE,
        aspect: Float = 1.0f,
    ) = PlacedWidget(id, WidgetKind.SYSTEM_PILL, label, x, y, size, aspect, binding, color, null, shape)

    private fun touch(
        id: String,
        label: String,
        x: Float,
        y: Float,
        size: Float = 0.30f,
        aspect: Float = 1.75f,
    ) = PlacedWidget(id, WidgetKind.TOUCHPAD, label, x, y, size, aspect, "dsu_touch", 0xFF22D3EE, null, WidgetShape.TOUCHPAD_BEVELED)

    private fun gyro(
        id: String,
        label: String,
        x: Float,
        y: Float,
        binding: String = "gyro_hold",
        size: Float = 0.09f,
    ) = PlacedWidget(id, WidgetKind.GYRO_WIDGET, label, x, y, size, 1.9f, binding, 0xFF22D3EE, null, WidgetShape.PILL_SLIM)

    val presets: List<ControllerLayoutConfig> = listOf(
        // 1. Xbox-style modern layout (hybrid 8-way dish D-pad, asymmetric sticks, Home/View/Menu/Share)
        ControllerLayoutConfig(
            id = "xbox_series",
            name = "Xbox-style (Modern)",
            category = "Xbox-style",
            subtitle = "Hybrid dish D-pad, asymmetric sticks, Home/View/Menu/Share & A/B/X/Y",
            orientation = LayoutOrientation.LANDSCAPE,
            widgets = listOf(
                trigger("lt", "LT", 0.12f, 0.12f, "lt"),
                bumper("lb", "LB", 0.27f, 0.12f, "lb"),
                bumper("rb", "RB", 0.73f, 0.12f, "rb"),
                trigger("rt", "RT", 0.88f, 0.12f, "rt"),
                stick("ls", "LS", 0.16f, 0.43f, "left_stick", size = 0.20f),
                dpad("dpad", 0.28f, 0.73f, size = 0.17f, shape = WidgetShape.DPAD_DISH_8WAY),
                sys("home", "HOME", 0.50f, 0.23f, "system", size = 0.085f, color = 0xFF22C55E),
                sys("view", "VIEW", 0.41f, 0.37f, "select", size = 0.062f),
                sys("menu", "MENU", 0.59f, 0.37f, "start", size = 0.062f),
                sys("share", "SHARE", 0.50f, 0.49f, "capture", size = 0.075f, shape = WidgetShape.PILL_SLIM, aspect = 1.7f),
                face("y", "Y", 0.84f, 0.33f, "north", 0xFFE2E8F0, size = 0.095f),
                face("x", "X", 0.765f, 0.47f, "west", 0xFFE2E8F0, size = 0.095f),
                face("b", "B", 0.915f, 0.47f, "east", 0xFFE2E8F0, size = 0.095f),
                face("a", "A", 0.84f, 0.61f, "south", 0xFFE2E8F0, size = 0.095f),
                stick("rs", "RS", 0.70f, 0.74f, "right_stick", size = 0.20f),
            ),
        ),

        // 2. PlayStation-style modern layout (split D-pad, wide touchpad, symmetric sticks, N/W/E/S)
        ControllerLayoutConfig(
            id = "ps5_dualsense",
            name = "PlayStation-style (Modern)",
            category = "PlayStation-style",
            subtitle = "Split 4-arm D-pad, wide touchpad, symmetric sticks & N/W/E/S face buttons",
            orientation = LayoutOrientation.LANDSCAPE,
            widgets = listOf(
                trigger("l2", "L2", 0.12f, 0.12f, "lt"),
                bumper("l1", "L1", 0.27f, 0.12f, "lb"),
                bumper("r1", "R1", 0.73f, 0.12f, "rb"),
                trigger("r2", "R2", 0.88f, 0.12f, "rt"),
                dpad("dpad", 0.16f, 0.43f, size = 0.18f, shape = WidgetShape.DPAD_SPLIT_4ARM),
                sys("create", "CREATE", 0.30f, 0.26f, "select", size = 0.065f, shape = WidgetShape.PILL_SLIM, aspect = 1.6f),
                touch("touchpad", "TOUCHPAD", 0.50f, 0.34f, size = 0.32f, aspect = 1.85f),
                sys("home", "HOME", 0.50f, 0.62f, "system", size = 0.078f, color = 0xFF60A5FA),
                gyro("gyro", "GYRO", 0.50f, 0.82f),
                sys("options", "OPT", 0.70f, 0.26f, "start", size = 0.065f, shape = WidgetShape.PILL_SLIM, aspect = 1.6f),
                stick("l3", "L3", 0.33f, 0.72f, "left_stick", size = 0.20f, color = 0xFF60A5FA),
                stick("r3", "R3", 0.67f, 0.72f, "right_stick", size = 0.20f, color = 0xFF60A5FA),
                face("n", "N", 0.84f, 0.31f, "north", 0xFFE2E8F0, size = 0.095f),
                face("w", "W", 0.765f, 0.45f, "west", 0xFFE2E8F0, size = 0.095f),
                face("e", "E", 0.915f, 0.45f, "east", 0xFFE2E8F0, size = 0.095f),
                face("s", "S", 0.84f, 0.59f, "south", 0xFFE2E8F0, size = 0.095f),
            ),
        ),

        // 3. Nintendo-style modern layout (connected cross D-pad, −/+, Capture, Home)
        ControllerLayoutConfig(
            id = "switch_pro",
            name = "Nintendo-style (Modern)",
            category = "Nintendo-style",
            subtitle = "Connected D-pad, −/+, square Capture, circular Home & gyro hold",
            orientation = LayoutOrientation.LANDSCAPE,
            widgets = listOf(
                trigger("zl", "ZL", 0.12f, 0.12f, "lt"),
                bumper("l", "L", 0.27f, 0.12f, "lb"),
                bumper("r", "R", 0.73f, 0.12f, "rb"),
                trigger("zr", "ZR", 0.88f, 0.12f, "rt"),
                stick("ls", "LS", 0.16f, 0.43f, "left_stick", size = 0.20f),
                dpad("dpad", 0.28f, 0.73f, size = 0.17f, shape = WidgetShape.DPAD_CROSS),
                sys("minus", "−", 0.40f, 0.34f, "select", size = 0.065f),
                sys("plus", "+", 0.60f, 0.34f, "start", size = 0.065f),
                sys("cap", "CAP", 0.42f, 0.53f, "capture", size = 0.072f, shape = WidgetShape.SQUARE_ROUNDED),
                sys("home", "HOME", 0.58f, 0.53f, "system", size = 0.072f),
                gyro("gyro", "GYRO", 0.50f, 0.74f),
                face("x", "X", 0.84f, 0.33f, "north", 0xFFE2E8F0),
                face("y", "Y", 0.765f, 0.47f, "west", 0xFFE2E8F0),
                face("a", "A", 0.915f, 0.47f, "east", 0xFFE2E8F0),
                face("b", "B", 0.84f, 0.61f, "south", 0xFFE2E8F0),
                stick("rs", "RS", 0.70f, 0.74f, "right_stick", size = 0.20f),
            ),
        ),

        // 4. Joy-Con-style left half, vertical (4 separate directional circles, square Capture, −)
        ControllerLayoutConfig(
            id = "joycon_left_v",
            name = "Joy-Con-style Left (Vertical)",
            category = "Nintendo-style",
            subtitle = "Vertical left half: L/ZL, −, stick, 4-button D-pad & square Capture",
            orientation = LayoutOrientation.PORTRAIT,
            widgets = listOf(
                trigger("zl", "ZL", 0.28f, 0.08f, "lt", size = 0.22f),
                bumper("l", "L", 0.66f, 0.08f, "lb", size = 0.22f),
                sys("minus", "−", 0.76f, 0.19f, "select", size = 0.13f, shape = WidgetShape.PILL_SLIM, aspect = 1.6f, color = 0xFF38BDF8),
                stick("ls", "LS", 0.50f, 0.34f, "left_stick", size = 0.34f, color = 0xFF38BDF8),
                dpad("dpad", 0.50f, 0.61f, size = 0.34f, shape = WidgetShape.DPAD_SPLIT_4BTN),
                sys("cap", "CAP", 0.72f, 0.81f, "capture", size = 0.14f, shape = WidgetShape.SQUARE_ROUNDED),
                gyro("gyro", "GYRO", 0.30f, 0.81f, size = 0.16f),
                sys("sl", "SL", 0.90f, 0.40f, "lb", size = 0.11f, shape = WidgetShape.PILL_SLIM, aspect = 0.6f),
                sys("sr", "SR", 0.90f, 0.56f, "rb", size = 0.11f, shape = WidgetShape.PILL_SLIM, aspect = 0.6f),
            ),
        ),

        // 5. Joy-Con-style right half, vertical (+, X/A/B/Y, stick below, circular Home)
        ControllerLayoutConfig(
            id = "joycon_right_v",
            name = "Joy-Con-style Right (Vertical)",
            category = "Nintendo-style",
            subtitle = "Vertical right half: R/ZR, +, X/A/B/Y, stick & circular Home",
            orientation = LayoutOrientation.PORTRAIT,
            widgets = listOf(
                bumper("r", "R", 0.34f, 0.08f, "rb", size = 0.22f),
                trigger("zr", "ZR", 0.72f, 0.08f, "rt", size = 0.22f),
                sys("plus", "+", 0.24f, 0.19f, "start", size = 0.13f, color = 0xFFFB7185),
                face("x", "X", 0.50f, 0.26f, "north", 0xFFE2E8F0, size = 0.155f),
                face("y", "Y", 0.31f, 0.35f, "west", 0xFFE2E8F0, size = 0.155f),
                face("a", "A", 0.69f, 0.35f, "east", 0xFFE2E8F0, size = 0.155f),
                face("b", "B", 0.50f, 0.44f, "south", 0xFFE2E8F0, size = 0.155f),
                stick("rs", "RS", 0.50f, 0.64f, "right_stick", size = 0.34f, color = 0xFFFB7185),
                sys("home", "HOME", 0.28f, 0.82f, "system", size = 0.14f),
                gyro("gyro", "GYRO", 0.68f, 0.82f, size = 0.16f),
                sys("sl", "SL", 0.10f, 0.40f, "lb", size = 0.11f, shape = WidgetShape.PILL_SLIM, aspect = 0.6f),
                sys("sr", "SR", 0.10f, 0.56f, "rb", size = 0.11f, shape = WidgetShape.PILL_SLIM, aspect = 0.6f),
            ),
        ),

        // 6. Single Joy-Con-style, sideways (horizontal)
        ControllerLayoutConfig(
            id = "joycon_sideways",
            name = "Joy-Con-style (Sideways)",
            category = "Nintendo-style",
            subtitle = "Horizontal single split pad with SL/SR rails, stick & four face buttons",
            orientation = LayoutOrientation.LANDSCAPE,
            widgets = listOf(
                bumper("sl", "SL", 0.20f, 0.13f, "lb"),
                bumper("sr", "SR", 0.80f, 0.13f, "rb"),
                stick("ls", "STICK", 0.22f, 0.56f, "left_stick", size = 0.22f, color = 0xFF38BDF8),
                sys("minus", "− / +", 0.50f, 0.34f, "start", size = 0.085f, shape = WidgetShape.PILL_SLIM, aspect = 1.7f),
                sys("home", "HOME", 0.50f, 0.54f, "system", size = 0.075f),
                gyro("gyro", "GYRO", 0.50f, 0.74f),
                face("n", "X", 0.78f, 0.35f, "north", 0xFFE2E8F0),
                face("w", "Y", 0.70f, 0.53f, "west", 0xFFE2E8F0),
                face("e", "A", 0.86f, 0.53f, "east", 0xFFE2E8F0),
                face("s", "B", 0.78f, 0.71f, "south", 0xFFE2E8F0),
            ),
        ),

        // 7. GameCube-style (octagonal main stick, large A, small B, secondary X/Y, C-stick, Z)
        ControllerLayoutConfig(
            id = "gamecube",
            name = "GameCube-style",
            category = "Nintendo-style",
            subtitle = "Octagonal stick, large A, small B, secondary X/Y, C-stick & Z",
            orientation = LayoutOrientation.LANDSCAPE,
            widgets = listOf(
                trigger("l", "L", 0.18f, 0.12f, "lt"),
                sys("z", "Z", 0.72f, 0.12f, "rb", size = 0.095f, color = 0xFF818CF8, shape = WidgetShape.PILL_SLIM, aspect = 2.0f),
                trigger("r", "R", 0.87f, 0.12f, "rt"),
                stick("main", "MAIN", 0.16f, 0.43f, "left_stick", size = 0.21f, shape = WidgetShape.STICK_OCTAGONAL),
                dpad("dpad", 0.28f, 0.73f, size = 0.15f, shape = WidgetShape.DPAD_CROSS),
                sys("start", "START", 0.50f, 0.43f, "start", size = 0.068f),
                // Large primary A, smaller secondary B, and compact X/Y face buttons.
                face("a", "A", 0.82f, 0.48f, "south", 0xFFE2E8F0, size = 0.135f),
                face("b", "B", 0.695f, 0.58f, "east", 0xFFE2E8F0, size = 0.085f),
                face("y", "Y", 0.80f, 0.275f, "north", 0xFFE2E8F0, size = 0.11f, shape = WidgetShape.CIRCLE, aspect = 1.65f),
                face("x", "X", 0.93f, 0.465f, "west", 0xFFE2E8F0, size = 0.072f, shape = WidgetShape.CIRCLE, aspect = 0.62f),
                stick("cstick", "C", 0.68f, 0.75f, "right_stick", size = 0.16f, color = 0xFF94A3B8, shape = WidgetShape.STICK_OCTAGONAL),
            ),
        ),

        // 8. Wii U-style tablet (upper symmetric sticks, center touchpad, −/Home/+)
        ControllerLayoutConfig(
            id = "wiiu_gamepad",
            name = "Wii U-style (Tablet)",
            category = "Nintendo-style",
            subtitle = "Upper symmetric sticks, center touchpad, −/Home/+ & gyro",
            orientation = LayoutOrientation.LANDSCAPE,
            widgets = listOf(
                trigger("zl", "ZL", 0.11f, 0.12f, "lt"),
                bumper("l", "L", 0.24f, 0.12f, "lb"),
                bumper("r", "R", 0.76f, 0.12f, "rb"),
                trigger("zr", "ZR", 0.89f, 0.12f, "rt"),
                stick("ls", "LS", 0.14f, 0.39f, "left_stick", size = 0.175f),
                dpad("dpad", 0.14f, 0.72f, size = 0.16f, shape = WidgetShape.DPAD_CROSS),
                touch("touch", "TOUCHPAD", 0.50f, 0.46f, size = 0.34f, aspect = 1.6f),
                sys("sel", "−", 0.36f, 0.83f, "select", size = 0.068f),
                sys("home", "HOME", 0.50f, 0.83f, "system", size = 0.075f),
                sys("start", "+", 0.64f, 0.83f, "start", size = 0.068f),
                stick("rs", "RS", 0.86f, 0.38f, "right_stick", size = 0.165f),
                face("x", "X", 0.86f, 0.59f, "north", 0xFFE2E8F0, size = 0.078f),
                face("y", "Y", 0.785f, 0.71f, "west", 0xFFE2E8F0, size = 0.078f),
                face("a", "A", 0.935f, 0.71f, "east", 0xFFE2E8F0, size = 0.078f),
                face("b", "B", 0.86f, 0.83f, "south", 0xFFE2E8F0, size = 0.078f),
            ),
        ),

        // 9. Wii-style remote (vertical)
        ControllerLayoutConfig(
            id = "wii_remote_v",
            name = "Wii-style Remote (Vertical)",
            category = "Nintendo-style",
            subtitle = "Vertical remote: cross D-pad, large A, B trigger, −/Home/+, 1 & 2",
            orientation = LayoutOrientation.PORTRAIT,
            widgets = listOf(
                gyro("ir", "GYRO POINTER", 0.50f, 0.09f, size = 0.30f),
                dpad("dpad", 0.50f, 0.25f, size = 0.28f, shape = WidgetShape.DPAD_CROSS),
                face("a", "A", 0.36f, 0.46f, "south", 0xFF38BDF8, size = 0.20f),
                trigger("b", "B (TRIG)", 0.68f, 0.46f, "rt", size = 0.22f),
                sys("minus", "−", 0.24f, 0.62f, "select", size = 0.13f),
                sys("home", "HOME", 0.50f, 0.62f, "system", size = 0.14f, color = 0xFF38BDF8),
                sys("plus", "+", 0.76f, 0.62f, "start", size = 0.13f),
                face("1", "1", 0.50f, 0.76f, "west", 0xFFE2E8F0, size = 0.15f),
                face("2", "2", 0.50f, 0.89f, "north", 0xFFE2E8F0, size = 0.15f),
            ),
        ),

        // 10. Dual-screen handheld-style (vertical clamshell)
        ControllerLayoutConfig(
            id = "nintendo_3ds_v",
            name = "Dual-Screen Handheld-style (Vertical)",
            category = "Retro / Handheld",
            subtitle = "Vertical handheld: lower touchpad, circle pad, D-pad & A/B/X/Y",
            orientation = LayoutOrientation.PORTRAIT,
            widgets = listOf(
                bumper("l", "L", 0.18f, 0.07f, "lb", size = 0.20f),
                bumper("r", "R", 0.82f, 0.07f, "rb", size = 0.20f),
                touch("touch", "TOUCHPAD", 0.50f, 0.30f, size = 0.72f, aspect = 1.4f),
                stick("cpad", "CIRCLE", 0.22f, 0.58f, "left_stick", size = 0.26f),
                dpad("dpad", 0.22f, 0.77f, size = 0.24f, shape = WidgetShape.DPAD_CROSS),
                face("x", "X", 0.78f, 0.55f, "north", 0xFFE2E8F0, size = 0.13f),
                face("y", "Y", 0.63f, 0.64f, "west", 0xFFE2E8F0, size = 0.13f),
                face("a", "A", 0.91f, 0.64f, "east", 0xFFE2E8F0, size = 0.13f),
                face("b", "B", 0.78f, 0.73f, "south", 0xFFE2E8F0, size = 0.13f),
                sys("sel", "SEL", 0.26f, 0.91f, "select", size = 0.14f, shape = WidgetShape.PILL_SLIM, aspect = 1.7f),
                sys("home", "HOME", 0.50f, 0.91f, "system", size = 0.14f, shape = WidgetShape.SQUARE_ROUNDED),
                sys("start", "START", 0.74f, 0.91f, "start", size = 0.14f, shape = WidgetShape.PILL_SLIM, aspect = 1.7f),
            ),
        ),

        // 11. Pocket handheld-style (vertical)
        ControllerLayoutConfig(
            id = "gameboy_v",
            name = "Pocket Handheld-style (Vertical)",
            category = "Retro / Handheld",
            subtitle = "Vertical pocket layout: cross D-pad, angled B/A, Select/Start & L/R",
            orientation = LayoutOrientation.PORTRAIT,
            widgets = listOf(
                bumper("l", "L", 0.18f, 0.11f, "lb", size = 0.20f),
                bumper("r", "R", 0.82f, 0.11f, "rb", size = 0.20f),
                dpad("dpad", 0.26f, 0.48f, size = 0.34f, shape = WidgetShape.DPAD_CROSS),
                face("b", "B", 0.68f, 0.53f, "south", 0xFFE11D48, size = 0.18f),
                face("a", "A", 0.86f, 0.42f, "east", 0xFFE11D48, size = 0.18f),
                sys("sel", "SELECT", 0.36f, 0.82f, "select", size = 0.17f, shape = WidgetShape.PILL_SLIM, aspect = 1.9f),
                sys("start", "START", 0.64f, 0.82f, "start", size = 0.17f, shape = WidgetShape.PILL_SLIM, aspect = 1.9f),
            ),
        ),

        // 12. PlayStation-style handheld (horizontal, split D-pad, lower symmetric sticks)
        ControllerLayoutConfig(
            id = "ps_vita",
            name = "PlayStation-style Handheld",
            category = "PlayStation-style",
            subtitle = "Split D-pad, lower twin sticks, N/W/E/S face buttons, Select/Home/Start & L/R",
            orientation = LayoutOrientation.LANDSCAPE,
            widgets = listOf(
                bumper("l", "L", 0.16f, 0.13f, "lb"),
                bumper("r", "R", 0.84f, 0.13f, "rb"),
                dpad("dpad", 0.16f, 0.43f, size = 0.17f, shape = WidgetShape.DPAD_SPLIT_4ARM),
                stick("ls", "LS", 0.25f, 0.74f, "left_stick", size = 0.16f),
                sys("home", "HOME", 0.40f, 0.82f, "system", size = 0.068f, color = 0xFF60A5FA),
                sys("sel", "SELECT", 0.52f, 0.82f, "select", size = 0.072f, shape = WidgetShape.PILL_SLIM, aspect = 1.8f),
                sys("start", "START", 0.64f, 0.82f, "start", size = 0.072f, shape = WidgetShape.PILL_SLIM, aspect = 1.8f),
                face("n", "N", 0.84f, 0.31f, "north", 0xFFE2E8F0),
                face("w", "W", 0.765f, 0.45f, "west", 0xFFE2E8F0),
                face("e", "E", 0.915f, 0.45f, "east", 0xFFE2E8F0),
                face("s", "S", 0.84f, 0.59f, "south", 0xFFE2E8F0),
                stick("rs", "RS", 0.75f, 0.74f, "right_stick", size = 0.16f),
            ),
        ),

        // 13. Sega-style six-button (8-way dish D-pad + 2x3 arcade row)
        ControllerLayoutConfig(
            id = "sega_6btn",
            name = "Sega-style 6-Button",
            category = "Retro / Handheld",
            subtitle = "Dish D-pad, Start/Mode & 2×3 six-button fighting layout (X/Y/Z, A/B/C)",
            orientation = LayoutOrientation.LANDSCAPE,
            widgets = listOf(
                dpad("dpad", 0.20f, 0.54f, size = 0.22f, shape = WidgetShape.DPAD_DISH_8WAY),
                sys("mode", "MODE", 0.46f, 0.36f, "select", size = 0.075f, shape = WidgetShape.PILL_SLIM, aspect = 1.8f),
                sys("start", "START", 0.46f, 0.56f, "start", size = 0.075f, shape = WidgetShape.PILL_SLIM, aspect = 1.8f),
                face("x", "X", 0.68f, 0.38f, "west", 0xFF94A3B8, size = 0.092f),
                face("y", "Y", 0.80f, 0.34f, "north", 0xFF94A3B8, size = 0.092f),
                face("z", "Z", 0.92f, 0.30f, "lb", size = 0.092f, color = 0xFF94A3B8),
                face("a", "A", 0.66f, 0.64f, "south", 0xFFE11D48, size = 0.105f),
                face("b", "B", 0.78f, 0.60f, "east", 0xFFE11D48, size = 0.105f),
                face("c", "C", 0.90f, 0.56f, "rb", size = 0.105f, color = 0xFFE11D48),
            ),
        ),

        // 14. SNES-style
        ControllerLayoutConfig(
            id = "snes",
            name = "SNES-style",
            category = "Retro / Handheld",
            subtitle = "Cross D-pad, angled Select/Start, four face buttons & L/R",
            orientation = LayoutOrientation.LANDSCAPE,
            widgets = listOf(
                bumper("l", "L", 0.16f, 0.13f, "lb"),
                bumper("r", "R", 0.84f, 0.13f, "rb"),
                dpad("dpad", 0.20f, 0.56f, size = 0.21f, shape = WidgetShape.DPAD_CROSS),
                sys("sel", "SELECT", 0.44f, 0.62f, "select", size = 0.075f, shape = WidgetShape.PILL_SLIM, aspect = 1.9f),
                sys("start", "START", 0.56f, 0.62f, "start", size = 0.075f, shape = WidgetShape.PILL_SLIM, aspect = 1.9f),
                face("x", "X", 0.80f, 0.35f, "north", 0xFFE2E8F0, size = 0.10f),
                face("y", "Y", 0.72f, 0.53f, "west", 0xFFE2E8F0, size = 0.10f),
                face("a", "A", 0.88f, 0.53f, "east", 0xFFE2E8F0, size = 0.10f),
                face("b", "B", 0.80f, 0.71f, "south", 0xFFE2E8F0, size = 0.10f),
            ),
        ),
        // 15. PC Mouse, Media & Macro Pad
        ControllerLayoutConfig(
            id = "pc_mouse_media",
            name = "PC Mouse, Media & Macros",
            category = "Desktop / Utility",
            subtitle = "Trackpad surface, Left/Right click, gyro pointer & 4-way macro wheel",
            orientation = LayoutOrientation.LANDSCAPE,
            widgets = listOf(
                PlacedWidget("tp", WidgetKind.TOUCHPAD, "PC TRACKPAD", 0.36f, 0.48f, 0.44f, 1.45f, "dsu_touch", 0xFF22D3EE, shape = WidgetShape.TOUCHPAD_BEVELED),
                face("lclick", "L-CLK", 0.24f, 0.84f, "south", 0xFF3B82F6, size = 0.11f),
                face("rclick", "R-CLK", 0.48f, 0.84f, "east", 0xFFE11D48, size = 0.11f),
                gyro("gyro", "GYRO", 0.76f, 0.20f, "gyro_toggle"),
                PlacedWidget("macro_wheel", WidgetKind.RADIAL_MENU, "MACROS", 0.78f, 0.58f, 0.25f, 1.0f, "radial_menu_4", 0xFF22D3EE),
            ),
        ),
    )
}

object CustomLayoutStore {
    private const val PREFS_NAME = "brivexa_custom_layouts"
    private const val KEY_LIST = "layouts_v2"

    fun loadCustomLayouts(context: Context): List<ControllerLayoutConfig> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LIST, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val orient = if (o.optString("orientation") == "PORTRAIT") {
                        LayoutOrientation.PORTRAIT
                    } else {
                        LayoutOrientation.LANDSCAPE
                    }
                    val wArr = o.getJSONArray("widgets")
                    val widgets = buildList {
                        for (j in 0 until wArr.length()) {
                            val w = wArr.getJSONObject(j)
                            val kind = WidgetKind.entries.firstOrNull { it.name == w.getString("kind") }
                                ?: WidgetKind.FACE_BUTTON
                            val shapeName = w.optString("shape")
                            val shape = WidgetShape.entries.firstOrNull { it.name == shapeName }
                                ?: when (shapeName) {
                                    "DPAD_SONY_SPLIT" -> WidgetShape.DPAD_SPLIT_4ARM
                                    "DPAD_XBOX_DISH" -> WidgetShape.DPAD_DISH_8WAY
                                    "DPAD_JOYCON_4BTN" -> WidgetShape.DPAD_SPLIT_4BTN
                                    else -> null
                                }
                                ?: WidgetShape.CIRCLE
                            add(
                                PlacedWidget(
                                    id = w.getString("id"),
                                    kind = kind,
                                    label = neutralFaceLabel(w.getString("label")),
                                    x = w.getDouble("x").toFloat(),
                                    y = w.getDouble("y").toFloat(),
                                    size = w.getDouble("size").toFloat(),
                                    aspect = w.optDouble("aspect", 1.0).toFloat(),
                                    binding = w.getString("binding"),
                                    colorHex = w.optLong("color", 0xFFE11D48),
                                    psSymbol = null,
                                    shape = shape,
                                    page = w.optInt("page", 0),
                                )
                            )
                        }
                    }
                    add(
                        ControllerLayoutConfig(
                            id = o.getString("id"),
                            name = o.getString("name"),
                            category = "Custom",
                            subtitle = o.optString("subtitle", "User-customized controller layout"),
                            orientation = orient,
                            widgets = widgets,
                            isCustom = true,
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveCustomLayouts(context: Context, layouts: List<ControllerLayoutConfig>) {
        val arr = JSONArray().apply {
            layouts.filter { it.isCustom }.forEach { l ->
                put(JSONObject().apply {
                    put("id", l.id)
                    put("name", l.name)
                    put("orientation", l.orientation.name)
                    put("subtitle", l.subtitle)
                    put("widgets", JSONArray().apply {
                        l.widgets.forEach { w ->
                            put(JSONObject().apply {
                                put("id", w.id)
                                put("kind", w.kind.name)
                                put("label", w.label)
                                put("x", w.x.toDouble())
                                put("y", w.y.toDouble())
                                put("size", w.size.toDouble())
                                put("aspect", w.aspect.toDouble())
                                put("binding", w.binding)
                                put("color", w.colorHex)
                                put("shape", w.shape.name)
                                put("page", w.page)
                            })
                        }
                    })
                })
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LIST, arr.toString())
            .apply()
    }
}
