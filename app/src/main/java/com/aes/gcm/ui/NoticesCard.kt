package com.aes.gcm.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.source.SourceCheck

@Composable
internal fun NoticesCard(state: SourceCheck.State, ahead: ReadingRepository.Ahead, onPutBack: () -> Unit) {
    val lines = notices(state, ahead)
    if (lines.isEmpty()) return
    Column {
        WhiteCard {
            lines.forEachIndexed { i, line ->
                Text(line, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = if (i == 0) 0.dp else 10.dp))
            }
            if (ahead.canPutBack > 0) {
                Text(
                    "The time of ${ahead.canPutBack} of them has now come. Put them back only if the phone's clock was wrong before.",
                    fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 10.dp),
                )
                TextButton(onClick = onPutBack) { Text("Put them back") }
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}
