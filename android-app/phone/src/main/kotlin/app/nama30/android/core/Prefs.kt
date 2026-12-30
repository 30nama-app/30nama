package app.nama30.android.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Settings kept on this device. Pages that read one follow its changes. */
object Prefs {
    lateinit var store: SharedPreferences
        private set
    fun open(context: Context) { store = context.getSharedPreferences("settings", Context.MODE_PRIVATE) }

    private class Setting<T : Any>(private val key: String, private val default: T) : ReadWriteProperty<Prefs, T> {
        private var opened = false
        private var state by mutableStateOf(default)
        @Suppress("UNCHECKED_CAST")
        override fun getValue(thisRef: Prefs, property: KProperty<*>): T {
            if (!opened) { opened = true; (store.all[key] as? T)?.takeIf { it::class == default::class }?.let { state = it } }
            return state
        }
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: T) {
            opened = true
            state = value
            store.edit { when (value) { is Boolean -> putBoolean(key, value); is Float -> putFloat(key, value); is Int -> putInt(key, value); else -> putString(key, value.toString()) } }
        }
    }
    var language: String by Setting("language", "en")
    var subtitleLanguage: String by Setting("subtitle-language", "off")
    var subtitleSize: Int by Setting("subtitle-size", 22)
    var subtitleColor: String by Setting("subtitle-color", "white")
    var subtitleBrightness: Float by Setting("subtitle-brightness", 1f)
    var autoplay: Boolean by Setting("autoplay", true)
    var autoSkip: Boolean by Setting("auto-skip", false)
    var audioMix: String by Setting("preferred-audio-mix", "")
    /** The quality a title starts with: highest, auto, or at most 1080, 720 or 480 lines. */
    var startQuality: String by Setting("start-quality", "highest")
    var wifiOnly: Boolean by Setting("download-wifi-only", true)
    var reduceMotion: Boolean by Setting("reduce-motion", false)
    var engine: String by Setting("player-engine", "auto")

    fun offset(key: String): Float? = if (store.contains(key)) store.getFloat(key, 0f) else null
    fun setOffset(key: String, value: Float) = store.edit { putFloat(key, value) }
}
