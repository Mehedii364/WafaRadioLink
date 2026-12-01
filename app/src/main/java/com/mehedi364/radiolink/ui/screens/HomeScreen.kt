package com.mehedi364.radiolink.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mehedi364.radiolink.R
import com.mehedi364.radiolink.data.AppState
import com.mehedi364.radiolink.data.RadioMode
import com.mehedi364.radiolink.data.TalkMode
import com.mehedi364.radiolink.ui.components.PttButton
import com.mehedi364.radiolink.ui.components.TalkingIndicator

@Composable
fun HomeScreen(
    appState: AppState,
    onPrivateRoom: () -> Unit,
    onGuardDuty: () -> Unit,
    onSettings: () -> Unit
) {
    val mode by appState.mode.collectAsState()
    val channel by appState.channel.collectAsState()
    val talkState by appState.talkState.collectAsState()
    val talkMode by appState.talkMode.collectAsState()
    val autoScanEnabled by appState.autoScanEnabled.collectAsState()
    val peers by appState.peers.collectAsState()
    val heardChannels by appState.heardChannels.collectAsState()
    val lockedChannels by appState.lockedChannels.collectAsState()
    val handsFree by appState.handsFree.collectAsState()
    val privateRoomCode by appState.privateRoomCode.collectAsState()
    val sosAlerts by appState.sosAlerts.collectAsState()
    val relayEnabled by appState.relayEnabled.collectAsState()
    val lastAudioHops by appState.lastAudioHops.collectAsState()

    var scanning by remember { mutableStateOf(false) }
    var scanResults by remember { mutableStateOf<Map<Int, Boolean>?>(null) }
    var lockedTap by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.displaySmall
        )
        if (privateRoomCode != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.private_room_in_room),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
        if (sosAlerts.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            sosAlerts.forEach { alert ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(
                                R.string.sos_alert_from, alert.peerName
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { appState.dismissSosAlert(alert) }) {
                            Text(text = stringResource(R.string.sos_alert_dismiss))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.mode_label),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RadioMode.entries.forEach { radioMode ->
                FilterChip(
                    selected = mode == radioMode,
                    onClick = { appState.setMode(radioMode) },
                    label = { Text(text = modeLabel(radioMode)) }
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.channel_section_title),
                style = MaterialTheme.typography.titleMedium
            )
            Button(
                onClick = {
                    scanning = true
                    scanResults = null
                    appState.scanChannels { results ->
                        scanResults = results
                        scanning = false
                    }
                },
                enabled = !scanning
            ) {
                Text(
                    text = stringResource(
                        if (scanning) R.string.scanning else R.string.scan_channels
                    )
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        (1..16).chunked(4).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                row.forEach { number ->
                    ChannelCell(
                        number = number,
                        isActive = channel == number,
                        isLocked = number in lockedChannels,
                        isHeard = number in heardChannels ||
                            scanResults?.get(number) == true,
                        onClick = {
                            if (number in lockedChannels) {
                                lockedTap = number
                            } else {
                                lockedTap = null
                                appState.setChannel(number)
                            }
                        },
                        onLongClick = {
                            lockedTap = null
                            appState.toggleChannelLock(number)
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
        if (lockedTap != null) {
            Text(
                text = stringResource(R.string.channel_locked_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.auto_scan_label),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = autoScanEnabled,
                onCheckedChange = { appState.setAutoScanEnabled(it) }
            )
        }
        val results = scanResults
        if (!scanning && results != null && results.values.none { it }) {
            Text(
                text = stringResource(R.string.scan_no_activity),
                style = MaterialTheme.typography.bodyMedium
            )
        }

        // Mesh network (offline modes only): multi-hop relay toggle,
        // hop count of the last heard voice, and auto-bridge status.
        if (mode != RadioMode.ONLINE) {
            Spacer(modifier = Modifier.height(16.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = stringResource(R.string.mesh_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.mesh_relay_label),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = relayEnabled,
                            onCheckedChange = { appState.setRelayEnabled(it) }
                        )
                    }
                    Text(
                        text = if (lastAudioHops == 0) {
                            stringResource(R.string.mesh_last_heard_direct)
                        } else {
                            stringResource(R.string.mesh_last_heard_relay, lastAudioHops)
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = stringResource(
                            if (mode == RadioMode.OFFLINE_BRIDGE) {
                                R.string.mesh_bridge_active
                            } else {
                                R.string.mesh_bridge_inactive
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        TalkingIndicator(talkState = talkState)
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.intercom_label),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = talkMode == TalkMode.INTERCOM,
                onCheckedChange = { on ->
                    appState.setTalkMode(
                        if (on) TalkMode.INTERCOM else TalkMode.PTT
                    )
                }
            )
        }
        if (talkMode == TalkMode.INTERCOM) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.intercom_active),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(R.string.intercom_note),
                style = MaterialTheme.typography.bodyMedium
            )
        } else {
            PttButton(
                talkState = talkState,
                onPttDown = { appState.pttDown() },
                onPttUp = { appState.pttUp() }
            )
            TextButton(onClick = { appState.toggleHandsFree() }) {
                Text(
                    text = stringResource(
                        if (handsFree) R.string.hands_free_on else R.string.hands_free_off
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.peers_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (peers.isEmpty()) {
            Text(
                text = stringResource(R.string.peers_empty),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            peers.forEach { peer ->
                Text(
                    text = when {
                        mode == RadioMode.ONLINE -> peer.name
                        peer.hops == 0 -> stringResource(R.string.mesh_peer_direct, peer.name)
                        else -> stringResource(R.string.mesh_peer_relay, peer.name, peer.hops)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onPrivateRoom,
                modifier = Modifier.weight(1f)
            ) {
                Text(text = stringResource(R.string.nav_private_room))
            }
            OutlinedButton(
                onClick = onGuardDuty,
                modifier = Modifier.weight(1f)
            ) {
                Text(text = stringResource(R.string.nav_guard_duty))
            }
            OutlinedButton(
                onClick = onSettings,
                modifier = Modifier.weight(1f)
            ) {
                Text(text = stringResource(R.string.nav_settings))
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun modeLabel(mode: RadioMode): String = when (mode) {
    RadioMode.ONLINE -> stringResource(R.string.mode_online)
    RadioMode.OFFLINE_LAN -> stringResource(R.string.mode_wifi_lan)
    RadioMode.OFFLINE_P2P -> stringResource(R.string.mode_wifi_direct)
    RadioMode.OFFLINE_BRIDGE -> stringResource(R.string.mode_bridge)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelCell(
    number: Int,
    isActive: Boolean,
    isLocked: Boolean,
    isHeard: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = when {
        isActive -> MaterialTheme.colorScheme.primary
        isHeard -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when {
        isActive -> MaterialTheme.colorScheme.onPrimary
        isHeard -> MaterialTheme.colorScheme.onTertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        modifier = modifier.combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.channel_number, number),
                style = MaterialTheme.typography.labelLarge
            )
            if (isLocked) {
                Text(
                    text = stringResource(R.string.channel_locked_badge),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}
