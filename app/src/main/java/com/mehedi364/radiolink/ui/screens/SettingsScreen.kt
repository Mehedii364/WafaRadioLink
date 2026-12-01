package com.mehedi364.radiolink.ui.screens

import androidx.appcompat.app.AppCompatDelegate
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.mehedi364.radiolink.R
import com.mehedi364.radiolink.data.AppState
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(appState: AppState, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val settings = appState.settings

    val language by settings.language.collectAsState(initial = "bn")
    val callsign by settings.callsign.collectAsState(initial = "WAFA RadioLink")
    val micGain by settings.micGain.collectAsState(initial = 1.0f)
    val speakerMode by settings.speakerMode.collectAsState(initial = true)
    val volumePttEnabled by settings.volumePttEnabled.collectAsState(initial = true)
    val rogerBeepEnabled by settings.rogerBeepEnabled.collectAsState(initial = true)
    val echoCancellationEnabled by settings.echoCancellationEnabled.collectAsState(initial = true)
    val noiseSuppressionEnabled by settings.noiseSuppressionEnabled.collectAsState(initial = true)

    var callsignText by remember(callsign) { mutableStateOf(callsign) }
    var sliderValue by remember(micGain) { mutableStateOf(micGain) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        TextButton(onClick = onBack) {
            Text(text = stringResource(R.string.common_back))
        }
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.titleLarge
        )

        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.settings_language),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    scope.launch {
                        settings.setLanguage("bn")
                        AppCompatDelegate.setApplicationLocales(
                            LocaleListCompat.forLanguageTags("bn")
                        )
                    }
                },
                colors = languageButtonColors(selected = language == "bn"),
                modifier = Modifier.weight(1f)
            ) {
                Text(text = stringResource(R.string.settings_language_bn))
            }
            Spacer(modifier = Modifier.padding(4.dp))
            Button(
                onClick = {
                    scope.launch {
                        settings.setLanguage("en")
                        AppCompatDelegate.setApplicationLocales(
                            LocaleListCompat.forLanguageTags("en")
                        )
                    }
                },
                colors = languageButtonColors(selected = language == "en"),
                modifier = Modifier.weight(1f)
            ) {
                Text(text = stringResource(R.string.settings_language_en))
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.settings_callsign),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = callsignText,
            onValueChange = { callsignText = it },
            label = { Text(text = stringResource(R.string.settings_callsign_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = {
                scope.launch { settings.setCallsign(callsignText) }
            },
            enabled = callsignText.isNotBlank() && callsignText != callsign
        ) {
            Text(text = stringResource(R.string.settings_callsign_save))
        }

        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.settings_mic_gain),
            style = MaterialTheme.typography.titleMedium
        )
        Slider(
            value = sliderValue,
            onValueChange = { sliderValue = it },
            valueRange = 0.5f..3.0f,
            onValueChangeFinished = {
                scope.launch { settings.setMicGain(sliderValue) }
            },
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = "%.1f".format(sliderValue),
            style = MaterialTheme.typography.bodyMedium
        )

        Spacer(modifier = Modifier.height(16.dp))
        SettingSwitchRow(
            label = stringResource(R.string.settings_speaker_mode),
            valueText = stringResource(
                if (speakerMode) R.string.settings_speaker_on else R.string.settings_earpiece
            ),
            checked = speakerMode,
            onCheckedChange = {
                scope.launch { settings.setSpeakerMode(it) }
            }
        )
        SettingSwitchRow(
            label = stringResource(R.string.settings_volume_ptt),
            valueText = "",
            checked = volumePttEnabled,
            onCheckedChange = {
                scope.launch { settings.setVolumePttEnabled(it) }
            }
        )
        SettingSwitchRow(
            label = stringResource(R.string.settings_roger_beep),
            valueText = "",
            checked = rogerBeepEnabled,
            onCheckedChange = {
                scope.launch { settings.setRogerBeepEnabled(it) }
            }
        )
        SettingSwitchRow(
            label = stringResource(R.string.settings_echo_cancellation),
            valueText = "",
            checked = echoCancellationEnabled,
            onCheckedChange = {
                scope.launch { settings.setEchoCancellationEnabled(it) }
            }
        )
        SettingSwitchRow(
            label = stringResource(R.string.settings_noise_suppression),
            valueText = "",
            checked = noiseSuppressionEnabled,
            onCheckedChange = {
                scope.launch { settings.setNoiseSuppressionEnabled(it) }
            }
        )

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.settings_audio_engine),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.settings_about_title),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.settings_about_version),
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = stringResource(R.string.settings_about_developer),
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = stringResource(R.string.settings_about_no_ads),
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.settings_about_limitations),
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun languageButtonColors(selected: Boolean) = if (selected) {
    ButtonDefaults.buttonColors()
} else {
    ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SettingSwitchRow(
    label: String,
    valueText: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
            if (valueText.isNotEmpty()) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
