/*
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.content.Context
import android.view.ViewGroup
import androidx.appcompat.widget.PopupMenu
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import me.zhanghai.android.files.R
import me.zhanghai.android.files.databinding.PlaylistItemListBinding
import me.zhanghai.android.files.util.getQuantityString
import me.zhanghai.android.files.util.layoutInflater

class PlaylistAdapter(
    private val listener: Listener
) : RecyclerView.Adapter<PlaylistAdapter.ViewHolder>() {
    private val playlists = mutableListOf<MediaPlaylist>()

    fun submitList(playlists: List<MediaPlaylist>) {
        this.playlists.clear()
        this.playlists.addAll(playlists)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = playlists.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = PlaylistItemListBinding.inflate(parent.context.layoutInflater, parent, false)
        val holder = ViewHolder(binding)
        holder.popupMenu = PopupMenu(holder.binding.menuButton.context, holder.binding.menuButton)
            .apply {
                inflate(R.menu.playlist_item)
                setOnMenuItemClickListener {
                    val playlist = playlists.getOrNull(holder.bindingAdapterPosition)
                        ?: return@setOnMenuItemClickListener false
                    when (it.itemId) {
                        R.id.action_play -> {
                            listener.playPlaylist(playlist)
                            true
                        }
                        R.id.action_delete -> {
                            showDeleteConfirmation(holder.binding.root.context, playlist)
                            true
                        }
                        else -> false
                    }
                }
            }
        holder.binding.menuButton.setOnClickListener { holder.popupMenu.show() }
        holder.binding.itemLayout.setOnClickListener {
            val playlist = playlists.getOrNull(holder.bindingAdapterPosition)
                ?: return@setOnClickListener
            listener.openPlaylist(playlist)
        }
        return holder
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val playlist = playlists[position]
        holder.binding.iconImage.setImageResource(
            if (playlist.category == MediaCategory.VIDEOS) {
                R.drawable.video_icon_white_24dp
            } else {
                R.drawable.audio_icon_white_24dp
            }
        )
        holder.binding.nameText.text = playlist.name
        val count = playlist.paths.size
        holder.binding.descriptionText.text = holder.binding.root.context.getQuantityString(
            R.plurals.media_playlist_item_count_format, count, count
        )
    }

    private fun showDeleteConfirmation(context: Context, playlist: MediaPlaylist) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.media_playlist_delete_confirmation_title)
            .setMessage(
                context.getString(
                    R.string.media_playlist_delete_confirmation_message, playlist.name
                )
            )
            .setPositiveButton(R.string.media_playlist_delete_confirmation_ok) { _, _ ->
                listener.deletePlaylist(playlist)
            }
            .setNegativeButton(R.string.media_playlist_delete_confirmation_cancel, null)
            .show()
    }

    class ViewHolder(val binding: PlaylistItemListBinding) : RecyclerView.ViewHolder(binding.root) {
        lateinit var popupMenu: PopupMenu
    }

    interface Listener {
        fun openPlaylist(playlist: MediaPlaylist)
        fun playPlaylist(playlist: MediaPlaylist)
        fun deletePlaylist(playlist: MediaPlaylist)
    }
}
