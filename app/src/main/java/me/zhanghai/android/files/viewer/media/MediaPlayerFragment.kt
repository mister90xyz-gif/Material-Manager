/*
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.media

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.SurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Environment
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.LayoutInflater
import android.view.PixelCopy
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.io.FileOutputStream
import java8.nio.file.Path
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import kotlinx.parcelize.WriteWith
import me.zhanghai.android.files.R
import me.zhanghai.android.files.databinding.MediaPlayerFragmentBinding
import me.zhanghai.android.files.file.asFileSize
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.filelist.CreatePlaylistDialogFragment
import me.zhanghai.android.files.filelist.FileListActivity
import me.zhanghai.android.files.filelist.MediaCategory
import me.zhanghai.android.files.filelist.MediaPlaylists
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.ParcelableListParceler
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.showToast

class MediaPlayerFragment : Fragment(), MediaPlayerActionsSheet.Listener,
    CreatePlaylistDialogFragment.Listener, ControlsSettingsSheet.Listener {
    private val args by args<Args>()

    private var _binding: MediaPlayerFragmentBinding? = null
    private val binding get() = _binding!!

    private var service: MediaPlayerService? = null
    private var isBound = false
    private var state: MediaPlayerService.State? = null

    private var metadata: MediaFileMetadata? = null
    private var miniPlayerBar: View? = null
    private var metadataPath: Path? = null
    private var artworkPath: Path? = null
    private var recordedPath: Path? = null

    private var titlePosition = -1
    private var hasSeenPlaylist = false

    private var abRepeatStart = -1L
    private var abRepeatEnd = -1L

    private var pendingPlaylistPath: Path? = null
    private var pendingPlaylistCategory: MediaCategory? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private var hideControlsRunnable: Runnable? = null
    private var gestureHudRunnable: Runnable? = null
    private var seekHintRunnable: Runnable? = null
    private var transitionTitleRunnable: Runnable? = null

    private var isScreenLocked = false
    private var isFastPlaying = false

    private var isVolumeGestureSide = true
    private var gestureDragStartVolume = 100
    private var gestureStartBrightness = -1f
    private var pendingBrightness = -1f
    private var accumulatedVerticalDelta = 0f
    private var seekDragStartTime = 0L
    private var seekDragTargetTime = 0L
    private var isGestureSeeking = false

    private var resumeCheckedPath: Path? = null

    private val sleepTimerHandler = Handler(Looper.getMainLooper())
    private var sleepTimerMinutes = 0
    private var sleepTimerAtEnd = false
    private var sleepTimerRunnable: Runnable? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            // The connection can arrive after the view is gone (e.g. when the screen is closed
            // while the service is still starting), and the binding is only valid with a view.
            val binding = _binding ?: return
            val service = (binder as? MediaPlayerService.LocalBinder)?.service ?: return
            this@MediaPlayerFragment.service = service
            service.setListener(::onStateChanged)
            // Attach our video layout to the player owned by the service, so that video can render
            // here while audio keeps playing in the background.
            service.attachViews(binding.videoLayout)
            service.setUiActive(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
            service.setVolumePercent(MediaPlayerPreferences.volumePercent)
            // Audio is started through startForegroundService() so that it keeps running after
            // this binding goes away; video is only rendered here and only started while this UI
            // is alive.
            if (args.isVideo.getOrElse(args.position) { false } &&
                (service.playlist != args.paths || service.state.position != args.position)) {
                service.play(args.paths, args.isVideo.toList(), args.position)
            }
            onStateChanged(service.state)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            state = null
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View =
        MediaPlayerFragmentBinding.inflate(inflater, container, false)
            .also { _binding = it }
            .root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.gestureView.listener = object : MediaPlayerGestureView.Listener {
            override fun onTap() {
                if (state?.isVideo == true) {
                    toggleControls()
                }
            }

            override fun onDoubleTapCenter() {
                if (state?.isVideo != true) {
                    return
                }
                service?.togglePlayPause()
            }

            override fun onDoubleTapSeek(forward: Boolean) {
                if (state?.isVideo != true || !MediaPlayerPreferences.isDoubleTapSeekEnabled) {
                    return
                }
                val delta = MediaPlayerPreferences.doubleTapSeekMs.toLong()
                seekBy(if (forward) delta else -delta)
                showSeekHint(forward)
            }

            override fun onFastPlayStart() {
                if (state?.isVideo != true || state?.isPlaying != true) {
                    return
                }
                if (!MediaPlayerPreferences.isFastPlayEnabled) {
                    return
                }
                isFastPlaying = true
                service?.setFastPlay(true, MediaPlayerPreferences.fastPlaySpeed)
                showGestureHud(
                    R.drawable.speed_icon_white_24dp,
                    100,
                    100,
                    getString(
                        R.string.media_player_speed_value,
                        String.format(
                            Locale.getDefault(), "%.1f", MediaPlayerPreferences.fastPlaySpeed
                        )
                    )
                )
            }

            override fun onFastPlayEnd() {
                if (!isFastPlaying) {
                    return
                }
                isFastPlaying = false
                service?.setFastPlay(false, 1f)
                hideGestureHudSoon()
            }

            override fun onVerticalDragStart(isVolumeSide: Boolean) {
                isVolumeGestureSide = isVolumeSide
                gestureDragStartVolume = service?.currentVolumePercent
                    ?: MediaPlayerPreferences.volumePercent
                gestureStartBrightness = currentWindowBrightness()
                pendingBrightness = gestureStartBrightness
                accumulatedVerticalDelta = 0f
            }

            override fun onVerticalDrag(deltaFraction: Float) {
                accumulatedVerticalDelta += deltaFraction
                if (isVolumeGestureSide) {
                    if (!MediaPlayerPreferences.isVolumeGestureEnabled) {
                        return
                    }
                    val maxVolume = if (MediaPlayerPreferences.isAudioBoostEnabled) {
                        MediaPlayerPreferences.MAX_VOLUME_PERCENT
                    } else {
                        100
                    }
                    val volume = (gestureDragStartVolume + accumulatedVerticalDelta * 100f)
                        .roundToInt()
                        .coerceIn(0, maxVolume)
                    service?.setVolumePercent(volume)
                    showGestureHud(
                        R.drawable.volume_up_icon_white_24dp,
                        volume,
                        maxVolume,
                        getString(R.string.media_player_volume_hud, volume)
                    )
                } else {
                    if (!MediaPlayerPreferences.isBrightnessGestureEnabled) {
                        return
                    }
                    val brightness = (gestureStartBrightness + accumulatedVerticalDelta)
                        .coerceIn(0.01f, 1f)
                    setWindowBrightness(brightness)
                    pendingBrightness = brightness
                    showGestureHud(
                        R.drawable.brightness_icon_white_24dp,
                        (brightness * 100f).roundToInt(),
                        100,
                        getString(
                            R.string.media_player_brightness_hud,
                            (brightness * 100f).roundToInt()
                        )
                    )
                }
            }

            override fun onVerticalDragEnd() {
                if (isVolumeGestureSide) {
                    service?.persistVolume()
                } else if (MediaPlayerPreferences.isSaveBrightnessEnabled &&
                    pendingBrightness >= 0f) {
                    MediaPlayerPreferences.savedBrightness = pendingBrightness
                }
                hideGestureHudSoon()
            }

            override fun onSeekDragStart() {
                if (state?.isVideo != true || !MediaPlayerPreferences.isSeekGestureEnabled) {
                    return
                }
                seekDragStartTime = state?.time ?: 0L
                seekDragTargetTime = seekDragStartTime
                isGestureSeeking = true
            }

            override fun onSeekDrag(fraction: Float) {
                if (state?.isVideo != true || !MediaPlayerPreferences.isSeekGestureEnabled) {
                    return
                }
                val length = state?.length ?: 0L
                if (length <= 0L) {
                    return
                }
                seekDragTargetTime = (seekDragStartTime + (fraction * length).roundToLong())
                    .coerceIn(0L, length)
                showSeekPreview()
            }

            override fun onSeekDragEnd() {
                isGestureSeeking = false
                if (state?.isVideo != true || !MediaPlayerPreferences.isSeekGestureEnabled) {
                    return
                }
                if (_binding?.seekPreviewText?.isVisible != true) {
                    return
                }
                service?.seekTo(seekDragTargetTime)
                hideSeekPreview()
            }

            override fun onZoom(scale: Float) {
                if (!MediaPlayerPreferences.isZoomGestureEnabled) {
                    return
                }
                binding.videoLayout.scaleX = scale
                binding.videoLayout.scaleY = scale
            }

            override fun onZoomEnd() {}
        }
        binding.collapseButton.setOnClickListener { miniPlayerBar?.toggleExpand() }
        binding.collapseButton.contentDescription = getString(R.string.media_player_collapse)
        binding.moreButton.setOnClickListener { showMoreMenu(it) }
        binding.playPauseButton.setOnClickListener { service?.togglePlayPause() }
        binding.previousButton.setOnClickListener { service?.playPrevious() }
        binding.nextButton.setOnClickListener { service?.playNext() }
        binding.favoriteButton.setOnClickListener {
            val path = service?.currentPath ?: return@setOnClickListener
            val favorite = !MediaFavorites.isFavorite(path)
            MediaFavorites.setFavorite(path, favorite)
            updateFavorite(path)
        }
        binding.repeatButton.setOnClickListener {
            val service = service ?: return@setOnClickListener
            val next = when (state?.repeatMode ?: RepeatMode.OFF) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            service.setRepeatMode(next)
            requireContext().showToast(
                when (next) {
                    RepeatMode.OFF -> R.string.media_player_repeat_off
                    RepeatMode.ALL -> R.string.media_player_repeat_all
                    RepeatMode.ONE -> R.string.media_player_repeat_one
                }
            )
        }
        binding.shuffleButton.setOnClickListener {
            val service = service ?: return@setOnClickListener
            val enabled = !(state?.isShuffleEnabled ?: false)
            service.setShuffleEnabled(enabled)
            requireContext().showToast(
                if (enabled) R.string.media_player_shuffle_on else R.string.media_player_shuffle_off
            )
        }
        binding.equalizerButton.setOnClickListener {
            val preset = service?.currentEqualizerPreset
            showMediaPlayerEqualizerDialog(preset) { selected ->
                service?.setEqualizerPreset(selected)
            }
        }
        binding.queueButton.setOnClickListener { showActionsSheet() }
        binding.controlsSettingsButton.setOnClickListener { ControlsSettingsSheet.show(this) }
        binding.seekBackwardButton.setOnClickListener {
            seekBy(-MediaPlayerPreferences.doubleTapSeekMs.toLong())
            showSeekHint(false)
        }
        binding.seekBackwardButton.setOnLongClickListener {
            seekBy(-MediaPlayerPreferences.longTapSeekMs.toLong())
            showSeekHint(false)
            true
        }
        binding.seekForwardButton.setOnClickListener {
            seekBy(MediaPlayerPreferences.doubleTapSeekMs.toLong())
            showSeekHint(true)
        }
        binding.seekForwardButton.setOnLongClickListener {
            seekBy(MediaPlayerPreferences.longTapSeekMs.toLong())
            showSeekHint(true)
            true
        }
        binding.seekBar.onSeekProgressListener = { position ->
            binding.currentTime.text = formatMediaPlayerTime(position)
        }
        binding.seekBar.onSeekListener = { position ->
            service?.seekTo(position)
        }
        binding.unlockButton.setOnClickListener { setScreenLocked(false) }
        binding.screenLockOverlay.setOnClickListener {}
        // Keep the top bar and the controls above the system bars. Use relative padding so that the
        // start/end padding from the layout is preserved in RTL.
        val topBarPaddingTop = binding.topBar.paddingTop
        val bottomPanelPaddingBottom = binding.bottomPanel.paddingBottom
        val overlayPaddingBottom = binding.screenLockOverlay.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.topBar.updatePadding(top = topBarPaddingTop + systemBars.top)
            binding.bottomPanel.updatePadding(
                bottom = bottomPanelPaddingBottom + systemBars.bottom
            )
            binding.screenLockOverlay.updatePadding(
                bottom = overlayPaddingBottom + systemBars.bottom
            )
            insets
        }
        binding.playPauseButton.setImageResource(R.drawable.play_icon_white_24dp)
        binding.playPauseButton.setContentDescription(getString(R.string.media_player_play))
        binding.previousButton.isEnabled = false
        binding.nextButton.isEnabled = false
        binding.currentTime.text = formatMediaPlayerTime(0L)
        binding.totalTime.text = formatMediaPlayerTime(0L)
        binding.controls.isVisible = !args.isVideo.getOrElse(args.position) { false }
        binding.artworkView.isVisible = false
        binding.ambientView.isVisible = false
        updateSeekButtonDescriptions()
        applyStartupPreferences()
        args.paths.getOrNull(args.position)?.let {
            requireActivity().title = it.fileName.toString()
            titlePosition = args.position
            updateQueuePosition()
        }

        // Initialize the mini player bar at the bottom
        miniPlayerBar = MiniPlayerBar(context).apply {
            setOnExpandClicked { /* handled in collapse button listener */ }
            setOnPlayPauseClicked { service?.togglePlayPause() }
            setOnPreviousClicked { service?.playPrevious() }
            setOnNextClicked { service?.playNext() }
        }
        binding.bottomPanel.addView(miniPlayerBar)

        // Start audio as a foreground service, so that closing this screen doesn't stop it.
        if (!args.isVideo.getOrElse(args.position) { false }) {
            ensureNotificationPermission()
            MediaPlayerService.start(
                requireContext(), args.paths, args.isVideo.toList(), args.position
            )
        }
        isBound = requireContext().bindService(
            Intent(requireContext(), MediaPlayerService::class.java),
            serviceConnection,
            Context.BIND_AUTO_CREATE
        )
    }

    override fun onResume() {
        super.onResume()

        service?.setUiActive(true)
    }

    override fun onPause() {
        // Audio keeps playing while we are in the background, but video pauses as before, except
        // while it is shown in picture-in-picture mode.
        val isInPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            requireActivity().isInPictureInPictureMode
        service?.setUiActive(isInPip)
        if (isFastPlaying) {
            isFastPlaying = false
            service?.setFastPlay(false, 1f)
        }
        val isVideo = state?.isVideo ?: args.isVideo.getOrElse(args.position) { false }
        if (isVideo && !isInPip) {
            service?.pause()
        }

        super.onPause()
    }

    override fun onDestroyView() {
        uiHandler.removeCallbacksAndMessages(null)
        _binding?.gestureView?.listener = null
        hideControlsRunnable = null
        gestureHudRunnable = null
        seekHintRunnable = null
        transitionTitleRunnable = null
        if (!MediaPlayerPreferences.isSaveBrightnessEnabled) {
            resetWindowBrightness()
        }
        service?.setListener(null)
        service?.detachViews()
        service = null
        state = null
        if (isBound) {
            context?.unbindService(serviceConnection)
            isBound = false
        }
        stopSleepTimer()
        sleepTimerHandler.removeCallbacksAndMessages(null)
        _binding = null

        super.onDestroyView()
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return
        }
        if (ContextCompat.checkSelfPermission(
                requireContext(), Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }

    private fun onStateChanged(state: MediaPlayerService.State) {
        this.state = state

        val service = this.service
        if (service == null || service.playlist.isEmpty()) {
            // Playback was stopped, e.g. from the notification, so there is nothing left to show
            // here. Only do this if we ever had a playlist, as the service is bound before its
            // start intent has been handled when opening this screen.
            if (hasSeenPlaylist) {
                activity?.finish()
            }
            return
        }
        hasSeenPlaylist = true
        val playlist = service.playlist.ifEmpty { args.paths }
        val path = playlist.getOrNull(state.position) ?: return

        binding.playPauseButton.setImageResource(
            if (state.isPlaying) R.drawable.pause_icon_white_24dp else R.drawable.play_icon_white_24dp
        )
        binding.playPauseButton.setContentDescription(
            getString(if (state.isPlaying) R.string.media_player_pause else R.string.media_player_play)
        )
        binding.previousButton.isEnabled = state.position > 0
        binding.nextButton.isEnabled = state.position < playlist.lastIndex
        binding.queuePositionText.text = getString(
            R.string.media_player_queue_position, state.position + 1, playlist.size
        )
        // onStateChanged() also runs for every position update, so only touch the window title
        // and the per-track metadata when the track actually changed.
        if (state.position != titlePosition) {
            titlePosition = state.position
            requireActivity().title = path.fileName.toString()
            if (state.isVideo && MediaPlayerPreferences.isTransitionTitleVisible) {
                showTransitionTitle(path.fileName?.toString().orEmpty())
            }
        }
        if (metadataPath != path) {
            loadTrackInfo(path)
        }

        if (state.length > 0L) {
            binding.seekBar.setDuration(state.length)
            binding.totalTime.text = formatMediaPlayerTime(state.length)
        } else {
            binding.seekBar.setDuration(0L)
            binding.totalTime.text = formatMediaPlayerTime(0L)
        }
        if (!binding.seekBar.isTracking && !isGestureSeeking) {
            val time = state.time.coerceAtLeast(0L)
            binding.seekBar.setPosition(time)
            binding.currentTime.text = formatMediaPlayerTime(time)
        }
        binding.seekBar.setPlaying(state.isPlaying)
        // Only keep the screen on while a video is playing; audio is meant to continue with the
        // screen off.
        binding.root.keepScreenOn = state.isPlaying && state.isVideo

        val isVideo = state.isVideo
        binding.artworkView.isVisible = !isVideo
        binding.ambientView.isVisible = !isVideo
        binding.artworkView.setSpinning(state.isPlaying && !isVideo)
        binding.ambientView.setActive(state.isPlaying && !isVideo)
        if (!isVideo && !binding.controls.isVisible) {
            binding.controls.isVisible = true
        }
        val showSeekButtons = isVideo && MediaPlayerPreferences.isSeekButtonsVisible
        binding.seekBackwardButton.isVisible = showSeekButtons
        binding.seekForwardButton.isVisible = showSeekButtons
        updateControlsAutoHide()

        binding.repeatButton.setImageResource(
            when (state.repeatMode) {
                RepeatMode.OFF -> R.drawable.repeat_icon_white_24dp
                RepeatMode.ALL -> R.drawable.repeat_icon_white_24dp
                RepeatMode.ONE -> R.drawable.repeat_one_icon_white_24dp
            }
        )
        binding.repeatButton.alpha = if (state.repeatMode == RepeatMode.OFF) 0.6f else 1f
        binding.shuffleButton.alpha = if (state.isShuffleEnabled) 1f else 0.6f
        binding.equalizerButton.alpha = if (service.currentEqualizerPreset != null) 1f else 0.6f

        updateMediaInfo(path)

        // Update the mini player bar with current playback state
        miniPlayerBar?.let { miniBar ->
            val isVideo = state.isVideo
            val hasPrevious = state.position > 0
            val hasNext = state.position < (service?.playlist?.lastIndex ?: args.paths.lastIndex)
            miniBar.updateState(
                isPlaying = state.isPlaying,
                title = path.fileName?.toString(),
                subtitle = metadata?.subtitle,
                artworkPath = artworkPath?.toString(),
                isVideo = isVideo,
                hasPrevious = hasPrevious,
                hasNext = hasNext
            )
        }

        if (state.isVideo && state.length > 0L) {
            maybeResumePlayback(path)
        }

        if (state.isPlaying && recordedPath != path) {
            recordedPath = path
            MediaPlayStatisticsStore.recordPlay(path)
        }
        if (sleepTimerAtEnd && state.hasEnded) {
            sleepTimerAtEnd = false
            requireContext().showToast(R.string.media_player_sleep_timer_finished)
        }
    }

    private fun loadTrackInfo(path: Path) {
        metadataPath = path
        metadata = null
        binding.titleText.text = path.fileName?.toString()
        binding.artistText.isVisible = false
        binding.subtitleText.text = ""
        updateFavorite(path)
        updateMediaInfo(path)
        binding.artworkView.setArtwork(null)
        binding.videoLayout.scaleX = 1f
        binding.videoLayout.scaleY = 1f
        binding.gestureView.resetZoom()
        val isVideo = state?.isVideo == true
        viewLifecycleOwner.lifecycleScope.launch {
            val metadata = withContext(Dispatchers.IO) {
                MediaFileMetadataLoader.load(path, isVideo)
            }
            if (metadataPath != path) {
                return@launch
            }
            this@MediaPlayerFragment.metadata = metadata
            updateTrackHeader(path)
            updateMediaInfo(path)
        }
        if (artworkPath != path) {
            artworkPath = path
            viewLifecycleOwner.lifecycleScope.launch {
                val artwork = withContext(Dispatchers.IO) {
                    MediaArtwork.load(path, isVideo)
                }
                if (artworkPath != path) {
                    return@launch
                }
                _binding?.artworkView?.setArtwork(artwork)
            }
        }
    }

    private fun updateTrackHeader(path: Path) {
        val metadata = metadata
        binding.titleText.text = metadata?.displayTitle ?: path.fileName?.toString()
        val subtitle = metadata?.subtitle
        binding.artistText.isVisible = !subtitle.isNullOrEmpty()
        binding.artistText.text = subtitle.orEmpty()
        binding.subtitleText.text = metadata?.displayAlbum ?: metadata?.displayArtist.orEmpty()
    }

    private fun updateQueuePosition() {
        val playlist = service?.playlist ?: args.paths
        val position = state?.position ?: args.position
        binding.queuePositionText.text = getString(
            R.string.media_player_queue_position, position + 1, playlist.size
        )
    }

    private fun updateFavorite(path: Path) {
        val binding = _binding ?: return
        val favorite = MediaFavorites.isFavorite(path)
        binding.favoriteButton.setImageResource(
            if (favorite) {
                R.drawable.favorite_icon_filled_white_24dp
            } else {
                R.drawable.favorite_icon_white_24dp
            }
        )
        binding.favoriteButton.contentDescription = getString(
            if (favorite) R.string.media_player_unfavorite else R.string.media_player_favorite
        )
        binding.favoriteButton.imageTintList = if (favorite) {
            ColorStateList.valueOf(
                ContextCompat.getColor(requireContext(), R.color.file_icon_red)
            )
        } else {
            null
        }
    }

    private fun updateMediaInfo(path: Path) {
        val binding = _binding ?: return
        val state = state
        val metadata = metadata
        val parts = mutableListOf<String>()
        parts += getString(
            if (state?.isVideo == true) {
                R.string.media_player_badge_video
            } else {
                R.string.media_player_badge_audio
            }
        )
        metadata?.resolutionDescription?.let { parts += it }
        metadata?.formatDescription?.let { parts += it }
        metadata?.size?.let {
            parts += it.asFileSize().formatHumanReadable(requireContext())
        }
        if (state != null && state.playbackRate != 1f) {
            parts += getString(R.string.media_player_speed_value, state.playbackRate)
        }
        if (state != null && state.repeatCount > 0) {
            parts += getString(R.string.media_player_repeat_times, state.repeatCount)
        }
        if (parts.size <= 1) {
            parts += path.fileName?.toString().orEmpty()
        }
        binding.mediaInfoText.text = parts.filter { it.isNotEmpty() }.joinToString(" • ")
    }

    private fun showMoreMenu(anchor: View) {
        val popupMenu = PopupMenu(requireContext(), anchor)
        popupMenu.menuInflater.inflate(R.menu.media_player_more, popupMenu.menu)
        val isVideo = state?.isVideo == true
        popupMenu.menu.findItem(R.id.action_lock_screen).isVisible = isVideo
        popupMenu.menu.findItem(R.id.action_play_as_audio).isVisible = isVideo
        popupMenu.menu.findItem(R.id.action_picture_in_picture).isVisible =
            isVideo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        popupMenu.menu.findItem(R.id.action_screenshot).isVisible =
            isVideo && MediaPlayerPreferences.isScreenshotEnabled
        popupMenu.setOnMenuItemClickListener { item ->
            onMoreMenuItemSelected(item.itemId)
            true
        }
        popupMenu.show()
    }

    private fun onMoreMenuItemSelected(itemId: Int) {
        when (itemId) {
            R.id.action_sleep_timer -> showMediaPlayerSleepTimerDialog(
                sleepTimerMinutes, sleepTimerAtEnd
            ) { onSleepTimerSelected(it) }

            R.id.action_playback_speed ->
                showMediaPlayerSpeedDialog(state?.playbackRate ?: 1f) {
                    service?.setPlaybackRate(it)
                }

            R.id.action_jump_to_time -> showMediaPlayerJumpToTimeDialog(
                state?.time ?: 0L, state?.length ?: 0L
            ) { service?.seekTo(it) }

            R.id.action_equalizer -> {
                val preset = service?.currentEqualizerPreset
                showMediaPlayerEqualizerDialog(preset) { service?.setEqualizerPreset(it) }
            }

            R.id.action_bookmarks -> {
                val path = service?.currentPath ?: return
                showMediaPlayerBookmarksDialog(path, state?.time ?: 0L) {
                    service?.seekTo(it)
                }
            }

            R.id.action_ab_repeat -> showMediaPlayerAbRepeatDialog(state?.time ?: 0L) {
                onAbRepeatAction(it)
            }

            R.id.action_lock_screen -> setScreenLocked(true)

            R.id.action_play_as_audio -> {
                service?.setPlayAsAudio(true)
                requireContext().showToast(R.string.media_player_playing_as_audio)
                requireActivity().finish()
            }

            R.id.action_picture_in_picture -> {
                val activity = requireActivity() as? MediaPlayerActivity
                if (activity == null || !activity.enterPipMode()) {
                    requireContext().showToast(R.string.media_player_picture_in_picture_unavailable)
                }
            }

            R.id.action_audio_delay -> {
                val path = service?.currentPath ?: return
                val currentDelayMs = ((service?.currentAudioDelayMicros ?: 0L) / 1_000L).toInt()
                showMediaPlayerAudioDelayDialog(currentDelayMs) { delayMs ->
                    val delayMicros = delayMs * 1_000L
                    service?.setAudioDelayMicros(delayMicros)
                    if (MediaPlayerPreferences.isSaveAudioDelayEnabled) {
                        MediaPlayerPreferences.setAudioDelayMicros(path, delayMicros)
                    } else {
                        MediaPlayerPreferences.clearAudioDelayMicros(path)
                    }
                }
            }

            R.id.action_screenshot -> takeScreenshot()

            R.id.action_controls_settings -> ControlsSettingsSheet.show(this)

            R.id.action_track_info -> {
                val path = service?.currentPath ?: return
                TrackInfoDialogFragment.show(this, path, state?.isVideo == true)
            }

            R.id.action_share -> shareCurrent()
        }
    }

    private fun setScreenLocked(locked: Boolean) {
        val binding = _binding ?: return
        isScreenLocked = locked
        binding.screenLockOverlay.isVisible = locked
        binding.controls.isVisible = !locked
        if (locked) {
            hideControlsRunnable?.let { uiHandler.removeCallbacks(it) }
            hideControlsRunnable = null
        } else {
            scheduleHideControls()
        }
    }

    private fun onSleepTimerSelected(minutes: Int) {
        stopSleepTimer()
        when {
            minutes == 0 -> {}
            minutes < 0 -> {
                sleepTimerAtEnd = true
                requireContext().showToast(
                    getString(
                        R.string.media_player_sleep_timer_set,
                        getString(R.string.media_player_sleep_timer_end_of_track)
                    )
                )
            }

            else -> {
                sleepTimerMinutes = minutes
                val runnable = Runnable {
                    sleepTimerMinutes = 0
                    sleepTimerRunnable = null
                    service?.pause()
                    context?.showToast(R.string.media_player_sleep_timer_finished)
                }
                sleepTimerRunnable = runnable
                sleepTimerHandler.postDelayed(runnable, minutes * 60L * 1000L)
                requireContext().showToast(
                    getString(
                        R.string.media_player_sleep_timer_set,
                        getString(R.string.media_player_sleep_timer_minutes, minutes)
                    )
                )
            }
        }
    }

    private fun stopSleepTimer() {
        sleepTimerRunnable?.let { sleepTimerHandler.removeCallbacks(it) }
        sleepTimerRunnable = null
        sleepTimerMinutes = 0
        sleepTimerAtEnd = false
    }

    private fun onAbRepeatAction(action: AbRepeatAction) {
        val time = state?.time ?: 0L
        when (action) {
            AbRepeatAction.SET_A -> {
                abRepeatStart = time
                abRepeatEnd = -1L
                service?.clearAbRepeat()
                requireContext().showToast(
                    getString(
                        R.string.media_player_ab_repeat_set_a, formatMediaPlayerTime(time)
                    )
                )
            }

            AbRepeatAction.SET_B -> {
                if (abRepeatStart < 0L) {
                    requireContext().showToast(R.string.media_player_ab_repeat_set_a_first)
                    return
                }
                if (time <= abRepeatStart) {
                    requireContext().showToast(R.string.media_player_ab_repeat_set_a_first)
                    return
                }
                abRepeatEnd = time
                service?.setAbRepeat(abRepeatStart, abRepeatEnd)
                requireContext().showToast(
                    getString(
                        R.string.media_player_ab_repeat_enabled,
                        formatMediaPlayerTime(abRepeatStart),
                        formatMediaPlayerTime(abRepeatEnd)
                    )
                )
            }

            AbRepeatAction.CLEAR -> {
                abRepeatStart = -1L
                abRepeatEnd = -1L
                service?.clearAbRepeat()
            }
        }
    }

    private fun showActionsSheet() {
        val path = service?.currentPath ?: return
        MediaPlayerActionsSheet.show(
            this, path, state?.isVideo == true, state?.repeatCount ?: 0
        )
    }

    private fun shareCurrent() {
        val path = service?.currentPath ?: return
        val metadata = metadata
        val mimeType = metadata?.mimeType ?: if (state?.isVideo == true) {
            "video/*"
        } else {
            "audio/*"
        }
        val text = buildString {
            append(metadata?.displayTitle ?: path.fileName?.toString().orEmpty())
            metadata?.displayArtist?.let {
                append('\n')
                append(it)
            }
            append('\n')
            append(path)
        }
        val intent = Intent(Intent.ACTION_SEND)
            .setType(mimeType)
            .putExtra(Intent.EXTRA_STREAM, path.fileProviderUri)
            .putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.media_player_share)))
        } catch (e: ActivityNotFoundException) {
            e.printStackTrace()
        }
    }

    override fun onControlsSettingsChanged() {
        val binding = _binding ?: return
        val isVideo = state?.isVideo == true
        val showSeekButtons = isVideo && MediaPlayerPreferences.isSeekButtonsVisible
        binding.seekBackwardButton.isVisible = showSeekButtons
        binding.seekForwardButton.isVisible = showSeekButtons
        updateSeekButtonDescriptions()
        val maxVolume = if (MediaPlayerPreferences.isAudioBoostEnabled) {
            MediaPlayerPreferences.MAX_VOLUME_PERCENT
        } else {
            100
        }
        val volume = (service?.currentVolumePercent ?: MediaPlayerPreferences.volumePercent)
            .coerceAtMost(maxVolume)
        service?.setVolumePercent(volume)
        service?.persistVolume()
        applyOrientationForLockWithSensor()
        if (isVideo && state?.isPlaying == true) {
            scheduleHideControls()
        }
    }

    private fun updateSeekButtonDescriptions() {
        val binding = _binding ?: return
        val seconds = MediaPlayerPreferences.doubleTapSeekMs / 1_000
        binding.seekBackwardButton.contentDescription =
            getString(R.string.media_player_seek_backward_seconds, seconds)
        binding.seekForwardButton.contentDescription =
            getString(R.string.media_player_seek_forward_seconds, seconds)
    }

    private fun applyStartupPreferences() {
        val binding = _binding ?: return
        val isVideo = args.isVideo.getOrElse(args.position) { false }
        val showSeekButtons = isVideo && MediaPlayerPreferences.isSeekButtonsVisible
        binding.seekBackwardButton.isVisible = showSeekButtons
        binding.seekForwardButton.isVisible = showSeekButtons
        if (MediaPlayerPreferences.isSaveBrightnessEnabled) {
            val savedBrightness = MediaPlayerPreferences.savedBrightness
            if (savedBrightness >= 0f) {
                setWindowBrightness(savedBrightness)
            }
        }
        applyOrientationForLockWithSensor()
    }

    /**
     * "Lock with sensor" lets the player flip to the reverse orientation while orientation is
     * locked; libVLC renders either way, so this only needs to widen the requested orientation.
     */
    private fun applyOrientationForLockWithSensor() {
        val activity = activity ?: return
        val isVideo = state?.isVideo ?: args.isVideo.getOrElse(args.position) { false }
        val orientation = if (MediaPlayerPreferences.isLockWithSensorEnabled && isVideo) {
            ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (activity.requestedOrientation == orientation) {
            return
        }
        try {
            activity.requestedOrientation = orientation
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun toggleControls() {
        val binding = _binding ?: return
        if (isScreenLocked) {
            return
        }
        if (binding.controls.isVisible) {
            hideControlsRunnable?.let { uiHandler.removeCallbacks(it) }
            hideControlsRunnable = null
            binding.controls.isVisible = false
        } else {
            binding.controls.isVisible = true
            scheduleHideControls()
        }
    }

    private fun scheduleHideControls() {
        hideControlsRunnable?.let { uiHandler.removeCallbacks(it) }
        hideControlsRunnable = null
        val state = state ?: return
        if (!state.isVideo || !state.isPlaying || isScreenLocked) {
            return
        }
        val runnable = Runnable {
            hideControlsRunnable = null
            _binding?.controls?.isVisible = false
        }
        hideControlsRunnable = runnable
        uiHandler.postDelayed(runnable, MediaPlayerPreferences.controlsAutoHideMs.toLong())
    }

    private fun updateControlsAutoHide() {
        val binding = _binding ?: return
        val state = state ?: return
        if (state.isVideo && state.isPlaying && binding.controls.isVisible && !isScreenLocked) {
            if (hideControlsRunnable == null) {
                scheduleHideControls()
            }
        } else if (hideControlsRunnable != null) {
            hideControlsRunnable?.let { uiHandler.removeCallbacks(it) }
            hideControlsRunnable = null
        }
    }

    private fun showGestureHud(iconRes: Int, progress: Int, max: Int, text: String) {
        val binding = _binding ?: return
        binding.gestureHud.isVisible = true
        binding.gestureHudIcon.setImageResource(iconRes)
        binding.gestureHudProgress.max = max.coerceAtLeast(1)
        binding.gestureHudProgress.progress = progress.coerceIn(0, max.coerceAtLeast(1))
        binding.gestureHudText.text = text
    }

    private fun hideGestureHudSoon() {
        if (_binding == null) {
            return
        }
        gestureHudRunnable?.let { uiHandler.removeCallbacks(it) }
        val runnable = Runnable { _binding?.gestureHud?.isVisible = false }
        gestureHudRunnable = runnable
        uiHandler.postDelayed(runnable, 800L)
    }

    private fun showSeekPreview() {
        val binding = _binding ?: return
        val delta = seekDragTargetTime - seekDragStartTime
        val deltaText = (if (delta >= 0L) "+" else "-") + formatMediaPlayerTime(abs(delta))
        binding.seekPreviewText.text = getString(
            R.string.media_player_seek_preview,
            formatMediaPlayerTime(seekDragTargetTime),
            formatMediaPlayerTime(state?.length ?: 0L),
            deltaText
        )
        binding.seekPreviewText.isVisible = true
        binding.seekBar.setPosition(seekDragTargetTime)
        binding.currentTime.text = formatMediaPlayerTime(seekDragTargetTime)
    }

    private fun hideSeekPreview() {
        _binding?.seekPreviewText?.isVisible = false
    }

    private fun showSeekHint(forward: Boolean) {
        val binding = _binding ?: return
        val hint = if (forward) binding.seekForwardHint else binding.seekBackwardHint
        hint.text = getString(
            R.string.media_player_seek_hint,
            if (forward) "+" else "-",
            MediaPlayerPreferences.doubleTapSeekMs / 1_000
        )
        hint.animate().cancel()
        hint.alpha = 1f
        hint.isVisible = true
        seekHintRunnable?.let { uiHandler.removeCallbacks(it) }
        val runnable = Runnable {
            hint.animate().alpha(0f).setDuration(200).withEndAction {
                hint.isVisible = false
                hint.alpha = 1f
            }.start()
        }
        seekHintRunnable = runnable
        uiHandler.postDelayed(runnable, 600L)
    }

    private fun showTransitionTitle(title: String) {
        if (title.isEmpty()) {
            return
        }
        val binding = _binding ?: return
        val view = binding.transitionTitleText
        transitionTitleRunnable?.let { uiHandler.removeCallbacks(it) }
        view.animate().cancel()
        view.text = title
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(200).start()
        val runnable = Runnable {
            _binding?.transitionTitleText?.animate()?.alpha(0f)?.setDuration(300)?.start()
        }
        transitionTitleRunnable = runnable
        uiHandler.postDelayed(runnable, 1_800L)
    }

    private fun seekBy(deltaMs: Long) {
        val state = state ?: return
        if (state.length <= 0L) {
            return
        }
        val target = (state.time + deltaMs).coerceIn(0L, state.length)
        service?.seekTo(target)
    }

    private fun currentWindowBrightness(): Float {
        val activity = activity ?: return 0.5f
        val windowBrightness = activity.window.attributes.screenBrightness
        if (windowBrightness >= 0f) {
            return windowBrightness
        }
        val systemBrightness = Settings.System.getInt(
            requireContext().contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128
        )
        return (systemBrightness / 255f).coerceIn(0.01f, 1f)
    }

    private fun setWindowBrightness(brightness: Float) {
        val activity = activity ?: return
        try {
            val attributes = activity.window.attributes
            attributes.screenBrightness = brightness.coerceIn(0.01f, 1f)
            activity.window.attributes = attributes
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun resetWindowBrightness() {
        val activity = activity ?: return
        try {
            val attributes = activity.window.attributes
            attributes.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            activity.window.attributes = attributes
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun maybeResumePlayback(path: Path) {
        if (resumeCheckedPath == path) {
            return
        }
        val state = state ?: return
        if (!state.isVideo || state.length <= 0L) {
            return
        }
        // Don't ask once playback has already moved on, e.g. when reopening the player.
        if (state.time > 1_500L) {
            resumeCheckedPath = path
            return
        }
        val mode = MediaPlayerPreferences.resumeMode
        if (mode == MediaResumeMode.OFF) {
            resumeCheckedPath = path
            return
        }
        val position = MediaPlayerPreferences.getResumePosition(path)
        if (position < MediaPlayerPreferences.RESUME_MIN_POSITION_MS ||
            position > state.length - MediaPlayerPreferences.RESUME_END_MARGIN_MS) {
            resumeCheckedPath = path
            return
        }
        resumeCheckedPath = path
        if (mode == MediaResumeMode.ALWAYS) {
            service?.seekTo(position)
            requireContext().showToast(
                getString(R.string.media_player_resumed, formatMediaPlayerTime(position))
            )
        } else {
            showMediaPlayerResumeDialog(position) { resume ->
                if (resume) {
                    service?.seekTo(position)
                }
            }
        }
    }

    private fun takeScreenshot() {
        if (state?.isVideo != true) {
            return
        }
        if (!MediaPlayerPreferences.isScreenshotEnabled) {
            requireContext().showToast(R.string.media_player_screenshot_disabled)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            requireContext().showToast(R.string.media_player_screenshot_unsupported)
            return
        }
        val activity = activity ?: return
        val videoLayout = binding.videoLayout
        if (videoLayout.width <= 0 || videoLayout.height <= 0) {
            requireContext().showToast(R.string.media_player_screenshot_failed)
            return
        }
        // libVLC renders into either a TextureView or a SurfaceView, and a plain window copy
        // doesn't reliably capture the latter, so copy from the actual video view when we can.
        val videoView = findVideoView(videoLayout)
        if (videoView is TextureView) {
            val textureBitmap = try {
                videoView.bitmap
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
            if (textureBitmap != null) {
                saveScreenshot(textureBitmap)
            } else {
                requireContext().showToast(R.string.media_player_screenshot_unsupported)
            }
            return
        }
        if (videoView is SurfaceView) {
            if (!videoView.holder.surface.isValid || videoView.width <= 0 ||
                videoView.height <= 0) {
                requireContext().showToast(R.string.media_player_screenshot_unsupported)
                return
            }
            val surfaceBitmap = Bitmap.createBitmap(
                videoView.width.coerceAtLeast(1), videoView.height.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888
            )
            try {
                PixelCopy.request(videoView, surfaceBitmap, { result ->
                    if (result == PixelCopy.SUCCESS) {
                        saveScreenshot(surfaceBitmap)
                    } else {
                        surfaceBitmap.recycle()
                        context?.showToast(R.string.media_player_screenshot_failed)
                    }
                }, uiHandler)
            } catch (e: Exception) {
                e.printStackTrace()
                surfaceBitmap.recycle()
                requireContext().showToast(R.string.media_player_screenshot_unsupported)
            }
            return
        }
        val location = IntArray(2)
        videoLayout.getLocationInWindow(location)
        val bitmap = Bitmap.createBitmap(
            videoLayout.width, videoLayout.height, Bitmap.Config.ARGB_8888
        )
        val rect = Rect(
            location[0], location[1], location[0] + videoLayout.width,
            location[1] + videoLayout.height
        )
        try {
            PixelCopy.request(activity.window, rect, bitmap, { result ->
                if (result == PixelCopy.SUCCESS) {
                    saveScreenshot(bitmap)
                } else {
                    bitmap.recycle()
                    context?.showToast(R.string.media_player_screenshot_failed)
                }
            }, uiHandler)
        } catch (e: Exception) {
            e.printStackTrace()
            bitmap.recycle()
            requireContext().showToast(R.string.media_player_screenshot_unsupported)
        }
    }

    private fun findVideoView(view: View): View? {
        if (view is TextureView || view is SurfaceView) {
            return view
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findVideoView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun saveScreenshot(bitmap: Bitmap) {
        // PixelCopy delivers its result a frame later, by which time the player screen may already
        // be closed; touching the view lifecycle owner then would throw.
        if (_binding == null || view == null) {
            bitmap.recycle()
            return
        }
        val context = context ?: run {
            bitmap.recycle()
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val name = "MaterialFiles_${
                SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            }.png"
            val saved = withContext(Dispatchers.IO) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Images.Media.DISPLAY_NAME, name)
                            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                            put(
                                MediaStore.Images.Media.RELATIVE_PATH,
                                Environment.DIRECTORY_PICTURES + "/Material Files"
                            )
                            put(MediaStore.Images.Media.IS_PENDING, 1)
                        }
                        val resolver = context.contentResolver
                        val uri = resolver.insert(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
                        ) ?: return@withContext null
                        resolver.openOutputStream(uri)?.use { stream ->
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                        }
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        true
                    } else {
                        // Scoped storage doesn't exist yet, and writing to the public Pictures
                        // folder would need a permission, so use our own external folder.
                        val directory = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
                            ?: return@withContext null
                        directory.mkdirs()
                        FileOutputStream(File(directory, name)).use { stream ->
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                        }
                        true
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    null
                } finally {
                    bitmap.recycle()
                }
            }
            context.showToast(
                if (saved == true) {
                    R.string.media_player_screenshot_saved
                } else {
                    R.string.media_player_screenshot_failed
                }
            )
        }
    }

    override fun onGoToAlbum() {
        val path = service?.currentPath ?: return
        val albumId = metadata?.albumId
        if (albumId == null) {
            requireContext().showToast(R.string.media_player_album_unavailable)
            return
        }
        val albumName = metadata?.displayAlbum.orEmpty()
        viewLifecycleOwner.lifecycleScope.launch {
            val paths = withContext(Dispatchers.IO) {
                MediaFileMetadataLoader.loadAlbumPaths(albumId)
            }
            playQueue(paths, path, getString(R.string.media_player_album_queue, albumName))
        }
    }

    override fun onGoToArtist() {
        val path = service?.currentPath ?: return
        val artist = metadata?.displayArtist
        if (artist == null) {
            requireContext().showToast(R.string.media_player_artist_unavailable)
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val paths = withContext(Dispatchers.IO) {
                MediaFileMetadataLoader.loadArtistPaths(artist)
            }
            playQueue(paths, path, getString(R.string.media_player_artist_queue, artist))
        }
    }

    private fun playQueue(paths: List<Path>, currentPath: Path, message: String) {
        val service = service ?: return
        if (paths.isEmpty()) {
            return
        }
        val position = paths.indexOf(currentPath).takeIf { it >= 0 } ?: 0
        service.play(paths, List(paths.size) { false }, position)
        requireContext().showToast(message)
    }

    override fun onGoToFolder() {
        val path = service?.currentPath ?: return
        val parent = path.parent ?: return
        startActivity(FileListActivity.createViewIntent(parent))
    }

    override fun onEditTags() {
        requireContext().showToast(R.string.media_player_edit_tags_view_only)
        val path = service?.currentPath ?: return
        TrackInfoDialogFragment.show(this, path, state?.isVideo == true)
    }

    override fun onPlayNextInQueue() {
        if (service?.moveCurrentToNext() == true) {
            requireContext().showToast(R.string.media_player_queue_moved_next)
        }
    }

    override fun onPlayLastInQueue() {
        if (service?.moveCurrentToLast() == true) {
            requireContext().showToast(R.string.media_player_queue_moved_last)
        }
    }

    override fun onSaveToPlaylist() {
        val path = service?.currentPath ?: return
        val category = if (state?.isVideo == true) MediaCategory.VIDEOS else MediaCategory.MUSIC
        showMediaPlayerSaveToPlaylistDialog(category) { playlist ->
            if (playlist == null) {
                pendingPlaylistPath = path
                pendingPlaylistCategory = category
                CreatePlaylistDialogFragment.show(this)
            } else {
                MediaPlaylists.addFiles(playlist, listOf(path))
                requireContext().showToast(
                    getString(R.string.media_player_saved_to_playlist, playlist.name)
                )
            }
        }
    }

    override fun createPlaylist(name: String) {
        val path = pendingPlaylistPath ?: return
        val category = pendingPlaylistCategory ?: return
        pendingPlaylistPath = null
        pendingPlaylistCategory = null
        val playlist = MediaPlaylists.create(name, category, listOf(path))
        requireContext().showToast(
            getString(R.string.media_player_saved_to_playlist, playlist.name)
        )
    }

    override fun onOpenTrackInfo() {
        val path = service?.currentPath ?: return
        TrackInfoDialogFragment.show(this, path, state?.isVideo == true)
    }

    override fun onShare() {
        shareCurrent()
    }

    override fun onRepeatCountChanged(count: Int) {
        service?.setRepeatCount(count)
    }

    @Parcelize
    class Args(
        val paths: @WriteWith<ParcelableListParceler> List<Path>,
        val isVideo: BooleanArray,
        val position: Int
    ) : ParcelableArgs
}
