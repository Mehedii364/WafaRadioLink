package com.mehedi364.radiolink.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "radiolink_settings")

class SettingsStore(private val context: Context) {

    val language: Flow<String> =
        context.dataStore.data.map { it[KEY_LANGUAGE] ?: "bn" }

    val callsign: Flow<String> =
        context.dataStore.data.map { it[KEY_CALLSIGN] ?: "WAFA RadioLink" }

    val deviceId: Flow<String> =
        context.dataStore.data.map { it[KEY_DEVICE_ID] ?: "" }

    val micGain: Flow<Float> =
        context.dataStore.data.map { it[KEY_MIC_GAIN] ?: 1.0f }

    val speakerMode: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_SPEAKER_MODE] ?: true }

    val volumePttEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_VOLUME_PTT] ?: true }

    val rogerBeepEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_ROGER_BEEP] ?: true }

    /** Multi-hop relay on/off (default on). Persisted; see [MeshRelay]. */
    val relayEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_RELAY_ENABLED] ?: true }

    /** Auto channel scan: re-scan CH 01..16 every 30 s (default off). */
    val autoScanEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_AUTO_SCAN_ENABLED] ?: false }

    /** Hardware echo cancellation on/off (default on; device support permitting). */
    val echoCancellationEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_ECHO_CANCELLATION] ?: true }

    /** Hardware noise suppression on/off (default on; device support permitting). */
    val noiseSuppressionEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_NOISE_SUPPRESSION] ?: true }

    /** Talk mode: "PTT" or "INTERCOM" (default "PTT"). */
    val talkMode: Flow<String> =
        context.dataStore.data.map { it[KEY_TALK_MODE] ?: "PTT" }

    val guardOfficeName: Flow<String> =
        context.dataStore.data.map { it[KEY_GUARD_OFFICE] ?: "" }

    val guardPostName: Flow<String> =
        context.dataStore.data.map { it[KEY_GUARD_POST] ?: "" }

    val supervisorPinHash: Flow<String?> =
        context.dataStore.data.map { it[KEY_SUPERVISOR_PIN_HASH] }

    val lastMode: Flow<String> =
        context.dataStore.data.map { it[KEY_LAST_MODE] ?: "ONLINE" }

    val lastChannel: Flow<Int> =
        context.dataStore.data.map { it[KEY_LAST_CHANNEL] ?: 1 }

    suspend fun setLanguage(v: String) {
        context.dataStore.edit { it[KEY_LANGUAGE] = v }
    }

    suspend fun setCallsign(v: String) {
        context.dataStore.edit { it[KEY_CALLSIGN] = v }
    }

    suspend fun ensureDeviceId(): String {
        val existing = context.dataStore.data.first()[KEY_DEVICE_ID]
        if (existing != null) return existing
        val id = UUID.randomUUID().toString()
        context.dataStore.edit { it[KEY_DEVICE_ID] = id }
        return id
    }

    suspend fun setMicGain(v: Float) {
        context.dataStore.edit { it[KEY_MIC_GAIN] = v.coerceIn(0.5f, 3.0f) }
    }

    suspend fun setSpeakerMode(v: Boolean) {
        context.dataStore.edit { it[KEY_SPEAKER_MODE] = v }
    }

    suspend fun setVolumePttEnabled(v: Boolean) {
        context.dataStore.edit { it[KEY_VOLUME_PTT] = v }
    }

    suspend fun setRogerBeepEnabled(v: Boolean) {
        context.dataStore.edit { it[KEY_ROGER_BEEP] = v }
    }

    suspend fun setRelayEnabled(v: Boolean) {
        context.dataStore.edit { it[KEY_RELAY_ENABLED] = v }
    }

    suspend fun setAutoScanEnabled(v: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_SCAN_ENABLED] = v }
    }

    suspend fun setEchoCancellationEnabled(v: Boolean) {
        context.dataStore.edit { it[KEY_ECHO_CANCELLATION] = v }
    }

    suspend fun setNoiseSuppressionEnabled(v: Boolean) {
        context.dataStore.edit { it[KEY_NOISE_SUPPRESSION] = v }
    }

    suspend fun setTalkMode(v: String) {
        context.dataStore.edit { it[KEY_TALK_MODE] = if (v == "INTERCOM") "INTERCOM" else "PTT" }
    }

    suspend fun setGuardOfficeName(v: String) {
        context.dataStore.edit { it[KEY_GUARD_OFFICE] = v }
    }

    suspend fun setGuardPostName(v: String) {
        context.dataStore.edit { it[KEY_GUARD_POST] = v }
    }

    suspend fun setSupervisorPinHash(v: String?) {
        context.dataStore.edit {
            if (v == null) it.remove(KEY_SUPERVISOR_PIN_HASH) else it[KEY_SUPERVISOR_PIN_HASH] = v
        }
    }

    suspend fun setLastMode(v: String) {
        context.dataStore.edit { it[KEY_LAST_MODE] = v }
    }

    suspend fun setLastChannel(v: Int) {
        context.dataStore.edit { it[KEY_LAST_CHANNEL] = v.coerceIn(1, 16) }
    }

    private companion object {
        val KEY_LANGUAGE = stringPreferencesKey("language")
        val KEY_CALLSIGN = stringPreferencesKey("callsign")
        val KEY_DEVICE_ID = stringPreferencesKey("device_id")
        val KEY_MIC_GAIN = floatPreferencesKey("mic_gain")
        val KEY_SPEAKER_MODE = booleanPreferencesKey("speaker_mode")
        val KEY_VOLUME_PTT = booleanPreferencesKey("volume_ptt_enabled")
        val KEY_ROGER_BEEP = booleanPreferencesKey("roger_beep_enabled")
        val KEY_RELAY_ENABLED = booleanPreferencesKey("relay_enabled")
        val KEY_AUTO_SCAN_ENABLED = booleanPreferencesKey("auto_scan_enabled")
        val KEY_ECHO_CANCELLATION = booleanPreferencesKey("echo_cancellation_enabled")
        val KEY_NOISE_SUPPRESSION = booleanPreferencesKey("noise_suppression_enabled")
        val KEY_TALK_MODE = stringPreferencesKey("talk_mode")
        val KEY_GUARD_OFFICE = stringPreferencesKey("guard_office_name")
        val KEY_GUARD_POST = stringPreferencesKey("guard_post_name")
        val KEY_SUPERVISOR_PIN_HASH = stringPreferencesKey("supervisor_pin_hash")
        val KEY_LAST_MODE = stringPreferencesKey("last_mode")
        val KEY_LAST_CHANNEL = intPreferencesKey("last_channel")
    }
}
