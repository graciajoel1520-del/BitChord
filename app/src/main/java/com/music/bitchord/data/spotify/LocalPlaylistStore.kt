package com.music.bitchord.data.spotify

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class LocalPlaylist(
    val id: String,
    val title: String,
    val songs: List<Song>,
) {
    val browseId: String get() = "local:playlist:$id"
}

object LocalPlaylistStore {
    private const val PREF_NAME = "bitchord_local_playlists"
    private const val KEY_PLAYLISTS = "playlists_json"

    private lateinit var prefs: SharedPreferences
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _playlists = MutableStateFlow<List<LocalPlaylist>>(emptyList())
    val playlists = _playlists.asStateFlow()

    fun init(context: Context) {
        if (this::prefs.isInitialized) return
        prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        load()
        val loaded = _playlists.value
        io.launch {
            playlists.filter { it !== loaded }.conflate().collect(::persist)
        }
    }

    private fun load() {
        if (!this::prefs.isInitialized) return
        val raw = prefs.getString(KEY_PLAYLISTS, null) ?: return
        runCatching {
            val list = mutableListOf<LocalPlaylist>()
            val jsonArray = JSONArray(raw)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val id = obj.getString("id")
                val title = obj.getString("title")
                val songsArray = obj.getJSONArray("songs")
                val songs = mutableListOf<Song>()
                for (j in 0 until songsArray.length()) {
                    val sObj = songsArray.getJSONObject(j)
                    val song = Song(
                        videoId = sObj.optString("videoId", ""),
                        title = sObj.optString("title", ""),
                        artist = sObj.optString("artist", ""),
                        thumbnailUrl = sObj.optString("thumbnailUrl", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        durationText = sObj.optString("durationText", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        artistId = sObj.optString("artistId", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        albumId = sObj.optString("albumId", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        albumName = sObj.optString("albumName", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        isVideo = sObj.optBoolean("isVideo", false),
                        isVideoOrigin = sObj.optBoolean("isVideoOrigin", sObj.optBoolean("isVideo", false)),
                        isPodcast = sObj.optBoolean("isPodcast", false),
                        sourceQuality = sObj.optString("sourceQuality", null)
                            .takeIf { !it.isNullOrBlank() && it != "null" },
                        sourceHiRes = sObj.optBoolean("sourceHiRes", false),
                        isExplicit = if (sObj.isNull("isExplicit")) null else sObj.optBoolean("isExplicit"),
                        downloadFormat = sObj.optString("downloadFormat", null)
                            .takeIf { !it.isNullOrBlank() && it != "null" },
                        // Older saved lists could contain a local file's URI
                        // as its videoId without persisting localUri separately.
                        localUri = sObj.optString("localUri", null)
                            .takeIf { !it.isNullOrBlank() && it != "null" }
                            ?: sObj.optString("videoId", "").takeIf {
                                it.startsWith("content://") || it.startsWith("file://")
                            },
                        localPath = sObj.optString("localPath", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        localDateAddedSeconds = sObj.optLong("localDateAddedSeconds", 0L).takeIf { it > 0L },
                    )
                    songs.add(song)
                }
                list.add(LocalPlaylist(id, title, songs))
            }
            _playlists.value = list
        }
    }

    fun savePlaylist(title: String, songs: List<Song>): LocalPlaylist {
        val id = "sp_local_" + System.currentTimeMillis()
        val playlist = LocalPlaylist(id = id, title = title, songs = songs)
        val updated = listOf(playlist) + _playlists.value.filterNot { it.id == id }
        _playlists.value = updated
        return playlist
    }

    /** Saves or refreshes one playlist copied from the signed-in Spotify library. */
    fun saveSpotifyPlaylist(spotifyId: String, title: String, songs: List<Song>): LocalPlaylist {
        val id = "sp_local_$spotifyId"
        val playlist = LocalPlaylist(id = id, title = title, songs = songs)
        val updated = listOf(playlist) + _playlists.value.filterNot { it.id == id }
        _playlists.value = updated
        return playlist
    }

    fun deletePlaylist(id: String) {
        val updated = _playlists.value.filterNot { it.id == id || it.browseId == id || it.id == id.removePrefix("local:playlist:") }
        _playlists.value = updated
    }

    fun renamePlaylist(id: String, newTitle: String) {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        val updated = _playlists.value.map {
            if (it.id == cleanId || it.id == id || it.browseId == id) {
                it.copy(title = newTitle)
            } else it
        }
        _playlists.value = updated
    }

    /**
     * Takes one row of [song] out of the playlist at [browseId]. The first
     * copy, when the playlist holds it twice: rows here carry no per-row id
     * to say which copy was picked, and they play the same either way.
     */
    fun removeSong(browseId: String, song: Song) {
        val updated = _playlists.value.map { playlist ->
            if (playlist.browseId != browseId) return@map playlist
            val index = playlist.songs.indexOfFirst { it.videoId == song.videoId }
            if (index < 0) playlist else playlist.copy(songs = playlist.songs.filterIndexed { i, _ -> i != index })
        }
        _playlists.value = updated
    }

    /** Replaces a local playlist's ordering with the order shown by its editor. */
    fun replaceSongs(browseId: String, songs: List<Song>) {
        val target = getPlaylist(browseId)?.id ?: return
        val updated = _playlists.value.map { playlist ->
            if (playlist.id == target) playlist.copy(songs = songs) else playlist
        }
        _playlists.value = updated
    }

    /** Puts [song] at the end of the playlist at [browseId], unless it is there already. */
    fun addSong(browseId: String, song: Song) {
        val target = getPlaylist(browseId)?.id ?: return
        val updated = _playlists.value.map { playlist ->
            if (playlist.id != target || playlist.songs.any { it.videoId == song.videoId }) {
                playlist
            } else {
                playlist.copy(songs = playlist.songs + song)
            }
        }
        _playlists.value = updated
    }

    /** Replaces every saved playlist, as one restore from an exported backup. */
    fun replaceAll(playlists: List<LocalPlaylist>) {
        _playlists.value = playlists.distinctBy { it.id }
    }

    fun getPlaylist(id: String): LocalPlaylist? {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        return _playlists.value.firstOrNull { it.id == cleanId || it.id == id || it.browseId == id }
    }

    private fun persist(list: List<LocalPlaylist>) {
        if (!this::prefs.isInitialized) return
        runCatching {
            val jsonArray = JSONArray()
            for (playlist in list) {
                val pObj = JSONObject()
                pObj.put("id", playlist.id)
                pObj.put("title", playlist.title)
                val songsArray = JSONArray()
                for (song in playlist.songs) {
                    val sObj = JSONObject()
                    sObj.put("videoId", song.videoId)
                    sObj.put("title", song.title)
                    sObj.put("artist", song.artist)
                    sObj.put("thumbnailUrl", song.thumbnailUrl)
                    sObj.put("durationText", song.durationText)
                    sObj.put("artistId", song.artistId)
                    sObj.put("albumId", song.albumId)
                    sObj.put("albumName", song.albumName)
                    sObj.put("isVideo", song.isVideo)
                    sObj.put("isVideoOrigin", song.isVideoOrigin)
                    sObj.put("isPodcast", song.isPodcast)
                    sObj.putOpt("sourceQuality", song.sourceQuality)
                    sObj.put("sourceHiRes", song.sourceHiRes)
                    song.isExplicit?.let { sObj.put("isExplicit", it) }
                    sObj.putOpt("downloadFormat", song.downloadFormat)
                    sObj.put("localUri", song.localUri)
                    sObj.put("localPath", song.localPath)
                    sObj.put("localDateAddedSeconds", song.localDateAddedSeconds)
                    songsArray.put(sObj)
                }
                pObj.put("songs", songsArray)
                jsonArray.put(pObj)
            }
            prefs.edit().putString(KEY_PLAYLISTS, jsonArray.toString()).apply()
        }
    }
}
