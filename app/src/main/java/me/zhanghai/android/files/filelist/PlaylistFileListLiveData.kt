/*
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.database.ContentObserver
import android.os.AsyncTask
import android.os.Handler
import android.os.Looper
import me.zhanghai.android.files.app.application
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.file.loadFileItem
import me.zhanghai.android.files.util.CloseableLiveData
import me.zhanghai.android.files.util.Failure
import me.zhanghai.android.files.util.Loading
import me.zhanghai.android.files.util.Stateful
import me.zhanghai.android.files.util.Success
import me.zhanghai.android.files.util.valueCompat
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/**
 * Lists the files of a [MediaPlaylist] in its saved order, refreshing when MediaStore changes.
 */
class PlaylistFileListLiveData(
    private val playlist: MediaPlaylist
) : CloseableLiveData<Stateful<List<FileItem>>>() {
    private var future: Future<Unit>? = null

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            onChanged()
        }
    }

    @Volatile
    private var isChangedWhileInactive = false

    init {
        application.contentResolver.registerContentObserver(
            playlist.category.collectionUri, true, observer
        )
        loadValue()
    }

    fun loadValue() {
        future?.cancel(true)
        value = Loading(value?.value)
        future = (AsyncTask.THREAD_POOL_EXECUTOR as ExecutorService).submit<Unit> {
            val value = try {
                Success(loadFileList())
            } catch (e: Exception) {
                Failure(valueCompat.value, e)
            }
            postValue(value)
        }
    }

    private fun loadFileList(): List<FileItem> = playlist.paths.mapNotNull { path ->
        try {
            path.loadFileItem()
        } catch (e: IOException) {
            // The file may have been removed since it was added to the playlist.
            null
        }
    }

    private fun onChanged() {
        if (hasActiveObservers()) {
            loadValue()
        } else {
            isChangedWhileInactive = true
        }
    }

    override fun onActive() {
        if (isChangedWhileInactive) {
            loadValue()
            isChangedWhileInactive = false
        }
    }

    override fun close() {
        application.contentResolver.unregisterContentObserver(observer)
        future?.cancel(true)
    }
}
