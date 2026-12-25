package dev.hyperears.widget

import android.content.Context
import androidx.core.content.edit
import dev.hyperears.integration.EarbudState
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal object EarbudBatteryWidgetStore {
    private const val PREFERENCES_NAME = "hyperears_battery_widget"
    private const val KEY_SESSIONS = "sessions_json"

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun readPrimary(context: Context): EarbudBatteryWidgetState =
        EarbudBatteryWidgetReducer.primary(readSessions(context))

    /**
     * Persists the incoming headset state and returns `true` only when the widget's visible
     * content changed, avoiding redundant launcher redraws on noise-mode-only broadcasts.
     */
    fun accept(
        context: Context,
        state: EarbudState,
        sessionToken: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        val current = readSessions(context)
        val previousPrimary = EarbudBatteryWidgetReducer.primary(current)
        val updated = EarbudBatteryWidgetReducer.reduce(current, state, sessionToken, nowMillis)
        if (updated === current) return false
        writeSessions(context, updated)
        val nextPrimary = EarbudBatteryWidgetReducer.primary(updated)
        return !EarbudBatteryWidgetReducer.visuallyEquals(previousPrimary, nextPrimary)
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit {
            clear()
        }
    }

    private fun readSessions(context: Context): Map<String, EarbudBatteryWidgetState> {
        val raw = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SESSIONS, null)
            ?.takeIf(String::isNotBlank)
            ?: return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, EarbudBatteryWidgetState>>(raw)
        }.getOrDefault(emptyMap())
    }

    private fun writeSessions(
        context: Context,
        sessions: Map<String, EarbudBatteryWidgetState>,
    ) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit {
            if (sessions.isEmpty()) {
                remove(KEY_SESSIONS)
            } else {
                putString(KEY_SESSIONS, json.encodeToString(sessions))
            }
        }
    }
}
