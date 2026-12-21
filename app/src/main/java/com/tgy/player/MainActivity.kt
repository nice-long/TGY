package com.tgy.player

import android.app.DownloadManager
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.text.Editable
import android.text.TextWatcher
import android.util.Rational
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.tgy.player.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var library: LocalLibrary

    private lateinit var homeAdapter: VideoAdapter
    private lateinit var relatedAdapter: VideoAdapter
    private lateinit var libraryAdapter: VideoAdapter
    private lateinit var suggestionAdapter: ArrayAdapter<String>

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private var currentSpeed = 1.0f
    private var syncPitch = false
    private var currentStream: ExtractedStream? = null
    private var currentLibKey = LocalLibrary.KEY_HISTORY
    private var currentTab = TAB_HOME
    private var suggestionJob: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            binding.tvErrorBanner.text = "Lỗi phát [${error.errorCodeName}]: ${error.message ?: "Không rõ lỗi"}"
            binding.tvErrorBanner.visibility = View.VISIBLE
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    if (binding.tvErrorBanner.visibility != View.VISIBLE && currentStream == null) {
                        binding.tvStatus.text = "Đang tải luồng video..."
                    }
                }
                Player.STATE_READY -> {
                    binding.tvErrorBanner.visibility = View.GONE
                    val title = controller?.mediaMetadata?.title?.toString()
                    if (!title.isNullOrBlank()) {
                        binding.tvStatus.text = title
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        library = LocalLibrary(this)

        setupLists()
        setupNavigation()
        setupSearch()
        setupPlayerControls()
        setupLibraryControls()
        setupBackNavigation()
        applyNormalPlayerHeight()

        loadTrending()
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

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentTab != TAB_HOME) {
                    switchTab(TAB_HOME)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun handleIncomingShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                switchTab(TAB_PLAYER)
                loadAndPlay(sharedText)
            }
        }
    }

    private fun setupLists() {
        homeAdapter = VideoAdapter(isLargeHomeCard = true) { item ->
            switchTab(TAB_PLAYER)
            loadAndPlay(item.url)
        }
        relatedAdapter = VideoAdapter(isLargeHomeCard = false) { item ->
            loadAndPlay(item.url)
        }
        libraryAdapter = VideoAdapter(isLargeHomeCard = false) { item ->
            switchTab(TAB_PLAYER)
            loadAndPlay(item.url)
        }

        binding.rvHome.layoutManager = LinearLayoutManager(this)
        binding.rvHome.adapter = homeAdapter

        binding.rvRelated.layoutManager = LinearLayoutManager(this)
        binding.rvRelated.adapter = relatedAdapter

        binding.rvLibrary.layoutManager = LinearLayoutManager(this)
        binding.rvLibrary.adapter = libraryAdapter
    }

    private fun setupNavigation() {
        binding.navHome.setOnClickListener { switchTab(TAB_HOME) }
        binding.navPlayer.setOnClickListener { switchTab(TAB_PLAYER) }
        binding.navLibrary.setOnClickListener {
            refreshLibrary(currentLibKey)
            switchTab(TAB_LIBRARY)
        }
    }

    private fun switchTab(tab: Int) {
        currentTab = tab
        binding.tabHome.visibility = if (tab == TAB_HOME) View.VISIBLE else View.GONE
        binding.tabPlayer.visibility = if (tab == TAB_PLAYER) View.VISIBLE else View.GONE
        binding.tabLibrary.visibility = if (tab == TAB_LIBRARY) View.VISIBLE else View.GONE

        val pinkSoft = ContextCompat.getColor(this, R.color.neon_pink_soft)
        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val inactive = ContextCompat.getColor(this, R.color.nav_inactive)

        fun styleNav(isActive: Boolean, pill: View, icon: android.widget.ImageView, label: TextView) {
            pill.setBackgroundResource(if (isActive) R.drawable.bg_nav_pill else android.R.color.transparent)
            ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(if (isActive) pinkSoft else inactive))
            label.setTextColor(if (isActive) textPrimary else inactive)
            label.setTypeface(null, if (isActive) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }

        styleNav(tab == TAB_HOME, binding.pillHome, binding.ivNavHome, binding.tvNavHome)
        styleNav(tab == TAB_PLAYER, binding.pillPlayer, binding.ivNavPlayer, binding.tvNavPlayer)
        styleNav(tab == TAB_LIBRARY, binding.pillLibrary, binding.ivNavLibrary, binding.tvNavLibrary)
    }

    private fun setupSearch() {
        suggestionAdapter = ArrayAdapter(this, R.layout.item_suggestion, mutableListOf())
        binding.etSearch.setAdapter(suggestionAdapter)
        binding.etSearch.setDropDownBackgroundResource(R.drawable.bg_dropdown_dark)

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim().orEmpty()
                binding.btnClearSearch.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
                if (q.length < 2 || q.startsWith("http")) return
                suggestionJob?.cancel()
                suggestionJob = lifecycleScope.launch {
                    delay(300)
                    YouTubeExtractor.suggestions(q).onSuccess { list ->
                        suggestionAdapter.clear()
                        suggestionAdapter.addAll(list)
                        suggestionAdapter.notifyDataSetChanged()
                    }
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnClearSearch.setOnClickListener {
            binding.etSearch.setText("")
            binding.etSearch.requestFocus()
        }

        binding.btnRefreshHome.setOnClickListener {
            loadTrending()
        }

        binding.etSearch.setOnItemClickListener { _, _, _, _ ->
            performSearchOrPlay()
        }

        binding.etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearchOrPlay()
                true
            } else false
        }

        binding.btnSearch.setOnClickListener { performSearchOrPlay() }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.etSearch.windowToken, 0)
    }

    private fun performSearchOrPlay() {
        val input = binding.etSearch.text.toString().trim()
        if (input.isEmpty()) return
        binding.etSearch.dismissDropDown()
        hideKeyboard()

        if (input.contains("youtube.com/") || input.contains("youtu.be/")) {
            switchTab(TAB_PLAYER)
            loadAndPlay(input)
            return
        }

        binding.tvHomeStatus.text = "Đang tìm \"$input\"..."
        lifecycleScope.launch {
            YouTubeExtractor.search(input).onSuccess { items ->
                binding.tvHomeStatus.text = "Kết quả cho \"$input\" (${items.size})"
                homeAdapter.submitList(items)
            }.onFailure { err ->
                binding.tvHomeStatus.text = "Lỗi tìm kiếm: ${err.message}"
            }
        }
    }

    private fun loadTrending() {
        binding.tvHomeStatus.text = "Đang tải video đề xuất..."
        lifecycleScope.launch {
            YouTubeExtractor.trending().onSuccess { items ->
                binding.tvHomeStatus.text = "Đề xuất hôm nay"
                homeAdapter.submitList(items)
            }.onFailure { err ->
                binding.tvHomeStatus.text = "Không tải được đề xuất: ${err.message}"
            }
        }
    }

    private fun setupPlayerControls() {
        binding.seekSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                currentSpeed = 0.5f + (progress / 100f)
                updateSpeedUi()
                applySpeedAndPitch()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        val speedPresets = listOf(
            binding.chipSpeed075 to 0.75f,
            binding.chipSpeed100 to 1.00f,
            binding.chipSpeed125 to 1.25f,
            binding.chipSpeed150 to 1.50f,
            binding.chipSpeed200 to 2.00f
        )
        speedPresets.forEach { (chip, targetSpeed) ->
            chip.setOnClickListener {
                val progress = ((targetSpeed - 0.5f) * 100f).roundToInt().coerceIn(0, 150)
                binding.seekSpeed.progress = progress
                currentSpeed = targetSpeed
                updateSpeedUi()
                applySpeedAndPitch()
            }
        }

        binding.switchPitch.setOnCheckedChangeListener { _, isChecked ->
            syncPitch = isChecked
            updateSpeedUi()
            applySpeedAndPitch()
        }

        binding.btnPip.setOnClickListener { enterPip() }

        binding.btnLike.setOnClickListener {
            val stream = currentStream ?: return@setOnClickListener
            val card = VideoCard(stream.title, stream.sourceUrl, stream.channel, stream.thumbnailUrl)
            val liked = library.toggle(LocalLibrary.KEY_LIKED, card)
            styleLikeButton(liked)
            Toast.makeText(this, if (liked) "Đã thêm vào Đã thích" else "Đã bỏ thích", Toast.LENGTH_SHORT).show()
        }

        binding.btnSave.setOnClickListener {
            val stream = currentStream ?: return@setOnClickListener
            val card = VideoCard(stream.title, stream.sourceUrl, stream.channel, stream.thumbnailUrl)
            val saved = library.toggle(LocalLibrary.KEY_SAVED, card)
            styleSaveButton(saved)
            Toast.makeText(this, if (saved) "Đã lưu vào Thư viện" else "Đã bỏ lưu", Toast.LENGTH_SHORT).show()
        }

        binding.btnDownload.setOnClickListener {
            val stream = currentStream ?: return@setOnClickListener
            downloadCurrentStream(stream)
        }
    }

    private fun styleLikeButton(liked: Boolean) {
        val pink = ContextCompat.getColor(this, R.color.neon_pink_soft)
        val white = ContextCompat.getColor(this, R.color.text_primary)
        binding.btnLike.setBackgroundResource(if (liked) R.drawable.bg_btn_glass_active else R.drawable.bg_btn_glass)
        binding.ivLike.setImageResource(if (liked) R.drawable.ic_heart_filled else R.drawable.ic_heart)
        ImageViewCompat.setImageTintList(binding.ivLike, ColorStateList.valueOf(if (liked) pink else white))
        binding.tvLike.setTextColor(if (liked) pink else white)
        binding.tvLike.text = if (liked) "Đã thích" else "Like"
    }

    private fun styleSaveButton(saved: Boolean) {
        val pink = ContextCompat.getColor(this, R.color.neon_pink_soft)
        val white = ContextCompat.getColor(this, R.color.text_primary)
        binding.btnSave.setBackgroundResource(if (saved) R.drawable.bg_btn_glass_active else R.drawable.bg_btn_glass)
        binding.ivSave.setImageResource(if (saved) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark)
        ImageViewCompat.setImageTintList(binding.ivSave, ColorStateList.valueOf(if (saved) pink else white))
        binding.tvSave.setTextColor(if (saved) pink else white)
        binding.tvSave.text = if (saved) "Đã lưu" else "Lưu"
    }

    private fun downloadCurrentStream(stream: ExtractedStream) {
        if (stream.isHls) {
            Toast.makeText(this, "Video HLS/Live chưa hỗ trợ tải trực tiếp", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            val safeName = stream.title.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(50)
            val request = DownloadManager.Request(Uri.parse(stream.url))
                .setTitle(stream.title)
                .setDescription("Đang tải từ TGY")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "TGY_$safeName.mp4")
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            library.addToDownloads(VideoCard(stream.title, stream.sourceUrl, stream.channel, stream.thumbnailUrl))
            Toast.makeText(this, "Bắt đầu tải xuống thư mục Download", Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            Toast.makeText(this, "Lỗi tải: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun setupLibraryControls() {
        binding.btnLibHistory.setOnClickListener { refreshLibrary(LocalLibrary.KEY_HISTORY) }
        binding.btnLibLiked.setOnClickListener { refreshLibrary(LocalLibrary.KEY_LIKED) }
        binding.btnLibSaved.setOnClickListener { refreshLibrary(LocalLibrary.KEY_SAVED) }
        binding.btnLibDownloads.setOnClickListener { refreshLibrary(LocalLibrary.KEY_DOWNLOADS) }

        binding.btnClearHistory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Xóa lịch sử xem?")
                .setMessage("Toàn bộ video trong mục Lịch sử trên máy sẽ bị xóa.")
                .setPositiveButton("Xóa hết") { _, _ ->
                    library.clearKey(LocalLibrary.KEY_HISTORY)
                    refreshLibrary(LocalLibrary.KEY_HISTORY)
                }
                .setNegativeButton("Hủy", null)
                .show()
        }
    }

    private fun styleChip(chip: TextView, active: Boolean) {
        val white = ContextCompat.getColor(this, R.color.text_primary)
        val secondary = ContextCompat.getColor(this, R.color.text_secondary)
        chip.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive)
        chip.setTextColor(if (active) white else secondary)
    }

    private fun refreshLibrary(key: String) {
        currentLibKey = key
        styleChip(binding.btnLibHistory, key == LocalLibrary.KEY_HISTORY)
        styleChip(binding.btnLibLiked, key == LocalLibrary.KEY_LIKED)
        styleChip(binding.btnLibSaved, key == LocalLibrary.KEY_SAVED)
        styleChip(binding.btnLibDownloads, key == LocalLibrary.KEY_DOWNLOADS)

        val list = library.getList(key)
        libraryAdapter.submitList(list)
        binding.tvLibCount.text = "${list.size} video"
        binding.tvLibEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        binding.btnClearHistory.visibility =
            if (key == LocalLibrary.KEY_HISTORY && list.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateSpeedUi() {
        val pitchText = if (syncPitch) String.format("%.2fx", currentSpeed) else "1.00x"
        binding.tvSpeedBadge.text = String.format("%.2fx • Pitch %s", currentSpeed, pitchText)

        styleChip(binding.chipSpeed075, abs(currentSpeed - 0.75f) < 0.03f)
        styleChip(binding.chipSpeed100, abs(currentSpeed - 1.00f) < 0.03f)
        styleChip(binding.chipSpeed125, abs(currentSpeed - 1.25f) < 0.03f)
        styleChip(binding.chipSpeed150, abs(currentSpeed - 1.50f) < 0.03f)
        styleChip(binding.chipSpeed200, abs(currentSpeed - 2.00f) < 0.03f)
    }

    private fun applySpeedAndPitch() {
        val pitch = if (syncPitch) currentSpeed else 1.0f
        controller?.playbackParameters = PlaybackParameters(currentSpeed, pitch)
    }

    private fun updateActionButtons(url: String) {
        styleLikeButton(library.contains(LocalLibrary.KEY_LIKED, url))
        styleSaveButton(library.contains(LocalLibrary.KEY_SAVED, url))
    }

    private fun loadAndPlay(url: String) {
        binding.tvErrorBanner.visibility = View.GONE
        binding.tvStatus.text = "Đang lấy link video..."
        binding.playerMetaRow.visibility = View.GONE

        lifecycleScope.launch {
            YouTubeExtractor.extract(url).onSuccess { stream ->
                currentStream = stream
                val card = VideoCard(stream.title, stream.sourceUrl, stream.channel, stream.thumbnailUrl)
                library.addToHistory(card)
                updateActionButtons(stream.sourceUrl)
                relatedAdapter.submitList(stream.related)

                binding.tvStatus.text = stream.title
                binding.tvPlayerChannel.text = stream.channel
                binding.tvQualityBadge.text = stream.infoText
                binding.playerMetaRow.visibility = View.VISIBLE

                val itemBuilder = MediaItem.Builder()
                    .setUri(stream.url)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(stream.title)
                            .setArtist(stream.channel)
                            .build()
                    )
                if (stream.isHls) {
                    itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                }

                controller?.apply {
                    setMediaItem(itemBuilder.build())
                    prepare()
                    play()
                    applySpeedAndPitch()
                }
            }.onFailure { err ->
                binding.tvStatus.text = "Không tải được video"
                binding.tvErrorBanner.text = "Lỗi trích xuất: ${err.message ?: "Không rõ nguyên nhân"}"
                binding.tvErrorBanner.visibility = View.VISIBLE
            }
        }
    }

    private fun applyNormalPlayerHeight() {
        val screenW = resources.displayMetrics.widthPixels
        val targetH = (screenW * 9f / 16f).toInt().coerceAtLeast((210 * resources.displayMetrics.density).toInt())
        val params = binding.playerContainer.layoutParams
        params.height = targetH
        binding.playerContainer.layoutParams = params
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
        if (isInPictureInPictureMode) {
            switchTab(TAB_PLAYER)
            binding.bottomNav.visibility = View.GONE
            binding.controlsContainer.visibility = View.GONE
            binding.playerDivider.visibility = View.GONE
            binding.playerView.useController = false
            val params = binding.playerContainer.layoutParams
            params.height = ViewGroup.LayoutParams.MATCH_PARENT
            binding.playerContainer.layoutParams = params
        } else {
            binding.bottomNav.visibility = View.VISIBLE
            binding.controlsContainer.visibility = View.VISIBLE
            binding.playerDivider.visibility = View.VISIBLE
            binding.playerView.useController = true
            applyNormalPlayerHeight()
        }
    }

    companion object {
        private const val TAB_HOME = 0
        private const val TAB_PLAYER = 1
        private const val TAB_LIBRARY = 2
    }
}
