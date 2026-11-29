/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.StringRes
import me.zhanghai.android.files.R

/**
 * A media section shown in the navigation drawer, backed by MediaStore instead of a directory.
 */
enum class MediaCategory(
    @StringRes val titleRes: Int,
    @StringRes val mediaTitleRes: Int,
    val collectionUri: Uri,
    val selection: String?,
    val selectionArgs: Array<String>?,
    val supportsPlaylists: Boolean
) {
    PHOTOS(
        R.string.media_category_photos,
        R.string.media_category_photos,
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        null,
        null,
        false
    ),
    DOCUMENTS(
        R.string.media_category_documents,
        R.string.media_category_documents,
        filesCollectionUri,
        documentSelection,
        documentMimeTypes.toTypedArray(),
        false
    ),
    MUSIC(
        R.string.media_category_music,
        R.string.media_category_audios,
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        "${MediaStore.Audio.Media.IS_MUSIC} != 0",
        null,
        true
    ),
    VIDEOS(
        R.string.media_category_videos,
        R.string.media_category_videos,
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        null,
        null,
        true
    );

    val tabs: List<MediaTab>
        get() = if (supportsPlaylists) {
            listOf(MediaTab.MEDIA, MediaTab.PLAYLIST, MediaTab.FOLDERS)
        } else {
            listOf(MediaTab.MEDIA, MediaTab.FOLDERS)
        }

    @StringRes
    fun getTabTitleRes(tab: MediaTab): Int = when (tab) {
        MediaTab.MEDIA -> mediaTitleRes
        MediaTab.PLAYLIST -> R.string.media_category_playlist
        MediaTab.FOLDERS -> R.string.media_category_folders
    }

    companion object {
        fun forRelativePath(relativePath: String): MediaCategory? =
            when (relativePath) {
                Environment.DIRECTORY_PICTURES -> PHOTOS
                Environment.DIRECTORY_DOCUMENTS -> DOCUMENTS
                Environment.DIRECTORY_MUSIC -> MUSIC
                Environment.DIRECTORY_MOVIES -> VIDEOS
                else -> null
            }
    }
}

enum class MediaTab {
    MEDIA,
    PLAYLIST,
    FOLDERS
}

// MediaStore.Files is the only collection that can list documents.
@Suppress("DEPRECATION")
private val filesCollectionUri = MediaStore.Files.getContentUri("external")

private val documentMimeTypes = listOf(
    "application/pdf",
    "application/msword",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.ms-excel",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.ms-powerpoint",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/epub+zip",
    "application/rtf",
    "text/csv",
    "text/plain",
    "text/rtf"
)

private val documentSelection = MediaStore.Files.FileColumns.MIME_TYPE + " IN (" +
    documentMimeTypes.joinToString(", ") { "?" } + ")"
