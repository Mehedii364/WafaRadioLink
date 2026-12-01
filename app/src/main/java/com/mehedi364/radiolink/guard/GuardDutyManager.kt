package com.mehedi364.radiolink.guard

import com.mehedi364.radiolink.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.security.MessageDigest

class GuardDutyManager(private val settings: SettingsStore) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isDutyActive = MutableStateFlow(false)
    val isDutyActive: StateFlow<Boolean> = _isDutyActive.asStateFlow()

    private val _pinHash = MutableStateFlow<String?>(null)
    val pinHash: StateFlow<String?> = _pinHash.asStateFlow()

    var sosSender: (() -> Unit)? = null

    init {
        scope.launch {
            settings.supervisorPinHash.collect { _pinHash.value = it }
        }
    }

    fun setSupervisorPin(pin: String) {
        scope.launch {
            settings.setSupervisorPinHash(sha256Hex(pin))
        }
    }

    fun hasPin(): Boolean = _pinHash.value != null

    fun verifyPin(pin: String): Boolean {
        val stored = _pinHash.value ?: return false
        return sha256Hex(pin) == stored
    }

    fun startDuty(officeName: String, postName: String) {
        scope.launch {
            settings.setGuardOfficeName(officeName)
            settings.setGuardPostName(postName)
        }
        _isDutyActive.value = true
    }

    fun endDuty(pin: String): Boolean {
        if (!verifyPin(pin)) return false
        _isDutyActive.value = false
        return true
    }

    fun sendSos() {
        sosSender?.invoke()
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
