package com.music.bitchord.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.music.bitchord.R
import com.music.bitchord.download.DownloadEncoding

@Composable
fun DownloadFormatDialog(onDismiss: () -> Unit, onSelect: (DownloadEncoding) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.choose_download_format)) },
        text = {
            Column {
                Text(stringResource(R.string.download_format_hint))
                DownloadEncoding.entries.forEach { encoding ->
                    TextButton(onClick = { onSelect(encoding) }, modifier = Modifier.fillMaxWidth()) {
                        Text(when (encoding) {
                            DownloadEncoding.FLAC -> "FLAC"
                            DownloadEncoding.AAC -> "AAC (M4A / AAC)"
                            DownloadEncoding.OPUS -> "Opus (WebM / Ogg)"
                        })
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
