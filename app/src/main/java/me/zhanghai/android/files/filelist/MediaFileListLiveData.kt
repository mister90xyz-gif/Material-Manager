/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.database.ContentObserver
import android.os.AsyncTask
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java8.nio.file.Path
import java8.nio.file.Paths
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
 * Lists the files of a [MediaCategory] from MediaStore, refreshing whenever MediaStore changes.
 */
class MediaFileListLiveData(
    private val category: MediaCategory,
    private val isGroupedByFolder: Boolean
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
            category.collectionUri, true, observer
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

    private fun loadFileList(): List<FileItem> {
        val paths = LinkedHashSet<String>()
        val projection = arrayOf(MediaStore.MediaColumns.DATA)
        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        application.contentResolver.query(
            category.collectionUri, projection, category.selection, category.selectionArgs,
            sortOrder
        )?.use { cursor ->
            val dataColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
            if (dataColumn != -1) {
                while (cursor.moveToNext()) {
                    val path = cursor.getString(dataColumn)
                    if (path != null) {
                        paths.add(path)
                    }
                }
            }
        }
        val filePaths = if (isGroupedByFolder) {
            paths.mapNotNullTo(LinkedHashSet<Path>()) { path ->
                try {
                    Paths.get(path).parent
                } catch (e: Exception) {
                    null
                }
            }
        } else {
            paths.mapNotNullTo(LinkedHashSet<Path>()) { path ->
                try {
                    Paths.get(path)
                } catch (e: Exception) {
                    null
                }
            }
        }
        return filePaths.mapNotNull { path ->
            try {
                path.loadFileItem()
            } catch (e: IOException) {
                // The file may have been removed after MediaStore returned it.
                null
            }
        }
            .sortedWith(compareBy { it.nameCollationKey })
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
