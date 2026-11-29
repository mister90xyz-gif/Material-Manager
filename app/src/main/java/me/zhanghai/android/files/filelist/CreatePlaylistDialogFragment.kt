/*
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import me.zhanghai.android.files.R
import me.zhanghai.android.files.util.show

class CreatePlaylistDialogFragment : NameDialogFragment() {
    override val listener: Listener
        get() = super.listener as Listener

    @StringRes
    override val titleRes: Int = R.string.media_playlist_new

    override fun isNameValid(name: String): Boolean {
        if (!super.isNameValid(name)) {
            return false
        }
        if (name.isEmpty()) {
            binding.nameLayout.error = getString(R.string.media_playlist_name_error_empty)
            return false
        }
        return true
    }

    override fun onOk(name: String) {
        listener.createPlaylist(name)
    }

    companion object {
        fun show(fragment: Fragment) {
            CreatePlaylistDialogFragment().show(fragment)
        }
    }

    interface Listener : NameDialogFragment.Listener {
        fun createPlaylist(name: String)
    }
}
