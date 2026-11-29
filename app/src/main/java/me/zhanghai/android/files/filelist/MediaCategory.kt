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
    @StringRes val filesTabTitleRes: Int,
    val collectionUri: Uri,
    val selection: String?,
    val selectionArgs: Array<String>?
) {
    PHOTOS(
        R.string.media_category_photos,
        R.string.media_category_photos,
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        null,
        null
    ),
    DOCUMENTS(
        R.string.media_category_documents,
        R.string.media_category_documents,
        filesCollectionUri,
        documentSelection,
        documentMimeTypes.toTypedArray()
    ),
    MUSIC(
        R.string.media_category_music,
        R.string.media_category_playlist,
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        "${MediaStore.Audio.Media.IS_MUSIC} != 0",
        null
    ),
    VIDEOS(
        R.string.media_category_videos,
        R.string.media_category_playlist,
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        null,
        null
    );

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
    FILES,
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
