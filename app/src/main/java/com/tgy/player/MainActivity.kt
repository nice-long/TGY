package com.tgy.player

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Rational
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.tgy.player.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private var currentSpeed = 1.0f
    private var syncPitch = false

    private val playerListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            binding.tvStatus.text = "Lỗi phát [${error.errorCodeName}]: ${error.message}"
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    val cur = binding.tvStatus.text.toString()
                    if (!cur.startsWith("Lỗi")) binding.tvStatus.text = "Đang tải luồng video..."
                }
                Player.STATE_READY -> {
                    val title = controller?.mediaMetadata?.title?.toString() ?: "TGY Video"
                    binding.tvStatus.text = "Đang phát: $title"
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupControls()
        handleIncomingShare(intent)
    }

    override fun onStart() {
        super.onStart()
        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture?.addListener({
            controller = controllerFuture?.get()
            controller?.addListener(playerListener)
            binding.playerView.player = controller
            applySpeedAndPitch()
        }, MoreExecutors.directExecutor())
    }

    override fun onStop() {
        super.onStop()
        controller?.removeListener(playerListener)
        binding.playerView.player = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShare(intent)
    }

    private fun handleIncomingShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                binding.etUrl.setText(sharedText)
                loadAndPlay(sharedText)
            }
        }
    }

    private fun setupControls() {
        binding.btnPlay.setOnClickListener {
            val url = binding.etUrl.text.toString().trim()
            if (url.isNotEmpty()) {
                loadAndPlay(url)
            }
        }

        binding.seekSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                currentSpeed = 0.5f + (progress / 100f)
                updateSpeedLabel()
                applySpeedAndPitch()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.switchPitch.setOnCheckedChangeListener { _, isChecked ->
            syncPitch = isChecked
            updateSpeedLabel()
            applySpeedAndPitch()
        }

        binding.btnPip.setOnClickListener {
            enterPip()
        }
    }

    private fun updateSpeedLabel() {
        val pitchText = if (syncPitch) String.format("%.2fx", currentSpeed) else "1.00x"
        binding.tvSpeedLabel.text = String.format("Tốc độ: %.2fx  |  Cao độ: %s", currentSpeed, pitchText)
    }

    private fun applySpeedAndPitch() {
        val pitch = if (syncPitch) currentSpeed else 1.0f
        controller?.playbackParameters = PlaybackParameters(currentSpeed, pitch)
    }

    private fun loadAndPlay(url: String) {
        binding.tvStatus.text = "Đang lấy link video..."
        lifecycleScope.launch {
            YouTubeExtractor.extract(url).onSuccess { stream ->
                binding.tvStatus.text = "Đã lấy [${stream.infoText}]: ${stream.title}"
                val mediaItem = MediaItem.Builder()
                    .setUri(stream.url)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(stream.title)
                            .build()
                    )
                    .build()
                controller?.apply {
                    setMediaItem(mediaItem)
                    prepare()
                    play()
                    applySpeedAndPitch()
                }
            }.onFailure { err ->
                binding.tvStatus.text = "Lỗi trích xuất: ${err.message}"
            }
        }
    }

    private fun enterPip() {
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .build()
        enterPictureInPictureMode(params)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (controller?.isPlaying == true) {
            enterPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val params = binding.playerView.layoutParams
        if (isInPictureInPictureMode) {
            binding.controlsContainer.visibility = View.GONE
            binding.playerView.useController = false
            params.height = ViewGroup.LayoutParams.MATCH_PARENT
        } else {
            binding.controlsContainer.visibility = View.VISIBLE
            binding.playerView.useController = true
            params.height = (240 * resources.displayMetrics.density).toInt()
        }
        binding.playerView.layoutParams = params
    }
}
