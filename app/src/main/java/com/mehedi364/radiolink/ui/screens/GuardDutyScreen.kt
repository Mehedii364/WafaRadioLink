package com.mehedi364.radiolink.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mehedi364.radiolink.R
import com.mehedi364.radiolink.data.AppState

@Composable
fun GuardDutyScreen(appState: AppState, onBack: () -> Unit) {
    val guard = appState.guard
    val isDutyActive by guard.isDutyActive.collectAsState()
    val pinHash by guard.pinHash.collectAsState()
    val savedOffice by appState.settings.guardOfficeName.collectAsState(initial = "")
    val savedPost by appState.settings.guardPostName.collectAsState(initial = "")

    var office by remember(savedOffice) { mutableStateOf(savedOffice) }
    var post by remember(savedPost) { mutableStateOf(savedPost) }
    var newPin by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var wrongPin by remember { mutableStateOf(false) }
    var sosSent by remember { mutableStateOf(false) }
    var ringSent by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var pendingExit by remember { mutableStateOf(false) }

    BackHandler(enabled = isDutyActive) {
        pendingExit = true
        wrongPin = false
        pinInput = ""
        showPinDialog = true
    }

    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = {
                showPinDialog = false
                pendingExit = false
            },
            title = { Text(text = stringResource(R.string.guard_pin_enter)) },
            text = {
                Column {
                    if (pendingExit) {
                        Text(text = stringResource(R.string.guard_exit_blocked))
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { value ->
                            pinInput = value.filter { it.isDigit() }.take(6)
                            wrongPin = false
                        },
                        label = { Text(text = stringResource(R.string.guard_pin_hint)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (wrongPin) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.guard_pin_wrong),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (appState.endGuardDuty(pinInput)) {
                            showPinDialog = false
                            pinInput = ""
                            if (pendingExit) {
                                pendingExit = false
                                onBack()
                            }
                        } else {
                            wrongPin = true
                        }
                    },
                    enabled = pinInput.length in 4..6
                ) {
                    Text(text = stringResource(R.string.common_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showPinDialog = false
                        pendingExit = false
                    }
                ) {
                    Text(text = stringResource(R.string.common_cancel))
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TextButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.Start)
        ) {
            Text(text = stringResource(R.string.common_back))
        }
        Text(
            text = stringResource(R.string.guard_title),
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(
                if (isDutyActive) R.string.guard_duty_active else R.string.guard_duty_inactive
            ),
            style = MaterialTheme.typography.titleMedium,
            color = if (isDutyActive) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        Spacer(modifier = Modifier.height(24.dp))

        OutlinedTextField(
            value = office,
            onValueChange = { office = it },
            label = { Text(text = stringResource(R.string.guard_office_label)) },
            enabled = !isDutyActive,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedTextField(
            value = post,
            onValueChange = { post = it },
            label = { Text(text = stringResource(R.string.guard_post_label)) },
            enabled = !isDutyActive,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (pinHash == null) {
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.guard_pin_setup_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = newPin,
                onValueChange = { value ->
                    newPin = value.filter { it.isDigit() }.take(6)
                },
                label = { Text(text = stringResource(R.string.guard_pin_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = {
                    guard.setSupervisorPin(newPin)
                    newPin = ""
                },
                enabled = newPin.length in 4..6,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.guard_pin_set))
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
        if (isDutyActive) {
            Button(
                onClick = {
                    sosSent = true
                    appState.sendSos()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.guard_sos),
                    style = MaterialTheme.typography.titleLarge
                )
            }
            if (sosSent) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.guard_sos_sent),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = {
                    ringSent = true
                    appState.sendRing()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.guard_ring))
            }
            if (ringSent) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.guard_ring_sent),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = {
                    pendingExit = false
                    wrongPin = false
                    pinInput = ""
                    showPinDialog = true
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.guard_end_duty))
            }
        } else {
            Button(
                onClick = { appState.startGuardDuty(office, post) },
                enabled = pinHash != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.guard_start_duty))
            }
        }
    }
}
