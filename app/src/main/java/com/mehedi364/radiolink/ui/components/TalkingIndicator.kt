package com.mehedi364.radiolink.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mehedi364.radiolink.R
import com.mehedi364.radiolink.data.TalkState

@Composable
fun TalkingIndicator(
    talkState: TalkState,
    modifier: Modifier = Modifier
) {
    val text = when (talkState) {
        TalkState.Idle -> stringResource(R.string.talking_idle)
        TalkState.Talking -> stringResource(R.string.talking_you)
        is TalkState.Listening -> stringResource(
            R.string.talking_listening_to,
            talkState.speakerName
        )
    }
    val color = when (talkState) {
        TalkState.Idle -> MaterialTheme.colorScheme.onSurfaceVariant
        TalkState.Talking -> MaterialTheme.colorScheme.error
        is TalkState.Listening -> MaterialTheme.colorScheme.tertiary
    }
    Text(
        text = text,
        color = color,
        style = MaterialTheme.typography.titleMedium,
        modifier = modifier
    )
}
