/*  
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>  
 * All Rights Reserved.  
 */  

package me.zhanghai.android.files.viewer.media  

import android.content.Context  
import android.util.AttributeSet  
import android.view.LayoutInflater  
import android.view.View  
import android.widget.FrameLayout  
import android.widget.ImageView  
import android.widget.TextView  
import androidx.core.content.ContextCompat  
import me.zhanghai.android.files.R  
import me.zhanghai.android.files.util.showToast  

/**  
 * A collapsible bottom mini player bar that shows playback controls and track info.  
 * Can be expanded to the full player or collapsed to a minimal bar.  
 */  
class MiniPlayerBar : FrameLayout(context) {  

    private var onExpandClicked: () -> Unit = {}  
    private var onPlayPauseClicked: () -> Unit = {}  
    private var onPreviousClicked: () -> Unit = {}  
    private var onNextClicked: () -> Unit = {}  
    private var onCloseClicked: () -> Unit = {}  

    private var isExpanded = true  

    private lateinit var rootView: View  
    private lateinit var artworkView: ImageView  
    private lateinit var titleText: TextView  
    private lateinit var subtitleText: TextView  
    private lateinit var playPauseButton: ImageView  
    private lateinit var previousButton: ImageView  
    private lateinit var nextButton: ImageView  
    private lateinit var closeButton: ImageView  

    init {  
        setupView()  
    }  

    private fun setupView() {  
        val inflater = ContextThemeWrapper(context, R.style.Widget_MaterialComponents_Button)  
        rootView = LayoutInflater.from(inflater).inflate(R.layout.mini_player_bar, this, true)  

        artworkView = rootView.findViewById(R.id.artwork_view)  
        titleText = rootView.findViewById(R.id.title_text)  
        subtitleText = rootView.findViewById(R.id.subtitle_text)  
        playPauseButton = rootView.findViewById(R.id.play_pause_button)  
        previousButton = rootView.findViewById(R.id.previous_button)  
        nextButton = rootView.findViewById(R.id.next_button)  
        closeButton = rootView.findViewById(R.id.close_button)  

        // Set click listeners  
        playPauseButton.setOnClickListener { onPlayPauseClicked() }  
        previousButton.setOnClickListener { onPreviousClicked() }  
        nextButton.setOnClickListener { onNextClicked() }  
        closeButton.setOnClickListener { onCloseClicked() }  
    }  

    /**  
     * Sets the track artwork with fallback to spinning disc when unavailable.  
     */  
    fun setArtwork(artworkPath: String?, isVideo: Boolean) {  
        if (artworkPath != null && !artworkPath.isEmpty()) {  
            // Load actual artwork  
            // TODO: Implement artwork loading (e.g., with Coil)  
            artworkView.setImageResource(R.drawable.artwork_placeholder)  
            artworkView.setTag(artworkPath)  
        } else {  
            // Show spinning-disc fallback  
            artworkView.setImageResource(R.drawable.spinning_disc_fallback)  
        }  
    }  

    /**  
     * Sets the track title and subtitle/artist.  
     */  
    fun setTrackInfo(title: String?, subtitle: String?) {  
        titleText.text = title ?: getString(R.string.empty)  
        subtitleText.text = subtitle ?: ""  
    }  

    /**  
     * Sets the play/pause button state.  
     */  
    fun setPlayPause(isPlaying: Boolean) {  
        val drawableRes = if (isPlaying) {  
            R.drawable.pause_icon_white_24dp  
        } else {  
            R.drawable.play_icon_white_24dp  
        }  
        playPauseButton.setImageResource(drawableRes)  
        playPauseButton.contentDescription =  
            if (isPlaying) {  
                context.getString(R.string.media_player_pause)  
            } else {  
                context.getString(R.string.media_player_play)  
            }  
    }  

    /**  
     * Sets the previous button state.  
     */  
    fun setPreviousEnabled(enabled: Boolean) {  
        previousButton.isEnabled = enabled  
        previousButton.alpha = if (enabled) 1f else 0.6f  
    }  

    /**  
     * Sets the next button state.  
     */  
    fun setNextEnabled(enabled: Boolean) {  
        nextButton.isEnabled = enabled  
        nextButton.alpha = if (enabled) 1f else 0.6f  
    }  

    /**  
     * Toggles between expanded and collapsed mode.  
     */  
    fun toggleExpand() {  
        isExpanded = !isExpanded  
        if (isExpanded) {  
            // Expand to full player  
            rootView.layoutParams = LayoutParams(  
                LayoutParams.MATCH_PARENT,  
                LayoutParams.MATCH_PARENT  
            )  
            // Show full player UI...  
        } else {  
            // Collapse to mini player  
            rootView.layoutParams = LayoutParams(  
                LayoutParams.MATCH_PARENT,  
                dpToPx(56)  // Fixed height for mini player  
            )  
        }  
        requestLayout()  
    }  

    /**  
     * Updates the mini player to stay synchronized with playback state.  
     */  
    fun updateState(  
        isPlaying: Boolean,  
        title: String?,  
        subtitle: String?,  
        artworkPath: String?,  
        isVideo: Boolean,  
        hasPrevious: Boolean,  
        hasNext: Boolean  
    ) {  
        setPlayPause(isPlaying)  
        setTrackInfo(title, subtitle)  
        setArtwork(artworkPath, isVideo)  
        setPreviousEnabled(hasPrevious)  
        setNextEnabled(hasNext)  
    }  

    /**   * Sets the on expand/collapse clicked listener. */  
    fun setOnExpandClicked(listener: () -> Unit) {  
        onExpandClicked = listener  
    }  

    /**   * Sets the on play/pause clicked listener. */  
    fun setOnPlayPauseClicked(listener: () -> Unit) {  
        onPlayPauseClicked = listener  
    }  

    /**   * Sets the on previous clicked listener. */  
    fun setOnPreviousClicked(listener: () -> Unit) {  
        onPreviousClicked = listener  
    }  

    /**   * Sets the on next clicked listener. */  
    fun setOnNextClicked(listener: () -> Unit) {  
        onNextClicked = listener  
    }  

    /**   * Sets the on close clicked listener. */  
    fun setOnCloseClicked(listener: () -> Unit) {  
        onCloseClicked = listener  
    }  

    private fun dpToPx(dp: Float): Int {  
        return (dp * context.resources.displayMetrics.density).toInt()  
    }  
}  