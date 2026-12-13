package io.github.jatinrahinj.brivexa.layouts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class GameProfilePreset(
    val id: String,
    val name: String,
    val layoutId: String,
    val gyroActivationHold: Boolean,
    val hapticClickEnabled: Boolean,
    val isCustom: Boolean = false,
)

val DEFAULT_PROFILE_PRESETS = listOf(
    GameProfilePreset("xbox_default", "Xbox-style Gamepad", "xbox_series", gyroActivationHold = true, hapticClickEnabled = true),
    GameProfilePreset("ps5_default", "PlayStation-style Gamepad", "ps5_dualsense", gyroActivationHold = true, hapticClickEnabled = true),
    GameProfilePreset("yuzu_switch_pro", "Nintendo-style + Gyro", "switch_pro", gyroActivationHold = false, hapticClickEnabled = true),
    GameProfilePreset("wiiu_touch", "Tablet Touch Profile", "wiiu_gamepad", gyroActivationHold = true, hapticClickEnabled = true),
)

object CustomProfileStore {
    private const val PREFS_NAME = "brivexa_profiles"
    private const val KEY_CUSTOM_LIST = "custom_profiles_v2"

    fun loadCustomProfiles(context: Context): List<GameProfilePreset> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_LIST, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        GameProfilePreset(
                            id = o.getString("id"),
                            name = o.getString("name"),
                            layoutId = o.optString("layout_id", "xbox_series"),
                            gyroActivationHold = o.optBoolean("gyro_hold", true),
                            hapticClickEnabled = o.optBoolean("haptics", true),
                            isCustom = true,
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveCustomProfiles(context: Context, list: List<GameProfilePreset>) {
        val arr = JSONArray().apply {
            list.filter { it.isCustom }.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("layout_id", p.layoutId)
                    put("gyro_hold", p.gyroActivationHold)
                    put("haptics", p.hapticClickEnabled)
                })
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_LIST, arr.toString())
            .apply()
    }
}

object LayoutJsonCodec {
    fun exportConfigJson(config: ControllerLayoutConfig): String {
        val widgets = JSONArray().apply {
            config.widgets.forEach { w ->
                put(JSONObject().apply {
                    put("id", w.id)
                    put("kind", w.kind.name.lowercase())
                    put("label", w.label)
                    put("x", w.x.toDouble())
                    put("y", w.y.toDouble())
                    put("width", w.size.toDouble())
                    put("height", (w.size / w.aspect).toDouble())
                    put("binding", w.binding)
                })
            }
        }
        return JSONObject().apply {
            put("schema_version", 1)
            put("id", config.id)
            put("name", config.name)
            put("orientation", config.orientation.name.lowercase())
            put("landscape_widgets", widgets)
        }.toString(2)
    }

    fun validateImportedJson(rawJson: String): Result<String> = runCatching {
        require(rawJson.length <= 512 * 1024) { "Layout exceeds 512 KiB limit" }
        val obj = JSONObject(rawJson)
        require(obj.getInt("schema_version") == 1) { "Unsupported schema_version" }
        val id = obj.getString("id")
        require(id.isNotBlank() && id.length <= 64) { "Invalid layout id" }
        val widgets = obj.getJSONArray("landscape_widgets")
        require(widgets.length() <= 64) { "Widget count exceeds 64" }
        obj.getString("name")
    }
}
