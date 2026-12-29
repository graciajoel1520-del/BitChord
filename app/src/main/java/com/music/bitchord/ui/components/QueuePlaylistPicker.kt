package com.music.bitchord.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.music.bitchord.R
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.ui.MainViewModel

/**
 * One picker transaction over a frozen queue selection. Submission removes the
 * sheet, not this host: only an acknowledged result calls [onComplete]. The
 * base sheet's asynchronous hide callback must never turn submission into a
 * cancellation while account writes are still in flight.
 */
@Composable
fun QueuePlaylistPicker(
    songs: List<Song>,
    viewModel: MainViewModel,
    onNotice: (String) -> Unit,
    onComplete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val selected = remember { songs.toList() }
    val localPlaylists by com.music.bitchord.data.spotify.LocalPlaylistStore.playlists.collectAsState()
    val device = remember { selected.isNotEmpty() && selected.all(::usesDevicePlaylist) }
    val compatible = remember { if (device) selected else selected.filterNot(::usesDevicePlaylist) }
    val incompatible = selected.size - compatible.size
    var submitted by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }

    val cancel: () -> Unit = {
        if (!submitted && !finished) {
            finished = true
            onDismiss()
        }
    }
    val complete: (Int, Int, Int) -> Unit = { added, alreadyThere, failed ->
        if (!finished) {
            finished = true
            val base = context.getString(R.string.queue_playlist_added, added, selected.size)
            onNotice(
                if (incompatible == 0 && alreadyThere == 0 && failed == 0) base else context.getString(
                    R.string.queue_playlist_partial, base, incompatible, alreadyThere, failed,
                ),
            )
            onComplete()
        }
    }

    LaunchedEffect(Unit) {
        if (selected.isEmpty()) cancel() else if (!device) viewModel.loadPlaylists()
    }
    // Keep the transaction composed even though the picker is no longer drawn.
    if (submitted || finished || selected.isEmpty()) return

    val choices = if (device) {
        val playlists by OfflinePlaylists.playlists.collectAsState()
        remember(playlists, localPlaylists, context) {
            playlists.map { playlist ->
                UserPlaylist(
                    playlistId = playlist.id,
                    title = playlist.title,
                    subtitle = context.resources.getQuantityString(
                        R.plurals.song_count_plural, playlist.songs.size, playlist.songs.size,
                    ),
                    thumbnailUrl = playlist.songs.firstNotNullOfOrNull { it.thumbnailUrl }
                        .takeUnless { playlist.isLiked },
                )
            } + localPlaylists.map { playlist ->
                UserPlaylist(
                    playlistId = playlist.id,
                    title = playlist.title,
                    subtitle = context.resources.getQuantityString(
                        R.plurals.song_count_plural, playlist.songs.size, playlist.songs.size,
                    ),
                    thumbnailUrl = playlist.songs.firstNotNullOfOrNull { it.thumbnailUrl },
                    browseIdOverride = playlist.browseId,
                )
            }
        }
    } else {
        val accountPlaylists = viewModel.playlists.collectAsState().value
        remember(accountPlaylists, localPlaylists, context) {
            accountPlaylists + localPlaylists.map { playlist ->
                UserPlaylist(
                    playlistId = playlist.id,
                    title = playlist.title,
                    subtitle = context.resources.getQuantityString(
                        R.plurals.song_count_plural,
                        playlist.songs.size,
                        playlist.songs.size,
                    ),
                    thumbnailUrl = playlist.songs.firstNotNullOfOrNull { it.thumbnailUrl },
                    browseIdOverride = playlist.browseId,
                )
            }
        }
    }
    val loading = if (device) false else viewModel.playlistsLoading.collectAsState().value

    PlaylistPickerSheet(
        playlists = choices,
        loading = loading,
        songs = selected,
        offline = device,
        onDismiss = cancel,
        onAdd = { picked ->
            if (!submitted && !finished) {
                submitted = true
                when {
                    compatible.isEmpty() -> complete(0, 0, 0)
                    device -> {
                        val counts = addToDevicePlaylists(picked, compatible)
                        complete(counts.first, counts.second, counts.third)
                    }
                    else -> viewModel.addSongsToPlaylists(picked, compatible, complete)
                }
            }
        },
        onCreate = { title, privacy ->
            if (!submitted && !finished) {
                submitted = true
                when {
                    compatible.isEmpty() -> complete(0, 0, 0)
                    device -> {
                        // A new playlist holds each file once; a repeated queue row is already there.
                        val created = runCatching { OfflinePlaylists.create(title, compatible) }.isSuccess
                        val distinct = compatible.distinctBy { it.localUri }.size
                        if (created) complete(distinct, compatible.size - distinct, 0)
                        else complete(0, 0, compatible.size)
                    }
                    else -> viewModel.createPlaylist(title, privacy, compatible, complete)
                }
            }
        },
    )
}

/** Match MainActivity's existing single-song dispatcher, not generic locality. */
private fun usesDevicePlaylist(song: Song): Boolean = song.localUri != null &&
    (song.videoId.startsWith("content://") || song.videoId.startsWith("file://"))

/**
 * Adds [songs] to the device playlists picked, counting songs rather than
 * playlists: one every picked playlist already held is already there, and a
 * repeated queue row counts once.
 */
private fun addToDevicePlaylists(
    picked: List<UserPlaylist>,
    songs: List<Song>,
): Triple<Int, Int, Int> {
    val distinct = songs.filter { it.localUri != null }.distinctBy { it.localUri }
    if (picked.isEmpty()) return Triple(0, 0, distinct.size)
    val offlineIds = OfflinePlaylists.playlists.value.mapTo(HashSet()) { it.id }
    var added = 0
    var alreadyThere = 0
    var failed = 0
    distinct.forEach { song ->
        var wasAdded = false
        var didFail = false
        picked.distinctBy { it.playlistId }.forEach playlistLoop@ { playlist ->
            val local = com.music.bitchord.data.spotify.LocalPlaylistStore.getPlaylist(playlist.browseId)
            if (local != null) {
                if (local.songs.any { it.videoId == song.videoId }) return@playlistLoop
                runCatching {
                    com.music.bitchord.data.spotify.LocalPlaylistStore.addSong(playlist.browseId, song)
                }.onSuccess { wasAdded = true }.onFailure { didFail = true }
            } else if (playlist.playlistId in offlineIds) {
                val current = OfflinePlaylists.playlists.value.firstOrNull { it.id == playlist.playlistId }
                if (current?.songs?.any { it.localUri == song.localUri } == true) return@playlistLoop
                runCatching { OfflinePlaylists.add(listOf(playlist.playlistId), listOf(song)) }
                    .onSuccess { result -> wasAdded = wasAdded || result.added > 0 }
                    .onFailure { didFail = true }
            } else {
                didFail = true
            }
        }
        when {
            didFail -> failed++
            wasAdded -> added++
            else -> alreadyThere++
        }
    }
    return Triple(added, alreadyThere, failed + songs.size - distinct.size)
}
