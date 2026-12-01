package com.mehedi364.radiolink.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mehedi364.radiolink.R
import com.mehedi364.radiolink.data.AppState

@Composable
fun PrivateRoomScreen(appState: AppState, onBack: () -> Unit) {
    val context = LocalContext.current
    val roomCode by appState.privateRoomCode.collectAsState()
    val channel by appState.channel.collectAsState()
    var joinCode by remember { mutableStateOf("") }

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
            text = stringResource(R.string.private_room_title),
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(modifier = Modifier.height(24.dp))

        val currentCode = roomCode
        if (currentCode != null) {
            Text(
                text = stringResource(R.string.private_room_in_room),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.private_room_your_code),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = currentCode,
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.private_room_encrypted_note),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.private_room_channel_synced, channel),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary
            )
            Spacer(modifier = Modifier.height(24.dp))
            val shareText = stringResource(R.string.share_text, currentCode)
            Button(
                onClick = {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                    }
                    context.startActivity(
                        Intent.createChooser(
                            sendIntent,
                            context.getString(R.string.share_chooser_title)
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.private_room_share))
            }
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = { appState.leavePrivateRoom() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.private_room_leave))
            }
        } else {
            Button(
                onClick = { appState.createPrivateRoom() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.private_room_create))
            }
            Spacer(modifier = Modifier.height(24.dp))
            OutlinedTextField(
                value = joinCode,
                onValueChange = { value ->
                    joinCode = value.filter { it.isDigit() }.take(4)
                },
                label = { Text(text = stringResource(R.string.private_room_join_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = {
                    appState.joinPrivateRoom(joinCode)
                    joinCode = ""
                },
                enabled = joinCode.length == 4,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.private_room_join))
            }
        }
    }
}
