/*
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import androidx.core.content.edit
import java8.nio.file.Path
import java8.nio.file.Paths
import me.zhanghai.android.files.app.application
import me.zhanghai.android.files.app.defaultSharedPreferences
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * A user created list of media files, which can be played as a single playlist.
 */
data class MediaPlaylist(
    val id: Long,
    val name: String,
    val category: MediaCategory,
    val paths: List<Path>
)

object MediaPlaylists {
    private const val PREFERENCES_KEY = "media_playlists"

    private const val KEY_ID = "id"
    private const val KEY_NAME = "name"
    private const val KEY_CATEGORY = "category"
    private const val KEY_PATHS = "paths"

    fun load(category: MediaCategory): List<MediaPlaylist> =
        readAll().filter { it.category == category }

    fun create(name: String, category: MediaCategory, paths: List<Path>): MediaPlaylist {
        val playlist = MediaPlaylist(System.currentTimeMillis(), name, category, paths)
        writeAll(readAll() + playlist)
        return playlist
    }

    fun addFiles(playlist: MediaPlaylist, paths: List<Path>) {
        if (paths.isEmpty()) {
            return
        }
        val playlists = readAll()
        val index = playlists.indexOfFirst { it.id == playlist.id }
        if (index == -1) {
            return
        }
        val oldPlaylist = playlists[index]
        val newPaths = LinkedHashSet(oldPlaylist.paths).apply { addAll(paths) }.toList()
        val newPlaylist = oldPlaylist.copy(paths = newPaths)
        writeAll(playlists.toMutableList().apply { set(index, newPlaylist) })
    }

    fun delete(playlist: MediaPlaylist) {
        val allPlaylists = readAll()
        // Filter out the playlist to delete, keeping all others
        val playlistsToKeep = allPlaylists.filter { it.id != playlist.id }
        writeAll(playlistsToKeep)
    }

    private fun readAll(): List<MediaPlaylist> {
        val json = defaultSharedPreferences.getString(PREFERENCES_KEY, null)
        // If no saved data or JSON is empty, return empty list
        if (json == null || json.isEmpty()) {
            return emptyList()
        }
        return try {
            val array = JSONArray(json)
            val result = mutableListOf<MediaPlaylist>()
            for (index in 0 until array.length()) {
                val objectValue = array.optJSONObject(index)
                // Skip malformed entries but continue parsing remaining valid ones
                if (objectValue == null) {
                    continue
                }
                val category = MediaCategory.entries.find {
                    it.name == objectValue.optString(KEY_CATEGORY)
                } ?: run {
                    // Unknown category, keep the entry with default category
                    result.add(MediaPlaylist(
                        objectValue.optLong(KEY_ID, 0),
                        objectValue.optString(KEY_NAME, "unknown"),
                        MediaCategory.UNKNOWN,  // Will be filtered out or handled by caller
                        emptyList()
                    ))
                    continue
                }
                val pathArray = objectValue.optJSONArray(KEY_PATHS)
                val paths = if (pathArray != null) {
                    (0 until pathArray.length()).mapNotNull { pathIndex ->
                        val path = pathArray.optString(pathIndex)
                        if (path.isEmpty()) {
                            null
                        } else {
                            try {
                                Paths.get(path)
                            } catch (e: Exception) {
                                null  // Skip invalid path entries
                            }
                        }
                    }
                } else {
                    emptyList()
                }
                result.add(MediaPlaylist(
                    objectValue.optLong(KEY_ID),
                    objectValue.optString(KEY_NAME),
                    category,
                    paths
                ))
            }
            result
        } catch (e: JSONException) {
            // If we can't parse at all, return empty list to preserve current behavior
            // as a fallback (don't wipe existing playlists on error)
            emptyList()
        }
    }

    private fun writeAll(playlists: List<MediaPlaylist>) {
        val array = JSONArray()
        for (playlist in playlists) {
            val objectValue = JSONObject()
                .put(KEY_ID, playlist.id)
                .put(KEY_NAME, playlist.name)
                .put(KEY_CATEGORY, playlist.category.name)
                .put(KEY_PATHS, JSONArray(playlist.paths.map { it.toString() }))
            array.put(objectValue)
        }
        defaultSharedPreferences.edit { putString(PREFERENCES_KEY, array.toString()) }
    }
}
