package com.tgy.player

import android.Manifest
import android.app.DownloadManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import android.app.PictureInPictureParams
import android.app.PendingIntent
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.view.WindowManager
import androidx.media3.exoplayer.DefaultLoadControl
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Parcelable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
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
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import android.view.GestureDetector
import android.view.MotionEvent
import android.widget.LinearLayout
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.viewpager2.widget.ViewPager2
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.tgy.player.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private sealed class ScreenState {
        data class HomeTrending(
            val items: List<VideoCard> = emptyList(),
            val statusText: String = DEFAULT_TRENDING_STATUS,
            val scrollState: Parcelable? = null
        ) : ScreenState()

        data class HomeSearch(
            val query: String,
            val items: List<VideoCard> = emptyList(),
            val statusText: String = "",
            val scrollState: Parcelable? = null
        ) : ScreenState()

        data class Player(
            val videoUrl: String,
            val titleSnapshot: String = ""
        ) : ScreenState()

        data class Library(
            val libKey: String,
            val scrollState: Parcelable? = null
        ) : ScreenState()
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var library: LocalLibrary
    private lateinit var recoEngine: RecommendationEngine
    private lateinit var accountSync: AccountSyncManager
    private var cloudSyncJob: Job? = null
    private lateinit var shortsAdapter: ShortsAdapter
    private var shortsPlayer: ExoPlayer? = null
    private var shortsPlayerView: PlayerView? = null
    private var shortsLoadJob: Job? = null
    private var shortsExtractJob: Job? = null
    private var shortsMuted = false
    private var shortsTopic = "foryou"
    private var shortsLoadedOnce = false
    private var shortsOverlayHidden = false
    private var shortsLoadingMore = false
    private var shortsPageIndex = 0
    private val shortsStreamCache = LinkedHashMap<String, String>()
    private var fsRelatedOpen = false
    private var miniPlayerDismissed = false
    private var lastLibSubKey = LocalLibrary.KEY_LIKED
    private var localMusicCache: List<VideoCard> = emptyList()

    private lateinit var homeAdapter: VideoAdapter
    private lateinit var relatedAdapter: VideoAdapter
    private lateinit var libraryAdapter: LibraryAdapter
    private lateinit var suggestionAdapter: ArrayAdapter<String>

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var pendingMediaItem: MediaItem? = null

    private var currentSpeed = 1.0f
    private var syncPitch = false
    private var currentStream: ExtractedStream? = null
    private var activeVideoUrl: String? = null
    private var activeVideoTitle: String = ""
    private val playedStack = ArrayDeque<Pair<String, String>>()
    private var isGoingToPrevious = false
    private var activeVideoStartedAtMs: Long = 0L
    private var activeVideoEnded: Boolean = false

    private var currentLibKey = LocalLibrary.KEY_HISTORY
    private var currentTab = TAB_HOME
    private var currentScreen: ScreenState = ScreenState.HomeTrending()
    private val backStack = ArrayDeque<ScreenState>()
    private val homeBackStack = ArrayDeque<ScreenState>()
    private var liveFilterMode = 0 // 0=All, 1=Hide Live, 2=Only Live
    private var autoAudioOnLive = false

    private var isHomeSearchMode = false
    private var lastSearchQuery = ""
    private var cachedTrendingItems: List<VideoCard> = emptyList()
    private var cachedTrendingStatus: String = DEFAULT_TRENDING_STATUS
    private var cachedSearchItems: List<VideoCard> = emptyList()
    private var cachedSearchStatus: String = ""
    private var homeTrendingScrollState: Parcelable? = null
    private var homeSearchScrollState: Parcelable? = null
    private val sessionShownTrendingKeys = HashSet<String>()

    private var suggestionJob: Job? = null
    private var homeLoadJob: Job? = null
    private var homeCategory = CAT_ALL
    private var homeDirty = false
    private var decodeRetryUrl: String? = null
    private var pendingStartMs = 0L
    private var tvVideoStats: TextView? = null
    private val categoryChips = mutableListOf<TextView>()
    private data class Feed(val items: List<VideoCard>, val status: String, val scroll: Parcelable?)
    private val feedCache = mutableMapOf<Int, Feed>()
    private var selectedFollowUrl: String? = null
    private val followPages = java.util.concurrent.ConcurrentHashMap<String, ChannelPage>()
    private var followStrip: android.widget.HorizontalScrollView? = null
    private var channelRow: LinearLayout? = null
    private var followJob: Job? = null
    private var isFullscreen = false
    private var isInBackground = false
    private var noticeView: TextView? = null
    private var holdingSpeed = false
    private var gestureBadge: TextView? = null
    private var extractJob: Job? = null
    private var abLoopJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var suppressSuggestionWatcher = false

    private var repeatMode = Player.REPEAT_MODE_OFF
    private var isAudioOnly = false
    private var audioOnlyFromLive = false
    private var selectedSubtitle: SubtitleOption? = null
    private var repeatPointAMs: Long? = null
    private var repeatPointBMs: Long? = null
    private var sleepUntilMs: Long = 0L
    private var sleepAtEndOfVideo = false
    private var selectedQualityLabel: String? = null
    private var isLoadingMoreHome = false
    private var isLoadingMoreRelated = false
    private var homeMorePageIndex = 0
    private var relatedMorePageIndex = 0
    private val currentRelatedItems = mutableListOf<VideoCard>()
    private val sessionPlayedKeys = HashSet<String>()
    private var leftSeekAccumSec = 0
    private var rightSeekAccumSec = 0
    private var seekBadgeResetJob: Job? = null
    private var transitionHideJob: Job? = null
    private val fallbackQueries = listOf(
        "nhạc remix hot việt nam",
        "hoodtrap playlist",
        "nhạc chill lofi việt",
        "phonk sped up",
        "nhạc trẻ thịnh hành",
        "gaming montage music",
        "hip hop vietnam",
        "electronic energy mix"
    )

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val c = controller ?: return
            when (intent?.action) {
                ACTION_PIP_REW10 -> c.seekTo((c.currentPosition - 10_000L).coerceAtLeast(0L))
                ACTION_PIP_PLAY_PAUSE -> if (c.isPlaying) c.pause() else c.play()
                ACTION_PIP_FF10 -> {
                    val d = c.duration
                    val next = c.currentPosition + 10_000L
                    c.seekTo(if (d > 0L) next.coerceAtMost(d) else next)
                }
            }
            if (isInPictureInPictureMode) {
                runCatching { setPictureInPictureParams(buildPipParams()) }
            }
        }
    }

    private fun updateKeepScreenOn() {
        val mainPlaying = controller?.isPlaying == true && !isAudioOnly &&
            (currentTab == TAB_PLAYER || isInPictureInPictureMode)
        val shortPlaying = shortsPlayer?.isPlaying == true && currentTab == TAB_SHORTS
        if (mainPlaying || shortPlaying) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun buildPipParams(): PictureInPictureParams {
        val isPlaying = controller?.isPlaying == true
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        fun pi(action: String, reqCode: Int): PendingIntent {
            val intent = Intent(action).setPackage(packageName)
            return PendingIntent.getBroadcast(this, reqCode, intent, flags)
        }

        val actions = listOf(
            RemoteAction(
                Icon.createWithResource(this, R.drawable.ic_pip_rew10),
                "Lùi 10s",
                "Tua lùi 10 giây",
                pi(ACTION_PIP_REW10, 101)
            ),
            RemoteAction(
                Icon.createWithResource(this, if (isPlaying) R.drawable.ic_pip_pause else R.drawable.ic_pip_play),
                if (isPlaying) "Tạm dừng" else "Phát",
                if (isPlaying) "Tạm dừng video" else "Phát video",
                pi(ACTION_PIP_PLAY_PAUSE, 102)
            ),
            RemoteAction(
                Icon.createWithResource(this, R.drawable.ic_pip_ff10),
                "Tới 10s",
                "Tua tới 10 giây",
                pi(ACTION_PIP_FF10, 103)
            )
        )

        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .setActions(actions)
            .build()
    }

    private var pipReceiverRegistered = false
    private var activePlaylistName: String? = null
    private var currentShortPos: Int = -1
    private var currentShortFallbackUrl: String = ""
    private var shortTriedFallback: Boolean = false
    private var shortPrefetchedForPos: Int = -1

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updateKeepScreenOn()
            updateMiniPlayerUi()
            if (isInPictureInPictureMode) {
                runCatching { setPictureInPictureParams(buildPipParams()) }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // Bộ giải mã đôi khi lỗi ở video đầu tiên: tự chuẩn bị lại 1 lần cho mỗi video
            val decodeError = error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
            val active = controller
            if (decodeError && active != null && decodeRetryUrl != activeVideoUrl) {
                decodeRetryUrl = activeVideoUrl
                active.prepare()
                active.play()
                return
            }
            binding.tvErrorBanner.text = "Lỗi phát [${error.errorCodeName}]: ${error.message ?: "Không rõ lỗi"}"
            binding.tvErrorBanner.visibility = View.VISIBLE
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    if (binding.tvErrorBanner.visibility != View.VISIBLE && currentStream == null) {
                        binding.tvStatus.text = "Đang tải luồng video..."
                        binding.tvStatus.visibility = View.VISIBLE
                    }
                }
                Player.STATE_READY -> {
                    binding.tvErrorBanner.visibility = View.GONE
                    val title = controller?.mediaMetadata?.title?.toString()
                    updateMiniPlayerUi()
                    if (!title.isNullOrBlank()) {
                        binding.tvStatus.text = title
                        binding.tvStatus.visibility = View.VISIBLE
                        binding.tvPlayerTopTitle.text = title
                    }
                }
                Player.STATE_ENDED -> {
                    activeVideoEnded = true
                    if (sleepAtEndOfVideo) {
                        cancelSleepTimer(resetLabel = true)
                        if (repeatMode == Player.REPEAT_MODE_ONE) {
                            repeatMode = Player.REPEAT_MODE_OFF
                            controller?.repeatMode = Player.REPEAT_MODE_OFF
                            updateSettingsHint()
                        }
                        controller?.pause()
                        showNotice("Đã dừng phát khi hết video")
                    } else if (repeatMode != Player.REPEAT_MODE_ONE && currentStream?.isLive != true) {
                        playNextRelatedVideo()
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pipFilter = IntentFilter().apply {
            addAction(ACTION_PIP_REW10)
            addAction(ACTION_PIP_PLAY_PAUSE)
            addAction(ACTION_PIP_FF10)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(pipActionReceiver, pipFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(pipActionReceiver, pipFilter)
        }
        pipReceiverRegistered = true
        PlaybackService.onSkipNext = { playNextRelatedVideo() }
        PlaybackService.onSkipPrevious = { playPreviousVideo() }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        listOf<View>(
            binding.btnLike,
            binding.btnSave,
            binding.btnDownload,
            binding.btnRefreshHome,
            binding.btnBackHome,
            binding.chipSpeed075,
            binding.chipSpeed100,
            binding.chipSpeed125,
            binding.chipSpeed150,
            binding.chipSpeed200
        ).forEach { it.animeTap() }

        library = LocalLibrary(this)
        recoEngine = RecommendationEngine(this)
        accountSync = AccountSyncManager(this)
        val livePrefs = getSharedPreferences("tgy_live_prefs", Context.MODE_PRIVATE)
        liveFilterMode = livePrefs.getInt("live_filter_mode", 0)
        autoAudioOnLive = livePrefs.getBoolean("auto_audio_on_live", false)
        requestNotificationPermissionIfNeeded()

        setupWindowInsets()
        setupLists()
        setupNavigation()
        setupSearch()
        setupPlayerControls()
        setupBufferingSpinner()
        setupFullscreenButton()
        setupLibraryControls()
        setupShorts()
        setupMiniPlayerAndScrubPreview()
        setupRelatedPaging()
        setupBackNavigation()
        applyNormalPlayerHeight()
        updateBackButtonsVisibility()

        updateAccountButtonUi()
        if (accountSync.isLinked()) scheduleCloudSync(delayMs = 800L, silent = true)
        loadTrending(isRefresh = false)
        handleIncomingShare(intent)

        if (savedInstanceState == null && !hasShownLaunchSplash) {
            hasShownLaunchSplash = true
            binding.launchSplashView.startAnimation {}
        } else {
            binding.launchSplashView.visibility = View.GONE
        }
    }

    override fun onStart() {
        super.onStart()
        isInBackground = false
        controller?.let { applyTrackPreferences(it) }
        val existing = controller
        if (existing != null && existing.isConnected) {
            binding.playerView.player = existing
            return
        }
        // Đang kết nối dở thì chờ tiếp, mất kết nối thì tạo lại
        val oldFuture = controllerFuture
        if (oldFuture != null) {
            if (!oldFuture.isDone) return
            existing?.removeListener(playerListener)
            controller = null
            MediaController.releaseFuture(oldFuture)
        }
        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture !== future) return@addListener
            val connected = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = connected
            connected.addListener(playerListener)
            binding.playerView.player = connected
            connected.repeatMode = if (repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            applyTrackPreferences(connected)
            applySpeedAndPitch()
            startAbLoopMonitor()

            val pending = pendingMediaItem
            if (pending != null) {
                pendingMediaItem = null
                connected.setMediaItem(pending, pendingStartMs)
                connected.prepare()
                connected.play()
                applySpeedAndPitch()
            }
        }, MoreExecutors.directExecutor())
    }

    override fun onStop() {
        super.onStop()
        // Chỉ gỡ khung hình; vẫn giữ controller để hết bài là tự qua bài khi chạy nền
        endHoldSpeed()
        binding.playerView.player = null
        isInBackground = true
        controller?.let { applyTrackPreferences(it) }
        Images.cache.evictAll()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) Images.cache.evictAll()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShare(intent)
    }

    private fun setupWindowInsets() {
        val homeHdrBaseTop = binding.homeHeader.paddingTop
        val homeHdrBaseLeft = binding.homeHeader.paddingLeft
        val homeHdrBaseRight = binding.homeHeader.paddingRight
        val homeHdrBaseBottom = binding.homeHeader.paddingBottom

        val libHdrBaseTop = binding.libraryHeader.paddingTop
        val libHdrBaseLeft = binding.libraryHeader.paddingLeft
        val libHdrBaseRight = binding.libraryHeader.paddingRight
        val libHdrBaseBottom = binding.libraryHeader.paddingBottom

        val playerTopBaseTop = binding.playerTopBar.paddingTop
        val shortsTopBaseTop = binding.shortsTopBar.paddingTop
        val playerTopBaseLeft = binding.playerTopBar.paddingLeft
        val playerTopBaseRight = binding.playerTopBar.paddingRight
        val playerTopBaseBottom = binding.playerTopBar.paddingBottom

        val navBaseLeft = binding.bottomNav.paddingLeft
        val navBaseTop = binding.bottomNav.paddingTop
        val navBaseRight = binding.bottomNav.paddingRight
        val navBaseBottom = binding.bottomNav.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { _, insets ->
            if (isInPictureInPictureMode) {
                binding.rootLayout.setPadding(0, 0, 0, 0)
                binding.mainContent.setPadding(0, 0, 0, 0)
                return@setOnApplyWindowInsetsListener WindowInsetsCompat.CONSUMED
            }

            if (isFullscreen) {
                binding.rootLayout.setPadding(0, 0, 0, 0)
                binding.mainContent.setPadding(0, 0, 0, 0)
                binding.bottomNav.visibility = View.GONE
                return@setOnApplyWindowInsetsListener WindowInsetsCompat.CONSUMED
            }

            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val imeOpen = insets.isVisible(WindowInsetsCompat.Type.ime()) && ime.bottom > bars.bottom

            binding.rootLayout.setPadding(bars.left, 0, bars.right, 0)

            binding.homeHeader.setPadding(
                homeHdrBaseLeft, homeHdrBaseTop + bars.top, homeHdrBaseRight, homeHdrBaseBottom
            )
            binding.libraryHeader.setPadding(
                libHdrBaseLeft, libHdrBaseTop + bars.top, libHdrBaseRight, libHdrBaseBottom
            )
            binding.shortsTopBar.setPadding(binding.shortsTopBar.paddingLeft, shortsTopBaseTop + bars.top, binding.shortsTopBar.paddingRight, binding.shortsTopBar.paddingBottom)
            binding.playerTopBar.setPadding(
                playerTopBaseLeft, playerTopBaseTop + bars.top, playerTopBaseRight, playerTopBaseBottom
            )

            if (imeOpen) {
                binding.bottomNav.visibility = View.GONE
                binding.mainContent.setPadding(0, 0, 0, ime.bottom)
            } else {
                binding.bottomNav.visibility = View.VISIBLE
                binding.mainContent.setPadding(0, 0, 0, 0)
                binding.bottomNav.setPadding(
                    navBaseLeft, navBaseTop, navBaseRight, navBaseBottom + bars.bottom
                )
            }
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isFullscreen) {
                    setFullscreen(false)
                } else if (!handleBackAction()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        binding.btnBackHome.setOnClickListener { handleHomeBackAction() }
        binding.btnBackPlayer.setOnClickListener { navigateToHomeKeepingPlayback() }
        binding.btnBackLibrary.setOnClickListener { handleBackAction() }
    }

    private fun navigateToHomeKeepingPlayback() {
        val target = if (isHomeSearchMode && lastSearchQuery.isNotBlank()) {
            ScreenState.HomeSearch(lastSearchQuery, cachedSearchItems, cachedSearchStatus, homeSearchScrollState)
        } else {
            ScreenState.HomeTrending(cachedTrendingItems, cachedTrendingStatus, homeTrendingScrollState)
        }
        switchTab(TAB_HOME)
        currentScreen = target
        val scroll = if (isHomeSearchMode) homeSearchScrollState else homeTrendingScrollState
        restoreScrollState(binding.rvHome, scroll)
        updateBackButtonsVisibility()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }
    }

    private fun applyLiveFilter(items: List<VideoCard>): List<VideoCard> {
        return when (liveFilterMode) {
            1 -> items.filter { !it.isLive }
            2 -> items.filter { it.isLive }
            else -> items
        }
    }

    private fun saveLivePrefs() {
        getSharedPreferences("tgy_live_prefs", Context.MODE_PRIVATE).edit()
            .putInt("live_filter_mode", liveFilterMode)
            .putBoolean("auto_audio_on_live", autoAudioOnLive)
            .apply()
    }

    private fun handleHomeBackAction(): Boolean {
        if (binding.etSearch.isPopupShowing) {
            binding.etSearch.dismissDropDown()
            return true
        }
        if (homeBackStack.isNotEmpty()) {
            val prev = homeBackStack.removeLast()
            restoreScreenState(prev)
            return true
        }
        if (isHomeSearchMode) {
            restoreScreenState(
                ScreenState.HomeTrending(
                    items = cachedTrendingItems,
                    statusText = cachedTrendingStatus,
                    scrollState = homeTrendingScrollState
                )
            )
            return true
        }
        return false
    }

    private fun handleBackAction(): Boolean {
        if (binding.etSearch.isPopupShowing) {
            binding.etSearch.dismissDropDown()
            return true
        }

        if (currentTab == TAB_PLAYER) {
            navigateToHomeKeepingPlayback()
            return true
        }

        if (backStack.isNotEmpty()) {
            val prev = backStack.removeLast()
            restoreScreenState(prev)
            return true
        }

        if (currentTab != TAB_HOME || isHomeSearchMode) {
            restoreScreenState(
                ScreenState.HomeTrending(
                    items = cachedTrendingItems,
                    statusText = cachedTrendingStatus,
                    scrollState = homeTrendingScrollState
                )
            )
            return true
        }

        return false
    }

    private fun isSameRoute(a: ScreenState, b: ScreenState): Boolean {
        return when {
            a is ScreenState.HomeTrending && b is ScreenState.HomeTrending -> true
            a is ScreenState.HomeSearch && b is ScreenState.HomeSearch ->
                a.query.equals(b.query, ignoreCase = true)
            a is ScreenState.Player && b is ScreenState.Player ->
                a.videoUrl.isNotBlank() &&
                    YouTubeUrlUtils.dedupKey(a.videoUrl) == YouTubeUrlUtils.dedupKey(b.videoUrl)
            a is ScreenState.Library && b is ScreenState.Library ->
                a.libKey == b.libKey
            else -> false
        }
    }

    private fun snapshotCurrentScreen(): ScreenState {
        return when (currentTab) {
            TAB_HOME -> {
                val scroll = binding.rvHome.layoutManager?.onSaveInstanceState()
                if (isHomeSearchMode && lastSearchQuery.isNotBlank()) {
                    homeSearchScrollState = scroll
                    ScreenState.HomeSearch(
                        query = lastSearchQuery,
                        items = cachedSearchItems,
                        statusText = cachedSearchStatus,
                        scrollState = scroll
                    )
                } else {
                    homeTrendingScrollState = scroll
                    ScreenState.HomeTrending(
                        items = cachedTrendingItems,
                        statusText = cachedTrendingStatus,
                        scrollState = scroll
                    )
                }
            }
            TAB_PLAYER -> {
                val url = activeVideoUrl.orEmpty()
                ScreenState.Player(
                    videoUrl = url,
                    titleSnapshot = activeVideoTitle
                )
            }
            else -> {
                val scroll = binding.rvLibrary.layoutManager?.onSaveInstanceState()
                ScreenState.Library(libKey = currentLibKey, scrollState = scroll)
            }
        }
    }

    private fun pushCurrentStateBefore(target: ScreenState) {
        val snap = snapshotCurrentScreen()
        // Không đẩy màn Player rỗng (khi người dùng chưa phát video nào) vào lịch sử quay lại
        if (snap is ScreenState.Player && snap.videoUrl.isBlank()) return
        if (isSameRoute(snap, target)) return

        val top = backStack.lastOrNull()
        if (top != null && isSameRoute(top, snap)) {
            backStack.removeLast()
        }
        backStack.addLast(snap)
        while (backStack.size > MAX_BACK_STACK) {
            backStack.removeFirst()
        }
    }

    private fun restoreScreenState(state: ScreenState) {
        cancelSuggestions()
        when (state) {
            is ScreenState.HomeTrending -> {
                homeLoadJob?.cancel()
                isHomeSearchMode = false
                currentScreen = state
                setSearchTextSilently("")
                switchTab(TAB_HOME)
                if (state.items.isNotEmpty()) {
                    cachedTrendingItems = state.items
                    cachedTrendingStatus = state.statusText
                    renderHomeList(state.items, state.statusText, showEmptyCooldown = false)
                    restoreScrollState(binding.rvHome, state.scrollState)
                } else if (cachedTrendingItems.isNotEmpty()) {
                    renderHomeList(cachedTrendingItems, cachedTrendingStatus, showEmptyCooldown = false)
                    restoreScrollState(binding.rvHome, homeTrendingScrollState)
                } else {
                    loadTrending(isRefresh = false)
                }
            }
            is ScreenState.HomeSearch -> {
                homeLoadJob?.cancel()
                isHomeSearchMode = true
                lastSearchQuery = state.query
                currentScreen = state
                setSearchTextSilently(state.query)
                switchTab(TAB_HOME)
                if (state.items.isNotEmpty()) {
                    cachedSearchItems = state.items
                    cachedSearchStatus = state.statusText
                    renderHomeList(state.items, state.statusText, showEmptyCooldown = false)
                    restoreScrollState(binding.rvHome, state.scrollState)
                } else {
                    performSearch(state.query, pushHistory = false, forceRefresh = true)
                }
            }
            is ScreenState.Player -> {
                switchTab(TAB_PLAYER)
                val sameActive = state.videoUrl.isNotBlank() &&
                    !activeVideoUrl.isNullOrBlank() &&
                    YouTubeUrlUtils.dedupKey(state.videoUrl) == YouTubeUrlUtils.dedupKey(activeVideoUrl.orEmpty())
                if (sameActive) {
                    currentScreen = state
                } else if (state.videoUrl.isNotBlank()) {
                    loadAndPlay(state.videoUrl, pushHistory = false, titleHint = state.titleSnapshot)
                } else {
                    currentScreen = state
                }
            }
            is ScreenState.Library -> {
                currentScreen = state
                switchTab(TAB_LIBRARY)
                refreshLibrary(state.libKey, pushHistory = false)
                restoreScrollState(binding.rvLibrary, state.scrollState)
            }
        }
        updateBackButtonsVisibility()
    }

    private fun restoreScrollState(rv: androidx.recyclerview.widget.RecyclerView, state: Parcelable?) {
        if (state == null) return
        rv.post {
            rv.layoutManager?.onRestoreInstanceState(state)
        }
    }

    private fun updateBackButtonsVisibility() {
        val showHomeBack = isHomeSearchMode || homeBackStack.isNotEmpty()
        binding.btnBackHome.visibility = if (showHomeBack) View.VISIBLE else View.GONE
    }

    private fun handleIncomingShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            val extractedUrl = YouTubeUrlUtils.extractFirstYouTubeUrl(sharedText)
            if (extractedUrl != null) {
                openVideo(extractedUrl, pushHistory = true)
            } else if (!sharedText.isNullOrBlank()) {
                Toast.makeText(this, "Không tìm thấy link YouTube hợp lệ trong nội dung chia sẻ", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun setupCategoryChips() {
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(px(14), px(4), px(14), px(4))
        }
        listOf("Tất cả", "Âm nhạc", "Trò chơi", "Phát trực tiếp", "Đang theo dõi").forEachIndexed { index, name ->
            val chip = TextView(this).apply {
                text = name
                textSize = 12.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(px(14), px(7), px(14), px(7))
                setOnClickListener { selectCategory(index) }
            }
            row.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(8) })
            categoryChips.add(chip)
        }
        val scroller = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        val header = binding.tvHomeStatus.parent as View
        binding.tabHome.addView(scroller, binding.tabHome.indexOfChild(header), LinearLayout.LayoutParams(-1, -2))
        updateCategoryChips()
    }

    private fun updateCategoryChips() {
        categoryChips.forEachIndexed { i, chip -> styleChip(chip, i == homeCategory) }
        updateFollowStrip()
    }

    private fun selectCategory(index: Int) {
        if (index == homeCategory && !isHomeSearchMode) return
        if (!isHomeSearchMode && homeAdapter.currentItems().isNotEmpty()) {
            feedCache[homeCategory] = Feed(
                homeAdapter.currentItems(),
                binding.tvHomeStatus.text.toString(),
                binding.rvHome.layoutManager?.onSaveInstanceState()
            )
        }
        homeCategory = index
        updateCategoryChips()
        cancelSuggestions()
        setSearchTextSilently("")
        homeMorePageIndex = 0
        homeLoadJob?.cancel()
        if (homeDirty) {
            feedCache.clear()
            homeDirty = false
        }
        val cached = feedCache[index]
        if (cached == null) {
            homeAdapter.submitList(emptyList())
            loadTrending(isRefresh = false)
            return
        }
        isHomeSearchMode = false
        cachedTrendingItems = cached.items
        cachedTrendingStatus = cached.status
        homeTrendingScrollState = cached.scroll
        currentScreen = ScreenState.HomeTrending(cached.items, cached.status)
        updateBackButtonsVisibility()
        renderHomeList(cached.items, cached.status, showEmptyCooldown = false)
        binding.rvHome.scrollToPosition(0)
        cached.scroll?.let { binding.rvHome.layoutManager?.onRestoreInstanceState(it) }
    }

    /** "Phát trực tiếp" chỉ lấy live, các mục còn lại bỏ live. */
    private fun applyCategoryFilter(items: List<VideoCard>): List<VideoCard> =
        items.filter { it.isLive == (homeCategory == CAT_LIVE) }

    /** Lấy video nguồn cho mục đang chọn. */
    private suspend fun fetchFeed(category: Int): Result<List<VideoCard>> = coroutineScope {
        if (category == CAT_FOLLOW) {
            val follows = Follows.all(this@MainActivity)
            // Chưa theo dõi ai: hiện đề xuất chung
            if (follows.isEmpty()) return@coroutineScope fetchFeed(CAT_ALL)
            val selected = selectedFollowUrl
            val targets = if (selected == null) follows else follows.filter { it.url == selected }
            val lists = targets.map { f -> async { followPage(f.url)?.videos.orEmpty() } }.awaitAll()
            val items = (0 until (lists.maxOfOrNull { it.size } ?: 0))
                .flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
                .distinctBy { YouTubeUrlUtils.dedupKey(it.url) }
            updateFollowStrip()
            if (items.isEmpty()) Result.failure(IllegalStateException("Kênh chưa có video hoặc lỗi mạng"))
            else Result.success(items)
        } else {
            val queries = if (category == CAT_ALL) {
                (0..2).map { recoEngine.nextDiscoveryQuery(it, fallbackQueries) }.distinct()
            } else {
                CATEGORY_QUERIES[category].take(3)
            }
            val kioskId = when (category) {
                CAT_LIVE -> "live"
                CAT_GAME -> "trending_gaming"
                else -> "trending_music"
            }
            val fromKiosk = async { YouTubeExtractor.kiosk(kioskId) }
            val results = queries.map { q -> async { YouTubeExtractor.search(q) } }.awaitAll()
            val lists = results.map { it.getOrDefault(emptyList()) } + listOf(fromKiosk.await())
            val items = (0 until (lists.maxOfOrNull { it.size } ?: 0))
                .flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
                .distinctBy { YouTubeUrlUtils.dedupKey(it.url) }
            if (items.isEmpty()) results.first() else Result.success(items)
        }
    }

    private fun emptyStatus(category: Int) = when (category) {
        CAT_LIVE -> "Chưa tìm thấy video trực tiếp, bấm Làm mới thử lại"
        else -> "Chưa có video, bấm Làm mới thử lại"
    }

    private suspend fun fetchPromptPicks(): List<VideoCard> = coroutineScope {
        val (wanted, avoided) = recoEngine.parsePrompt()
        val lists = wanted.take(4)
            .map { q -> async { YouTubeExtractor.search(q).getOrDefault(emptyList()).filter { !it.isLive }.take(8) } }
            .awaitAll()
        // Xen kẽ đều giữa các từ khóa để từ nào cũng được lên đầu
        (0 until 8).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
            .filter { card -> avoided.none { card.title.lowercase().contains(it) || card.channel.lowercase().contains(it) } }
            .distinctBy { YouTubeUrlUtils.dedupKey(it.url) }
    }

    private fun setupLists() {
        homeAdapter = VideoAdapter(isLargeHomeCard = true) { item ->
            openVideo(item.url, titleHint = item.title, pushHistory = true)
        }
        relatedAdapter = VideoAdapter(isLargeHomeCard = false) { item ->
            openVideo(item.url, titleHint = item.title, pushHistory = true)
        }
        libraryAdapter = LibraryAdapter(
            onClick = { item ->
                if (item.url.startsWith(PLAYLIST_PREFIX)) {
                    activePlaylistName = item.url.removePrefix(PLAYLIST_PREFIX)
                    refreshLibrary(LocalLibrary.KEY_PLAYLISTS, pushHistory = false)
                } else {
                    openVideo(item.url, titleHint = item.title, pushHistory = true)
                }
            },
            onDelete = { item ->
                when {
                    item.url.startsWith(PLAYLIST_PREFIX) -> {
                        val plName = item.url.removePrefix(PLAYLIST_PREFIX)
                        AlertDialog.Builder(this)
                            .setTitle("Xóa playlist?")
                            .setMessage("Xóa playlist \"$plName\" khỏi thư viện TGY?")
                            .setPositiveButton("Xóa") { _, _ ->
                                library.deletePlaylist(plName)
                                scheduleCloudSync()
                                refreshLibrary(LocalLibrary.KEY_PLAYLISTS, pushHistory = false)
                            }
                            .setNegativeButton("Hủy", null)
                            .show()
                    }
                    currentLibKey == LocalLibrary.KEY_LOCAL_MUSIC -> {
                        library.hideLocalMusic(item.url)
                        Toast.makeText(this, "Đã ẩn khỏi TGY (file gốc trên máy vẫn giữ nguyên)", Toast.LENGTH_SHORT).show()
                        refreshLibrary(LocalLibrary.KEY_LOCAL_MUSIC, pushHistory = false)
                    }
                    currentLibKey == LocalLibrary.KEY_PLAYLISTS && activePlaylistName != null -> {
                        val plName = activePlaylistName!!
                        library.removeFromPlaylist(plName, item.url)
                        Toast.makeText(this, "Đã xóa khỏi \"$plName\"", Toast.LENGTH_SHORT).show()
                        scheduleCloudSync()
                        refreshLibrary(LocalLibrary.KEY_PLAYLISTS, pushHistory = false)
                    }
                    else -> {
                        library.removeFromKey(currentLibKey, item.url)
                        Toast.makeText(this, "Đã xóa khỏi danh sách", Toast.LENGTH_SHORT).show()
                        scheduleCloudSync()
                        refreshLibrary(currentLibKey, pushHistory = false)
                    }
                }
            }
        )

        setupCategoryChips()
        VideoAdapter.onChannelClick = { showChannel(it.channelUrl, it.channel) }
        Follows.schedule(this)
        binding.rvHome.layoutManager = LinearLayoutManager(this)
        binding.rvHome.adapter = homeAdapter

        binding.rvRelated.layoutManager = LinearLayoutManager(this)
        binding.rvRelated.adapter = relatedAdapter

        binding.rvLibrary.layoutManager = LinearLayoutManager(this)
        binding.rvLibrary.adapter = libraryAdapter

        binding.rvHome.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || isLoadingMoreHome) return
                val lm = rv.layoutManager as? LinearLayoutManager ?: return
                val total = lm.itemCount
                val lastVisible = lm.findLastVisibleItemPosition()
                if (total > 0 && lastVisible >= total - 4) {
                    loadMoreHomeVideos()
                }
            }
        })

        binding.rvRelated.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || isLoadingMoreRelated) return
                val lm = rv.layoutManager as? LinearLayoutManager ?: return
                val total = lm.itemCount
                val lastVisible = lm.findLastVisibleItemPosition()
                if (total > 0 && lastVisible >= total - 3) {
                    loadMoreRelatedVideos()
                }
            }
        })
    }

    private fun setupRelatedPaging() {
        binding.controlsContainer.setOnScrollChangeListener { v, _, y, _, oldY ->
            val content = (v as ViewGroup).getChildAt(0)
            if (y > oldY && !isLoadingMoreRelated && currentStream != null &&
                content.height - v.height - y < dp(400)) loadMoreRelatedVideos()
        }
    }

    private fun loadMoreHomeVideos() {
        if (!isHomeSearchMode && homeCategory == CAT_FOLLOW) return
        isLoadingMoreHome = true
        val existingKeys = homeAdapter.currentItems().map { YouTubeUrlUtils.dedupKey(it.url) }.toHashSet()
        val query = if (isHomeSearchMode && lastSearchQuery.isNotBlank()) {
            val suffix = listOf("remix", "mix", "2026", "live", "playlist")[homeMorePageIndex % 5]
            "$lastSearchQuery $suffix"
        } else if (homeCategory != CAT_ALL) {
            val queries = CATEGORY_QUERIES[homeCategory]
            queries[(homeMorePageIndex + 2) % queries.size]
        } else {
            recoEngine.nextDiscoveryQuery(homeMorePageIndex, fallbackQueries)
        }
        homeMorePageIndex++
        val startSearchMode = isHomeSearchMode
        val startQuery = lastSearchQuery
        val startCategory = homeCategory
        lifecycleScope.launch {
            YouTubeExtractor.search(query).onSuccess { list ->
                val filtered = library.filterFeed(list, hideRecent24h = false)
                val ranked = recoEngine.rankCandidates(filtered.items.filter { existingKeys.add(YouTubeUrlUtils.dedupKey(it.url)) }, homeMorePageIndex)
                val fresh = if (startSearchMode) applyLiveFilter(ranked) else applyCategoryFilter(ranked)
                if (startSearchMode == isHomeSearchMode && startQuery == lastSearchQuery && startCategory == homeCategory && fresh.isNotEmpty()) {
                    homeAdapter.appendItems(fresh)
                    if (isHomeSearchMode) {
                        cachedSearchItems = homeAdapter.currentItems()
                    } else {
                        cachedTrendingItems = homeAdapter.currentItems()
                    }
                }
            }
            isLoadingMoreHome = false
        }
    }

    private fun loadMoreRelatedVideos() {
        isLoadingMoreRelated = true
        val stream = currentStream
        val excludeKey = stream?.videoId ?: activeVideoUrl?.let { YouTubeUrlUtils.dedupKey(it) }
        val existingKeys = currentRelatedItems.map { YouTubeUrlUtils.dedupKey(it.url) }.toHashSet()
        if (!excludeKey.isNullOrBlank()) existingKeys.add(excludeKey)

        val query = when {
            relatedMorePageIndex % 2 == 0 -> recoEngine.nextDiscoveryQuery(relatedMorePageIndex, fallbackQueries)
            stream != null && stream.channel.isNotBlank() -> stream.channel
            else -> fallbackQueries[relatedMorePageIndex % fallbackQueries.size]
        }
        relatedMorePageIndex++
        val startVideoUrl = activeVideoUrl

        lifecycleScope.launch {
            try {
                YouTubeExtractor.search(query).onSuccess { list ->
                    val filtered = library.filterFeed(list, excludeKey = excludeKey, hideRecent24h = false)
                    val fresh = filtered.items.filter { existingKeys.add(YouTubeUrlUtils.dedupKey(it.url)) }
                    if (startVideoUrl == activeVideoUrl && fresh.isNotEmpty()) {
                        currentRelatedItems.addAll(fresh)
                        relatedAdapter.appendItems(fresh)
                    }
                }
            } finally {
                isLoadingMoreRelated = false
            }
        }
    }

    private fun playPreviousVideo() {
        val previous = playedStack.removeLastOrNull()
        if (previous == null) {
            controller?.seekTo(0L)
            return
        }
        isGoingToPrevious = true
        loadAndPlay(previous.first, pushHistory = false, titleHint = previous.second)
    }

    override fun onResume() {
        super.onResume()
        updateKeepScreenOn()
    }

    override fun onPause() {
        if (!isInPictureInPictureMode) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        super.onPause()
    }

    override fun onDestroy() {
        PlaybackService.onSkipNext = null
        PlaybackService.onSkipPrevious = null
        abLoopJob?.cancel()
        abLoopJob = null
        shortsExtractJob?.cancel()
        shortsLoadJob?.cancel()
        shortsPlayer?.release()
        shortsPlayer = null
        shortsPlayerView = null
        controller?.removeListener(playerListener)
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        if (pipReceiverRegistered) {
            runCatching { unregisterReceiver(pipActionReceiver) }
            pipReceiverRegistered = false
        }
        super.onDestroy()
    }

    private fun playNextRelatedVideo() {
        val next = currentRelatedItems.firstOrNull {
            !sessionPlayedKeys.contains(YouTubeUrlUtils.dedupKey(it.url))
        } ?: currentRelatedItems.firstOrNull()

        if (next != null) {
            showNotice("Tự chuyển: ${next.title}")
            loadAndPlay(next.url, pushHistory = false, titleHint = next.title)
        } else {
            val q = fallbackQueries[relatedMorePageIndex % fallbackQueries.size]
            relatedMorePageIndex++
            val startVideoUrl = activeVideoUrl
            lifecycleScope.launch {
                YouTubeExtractor.search(q).onSuccess { results ->
                    if (startVideoUrl != activeVideoUrl) return@onSuccess
                    val currentKey = startVideoUrl?.let { YouTubeUrlUtils.dedupKey(it) }
                    val list = results.distinctBy { YouTubeUrlUtils.dedupKey(it.url) }
                        .filter { YouTubeUrlUtils.dedupKey(it.url) != currentKey }
                    val candidate = list.firstOrNull { !sessionPlayedKeys.contains(YouTubeUrlUtils.dedupKey(it.url)) }
                        ?: list.firstOrNull()
                    if (candidate != null) {
                        currentRelatedItems.addAll(list)
                        relatedAdapter.appendItems(list)
                        loadAndPlay(candidate.url, pushHistory = false, titleHint = candidate.title)
                    }
                }
            }
        }
    }

    private fun openVideo(url: String, titleHint: String = "", pushHistory: Boolean) {
        val normalized = YouTubeUrlUtils.normalizeUrl(url)
        val target = ScreenState.Player(videoUrl = normalized, titleSnapshot = titleHint)
        if (pushHistory) {
            pushCurrentStateBefore(target)
        }
        cancelSuggestions()
        binding.etSearch.dismissDropDown()
        switchTab(TAB_PLAYER)
        loadAndPlay(normalized, pushHistory = false, titleHint = titleHint)
        updateBackButtonsVisibility()
    }

    private fun setupNavigation() {
        binding.navHome.setOnClickListener {
            if (currentTab != TAB_HOME) {
                // Đang ở tab khác: quay về Trang chủ và giữ nguyên trạng thái/cuộn trước đó
                val target = if (isHomeSearchMode && lastSearchQuery.isNotBlank()) {
                    ScreenState.HomeSearch(lastSearchQuery, cachedSearchItems, cachedSearchStatus, homeSearchScrollState)
                } else {
                    ScreenState.HomeTrending(cachedTrendingItems, cachedTrendingStatus, homeTrendingScrollState)
                }
                pushCurrentStateBefore(target)
                switchTab(TAB_HOME)
                currentScreen = target
                val scroll = if (isHomeSearchMode) homeSearchScrollState else homeTrendingScrollState
                restoreScrollState(binding.rvHome, scroll)
                updateBackButtonsVisibility()
            } else {
                // Đang ở Trang chủ: lần 1 cuộn về đầu, lần 2 (đã ở đầu) mới Refresh
                if (binding.rvHome.canScrollVertically(-1)) {
                    binding.rvHome.smoothScrollToPosition(0)
                } else {
                    triggerQuickRefreshHome()
                }
            }
        }

        // Nhấn giữ nút Home = refresh nhanh ngay lập tức
        binding.navHome.setOnLongClickListener {
            if (currentTab != TAB_HOME) switchTab(TAB_HOME)
            triggerQuickRefreshHome()
            true
        }

        binding.navShorts.setOnClickListener {
            if (currentTab == TAB_SHORTS) {
                if (binding.vpShorts.currentItem > 0) binding.vpShorts.setCurrentItem(0, true)
                return@setOnClickListener
            }
            switchTab(TAB_SHORTS)
            updateBackButtonsVisibility()
        }

        binding.navPlayer.setOnClickListener {
            if (currentTab == TAB_PLAYER) return@setOnClickListener
            val target = ScreenState.Player(activeVideoUrl.orEmpty(), activeVideoTitle)
            pushCurrentStateBefore(target)
            switchTab(TAB_PLAYER)
            currentScreen = target
            updateBackButtonsVisibility()
        }

        binding.navLibrary.setOnClickListener {
            if (currentTab == TAB_LIBRARY) {
                if (binding.rvLibrary.canScrollVertically(-1)) {
                    binding.rvLibrary.smoothScrollToPosition(0)
                } else {
                    refreshLibrary(currentLibKey, pushHistory = false)
                }
                return@setOnClickListener
            }
            val target = ScreenState.Library(currentLibKey)
            pushCurrentStateBefore(target)
            switchTab(TAB_LIBRARY)
            refreshLibrary(currentLibKey, pushHistory = false)
            currentScreen = target
            updateBackButtonsVisibility()
        }
    }

    private fun switchTab(tab: Int, animate: Boolean = true) {
        if (tab != TAB_PLAYER && isFullscreen) setFullscreen(false)
        val fromTab = currentTab
        if (currentTab == TAB_HOME && tab != TAB_HOME) {
            val scroll = binding.rvHome.layoutManager?.onSaveInstanceState()
            if (isHomeSearchMode) homeSearchScrollState = scroll else homeTrendingScrollState = scroll
        }
        currentTab = tab
        updateKeepScreenOn()
        val pages = listOf(binding.tabHome, binding.tabShorts, binding.tabPlayer, binding.tabLibrary) // đúng thứ tự TAB_*
        pages.forEach {
            it.animate().cancel()
            it.translationX = 0f
            it.visibility = View.GONE
        }
        val incoming = pages[tab]
        incoming.visibility = View.VISIBLE
        val width = (incoming.parent as View).width.toFloat()
        if (animate && fromTab != tab && width > 0f && binding.launchSplashView.visibility != View.VISIBLE) {
            val outgoing = pages[fromTab]
            val dir = if (tab > fromTab) 1f else -1f
            val ease = android.view.animation.DecelerateInterpolator(1.8f)
            outgoing.visibility = View.VISIBLE
            incoming.translationX = dir * width
            incoming.animate().translationX(0f).setDuration(280L).setInterpolator(ease).start()
            outgoing.animate().translationX(-dir * width).setDuration(280L).setInterpolator(ease)
                .withEndAction {
                    outgoing.visibility = View.GONE
                    outgoing.translationX = 0f
                }.start()
        }
        if (tab == TAB_HOME && homeDirty && !isHomeSearchMode) {
            homeDirty = false
            feedCache.clear()
            binding.root.post { loadTrending(isRefresh = true) }
        }

        if (tab != TAB_HOME) {
            binding.etSearch.dismissDropDown()
            hideKeyboard()
        }

        val pinkSoft = ContextCompat.getColor(this, R.color.neon_pink_soft)
        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val inactive = ContextCompat.getColor(this, R.color.nav_inactive)

        fun styleNav(isActive: Boolean, pill: View, icon: android.widget.ImageView, label: TextView) {
            pill.setBackgroundResource(if (isActive) R.drawable.bg_nav_pill else android.R.color.transparent)
            ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(if (isActive) pinkSoft else inactive))
            label.setTextColor(if (isActive) textPrimary else inactive)
            label.setTypeface(null, if (isActive) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }

        if (tab != TAB_SHORTS) {
            shortsPlayer?.pause()
        } else {
            controller?.pause()
            if (!shortsLoadedOnce) {
                loadShortsFeed(shortsTopic)
            } else {
                playShortAt(binding.vpShorts.currentItem)
            }
        }
        styleNav(tab == TAB_HOME, binding.pillHome, binding.ivNavHome, binding.tvNavHome)
        styleNav(tab == TAB_SHORTS, binding.pillShorts, binding.ivNavShorts, binding.tvNavShorts)
        styleNav(tab == TAB_PLAYER, binding.pillPlayer, binding.ivNavPlayer, binding.tvNavPlayer)
        styleNav(tab == TAB_LIBRARY, binding.pillLibrary, binding.ivNavLibrary, binding.tvNavLibrary)
        updateMiniPlayerUi()
    }

    private fun setSearchTextSilently(text: String) {
        suppressSuggestionWatcher = true
        binding.etSearch.setText(text)
        binding.etSearch.setSelection(text.length)
        binding.btnClearSearch.visibility = if (text.isNotEmpty()) View.VISIBLE else View.GONE
        suppressSuggestionWatcher = false
    }

    private fun cancelSuggestions() {
        suggestionJob?.cancel()
        suggestionJob = null
        suggestionAdapter.clear()
        suggestionAdapter.notifyDataSetChanged()
        binding.etSearch.dismissDropDown()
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
                if (suppressSuggestionWatcher) return

                if (q.length < 2 || q.startsWith("http", true) || YouTubeUrlUtils.isYouTubeUrl(q)) {
                    cancelSuggestions()
                    return
                }
                suggestionJob?.cancel()
                suggestionJob = lifecycleScope.launch {
                    delay(300)
                    YouTubeExtractor.suggestions(q).onSuccess { list ->
                        if (
                            currentTab != TAB_HOME ||
                            !binding.etSearch.hasFocus() ||
                            binding.etSearch.text.toString().trim() != q
                        ) {
                            return@onSuccess
                        }
                        suggestionAdapter.clear()
                        if (list.isNotEmpty()) {
                            suggestionAdapter.addAll(list)
                            suggestionAdapter.notifyDataSetChanged()
                            binding.etSearch.showDropDown()
                        } else {
                            suggestionAdapter.notifyDataSetChanged()
                            binding.etSearch.dismissDropDown()
                        }
                    }
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        // Chữ X: xóa sạch chữ & đóng gợi ý, giữ focus + bật bàn phím để gõ từ mới ngay
        binding.btnClearSearch.setOnClickListener {
            cancelSuggestions()
            setSearchTextSilently("")
            binding.etSearch.requestFocus()
            showKeyboard(binding.etSearch)
        }

        // Nút Refresh góc phải (shortcut): làm mới ngay ở mọi vị trí cuộn
        binding.btnRefreshHome.setOnClickListener {
            triggerQuickRefreshHome()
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

    private fun triggerQuickRefreshHome() {
        binding.btnRefreshHome.animate().rotationBy(360f).setDuration(500L).setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
        if (isHomeSearchMode && lastSearchQuery.isNotBlank()) {
            performSearch(lastSearchQuery, pushHistory = false, forceRefresh = true)
        } else {
            isHomeSearchMode = false
            setSearchTextSilently("")
            loadTrending(isRefresh = true)
        }
    }

    private fun showKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.etSearch.windowToken, 0)
    }

    private fun performSearchOrPlay() {
        val input = binding.etSearch.text.toString().trim()
        if (input.isEmpty()) return
        cancelSuggestions()
        hideKeyboard()

        val extractedUrl = YouTubeUrlUtils.extractFirstYouTubeUrl(input)
        if (extractedUrl != null) {
            openVideo(extractedUrl, pushHistory = true)
            return
        }

        performSearch(input, pushHistory = true, forceRefresh = true)
    }

    private fun performSearch(query: String, pushHistory: Boolean, forceRefresh: Boolean) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return

        if (pushHistory) {
            val targetSearch = ScreenState.HomeSearch(query = cleanQuery)
            if (currentTab == TAB_HOME) {
                val snap = snapshotCurrentScreen()
                if (!isSameRoute(snap, targetSearch)) {
                    val topHome = homeBackStack.lastOrNull()
                    if (topHome != null && isSameRoute(topHome, snap)) {
                        homeBackStack.removeLast()
                    }
                    homeBackStack.addLast(snap)
                    while (homeBackStack.size > MAX_BACK_STACK) {
                        homeBackStack.removeFirst()
                    }
                }
            }
            pushCurrentStateBefore(targetSearch)
        }

        isHomeSearchMode = true
        lastSearchQuery = cleanQuery
        currentScreen = ScreenState.HomeSearch(query = cleanQuery)
        updateBackButtonsVisibility()

        if (!forceRefresh && cachedSearchItems.isNotEmpty()) {
            renderHomeList(cachedSearchItems, cachedSearchStatus, showEmptyCooldown = false)
            return
        }

        homeLoadJob?.cancel()
        binding.tvHomeEmpty.visibility = View.GONE
        binding.tvHomeStatus.text = "Đang tìm \"$cleanQuery\"..."

        homeLoadJob = lifecycleScope.launch {
            YouTubeExtractor.search(cleanQuery).onSuccess { rawItems ->
                // Tìm kiếm: CHỈ lọc trùng Tầng 1 (11 ký tự Video ID), KHÔNG ẩn video người dùng chủ động tìm
                val filteredBase = library.filterFeed(rawItems, hideRecent24h = false)
                val words = cleanQuery.lowercase()
                val partial = WatchProgress.keys(this@MainActivity)
                val resumeHits = library.getList(LocalLibrary.KEY_HISTORY).filter {
                    YouTubeUrlUtils.dedupKey(it.url) in partial &&
                        (it.title.lowercase().contains(words) || it.channel.lowercase().contains(words))
                }.take(3)
                val filtered = filteredBase.copy(
                    items = (resumeHits + applyLiveFilter(filteredBase.items))
                        .distinctBy { YouTubeUrlUtils.dedupKey(it.url) }
                )
                val statusText = if (filtered.removedDuplicateCount > 0) {
                    "Kết quả cho \"$cleanQuery\" (${filtered.items.size} • lọc ${filtered.removedDuplicateCount} trùng)"
                } else {
                    "Kết quả cho \"$cleanQuery\" (${filtered.items.size})"
                }
                cachedSearchItems = filtered.items
                cachedSearchStatus = statusText
                homeSearchScrollState = null
                currentScreen = ScreenState.HomeSearch(cleanQuery, filtered.items, statusText)
                renderHomeList(filtered.items, statusText, showEmptyCooldown = false)
                binding.rvHome.scrollToPosition(0)
            }.onFailure { err ->
                binding.tvHomeStatus.text = "Lỗi tìm kiếm: ${err.message}"
            }
        }
    }

    private fun loadTrending(isRefresh: Boolean) {
        homeLoadJob?.cancel()
        isHomeSearchMode = false
        if (isRefresh) followPages.clear()
        updateFollowStrip()
        currentScreen = ScreenState.HomeTrending()
        updateBackButtonsVisibility()

        binding.tvHomeEmpty.visibility = View.GONE
        binding.tvHomeStatus.text = if (isRefresh) "Đang làm mới đề xuất..." else "Đang tải video đề xuất..."

        homeLoadJob = lifecycleScope.launch {
            val category = homeCategory
            val promptPicks = if (category == CAT_ALL) async { fetchPromptPicks() } else null
            fetchFeed(category).onSuccess { rawItems ->
                val picks = library.filterFeed(promptPicks?.await().orEmpty(), hideRecent24h = true).items
                val showingFollows = category == CAT_FOLLOW && Follows.all(this@MainActivity).isNotEmpty()
                val filteredRaw = if (showingFollows) FeedFilterResult(rawItems) else library.filterFeed(
                    rawItems = rawItems,
                    hideRecent24h = true,
                    sessionShownKeys = if (isRefresh) sessionShownTrendingKeys else emptySet()
                )
                val filtered = filteredRaw.copy(
                    items = if (showingFollows) filteredRaw.items else addResumables(
                        applyCategoryFilter(mixPicks(picks, recoEngine.rankCandidates(filteredRaw.items, if (isRefresh) 1 else 0))),
                        category
                    )
                )
                sessionShownTrendingKeys.clear()
                for (card in filtered.items) {
                    sessionShownTrendingKeys.add(YouTubeUrlUtils.dedupKey(card.url))
                }

                val statusText = when {
                    filtered.items.isEmpty() && filtered.hiddenCount > 0 ->
                        "Đã ẩn hết đề xuất (${filtered.hiddenCount} video xem trong 24h)"
                    filtered.hiddenCount > 0 ->
                        "Đề xuất hôm nay (ẩn ${filtered.hiddenCount} video 24h)"
                    filtered.items.isEmpty() -> emptyStatus(category)
                    showingFollows -> followStatus()
                    else -> DEFAULT_TRENDING_STATUS
                }
                if (filtered.items.isNotEmpty()) feedCache[category] = Feed(filtered.items, statusText, null)
                cachedTrendingItems = filtered.items
                cachedTrendingStatus = statusText
                homeTrendingScrollState = null
                currentScreen = ScreenState.HomeTrending(filtered.items, statusText)
                renderHomeList(
                    items = filtered.items,
                    statusText = statusText,
                    showEmptyCooldown = rawItems.isNotEmpty() && filtered.items.isEmpty() && filtered.hiddenCount > 0
                )
                if (isRefresh) {
                    binding.rvHome.scrollToPosition(0)
                }
            }.onFailure { err ->
                binding.tvHomeStatus.text = "Không tải được đề xuất: ${err.message}"
            }
        }
    }

    /** Cứ 1 video theo prompt xen 2 video đề xuất thường. */
    private fun mixPicks(picks: List<VideoCard>, others: List<VideoCard>): List<VideoCard> {
        val a = ArrayDeque(picks)
        val b = ArrayDeque(others)
        val out = mutableListOf<VideoCard>()
        while (a.isNotEmpty() || b.isNotEmpty()) {
            a.removeFirstOrNull()?.let { out.add(it) }
            repeat(2) { b.removeFirstOrNull()?.let { out.add(it) } }
        }
        return out.distinctBy { YouTubeUrlUtils.dedupKey(it.url) }
    }

    /** Chèn tối đa 3 video đang xem dở vào đề xuất "Tất cả". */
    private fun addResumables(items: List<VideoCard>, category: Int): List<VideoCard> {
        if (category != CAT_ALL) return items
        val partial = WatchProgress.keys(this)
        val resume = library.getList(LocalLibrary.KEY_HISTORY)
            .filter { YouTubeUrlUtils.dedupKey(it.url) in partial }.take(3)
        val out = items.toMutableList()
        resume.forEachIndexed { i, card -> out.add(minOf(1 + i * 4, out.size), card) }
        return out.distinctBy { YouTubeUrlUtils.dedupKey(it.url) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private suspend fun followPage(url: String): ChannelPage? {
        followPages[url]?.let { return it }
        val page = YouTubeExtractor.channelVideos(url).getOrNull() ?: return null
        followPages[url] = page
        Follows.setAvatar(this, url, page.avatarUrl)
        return page
    }

    private fun followStatus(): String {
        val name = selectedFollowUrl?.let { url -> Follows.all(this).firstOrNull { it.url == url }?.name }
        return if (name == null) "Mới từ các kênh đang theo dõi" else "Mới nhất của $name"
    }

    /** Dải icon các kênh đang theo dõi. Bấm để xem riêng, bấm lần nữa để về tất cả. */
    private fun updateFollowStrip() {
        val follows = if (homeCategory == CAT_FOLLOW && !isHomeSearchMode) Follows.all(this) else emptyList()
        if (follows.isEmpty()) {
            followStrip?.visibility = View.GONE
            return
        }
        val strip = followStrip ?: android.widget.HorizontalScrollView(this).also {
            it.isHorizontalScrollBarEnabled = false
            it.addView(LinearLayout(this).apply { setPadding(dp(10), dp(4), dp(10), dp(4)) })
            val header = binding.tvHomeStatus.parent as View
            binding.tabHome.addView(it, binding.tabHome.indexOfChild(header), LinearLayout.LayoutParams(-1, -2))
            followStrip = it
        }
        strip.visibility = View.VISIBLE
        val row = strip.getChildAt(0) as LinearLayout
        row.removeAllViews()
        follows.sortedBy { it.name.lowercase() }.forEach { f ->
            val on = f.url == selectedFollowUrl
            val icon = android.widget.ImageView(this).apply { Avatar.load(this, f.avatar) }
            val ring = android.widget.FrameLayout(this).apply {
                setPadding(dp(3), dp(3), dp(3), dp(3))
                if (on) background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setStroke(dp(2), Color.parseColor("#FF3B9A"))
                }
                addView(icon, android.widget.FrameLayout.LayoutParams(-1, -1))
            }
            val name = TextView(this).apply {
                text = f.name
                textSize = 10.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = android.view.Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, if (on) R.color.text_primary else R.color.text_secondary))
            }
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                contentDescription = f.name
                addView(ring, LinearLayout.LayoutParams(dp(54), dp(54)))
                addView(name, LinearLayout.LayoutParams(-1, -2))
                setOnClickListener {
                    selectedFollowUrl = if (on) null else f.url
                    feedCache.remove(CAT_FOLLOW)
                    homeAdapter.submitList(emptyList())
                    loadTrending(isRefresh = false)
                }
            }
            row.addView(item, LinearLayout.LayoutParams(dp(68), -2))
        }
    }

    private fun onFollowsChanged() {
        val follows = Follows.all(this)
        if (follows.none { it.url == selectedFollowUrl }) selectedFollowUrl = null
        homeDirty = true
        feedCache.remove(CAT_FOLLOW)
        if (homeCategory == CAT_FOLLOW && !isHomeSearchMode) loadTrending(isRefresh = false)
        updateFollowStrip()
        currentStream?.let { if (channelRow?.visibility == View.VISIBLE) showChannelRow(it) }
    }

    /** Icon người đăng + nút Theo dõi / Hủy theo dõi dưới tên video. */
    private fun showChannelRow(stream: ExtractedStream) {
        if (stream.channelUrl.isBlank()) {
            channelRow?.visibility = View.GONE
            binding.tvPlayerChannel.visibility = View.VISIBLE
            return
        }
        val row = channelRow ?: LinearLayout(this).also {
            it.gravity = android.view.Gravity.CENTER_VERTICAL
            val meta = binding.playerMetaRow
            val parent = meta.parent as ViewGroup
            parent.addView(it, parent.indexOfChild(meta), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            channelRow = it
        }
        row.removeAllViews()
        row.visibility = View.VISIBLE
        binding.tvPlayerChannel.visibility = View.INVISIBLE
        val url = stream.channelUrl
        val open = View.OnClickListener { showChannel(url, stream.channel) }
        val icon = android.widget.ImageView(this).apply {
            Avatar.load(this, stream.channelAvatarUrl)
            contentDescription = stream.channel
            setOnClickListener(open)
        }
        val name = TextView(this).apply {
            text = stream.channel
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener(open)
        }
        val on = Follows.isFollowing(this, url)
        val button = TextView(this).apply {
            text = if (on) "Hủy theo dõi" else "Theo dõi"
            textSize = 12.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            styleChip(this, !on)
            setOnClickListener {
                if (Follows.isFollowing(this@MainActivity, url)) {
                    Follows.remove(this@MainActivity, url)
                    onFollowsChanged()
                } else {
                    Follows.put(this@MainActivity, url, stream.channel, emptyList(), stream.channelAvatarUrl)
                    requestNotificationPermissionIfNeeded()
                    onFollowsChanged()
                    // Ghi nhớ video đã có để chỉ báo video mới về sau
                    followJob = lifecycleScope.launch {
                        val page = followPage(url) ?: return@launch
                        if (Follows.isFollowing(this@MainActivity, url)) {
                            Follows.put(this@MainActivity, url, page.name, page.videos, page.avatarUrl)
                            updateFollowStrip()
                        }
                    }
                }
            }
        }
        row.addView(icon, LinearLayout.LayoutParams(dp(42), dp(42)))
        row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(button)
    }

    private fun showVideoStats(stream: ExtractedStream) {
        val view = tvVideoStats ?: TextView(this).also {
            val row = binding.playerMetaRow
            val parent = row.parent as android.view.ViewGroup
            it.textSize = 12.5f
            it.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            it.setBackgroundResource(R.drawable.bg_settings_row)
            it.setPadding(28, 22, 28, 22)
            parent.addView(it, parent.indexOfChild(row) + 1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16 })
            tvVideoStats = it
        }
        view.text = listOfNotNull(
            if (stream.viewCount >= 0) "👁 ${VideoAdapter.formatCount(stream.viewCount)}" else null,
            if (stream.likeCount >= 0) "👍 ${VideoAdapter.formatCount(stream.likeCount)}" else null
        ).joinToString("   ")
        view.setOnClickListener {
            if (stream.channelUrl.isNotBlank()) showChannel(stream.channelUrl, stream.channel)
        }
    }

    private fun showChannel(url: String, name: String) {
        val dialog = android.app.Dialog(this, R.style.Theme_TGY)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0A0F"))
            fitsSystemWindows = true
            setPadding(36, 36, 36, 0)
        }
        fun label(value: String, size: Float) = TextView(this).apply {
            text = value
            textSize = size
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setPadding(8, 16, 8, 16)
        }
        val header = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        header.addView(label("‹  ", 22f).apply { setOnClickListener { dialog.dismiss() } })
        val title = label(name, 17f)
        val avatar = android.widget.ImageView(this)
        Avatar.load(avatar, "")
        header.addView(avatar, LinearLayout.LayoutParams(dp(40), dp(40)))
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val follow = TextView(this).apply {
            textSize = 12.5f
            setPadding(36, 18, 36, 18)
            visibility = View.GONE
        }
        header.addView(follow)
        val status = label("Đang tải video của kênh...", 13f)
        val list = androidx.recyclerview.widget.RecyclerView(this)
        val adapter = VideoAdapter(isLargeHomeCard = true) {
            dialog.dismiss()
            openVideo(it.url, titleHint = it.title, pushHistory = true)
        }
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        root.addView(header)
        root.addView(status)
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(root)
        dialog.show()
        dialog.window?.setLayout(-1, -1)

        val job = lifecycleScope.launch {
            YouTubeExtractor.channelVideos(url).onSuccess { page ->
                title.text = page.name
                Avatar.load(avatar, page.avatarUrl)
                Follows.setAvatar(this@MainActivity, url, page.avatarUrl)
                status.text = "Mới nhất (${page.videos.size} video)"
                adapter.submitList(page.videos)
                fun paint() {
                    val on = Follows.isFollowing(this@MainActivity, url)
                    follow.text = if (on) "Đang theo dõi ✓" else "Theo dõi"
                    styleChip(follow, !on)
                }
                paint()
                follow.visibility = View.VISIBLE
                follow.setOnClickListener {
                    if (Follows.isFollowing(this@MainActivity, url)) {
                        Follows.remove(this@MainActivity, url)
                    } else {
                        Follows.put(this@MainActivity, url, page.name, page.videos, page.avatarUrl)
                        requestNotificationPermissionIfNeeded()
                    }
                    onFollowsChanged()
                    paint()
                }
            }.onFailure { status.text = "Không tải được kênh: ${it.message}" }
        }
        dialog.setOnDismissListener { job.cancel() }
    }

    private fun renderHomeList(
        items: List<VideoCard>,
        statusText: String,
        showEmptyCooldown: Boolean
    ) {
        binding.tvHomeStatus.text = statusText
        updateFollowStrip()
        homeAdapter.submitList(items)
        binding.tvHomeEmpty.visibility = if (showEmptyCooldown) View.VISIBLE else View.GONE
        binding.rvHome.visibility = if (showEmptyCooldown) View.GONE else View.VISIBLE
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
            val card = VideoCard(
                title = stream.title,
                url = stream.sourceUrl,
                channel = stream.channel,
                thumbnailUrl = stream.thumbnailUrl,
                durationSec = stream.durationSec,
                isLive = stream.isLive
            )
            val liked = library.toggle(LocalLibrary.KEY_LIKED, card)
            if (liked) recoEngine.recordPositiveSignal(card, 3.0f)
            scheduleCloudSync()
            styleLikeButton(liked)
            Toast.makeText(this, if (liked) "Đã thêm vào Đã thích" else "Đã bỏ thích", Toast.LENGTH_SHORT).show()
        }

        binding.btnSave.setOnClickListener {
            val stream = currentStream ?: return@setOnClickListener
            val card = VideoCard(
                title = stream.title,
                url = stream.sourceUrl,
                channel = stream.channel,
                thumbnailUrl = stream.thumbnailUrl,
                durationSec = stream.durationSec,
                isLive = stream.isLive
            )
            val saved = library.toggle(LocalLibrary.KEY_SAVED, card)
            if (saved) recoEngine.recordPositiveSignal(card, 2.5f)
            scheduleCloudSync()
            styleSaveButton(saved)
            Toast.makeText(this, if (saved) "Đã lưu vào Thư viện" else "Đã bỏ lưu", Toast.LENGTH_SHORT).show()
        }

        binding.btnDownload.setOnClickListener {
            val stream = currentStream ?: return@setOnClickListener
            downloadCurrentStream(stream)
        }

        binding.btnVideoSettings.setOnClickListener { showVideoSettingsDialog() }

        binding.btnSetA.setOnClickListener { setRepeatPointA() }
        binding.btnSetB.setOnClickListener { setRepeatPointB() }
        binding.btnClearAb.setOnClickListener { clearAbRepeat() }

        setupDoubleTapSeek()
        updateSettingsHint()
        updateAbRepeatUi()
    }

    /**
     * Cử chỉ trên khung video: chạm đôi để tua, đè mép phải để x2,
     * vuốt dọc nửa trái chỉnh độ sáng, nửa phải chỉnh âm lượng.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupDoubleTapSeek() {
        val audio = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop * 1.5f
        var dragging = false
        var dragIsBrightness = false
        var dragStartY = 0f
        var dragStartValue = 0f

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val active = controller ?: return false
                val width = binding.playerContainer.width
                if (width <= 0) return false
                val isLeft = e.x < width / 2f
                val deltaMs = if (isLeft) -10_000L else 10_000L
                val dur = active.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                val target = (active.currentPosition + deltaMs).coerceIn(0L, dur)
                active.seekTo(target)
                showSeekFeedback(isLeft)
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                val active = controller ?: return
                if (e.x < binding.playerView.width * 0.76f) return
                if (!active.isPlaying || active.isCurrentMediaItemLive) return
                holdingSpeed = true
                val pitch = if (syncPitch) currentSpeed else 1.0f
                active.playbackParameters = PlaybackParameters(2.0f, pitch)
                binding.playerView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                showGestureBadge("2x ▶▶")
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                val start = e1 ?: return false
                val height = binding.playerView.height
                if (holdingSpeed || height <= 0 || e2.pointerCount > 1) return false
                val w = binding.playerView.width
                if (isFullscreen && !dragging && start.x > w * 0.3f && start.x < w * 0.7f) {
                    val d = e2.y - start.y
                    if (abs(d) > 90f && abs(d) > abs(e2.x - start.x) && fsRelatedOpen != (d < 0)) toggleFullscreenRelated(d < 0)
                    return false
                }
                if (!dragging) {
                    val dy = abs(e2.y - start.y)
                    if (dy < slop || dy < abs(e2.x - start.x) * 1.5f) return false
                    dragging = true
                    dragIsBrightness = start.x < binding.playerView.width / 2f
                    dragStartY = e2.y
                    dragStartValue = if (dragIsBrightness) {
                        currentBrightness()
                    } else {
                        audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() /
                            audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                    }
                }
                val value = (dragStartValue + (dragStartY - e2.y) / (height * 0.85f)).coerceIn(0f, 1f)
                if (dragIsBrightness) {
                    val attrs = window.attributes
                    attrs.screenBrightness = value.coerceAtLeast(0.01f)
                    window.attributes = attrs
                    showGestureBadge("☀ Độ sáng ${(value * 100).roundToInt()}%")
                } else {
                    val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                    runCatching {
                        audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (value * max).roundToInt(), 0)
                    }
                    showGestureBadge("🔊 Âm lượng ${(value * 100).roundToInt()}%")
                }
                return true
            }
        })

        binding.playerView.setOnTouchListener { view, event ->
            val wasActive = dragging || holdingSpeed
            gestureDetector.onTouchEvent(event)
            val active = dragging || holdingSpeed
            if (active && !wasActive) {
                view.parent?.requestDisallowInterceptTouchEvent(true)
                // Hủy cú chạm của PlayerView để không bật/tắt thanh điều khiển
                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                view.onTouchEvent(cancel)
                cancel.recycle()
            }
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                dragging = false
                endHoldSpeed()
                hideGestureBadge()
            }
            active || wasActive
        }
    }

    private fun currentBrightness(): Float {
        val own = window.attributes.screenBrightness
        if (own >= 0f) return own
        val system = android.provider.Settings.System.getInt(
            contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128
        )
        return (system / 255f).coerceIn(0f, 1f)
    }

    private fun endHoldSpeed() {
        if (!holdingSpeed) return
        holdingSpeed = false
        applySpeedAndPitch()
    }

    private fun showGestureBadge(text: String) {
        val badge = gestureBadge ?: TextView(this).also {
            it.setBackgroundResource(R.drawable.bg_badge_duration)
            it.setTextColor(Color.WHITE)
            it.textSize = 14f
            it.setTypeface(null, android.graphics.Typeface.BOLD)
            it.setPadding(dp(14), dp(8), dp(14), dp(8))
            binding.playerContainer.addView(
                it,
                android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL)
                    .apply { topMargin = dp(16) }
            )
            gestureBadge = it
        }
        badge.text = text
        badge.visibility = View.VISIBLE
    }

    private fun hideGestureBadge() {
        gestureBadge?.visibility = View.GONE
    }

    /** Khung thông báo đen viền trắng neon. Không hiện đè lên game hay app khác. */
    private fun showNotice(text: String) {
        if (isInBackground || isInPictureInPictureMode) return
        val view = noticeView ?: TextView(this).also {
            it.background = android.graphics.drawable.LayerDrawable(
                arrayOf(
                    android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(22).toFloat()
                        setStroke(dp(4), Color.parseColor("#44FFFFFF"))
                    },
                    android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(20).toFloat()
                        setColor(Color.parseColor("#EE000000"))
                        setStroke(dp(1), Color.WHITE)
                    }
                )
            ).apply { setLayerInset(1, dp(2), dp(2), dp(2), dp(2)) }
            it.setTextColor(Color.WHITE)
            it.textSize = 12.5f
            it.maxLines = 1
            it.ellipsize = android.text.TextUtils.TruncateAt.END
            it.setPadding(dp(18), dp(10), dp(18), dp(10))
            binding.rootFrame.addView(
                it,
                android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL)
                    .apply { setMargins(dp(24), 0, dp(24), dp(96)) }
            )
            noticeView = it
        }
        view.text = text
        view.visibility = View.VISIBLE
        view.removeCallbacks(hideNotice)
        view.postDelayed(hideNotice, 2000L)
    }

    private val hideNotice = Runnable { noticeView?.visibility = View.GONE }

    private fun setupFullscreenButton() {
        binding.playerView.findViewById<android.widget.ImageButton>(R.id.btnFullscreen)
            ?.setOnClickListener { setFullscreen(!isFullscreen) }
        binding.playerView.findViewById<TextView>(R.id.btnFsSpeed)?.setOnClickListener {
            val steps = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
            val idx = steps.indexOfFirst { abs(it - currentSpeed) < 0.05f }
            val next = steps[(idx + 1) % steps.size]
            currentSpeed = next
            applySpeedAndPitch(); updateSpeedUi(); updateFsQuickBarUi()
            updateSpeedUi()
            updateFsQuickBarUi()
        }
        binding.playerView.findViewById<TextView>(R.id.btnFsPitch)?.setOnClickListener {
            syncPitch = !syncPitch
            binding.switchPitch.isChecked = syncPitch
            applySpeedAndPitch(); updateSpeedUi(); updateFsQuickBarUi()
            updateSpeedUi()
            updateFsQuickBarUi()
        }
        binding.playerView.findViewById<android.widget.ImageButton>(R.id.btnFsPip)?.setOnClickListener {
            setFullscreen(false)
            enterPip()
        }
        binding.playerView.findViewById<android.widget.ImageButton>(R.id.btnFsSettings)?.setOnClickListener {
            showVideoSettingsDialog()
        }
    }

    private fun setFullscreen(on: Boolean) {
        if (isFullscreen == on) return
        isFullscreen = on
        val bars = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        val others = listOf<View>(binding.playerTopBar, binding.controlsContainer, binding.playerDivider, binding.bottomNav)
        others.forEach { it.visibility = if (on) View.GONE else View.VISIBLE }
        if (!on) toggleFullscreenRelated(false)
        if (on) {
            val size = controller?.videoSize
            val vertical = size != null && size.height > size.width
            requestedOrientation = if (vertical) {
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            bars.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
            binding.rootLayout.setPadding(0, 0, 0, 0)
            binding.mainContent.setPadding(0, 0, 0, 0)
            val params = binding.playerContainer.layoutParams
            params.height = ViewGroup.LayoutParams.MATCH_PARENT
            binding.playerContainer.layoutParams = params
        } else {
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            bars.show(WindowInsetsCompat.Type.systemBars())
            applyNormalPlayerHeight()
            ViewCompat.requestApplyInsets(binding.rootLayout)
        }
        binding.playerView.findViewById<android.widget.ImageButton>(R.id.btnFullscreen)
            ?.setImageResource(if (on) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen)
        binding.playerView.findViewById<View>(R.id.fsQuickBar)?.visibility = if (on) View.VISIBLE else View.GONE
        updateFsQuickBarUi()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (currentTab == TAB_PLAYER && !isInPictureInPictureMode) {
            val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
            if (isLandscape && !isFullscreen) {
                setFullscreen(true)
                // vào full do xoay máy: để hệ thống xoay tiếp, dựng máy lại là thoát
                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                return
            } else if (!isLandscape && isFullscreen) {
                setFullscreen(false)
                return
            }
        }
        if (!isFullscreen && !isInPictureInPictureMode) {
            binding.playerContainer.post { if (!isFullscreen && !isInPictureInPictureMode) applyNormalPlayerHeight() }
        }
    }

    private fun showSeekFeedback(isLeft: Boolean) {
        if (isLeft) {
            leftSeekAccumSec += 10
            rightSeekAccumSec = 0
            binding.tvSeekLeftBadge.text = "« -${leftSeekAccumSec}s"
            binding.tvSeekLeftBadge.visibility = View.VISIBLE
            binding.tvSeekLeftBadge.animate().cancel()
            binding.tvSeekLeftBadge.alpha = 1f
            binding.tvSeekRightBadge.visibility = View.GONE
        } else {
            rightSeekAccumSec += 10
            leftSeekAccumSec = 0
            binding.tvSeekRightBadge.text = "+${rightSeekAccumSec}s »"
            binding.tvSeekRightBadge.visibility = View.VISIBLE
            binding.tvSeekRightBadge.animate().cancel()
            binding.tvSeekRightBadge.alpha = 1f
            binding.tvSeekLeftBadge.visibility = View.GONE
        }
        seekBadgeResetJob?.cancel()
        seekBadgeResetJob = lifecycleScope.launch {
            delay(650L)
            val target = if (isLeft) binding.tvSeekLeftBadge else binding.tvSeekRightBadge
            target.animate().alpha(0f).setDuration(220L).withEndAction {
                target.visibility = View.GONE
                leftSeekAccumSec = 0
                rightSeekAccumSec = 0
            }.start()
        }
    }

    private fun showVideoSettingsDialog() {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val root = layoutInflater.inflate(R.layout.dialog_video_settings, null)
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            setLayout(
                (resources.displayMetrics.widthPixels * 0.92f).toInt(),
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setGravity(android.view.Gravity.CENTER)
        }

        val groupPlayback = root.findViewById<android.widget.LinearLayout>(R.id.settingsGroupPlayback)
        val groupUtility = root.findViewById<android.widget.LinearLayout>(R.id.settingsGroupUtility)
        val badgesById = mutableMapOf<String, android.widget.TextView>()

        var isDismissing = false
        val dismissAnimated: ((() -> Unit)?) -> Unit = dismissAnimated@{ after ->
            if (isDismissing) return@dismissAnimated
            isDismissing = true
            root.pivotX = root.width / 2f
            root.pivotY = root.height.toFloat()
            val travelY = resources.displayMetrics.heightPixels * 0.28f
            root.animate()
                .scaleX(0.32f)
                .scaleY(0.22f)
                .translationY(travelY)
                .alpha(0f)
                .setDuration(250L)
                .setInterpolator(android.view.animation.AnticipateInterpolator(2f))
                .withEndAction {
                    if (dialog.isShowing) dialog.dismiss()
                    after?.invoke()
                }
                .start()
        }

        fun addRow(
            container: android.widget.LinearLayout,
            id: String,
            iconRes: Int,
            title: String,
            badgeText: String,
            onClick: () -> Unit
        ) {
            val row = layoutInflater.inflate(R.layout.item_settings_row, container, false)
            row.findViewById<android.widget.ImageView>(R.id.ivRowIcon).setImageResource(iconRes)
            row.findViewById<android.widget.TextView>(R.id.tvRowTitle).text = title
            val badge = row.findViewById<android.widget.TextView>(R.id.tvRowBadge)
            badge.text = badgeText
            badgesById[id] = badge
            row.setOnClickListener { onClick() }
            container.addView(row)
        }

        fun currentSleepLabel(): String = when {
            sleepAtEndOfVideo -> "Hết video này"
            sleepUntilMs > 0L -> formatTimeMs((sleepUntilMs - System.currentTimeMillis()).coerceAtLeast(0L))
            else -> "Tắt"
        }

        fun currentRepeatLabel(): String = when (repeatMode) {
            Player.REPEAT_MODE_ONE -> "1 bài"
            Player.REPEAT_MODE_ALL -> "Tất cả"
            else -> "Tắt"
        }

        addRow(
            groupPlayback, "quality", R.drawable.ic_settings, "Độ phân giải",
            selectedQualityLabel ?: currentStream?.infoText ?: "Tự động"
        ) { dismissAnimated { showQualityDialog() } }

        addRow(
            groupPlayback, "repeat", R.drawable.ic_repeat, "Chế độ lặp",
            currentRepeatLabel()
        ) {
            cycleRepeatMode()
            val label = currentRepeatLabel()
            badgesById["repeat"]?.text = label
            Toast.makeText(this, "Lặp: $label", Toast.LENGTH_SHORT).show()
        }

        addRow(
            groupPlayback, "subtitle", R.drawable.ic_cc, "Phụ đề (CC)",
            selectedSubtitle?.label ?: "Tắt"
        ) { dismissAnimated { showSubtitlesDialog() } }

        addRow(
            groupPlayback, "audio_only", R.drawable.ic_audio_only, "Chỉ nhạc (tắt hình)",
            if (isAudioOnly) "BẬT" else "Tắt"
        ) {
            toggleAudioOnly()
            badgesById["audio_only"]?.text = if (isAudioOnly) "BẬT" else "Tắt"
        }

        addRow(
            groupUtility, "sleep", R.drawable.ic_timer, "Hẹn giờ tắt",
            currentSleepLabel()
        ) { dismissAnimated { showSleepTimerDialog() } }

        addRow(
            groupUtility, "ai_reco", R.drawable.ic_sparkle, "Gợi ý AI & Prompt gu",
            recoEngine.getExploreModeLabel()
        ) { dismissAnimated { showAiRecommendationDialog() } }

        addRow(
            groupUtility, "live", R.drawable.ic_play_circle, "Thiết lập video Live",
            when (liveFilterMode) { 1 -> "Ẩn Live"; 2 -> "Chỉ Live"; else -> "Tất cả" }
        ) { dismissAnimated { showLiveSettingsDialog() } }

        if (currentStream?.isLive == true) {
            addRow(
                groupPlayback, "go_live", R.drawable.ic_refresh, "Về trực tiếp",
                "LIVE"
            ) { dismissAnimated { controller?.seekToDefaultPosition() } }
        }

        root.findViewById<View>(R.id.btnCloseSettings).setOnClickListener { dismissAnimated(null) }
        root.findViewById<View>(R.id.btnDismissSettingsFooter).setOnClickListener { dismissAnimated(null) }

        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP) {
                dismissAnimated(null)
                true
            } else false
        }

        val tickerHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val tickerRunnable = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                badgesById["sleep"]?.text = currentSleepLabel()
                tickerHandler.postDelayed(this, 1000L)
            }
        }
        dialog.setOnDismissListener { tickerHandler.removeCallbacks(tickerRunnable) }

        dialog.show()
        root.post {
            root.pivotX = root.width / 2f
            root.pivotY = root.height.toFloat()
            val travelY = resources.displayMetrics.heightPixels * 0.28f
            root.scaleX = 0.32f
            root.scaleY = 0.22f
            root.translationY = travelY
            root.alpha = 0f
            root.animate()
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .alpha(1f)
                .setDuration(375L)
                .setInterpolator(android.view.animation.OvershootInterpolator(2.2f))
                .start()
            tickerHandler.postDelayed(tickerRunnable, 1000L)
        }
    }

    private fun showLiveSettingsDialog() {
        val filterLabel = when (liveFilterMode) {
            1 -> "Ẩn Live"
            2 -> "Chỉ Live"
            else -> "Tất cả"
        }
        val autoAudioLabel = if (autoAudioOnLive) "Bật" else "Tắt"
        val options = arrayOf(
            "Bộ lọc video Live: $filterLabel",
            "Tự bật Chỉ nhạc khi xem Live: $autoAudioLabel"
        )
        AlertDialog.Builder(this)
            .setTitle("Thiết lập video Live")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val choices = arrayOf("Hiện tất cả (Live + thường)", "Ẩn video Live", "Chỉ hiện video Live")
                        AlertDialog.Builder(this)
                            .setTitle("Bộ lọc video Live")
                            .setSingleChoiceItems(choices, liveFilterMode) { d, idx ->
                                d.dismiss()
                                liveFilterMode = idx
                                saveLivePrefs()
                                Toast.makeText(this, "Đã chọn: ${choices[idx]} (áp dụng khi tải/tìm mới)", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Hủy", null)
                            .show()
                    }
                    1 -> {
                        autoAudioOnLive = !autoAudioOnLive
                        saveLivePrefs()
                        Toast.makeText(
                            this,
                            if (autoAudioOnLive) "Sẽ tự bật Chỉ nhạc khi mở Live" else "Đã tắt tự bật Chỉ nhạc cho Live",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    /** Hộp thoại cùng kiểu với "Cài đặt video". */
    private fun showSharpDialog(title: String, section: String, fill: (LinearLayout, android.app.Dialog) -> Unit) {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val root = layoutInflater.inflate(R.layout.dialog_video_settings, null) as LinearLayout
        ((root.getChildAt(0) as android.view.ViewGroup).getChildAt(1) as TextView).text = title
        (root.getChildAt(1) as TextView).text = section
        root.getChildAt(3).visibility = View.GONE
        root.findViewById<View>(R.id.settingsGroupUtility).visibility = View.GONE
        root.findViewById<View>(R.id.btnCloseSettings).setOnClickListener { dialog.dismiss() }
        root.findViewById<TextView>(R.id.btnDismissSettingsFooter).apply {
            text = "ĐÓNG"
            setOnClickListener { dialog.dismiss() }
        }
        fill(root.findViewById(R.id.settingsGroupPlayback), dialog)
        dialog.setContentView(android.widget.ScrollView(this).apply { addView(root) })
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(), -2)
    }

    private fun addSharpRow(group: LinearLayout, icon: Int, title: String, badge: String, onClick: () -> Unit) {
        val row = layoutInflater.inflate(R.layout.item_settings_row, group, false)
        row.findViewById<android.widget.ImageView>(R.id.ivRowIcon).setImageResource(icon)
        row.findViewById<TextView>(R.id.tvRowTitle).text = title
        row.findViewById<TextView>(R.id.tvRowBadge).apply {
            text = badge
            visibility = if (badge.isEmpty()) View.GONE else View.VISIBLE
        }
        row.setOnClickListener { onClick() }
        group.addView(row)
    }

    private fun showAiRecommendationDialog() {
        showSharpDialog("GỢI Ý AI CỤC BỘ", "GU CỦA BẠN") { group, dialog ->
            fun go(next: () -> Unit) { dialog.dismiss(); next() }
            addSharpRow(group, R.drawable.ic_sparkle, "Prompt gu cá nhân",
                if (recoEngine.getPrompt().isBlank()) "Chưa nhập" else "Đã nhập") { go { showTastePromptDialog() } }
            addSharpRow(group, R.drawable.ic_search, "Độ mở rộng gu", recoEngine.getExploreModeLabel()) { go { showExploreModeDialog() } }
            addSharpRow(group, R.drawable.ic_library, "Thống kê trí nhớ AI", "") {
                Toast.makeText(this, recoEngine.statsSummary(), Toast.LENGTH_LONG).show()
            }
            addSharpRow(group, R.drawable.ic_trash, "Xóa trí nhớ gợi ý", "") {
                go {
                    showSharpDialog("XÓA TRÍ NHỚ GỢI Ý?", "SỞ THÍCH VÀ PROMPT SẼ ĐẶT LẠI TỪ ĐẦU") { g, d ->
                        addSharpRow(g, R.drawable.ic_trash, "Xóa luôn", "") {
                            recoEngine.resetMemory()
                            homeDirty = true
                            scheduleCloudSync()
                            d.dismiss()
                        }
                    }
                }
            }
        }
    }

    private fun showTastePromptDialog() {
        showSharpDialog("PROMPT GU CÁ NHÂN", "VD: NHẠC REMIX, MINECRAFT; NÉ BALLAD") { group, dialog ->
            val input = EditText(this).apply {
                setText(recoEngine.getPrompt())
                hint = "Cách nhau bằng dấu phẩy"
                minLines = 3
                maxLines = 5
                gravity = android.view.Gravity.TOP
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setHintTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                setBackgroundResource(R.drawable.bg_settings_row)
                setPadding(36, 28, 36, 28)
            }
            group.addView(input, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 18 })
            addSharpRow(group, R.drawable.ic_sparkle, "Lưu prompt", "Áp dụng") {
                recoEngine.setPrompt(input.text?.toString().orEmpty())
                homeDirty = true
                scheduleCloudSync()
                val (pos, neg) = recoEngine.parsePrompt()
                Toast.makeText(this, "Đã lưu (+${pos.size} ưu tiên, -${neg.size} tránh). Về Trang chủ để xem", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
    }

    private fun showExploreModeDialog() {
        showSharpDialog("ĐỘ MỞ RỘNG GU", "CHỌN MỨC KHÁM PHÁ") { group, dialog ->
            listOf("Bám sát gu cũ", "Cân bằng", "Khám phá rộng").forEachIndexed { which, label ->
                addSharpRow(group, R.drawable.ic_sparkle, label, if (which == recoEngine.getExploreMode()) "Đang chọn" else "") {
                    recoEngine.setExploreMode(which)
                    homeDirty = true
                    scheduleCloudSync()
                    dialog.dismiss()
                }
            }
        }
    }

    private fun showQualityDialog() {
        val stream = currentStream ?: return
        val options = stream.qualityOptions
        if (options.isEmpty()) {
            Toast.makeText(this, "Không có lựa chọn độ phân giải khác", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = options.map { it.label }.toTypedArray()
        val currentIdx = options.indexOfFirst { it.label == selectedQualityLabel || it.url == stream.url }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Chọn độ phân giải")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                dialog.dismiss()
                val chosen = options[which]
                selectedQualityLabel = chosen.label
                val updated = stream.copy(url = chosen.url, isHls = chosen.isHls, infoText = chosen.label)
                currentStream = updated
                binding.tvQualityBadge.text = chosen.label
                val activeController = controller
                if (activeController != null) {
                    val pos = activeController.currentPosition.coerceAtLeast(0L)
                    val shouldPlay = activeController.playWhenReady
                    val item = buildMediaItemForStream(updated, selectedSubtitle)
                    activeController.setMediaItem(item, pos)
                    applyTrackPreferences(activeController)
                    if (chosen.isHls) {
                        val tp = activeController.trackSelectionParameters.buildUpon()
                        if (chosen.height > 0) {
                            tp.setMaxVideoSize(Int.MAX_VALUE, chosen.height)
                            tp.setMinVideoSize(0, 0)
                        } else {
                            tp.clearVideoSizeConstraints()
                        }
                        activeController.trackSelectionParameters = tp.build()
                    }
                    activeController.prepare()
                    activeController.playWhenReady = shouldPlay
                    applySpeedAndPitch()
                }
                updateSettingsHint()
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun cycleRepeatMode() {
        repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
        controller?.repeatMode = if (repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        updateSettingsHint()
    }

    private fun toggleAudioOnly() {
        isAudioOnly = !isAudioOnly
        audioOnlyFromLive = false
        controller?.let { applyTrackPreferences(it) }
        applyAudioOnlyVisual()
        updateSettingsHint()
    }

    private fun applyAudioOnlyVisual() {
        val showOverlay = isAudioOnly && !isInPictureInPictureMode
        binding.audioOnlyOverlay.visibility = if (showOverlay) View.VISIBLE else View.GONE
        binding.playerView.visibility = if (showOverlay) View.INVISIBLE else View.VISIBLE
        if (showOverlay) {
            val title = currentStream?.title ?: activeVideoTitle
            binding.tvAudioOnlyTitle.text = if (title.isNotBlank()) {
                "$title\nĐã tắt track hình • nghe nền mượt hơn"
            } else {
                "Đã tắt track hình • nghe nền mượt hơn"
            }
        }
    }

    private fun applyTrackPreferences(activeController: MediaController) {
        val params = activeController.trackSelectionParameters.buildUpon()
            .setPreferredVideoMimeType(MimeTypes.VIDEO_H264)
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, isAudioOnly || isInBackground)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, selectedSubtitle == null)
            .build()
        activeController.trackSelectionParameters = params
    }

    private fun showSubtitlesDialog() {
        val stream = currentStream
        if (stream == null) {
            Toast.makeText(this, "Chưa có video nào đang mở", Toast.LENGTH_SHORT).show()
            return
        }
        val subs = stream.subtitles
        if (subs.isEmpty()) {
            Toast.makeText(this, "Video này không có phụ đề", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = Array(subs.size + 1) { idx ->
            if (idx == 0) "Tắt phụ đề" else subs[idx - 1].label
        }
        val checkedIndex = if (selectedSubtitle == null) {
            0
        } else {
            val found = subs.indexOfFirst {
                it.languageTag == selectedSubtitle?.languageTag &&
                    it.isAutoGenerated == selectedSubtitle?.isAutoGenerated &&
                    it.url == selectedSubtitle?.url
            }
            if (found >= 0) found + 1 else 0
        }

        AlertDialog.Builder(this)
            .setTitle("Chọn phụ đề (CC)")
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                dialog.dismiss()
                if (which == 0) {
                    selectedSubtitle = null
                    controller?.let { applyTrackPreferences(it) }
                    updateSettingsHint()
                } else {
                    val chosen = subs[which - 1]
                    selectedSubtitle = chosen
                    updateSettingsHint()
                    reloadCurrentStreamWithSubtitle(stream, chosen)
                }
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun updateSettingsHint() {
        val hints = mutableListOf<String>()
        if (repeatMode == Player.REPEAT_MODE_ONE) hints.add("Lặp 1")
        if (repeatMode == Player.REPEAT_MODE_ALL) hints.add("Lặp hết")
        if (isAudioOnly) hints.add("Chỉ nhạc")
        selectedSubtitle?.let { hints.add("CC:${it.languageTag.substringBefore('-').uppercase()}") }
        when {
            sleepAtEndOfVideo -> hints.add("Hẹn: hết bài")
            sleepUntilMs > 0L -> hints.add("Hẹn: ${formatTimeMs(sleepUntilMs - System.currentTimeMillis())}")
        }
        binding.tvActiveSettingsHint.text = hints.joinToString(" • ")
    }

    private fun styleRepeatButton() { updateSettingsHint() }
    private fun styleSubtitleButton() { updateSettingsHint() }
    private fun styleSleepTimerButton() { updateSettingsHint() }

    private fun buildMediaItemForStream(stream: ExtractedStream, subtitle: SubtitleOption?): MediaItem {
        val itemBuilder = MediaItem.Builder()
            .setUri(stream.url)
            .setMediaId(stream.sourceUrl)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(stream.title)
                    .setArtist(stream.channel)
                    .apply {
                        if (stream.thumbnailUrl.isNotBlank()) {
                            setArtworkUri(Uri.parse(stream.thumbnailUrl))
                        }
                    }
                    .build()
            )
        if (stream.isHls) {
            itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        if (subtitle != null) {
            val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.parse(subtitle.url))
                .setMimeType(subtitle.mimeType)
                .setLanguage(subtitle.languageTag)
                .setLabel(subtitle.label)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            itemBuilder.setSubtitleConfigurations(listOf(subConfig))
        }
        return itemBuilder.build()
    }

    private fun reloadCurrentStreamWithSubtitle(stream: ExtractedStream, subtitle: SubtitleOption) {
        val activeController = controller ?: return
        val resumePos = activeController.currentPosition.coerceAtLeast(0L)
        val shouldPlay = activeController.playWhenReady
        val mediaItem = buildMediaItemForStream(stream, subtitle)
        activeController.setMediaItem(mediaItem, resumePos)
        activeController.prepare()
        activeController.playWhenReady = shouldPlay
        applyTrackPreferences(activeController)
        applySpeedAndPitch()
    }

    private fun setRepeatPointA() {
        val activeController = controller ?: return
        val pos = activeController.currentPosition.coerceAtLeast(0L)
        repeatPointAMs = pos
        val b = repeatPointBMs
        if (b != null && b <= pos) {
            repeatPointBMs = null
        }
        updateAbRepeatUi()
        startAbLoopMonitor()
    }

    private fun setRepeatPointB() {
        val activeController = controller ?: return
        val pos = activeController.currentPosition.coerceAtLeast(0L)
        val a = repeatPointAMs
        if (a == null) {
            Toast.makeText(this, "Hãy đặt mốc A trước", Toast.LENGTH_SHORT).show()
            return
        }
        if (pos <= a + 300L) {
            Toast.makeText(this, "Mốc B phải sau mốc A", Toast.LENGTH_SHORT).show()
            return
        }
        repeatPointBMs = pos
        updateAbRepeatUi()
        startAbLoopMonitor()
    }

    private fun clearAbRepeat() {
        repeatPointAMs = null
        repeatPointBMs = null
        updateAbRepeatUi()
    }

    private fun formatTimeMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(java.util.Locale.US, "%d:%02d", m, s)
    }

    private fun updateAbRepeatUi() {
        val a = repeatPointAMs
        val b = repeatPointBMs
        styleChip(binding.btnSetA, a != null)
        styleChip(binding.btnSetB, b != null)
        binding.btnSetA.text = if (a != null) "A ${formatTimeMs(a)}" else "Đặt A"
        binding.btnSetB.text = if (b != null) "B ${formatTimeMs(b)}" else "Đặt B"
        binding.btnClearAb.visibility = if (a != null || b != null) View.VISIBLE else View.GONE
        binding.tvAbStatus.text = when {
            a != null && b != null -> "Đang lặp A–B"
            a != null -> "Chọn mốc B để lặp"
            else -> ""
        }
    }

    private fun startAbLoopMonitor() {
        abLoopJob?.cancel()
        val a = repeatPointAMs
        val b = repeatPointBMs
        if (a == null || b == null) return
        abLoopJob = lifecycleScope.launch {
            while (repeatPointAMs != null && repeatPointBMs != null) {
                val active = controller
                val start = repeatPointAMs
                val end = repeatPointBMs
                if (active != null && start != null && end != null && active.playbackState == Player.STATE_READY) {
                    if (active.currentPosition >= end) {
                        active.seekTo(start)
                    }
                }
                delay(200L)
            }
        }
    }

    private fun renderChapters(chapters: List<VideoChapter>) {
        val container = binding.chaptersContainer
        container.removeAllViews()
        if (chapters.isEmpty()) {
            binding.chaptersSection.visibility = View.GONE
            return
        }
        binding.chaptersSection.visibility = View.VISIBLE
        binding.tvChaptersHeader.text = "Chương video (${chapters.size})"
        val density = resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val heightPx = (34 * density).toInt()
        val gapPx = (7 * density).toInt()
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)

        chapters.forEach { ch ->
            val chip = TextView(this).apply {
                text = "${VideoAdapter.formatDuration(ch.startTimeSec).ifEmpty { "0:00" }}  ${ch.title}"
                setTextColor(textSecondary)
                textSize = 11.5f
                isSingleLine = true
                maxEms = 18
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = android.view.Gravity.CENTER
                setPadding(padH, 0, padH, 0)
                setBackgroundResource(R.drawable.bg_chip_inactive)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    heightPx
                ).apply {
                    marginEnd = gapPx
                }
                setOnClickListener {
                    controller?.seekTo(ch.startTimeSec * 1000L)
                }
            }
            container.addView(chip)
        }
    }

    private fun showSleepTimerDialog() {
        val options = arrayOf(
            "15 phút",
            "30 phút",
            "45 phút",
            "60 phút",
            "Hết video này",
            "Tắt hẹn giờ"
        )
        AlertDialog.Builder(this)
            .setTitle("Hẹn giờ tắt phát")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startSleepCountdown(15)
                    1 -> startSleepCountdown(30)
                    2 -> startSleepCountdown(45)
                    3 -> startSleepCountdown(60)
                    4 -> {
                        cancelSleepTimer(resetLabel = false)
                        sleepAtEndOfVideo = true
                        styleSleepTimerButton()
                        Toast.makeText(this, "Sẽ dừng khi hết video này", Toast.LENGTH_SHORT).show()
                    }
                    5 -> {
                        cancelSleepTimer(resetLabel = true)
                        Toast.makeText(this, "Đã tắt hẹn giờ", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun startSleepCountdown(minutes: Int) {
        cancelSleepTimer(resetLabel = false)
        sleepUntilMs = System.currentTimeMillis() + minutes * 60_000L
        styleSleepTimerButton()
        sleepTimerJob = lifecycleScope.launch {
            while (sleepUntilMs > 0L) {
                val remainMs = sleepUntilMs - System.currentTimeMillis()
                if (remainMs <= 0L) {
                    sleepUntilMs = 0L
                    styleSleepTimerButton()
                    controller?.pause()
                    showNotice("Đã dừng phát theo hẹn giờ")
                    break
                }
                updateSettingsHint()
                delay(1000L)
            }
        }
    }

    private fun cancelSleepTimer(resetLabel: Boolean) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepUntilMs = 0L
        sleepAtEndOfVideo = false
        if (resetLabel) {
            styleSleepTimerButton()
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
        if (stream.isHls || stream.isLive) {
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
            library.addToDownloads(
                VideoCard(
                    title = stream.title,
                    url = stream.sourceUrl,
                    channel = stream.channel,
                    thumbnailUrl = stream.thumbnailUrl,
                    durationSec = stream.durationSec,
                    isLive = stream.isLive
                )
            )
            Toast.makeText(this, "Bắt đầu tải xuống thư mục Download", Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            Toast.makeText(this, "Lỗi tải: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun setupLibraryControls() {
        binding.btnAccountLink.setOnClickListener { showAccountLinkDialog() }
        binding.btnAccountLink.animeTap()

        // 3 nhóm chính: Thư viện / Music Local / Lịch sử video
        binding.btnSecLibrary.setOnClickListener { refreshLibrary(lastLibSubKey, pushHistory = false) }
        binding.btnLibLocalMusic.setOnClickListener { refreshLibrary(LocalLibrary.KEY_LOCAL_MUSIC, pushHistory = false) }
        binding.btnLibHistory.setOnClickListener { refreshLibrary(LocalLibrary.KEY_HISTORY, pushHistory = false) }

        // Nhóm con trong Thư viện: Playlist / Đã thích / Đã lưu / Đã tải
        binding.btnLibPlaylists.setOnClickListener {
            lastLibSubKey = LocalLibrary.KEY_PLAYLISTS
            refreshLibrary(LocalLibrary.KEY_PLAYLISTS, pushHistory = false)
        }
        binding.btnLibLiked.setOnClickListener {
            lastLibSubKey = LocalLibrary.KEY_LIKED
            refreshLibrary(LocalLibrary.KEY_LIKED, pushHistory = false)
        }
        binding.btnLibSaved.setOnClickListener {
            lastLibSubKey = LocalLibrary.KEY_SAVED
            refreshLibrary(LocalLibrary.KEY_SAVED, pushHistory = false)
        }
        binding.btnLibDownloads.setOnClickListener {
            lastLibSubKey = LocalLibrary.KEY_DOWNLOADS
            refreshLibrary(LocalLibrary.KEY_DOWNLOADS, pushHistory = false)
        }
        binding.btnCreatePlaylist.setOnClickListener { showCreatePlaylistDialog() }

        binding.btnClearHistory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Xóa lịch sử xem?")
                .setMessage("Toàn bộ video trong mục Lịch sử và bộ lọc ẩn 24h sẽ được đặt lại.")
                .setPositiveButton("Xóa hết") { _, _ ->
                    library.clearKey(LocalLibrary.KEY_HISTORY)
                    refreshLibrary(LocalLibrary.KEY_HISTORY, pushHistory = false)
                    scheduleCloudSync()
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

    private fun refreshLibrary(key: String, pushHistory: Boolean) {
        if (pushHistory) {
            pushCurrentStateBefore(ScreenState.Library(key))
        }
        currentLibKey = key
        currentScreen = ScreenState.Library(key)

        val isLocalMusic = key == LocalLibrary.KEY_LOCAL_MUSIC
        val isHistory = key == LocalLibrary.KEY_HISTORY
        val isLibrarySection = !isLocalMusic && !isHistory

        styleChip(binding.btnSecLibrary, isLibrarySection)
        styleChip(binding.btnLibLocalMusic, isLocalMusic)
        styleChip(binding.btnLibHistory, isHistory)

        binding.libSubChipsRow.visibility = if (isLibrarySection) View.VISIBLE else View.GONE
        styleChip(binding.btnLibPlaylists, key == LocalLibrary.KEY_PLAYLISTS)
        styleChip(binding.btnLibLiked, key == LocalLibrary.KEY_LIKED)
        styleChip(binding.btnLibSaved, key == LocalLibrary.KEY_SAVED)
        styleChip(binding.btnLibDownloads, key == LocalLibrary.KEY_DOWNLOADS)
        binding.btnCreatePlaylist.visibility =
            if (key == LocalLibrary.KEY_PLAYLISTS) View.VISIBLE else View.GONE

        if (key != LocalLibrary.KEY_PLAYLISTS) {
            activePlaylistName = null
        }

        if (isLocalMusic) {
            if (!LocalMusicHelper.hasPermission(this)) {
                libraryAdapter.submitGrouped(emptyList(), showTime = false, allowDelete = false)
                binding.tvLibCount.text = "Chưa có quyền đọc nhạc"
                binding.tvLibEmpty.visibility = View.VISIBLE
                binding.btnClearHistory.visibility = View.GONE
                ActivityCompat.requestPermissions(this, arrayOf(LocalMusicHelper.requiredPermission()), REQ_AUDIO_PERM)
                return
            }
            lifecycleScope.launch {
                val hidden = library.getHiddenLocalUrls()
                localMusicCache = LocalMusicHelper.scanAudio(this@MainActivity).filterNot { it.url in hidden }
                if (currentLibKey == LocalLibrary.KEY_LOCAL_MUSIC) {
                    libraryAdapter.submitGrouped(localMusicCache, showTime = false, allowDelete = true)
                    binding.tvLibCount.text = "${localMusicCache.size} bài nhạc trên máy"
                    binding.tvLibEmpty.visibility = if (localMusicCache.isEmpty()) View.VISIBLE else View.GONE
                    binding.btnClearHistory.visibility = View.GONE
                }
            }
            return
        }

        if (key == LocalLibrary.KEY_PLAYLISTS) {
            val selectedPl = activePlaylistName
            if (selectedPl == null) {
                val names = library.getPlaylistNames()
                val plCards = names.map { name ->
                    val plItems = library.getPlaylistItems(name)
                    VideoCard(
                        title = name,
                        url = PLAYLIST_PREFIX + name,
                        channel = "${plItems.size} video • Bấm để mở",
                        thumbnailUrl = plItems.firstOrNull()?.thumbnailUrl.orEmpty()
                    )
                }
                libraryAdapter.submitGrouped(plCards, showTime = false, allowDelete = true)
                binding.tvLibCount.text = "${names.size} playlist"
                binding.tvLibEmpty.visibility = if (plCards.isEmpty()) View.VISIBLE else View.GONE
                binding.btnClearHistory.visibility = View.GONE
                return
            } else {
                val plItems = library.getPlaylistItems(selectedPl)
                libraryAdapter.submitGrouped(plItems, showTime = false, allowDelete = true)
                binding.tvLibCount.text = "Playlist: $selectedPl (${plItems.size} video)"
                binding.tvLibEmpty.visibility = if (plItems.isEmpty()) View.VISIBLE else View.GONE
                binding.btnClearHistory.visibility = View.VISIBLE
                binding.tvClearHistoryAction.text = "← Playlist"
                binding.btnClearHistory.setOnClickListener {
                    activePlaylistName = null
                    binding.tvClearHistoryAction.text = "Xóa hết"
                    refreshLibrary(LocalLibrary.KEY_PLAYLISTS, pushHistory = false)
                }
                return
            }
        }

        binding.tvClearHistoryAction.text = "Xóa hết"
        binding.btnClearHistory.setOnClickListener {
            library.clearKey(LocalLibrary.KEY_HISTORY)
            refreshLibrary(LocalLibrary.KEY_HISTORY, pushHistory = false)
            Toast.makeText(this, "Đã xóa lịch sử", Toast.LENGTH_SHORT).show()
        }

        val list = library.getList(key)
        libraryAdapter.submitGrouped(list, showTime = isHistory, allowDelete = true)
        binding.tvLibCount.text = "${list.size} video"
        binding.tvLibEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        binding.btnClearHistory.visibility =
            if (isHistory && list.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateSpeedUi() {
        val pitchText = if (syncPitch) String.format(java.util.Locale.US, "%.2fx", currentSpeed) else "1.00x"
        binding.tvSpeedBadge.text = String.format(java.util.Locale.US, "%.2fx • Pitch %s", currentSpeed, pitchText)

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

    private fun recordEarlySkipIfApplicable(nextUrl: String) {
        val prevUrl = activeVideoUrl ?: return
        if (YouTubeUrlUtils.dedupKey(prevUrl) == YouTubeUrlUtils.dedupKey(nextUrl)) return
        if (activeVideoEnded) return
        val elapsedMs = System.currentTimeMillis() - activeVideoStartedAtMs
        val posMs = controller?.currentPosition ?: 0L
        if (
            activeVideoStartedAtMs > 0L &&
            elapsedMs in 1..LocalLibrary.EARLY_SKIP_THRESHOLD_MS &&
            posMs < LocalLibrary.EARLY_SKIP_THRESHOLD_MS
        ) {
            library.markEarlySkip(prevUrl)
            recoEngine.recordEarlySkip(activeVideoTitle, currentStream?.channel.orEmpty())
        }
    }

    private fun loadAndPlay(url: String, pushHistory: Boolean, titleHint: String = "") {
        if (url.startsWith("content://") || url.startsWith("file://")) {
            val mediaItem = MediaItem.Builder()
                .setUri(Uri.parse(url))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(titleHint.ifBlank { "Nhạc trên máy" })
                        .setArtist("Music Local")
                        .build()
                )
                .build()
            controller?.setMediaItem(mediaItem)
            controller?.prepare()
            controller?.play()
            activeVideoUrl = url
            activeVideoTitle = titleHint.ifBlank { "Nhạc trên máy" }
            binding.tvStatus.text = activeVideoTitle
            binding.tvStatus.visibility = View.VISIBLE
            binding.tvPlayerTopTitle.text = activeVideoTitle
            binding.tvPlayerChannel.text = "Music Local • Ngoại tuyến"
            binding.audioOnlyOverlay.visibility = View.VISIBLE
            binding.tvAudioOnlyTitle.text = activeVideoTitle
            binding.videoTransitionOverlay.visibility = View.GONE
            binding.tvErrorBanner.visibility = View.GONE
            return
        }
        val normalizedUrl = YouTubeUrlUtils.normalizeUrl(url)
        if (pushHistory) {
            pushCurrentStateBefore(ScreenState.Player(normalizedUrl, titleHint))
        }
        recordEarlySkipIfApplicable(normalizedUrl)

        val leavingUrl = activeVideoUrl
        if (!isGoingToPrevious && !leavingUrl.isNullOrBlank() &&
            YouTubeUrlUtils.dedupKey(leavingUrl) != YouTubeUrlUtils.dedupKey(normalizedUrl)
        ) {
            playedStack.addLast(leavingUrl to activeVideoTitle)
            if (playedStack.size > 50) playedStack.removeFirst()
        }
        isGoingToPrevious = false

        extractJob?.cancel()
        transitionHideJob?.cancel()
        clearAbRepeat()
        selectedSubtitle = null
        selectedQualityLabel = null
        relatedMorePageIndex = 0
        currentRelatedItems.clear()
        sessionPlayedKeys.add(YouTubeUrlUtils.dedupKey(normalizedUrl))
        updateSettingsHint()
        renderChapters(emptyList())

        val transitionStartMs = System.currentTimeMillis()
        binding.tvTransitionTitle.text = titleHint.ifBlank { "Đang chuyển video..." }
        binding.videoTransitionOverlay.animate().cancel()
        binding.videoTransitionOverlay.alpha = 1f
        binding.videoTransitionOverlay.visibility = View.VISIBLE

        miniPlayerDismissed = false
        activeVideoUrl = normalizedUrl
        activeVideoTitle = titleHint.ifBlank { "Đang tải..." }
        activeVideoStartedAtMs = 0L
        activeVideoEnded = false
        currentScreen = ScreenState.Player(normalizedUrl, activeVideoTitle)

        binding.tvErrorBanner.visibility = View.GONE
        binding.tvStatus.text = "Đang lấy link video..."
        binding.tvStatus.visibility = View.VISIBLE
        binding.tvPlayerTopTitle.text = titleHint.ifBlank { "Đang tải video..." }
        binding.playerMetaRow.visibility = View.GONE
        channelRow?.visibility = View.GONE
        applyAudioOnlyVisual()

        extractJob = lifecycleScope.launch {
            extractWithRetry(normalizedUrl).onSuccess { stream ->
                currentStream = stream
                activeVideoUrl = stream.sourceUrl
                activeVideoTitle = stream.title
                activeVideoStartedAtMs = System.currentTimeMillis()
                activeVideoEnded = false
                currentScreen = ScreenState.Player(stream.sourceUrl, stream.title)

                val card = VideoCard(
                    title = stream.title,
                    url = stream.sourceUrl,
                    channel = stream.channel,
                    thumbnailUrl = stream.thumbnailUrl,
                    durationSec = stream.durationSec,
                    isLive = stream.isLive
                )
                library.addToHistory(card)
                scheduleCloudSync(delayMs = 3500L)
                updateActionButtons(stream.sourceUrl)

                val currentKey = stream.videoId ?: YouTubeUrlUtils.dedupKey(stream.sourceUrl)
                sessionPlayedKeys.add(currentKey)
                val filteredRelated = library.filterFeed(
                    rawItems = stream.related,
                    excludeKey = currentKey,
                    hideRecent24h = true
                )
                recoEngine.recordVideoOpened(card, stream.related)
                val rankedRelated = recoEngine.rankCandidates(filteredRelated.items, currentRelatedItems.size)
                currentRelatedItems.clear()
                currentRelatedItems.addAll(rankedRelated)
                relatedAdapter.submitList(currentRelatedItems.toList())
                if (currentRelatedItems.size < 6) {
                    loadMoreRelatedVideos()
                }

                binding.tvStatus.text = stream.title
                binding.tvStatus.visibility = View.VISIBLE
                binding.tvPlayerTopTitle.text = stream.title
                binding.tvPlayerChannel.text = stream.channel
                binding.tvQualityBadge.text = if (stream.isLive && !stream.infoText.startsWith("LIVE")) "LIVE • ${stream.infoText}" else stream.infoText
                if (!stream.isLive && audioOnlyFromLive) {
                    isAudioOnly = false
                    audioOnlyFromLive = false
                }
                if (stream.isLive && autoAudioOnLive && !isAudioOnly) {
                    audioOnlyFromLive = true
                    isAudioOnly = true
                    showNotice("Live: đã tự chuyển sang Chỉ nhạc")
                }
                binding.playerMetaRow.visibility = View.VISIBLE
                renderChapters(stream.chapters)
                applyAudioOnlyVisual()

                val elapsed = System.currentTimeMillis() - transitionStartMs
                val waitMore = (550L - elapsed).coerceAtLeast(0L)
                transitionHideJob = lifecycleScope.launch {
                    if (waitMore > 0L) delay(waitMore)
                    binding.videoTransitionOverlay.animate().alpha(0f).setDuration(240L).withEndAction {
                        binding.videoTransitionOverlay.visibility = View.GONE
                    }.start()
                }

                pendingStartMs = if (stream.isLive) 0L else WatchProgress.position(this@MainActivity, stream.sourceUrl)
                if (pendingStartMs > 0L) {
                    showNotice("Xem tiếp từ ${formatTimeMs(pendingStartMs)}")
                }
                showVideoStats(stream)
                showChannelRow(stream)
                val mediaItem = buildMediaItemForStream(stream, selectedSubtitle)
                val activeController = controller
                if (activeController != null) {
                    activeController.setMediaItem(mediaItem, pendingStartMs)
                    activeController.repeatMode = if (repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                    applyTrackPreferences(activeController)
                    activeController.prepare()
                    activeController.play()
                    applySpeedAndPitch()
                } else {
                    pendingMediaItem = mediaItem
                }
            }.onFailure { err ->
                binding.videoTransitionOverlay.visibility = View.GONE
                binding.tvStatus.text = "Không tải được video"
                binding.tvStatus.visibility = View.VISIBLE
                binding.tvPlayerTopTitle.text = "Lỗi tải video"
                binding.tvErrorBanner.text = "Lỗi trích xuất: ${err.message ?: "Không rõ nguyên nhân"}"
                binding.tvErrorBanner.visibility = View.VISIBLE
            }
        }
    }

    /** Vòng xoay trắng bao quanh nút phát khi video đang tải. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun setupBufferingSpinner() {
        val spinner = binding.playerView.findViewById<android.widget.ProgressBar>(androidx.media3.ui.R.id.exo_buffering) ?: return
        val size = (88 * resources.displayMetrics.density).toInt()
        spinner.layoutParams = spinner.layoutParams.apply {
            width = size
            height = size
        }
        spinner.indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
    }

    private suspend fun extractWithRetry(url: String): Result<ExtractedStream> {
        val wakeLock = (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "tgy:extract")
        wakeLock.setReferenceCounted(false)
        wakeLock.acquire(120_000L)
        try {
            var result = YouTubeExtractor.extract(url)
            var attempt = 0
            while (result.isFailure && attempt < 2) {
                attempt++
                delay(2000L * attempt)
                result = YouTubeExtractor.extract(url)
            }
            return result
        } finally {
            // Giữ thêm vài giây để trình phát kịp bắt đầu tải
            wakeLock.acquire(10_000L)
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
        enterPictureInPictureMode(buildPipParams())
        updateKeepScreenOn()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Auto background playback via PlaybackService (PiP only when user taps Pop-up button)
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            switchTab(TAB_PLAYER)
            binding.playerTopBar.visibility = View.GONE
            binding.bottomNav.visibility = View.GONE
            binding.controlsContainer.visibility = View.GONE
            binding.playerDivider.visibility = View.GONE
            binding.audioOnlyOverlay.visibility = View.GONE
            binding.playerView.visibility = View.VISIBLE
            binding.playerView.useController = false
            binding.rootLayout.setPadding(0, 0, 0, 0)
            binding.mainContent.setPadding(0, 0, 0, 0)
            val params = binding.playerContainer.layoutParams
            params.height = ViewGroup.LayoutParams.MATCH_PARENT
            binding.playerContainer.layoutParams = params
        } else {
            binding.playerTopBar.visibility = View.VISIBLE
            binding.bottomNav.visibility = View.VISIBLE
            binding.controlsContainer.visibility = View.VISIBLE
            binding.playerDivider.visibility = View.VISIBLE
            binding.playerView.useController = true
            applyAudioOnlyVisual()
            applyNormalPlayerHeight()
            ViewCompat.requestApplyInsets(binding.rootLayout)
        }
        updateKeepScreenOn()
    }

    companion object {
        private const val PLAYLIST_PREFIX = "tgy://playlist/"
        private const val ACTION_PIP_REW10 = "com.tgy.player.action.PIP_REW10"
        private const val ACTION_PIP_PLAY_PAUSE = "com.tgy.player.action.PIP_PLAY_PAUSE"
        private const val ACTION_PIP_FF10 = "com.tgy.player.action.PIP_FF10"
        private var hasShownLaunchSplash = false
        private const val CAT_ALL = 0
        private const val CAT_MUSIC = 1
        private const val CAT_GAME = 2
        private const val CAT_LIVE = 3
        private const val CAT_FOLLOW = 4
        private val CATEGORY_QUERIES = listOf(
            emptyList(),
            listOf("nhạc hot việt nam", "nhạc mới nhất", "nhạc trẻ remix", "music mix"),
            listOf("game việt nam", "gameplay mới", "minecraft việt nam", "liên quân highlight"),
            listOf("đang trực tiếp", "live stream việt nam", "trực tiếp game", "live nhạc")
        )
        private const val TAB_HOME = 0
        private const val TAB_SHORTS = 1
        private const val TAB_PLAYER = 2
        private const val TAB_LIBRARY = 3
        private const val REQ_AUDIO_PERM = 2002
        private const val MAX_BACK_STACK = 25
        private const val DEFAULT_TRENDING_STATUS = "Đề xuất hôm nay"
    }

    private fun updateAccountButtonUi() {
        val acc = accountSync.getAccount()
        if (acc == null) {
            binding.btnAccountLink.text = "Liên kết"
            binding.btnAccountLink.setBackgroundResource(R.drawable.bg_btn_glass)
        } else {
            val shortName = acc.name.trim().take(12)
            binding.btnAccountLink.text = "✓ $shortName"
            binding.btnAccountLink.setBackgroundResource(R.drawable.bg_btn_glass_active)
        }
    }

    private fun scheduleCloudSync(delayMs: Long = 2500L, silent: Boolean = true) {
        if (!accountSync.isLinked()) return
        cloudSyncJob?.cancel()
        cloudSyncJob = lifecycleScope.launch {
            delay(delayMs)
            val result = accountSync.syncNow(library, recoEngine)
            if (result is SyncResult.Ok) {
                updateAccountButtonUi()
                if (currentScreen is ScreenState.Library) {
                    refreshLibrary(currentLibKey, pushHistory = false)
                }
                if (!silent) {
                    Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_SHORT).show()
                }
            } else if (result is SyncResult.Error && !silent) {
                Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showAccountLinkDialog() {
        val acc = accountSync.getAccount()
        if (acc != null) {
            val lastSyncText = if (acc.lastSyncAt > 0L) {
                android.text.format.DateFormat.format("dd/MM HH:mm", acc.lastSyncAt).toString()
            } else {
                "Chưa đồng bộ"
            }
            AlertDialog.Builder(this)
                .setTitle("Đã liên kết tài khoản")
                .setMessage("Tài khoản: ${acc.name}\nMã: ${acc.uid}\nĐồng bộ gần nhất: $lastSyncText")
                .setPositiveButton("Đồng bộ ngay") { _, _ ->
                    Toast.makeText(this, "Đang đồng bộ...", Toast.LENGTH_SHORT).show()
                    scheduleCloudSync(delayMs = 0L, silent = false)
                }
                .setNeutralButton("Hủy liên kết") { _, _ ->
                    accountSync.unlink()
                    updateAccountButtonUi()
                    Toast.makeText(this, "Đã hủy liên kết (dữ liệu trên máy vẫn được giữ nguyên)", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Đóng", null)
                .show()
            return
        }

        val input = EditText(this).apply {
            hint = "Nhập mã 6 số từ simple STUDIES"
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(6))
            gravity = Gravity.CENTER
            textSize = 22f
            setPadding(32, 28, 32, 28)
        }
        AlertDialog.Builder(this)
            .setTitle("Liên kết tài khoản ôn thi")
            .setMessage("Mở web simple STUDIES → Trang cá nhân → Liên kết app TGY để lấy mã 6 số.")
            .setView(input)
            .setPositiveButton("Liên kết") { _, _ ->
                val code = input.text?.toString().orEmpty().trim()
                lifecycleScope.launch {
                    Toast.makeText(this@MainActivity, "Đang kiểm tra mã...", Toast.LENGTH_SHORT).show()
                    when (val res = accountSync.claimCode(code)) {
                        is SyncResult.Ok -> {
                            updateAccountButtonUi()
                            Toast.makeText(this@MainActivity, res.message, Toast.LENGTH_SHORT).show()
                            scheduleCloudSync(delayMs = 0L, silent = false)
                        }
                        is SyncResult.Error -> {
                            Toast.makeText(this@MainActivity, res.message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun setupShorts() {
        val shortsLoadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                2_000, // minBufferMs
                15_000, // maxBufferMs
                500, // bufferForPlaybackMs (phát cực nhanh ~0.5s)
                1_000 // bufferForPlaybackAfterRebufferMs
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        shortsPlayer = ExoPlayer.Builder(this)
            .setLoadControl(shortsLoadControl)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 1f
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        updateKeepScreenOn()
                    }

                    override fun onRenderedFirstFrame() {
                        val pos = currentShortPos
                        if (pos >= 0) {
                            shortsAdapter.getHolder(pos)?.let { h ->
                                h.pbLoading.visibility = View.GONE
                                h.ivThumb.visibility = View.GONE
                            }
                            if (shortPrefetchedForPos != pos) {
                                shortPrefetchedForPos = pos
                                preloadShortsAround(pos)
                            }
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        val pos = currentShortPos
                        val h = if (pos >= 0) shortsAdapter.getHolder(pos) else null
                        when (playbackState) {
                            Player.STATE_BUFFERING -> h?.pbLoading?.visibility = View.VISIBLE
                            Player.STATE_READY -> h?.pbLoading?.visibility = View.GONE
                            else -> Unit
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        val sp = shortsPlayer ?: return
                        if (!shortTriedFallback && currentShortFallbackUrl.isNotBlank()) {
                            shortTriedFallback = true
                            sp.setMediaSource(ShortsCache.source(applicationContext, currentShortFallbackUrl))
                            sp.volume = if (shortsMuted) 0f else 1f
                            sp.prepare()
                            sp.play()
                            return
                        }
                        if (currentShortPos >= 0) {
                            shortsAdapter.getHolder(currentShortPos)?.let { h ->
                                h.pbLoading.visibility = View.GONE
                                h.ivThumb.visibility = View.VISIBLE
                            }
                        }
                    }
                })
            }
        shortsPlayerView = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            player = shortsPlayer
        }

        // Fullscreen related videos panel setup
        binding.rvFsRelated.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvFsRelated.adapter = relatedAdapter
        binding.btnCloseFsRelated.setOnClickListener { toggleFullscreenRelated(false) }

        val fsSwipeDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vX: Float, vY: Float): Boolean {
                if (!isFullscreen || e1 == null) return false
                val dy = e2.y - e1.y
                val dx = e2.x - e1.x
                if (abs(dy) > abs(dx) && abs(dy) > 90f) {
                    if (dy < 0 && !fsRelatedOpen) {
                        toggleFullscreenRelated(true)
                        return true
                    } else if (dy > 0 && fsRelatedOpen) {
                        toggleFullscreenRelated(false)
                        return true
                    }
                }
                return false
            }
        })
        binding.fsRelatedHeader.setOnTouchListener { _, ev ->
            fsSwipeDetector.onTouchEvent(ev)
            true
        }
        shortsAdapter = ShortsAdapter(
            scope = lifecycleScope,
            isLiked = { url -> library.contains(LocalLibrary.KEY_LIKED, url) },
            isSaved = { url -> library.contains(LocalLibrary.KEY_SAVED, url) },
            isMuted = { shortsMuted },
            isOverlayHidden = { shortsOverlayHidden },
            onToggleOverlay = {
                shortsOverlayHidden = !shortsOverlayHidden
                shortsOverlayHidden
            },
            onTapTogglePlay = {
                val p = shortsPlayer
                if (p == null) false
                else if (p.isPlaying) { p.pause(); false }
                else { p.play(); true }
            },
            onLike = { card, forceLike ->
                val already = library.contains(LocalLibrary.KEY_LIKED, card.url)
                val liked = if (forceLike && already) true else library.toggle(LocalLibrary.KEY_LIKED, card)
                if (liked) recoEngine.recordPositiveSignal(card, 3.0f)
                scheduleCloudSync()
                liked
            },
            onSave = { card ->
                val saved = library.toggle(LocalLibrary.KEY_SAVED, card)
                if (saved) recoEngine.recordPositiveSignal(card, 2.5f)
                scheduleCloudSync()
                saved
            },
            onToggleMute = {
                shortsMuted = !shortsMuted
                shortsPlayer?.volume = if (shortsMuted) 0f else 1f
                shortsMuted
            },
            onOpenFull = { card ->
                shortsPlayer?.pause()
                switchTab(TAB_PLAYER)
                loadAndPlay(card.url, pushHistory = false, titleHint = card.title)
                updateBackButtonsVisibility()
            }
        )

        binding.vpShorts.offscreenPageLimit = 2
        binding.vpShorts.adapter = shortsAdapter
        binding.vpShorts.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                if (currentTab == TAB_SHORTS) {
                    playShortAt(position)
                    preloadShortsAround(position)
                    if (position >= shortsAdapter.itemCount - 3) {
                        loadMoreShorts()
                    }
                }
            }
        })

        fun selectTopic(topic: String) {
            shortsTopic = topic
            shortsPageIndex = 0
            styleChip(binding.chipShortsForYou, topic == "foryou")
            styleChip(binding.chipShortsFun, topic == "fun")
            styleChip(binding.chipShortsMusic, topic == "music")
            styleChip(binding.chipShortsStudy, topic == "study")
            loadShortsFeed(topic)
        }

        binding.chipShortsForYou.setOnClickListener { selectTopic("foryou") }
        binding.chipShortsFun.setOnClickListener { selectTopic("fun") }
        binding.chipShortsMusic.setOnClickListener { selectTopic("music") }
        binding.chipShortsStudy.setOnClickListener { selectTopic("study") }
        binding.btnRefreshShorts.setOnClickListener {
            shortsPageIndex++
            loadShortsFeed(shortsTopic)
        }
    }

    private fun toggleFullscreenRelated(show: Boolean) {
        fsRelatedOpen = show
        val panel = binding.fullscreenRelatedPanel
        panel.animate().cancel()
        if (show) {
            panel.visibility = View.VISIBLE
            panel.translationY = panel.height.takeIf { it > 0 }?.toFloat() ?: 260f
            panel.animate().translationY(0f).setDuration(220L).start()
        } else {
            panel.animate().translationY(panel.height.takeIf { it > 0 }?.toFloat() ?: 260f)
                .setDuration(200L)
                .withEndAction { panel.visibility = View.GONE }
                .start()
        }
    }

    private fun shortsQueryFor(topic: String, page: Int): String {
        val suffixes = listOf("mới nhất", "hot", "viral", "2026", "hay nhất")
        val suf = suffixes[page % suffixes.size]
        return when (topic) {
            "fun" -> "hài hước giải trí vietnam $suf #shorts"
            "music" -> "nhạc hay remix cover $suf #shorts"
            "study" -> "mẹo học tập kiến thức nhanh $suf #shorts"
            else -> {
                val q = recoEngine.nextDiscoveryQuery(page, listOf("viral vietnam #shorts", "trending #shorts"))
                if (q.contains("short", ignoreCase = true)) "$q $suf" else "$q $suf #shorts"
            }
        }
    }

    private fun pickFallbackShortUrl(stream: ExtractedStream, primary: String): String {
        val hls = stream.qualityOptions.firstOrNull { it.isHls && it.url.isNotBlank() && it.url != primary }?.url
        if (!hls.isNullOrBlank()) return hls
        val merged = if (stream.hdVideoUrl.isNotBlank() && stream.hdAudioUrl.isNotBlank()) {
            stream.hdVideoUrl + "\n" + stream.hdAudioUrl
        } else ""
        if (merged.isNotBlank() && merged != primary) return merged
        val other = stream.qualityOptions.firstOrNull { it.url.isNotBlank() && it.url != primary }?.url.orEmpty()
        if (other.isNotBlank()) return other
        return if (stream.url.isNotBlank() && stream.url != primary) stream.url else ""
    }

    private fun pickBestShortUrl(stream: ExtractedStream): String {
        val directOpts = stream.qualityOptions.filter { !it.isHls && it.url.isNotBlank() }
        // Ưu tiên luồng MP4 gộp sẵn 360p-720p: load nhanh gấp nhiều lần so với 1080p tách tiếng
        val fastMuxed = directOpts.filter { it.height in 360..720 }.maxByOrNull { it.height }?.url
            ?: directOpts.filter { it.height in 1..359 }.maxByOrNull { it.height }?.url
            ?: directOpts.minByOrNull { if (it.height > 0) it.height else Int.MAX_VALUE }?.url
        if (!fastMuxed.isNullOrBlank()) return fastMuxed
        if (stream.hdVideoUrl.isNotBlank() && stream.hdAudioUrl.isNotBlank()) {
            return stream.hdVideoUrl + "\n" + stream.hdAudioUrl
        }
        return stream.url
    }

    private fun preloadShortsAround(position: Int) {
        val targets = listOf(position + 1, position + 2, position + 3)
        for (idx in targets) {
            val card = shortsAdapter.getItem(idx) ?: continue
            val key = YouTubeUrlUtils.dedupKey(card.url)
            if (shortsStreamCache.containsKey(key)) continue
            shortsStreamCache[key] = "" // mark in-flight
            lifecycleScope.launch {
                val res = YouTubeExtractor.extract(card.url)
                res.onSuccess { stream ->
                    shortsStreamCache[key] = pickBestShortUrl(stream)
                    ShortsCache.prefetch(applicationContext, lifecycleScope, shortsStreamCache[key].orEmpty())
                    if (shortsStreamCache.size > 30) {
                        val first = shortsStreamCache.keys.firstOrNull()
                        if (first != null) shortsStreamCache.remove(first)
                    }
                }.onFailure {
                    shortsStreamCache.remove(key)
                }
            }
        }
    }

    private fun loadMoreShorts() {
        if (shortsLoadingMore) return
        shortsLoadingMore = true
        shortsPageIndex++
        val query = shortsQueryFor(shortsTopic, shortsPageIndex)
        lifecycleScope.launch {
            try {
                YouTubeExtractor.search(query).onSuccess { list ->
                    val shortItems = list.filter { !it.isLive && (it.durationSec <= 0L || it.durationSec <= 120L) }
                    val existing = (0 until shortsAdapter.itemCount)
                        .mapNotNull { shortsAdapter.getItem(it)?.url }
                        .map { YouTubeUrlUtils.dedupKey(it) }
                        .toHashSet()
                    val fresh = shortItems.filter { existing.add(YouTubeUrlUtils.dedupKey(it.url)) }
                    if (fresh.isNotEmpty()) shortsAdapter.appendItems(fresh)
                }
            } finally {
                shortsLoadingMore = false
            }
        }
    }

    private fun loadShortsFeed(topic: String) {
        shortsLoadJob?.cancel()
        shortsLoadedOnce = true
        binding.tvShortsStatus.text = "Đang tải Shorts..."
        binding.tvShortsStatus.visibility = View.VISIBLE
        val query = shortsQueryFor(topic, shortsPageIndex)

        shortsLoadJob = lifecycleScope.launch {
            YouTubeExtractor.search(query).onSuccess { list ->
                val shortItems = list.filter { !it.isLive && (it.durationSec <= 0L || it.durationSec <= 120L) }
                val finalItems = if (shortItems.isNotEmpty()) shortItems else list.filter { !it.isLive }
                shortsAdapter.submitList(finalItems)
                binding.tvShortsStatus.visibility = if (finalItems.isEmpty()) View.VISIBLE else View.GONE
                if (finalItems.isEmpty()) {
                    binding.tvShortsStatus.text = "Không tìm thấy video ngắn. Bấm làm mới nhé!"
                } else {
                    binding.vpShorts.setCurrentItem(0, false)
                    binding.vpShorts.post {
                        if (currentTab == TAB_SHORTS) {
                            playShortAt(0)
                            preloadShortsAround(0)
                        }
                    }
                }
            }.onFailure {
                binding.tvShortsStatus.text = "Lỗi tải Shorts. Bấm làm mới để thử lại."
                binding.tvShortsStatus.visibility = View.VISIBLE
            }
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun playShortAt(position: Int) {
        val card = shortsAdapter.getItem(position) ?: return
        val pv = shortsPlayerView ?: return
        val sp = shortsPlayer ?: return

        shortsExtractJob?.cancel()
        sp.stop()

        val holder = shortsAdapter.getHolder(position)
        if (holder != null) {
            (pv.parent as? ViewGroup)?.removeView(pv)
            holder.playerHost.addView(
                pv,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            holder.pbLoading.visibility = View.VISIBLE
            holder.ivThumb.visibility = View.VISIBLE
        }

        val key = YouTubeUrlUtils.dedupKey(card.url)
        val cachedUrl = shortsStreamCache[key].orEmpty()
        if (cachedUrl.isNotBlank()) {
            currentShortPos = position
            shortTriedFallback = false
            currentShortFallbackUrl = ""
            sp.setMediaSource(ShortsCache.source(applicationContext, cachedUrl))
            sp.volume = if (shortsMuted) 0f else 1f
            sp.prepare()
            sp.play()
            library.addToHistory(card)
            scheduleCloudSync(delayMs = 4000L)
            return
        }

        shortsExtractJob = lifecycleScope.launch {
            YouTubeExtractor.extract(card.url).onSuccess { stream ->
                val bestUrl = pickBestShortUrl(stream)
                shortsStreamCache[key] = bestUrl
                if (currentTab != TAB_SHORTS || binding.vpShorts.currentItem != position) return@onSuccess
                currentShortPos = position
                shortTriedFallback = false
                currentShortFallbackUrl = pickFallbackShortUrl(stream, bestUrl)
                sp.setMediaSource(ShortsCache.source(applicationContext, bestUrl))
                sp.volume = if (shortsMuted) 0f else 1f
                sp.prepare()
                sp.play()
                library.addToHistory(card)
                scheduleCloudSync(delayMs = 4000L)
            }.onFailure {
                shortsAdapter.getHolder(position)?.pbLoading?.visibility = View.GONE
            }
        }
    }

    private fun currentShareUrl(): String {
        val raw = currentStream?.sourceUrl?.takeIf { it.isNotBlank() } ?: activeVideoUrl.orEmpty()
        return if (raw.isNotBlank()) YouTubeUrlUtils.normalizeUrl(raw) else ""
    }

    private fun showPlayerMoreMenu() {
        val shareUrl = currentShareUrl()
        val title = currentStream?.title ?: activeVideoTitle.ifBlank { "Video TGY" }
        val options = arrayOf(
            "Chia sẻ link YouTube",
            "Sao chép link YouTube",
            "Thêm vào playlist"
        )
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        if (shareUrl.isBlank()) {
                            Toast.makeText(this, "Chưa có link video để chia sẻ", Toast.LENGTH_SHORT).show()
                        } else {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, title)
                                putExtra(Intent.EXTRA_TEXT, shareUrl)
                            }
                            startActivity(Intent.createChooser(send, "Chia sẻ link YouTube"))
                        }
                    }
                    1 -> {
                        if (shareUrl.isBlank()) {
                            Toast.makeText(this, "Chưa có link video để sao chép", Toast.LENGTH_SHORT).show()
                        } else {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("YouTube Link", shareUrl))
                            Toast.makeText(this, "Đã sao chép link YouTube", Toast.LENGTH_SHORT).show()
                        }
                    }
                    2 -> showAddToPlaylistDialog()
                }
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun showAddToPlaylistDialog() {
        val url = currentShareUrl()
        if (url.isBlank()) {
            Toast.makeText(this, "Chưa có video nào đang mở", Toast.LENGTH_SHORT).show()
            return
        }
        val stream = currentStream
        val card = VideoCard(
            title = stream?.title ?: activeVideoTitle.ifBlank { "Video" },
            url = url,
            channel = stream?.channel ?: "YouTube",
            thumbnailUrl = stream?.thumbnailUrl.orEmpty(),
            durationSec = stream?.durationSec ?: -1L,
            isLive = stream?.isLive == true
        )
        val names = library.getPlaylistNames()
        val items = Array(names.size + 1) { idx ->
            if (idx == 0) "+ Tạo playlist mới..." else names[idx - 1]
        }
        AlertDialog.Builder(this)
            .setTitle("Lưu vào playlist")
            .setItems(items) { _, which ->
                if (which == 0) {
                    showCreatePlaylistDialog(autoAddCard = card)
                } else {
                    val chosen = names[which - 1]
                    library.addToPlaylist(chosen, card)
                    scheduleCloudSync()
                    Toast.makeText(this, "Đã lưu vào \"$chosen\"", Toast.LENGTH_SHORT).show()
                    if (currentTab == TAB_LIBRARY && currentLibKey == LocalLibrary.KEY_PLAYLISTS) {
                        refreshLibrary(LocalLibrary.KEY_PLAYLISTS, pushHistory = false)
                    }
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showCreatePlaylistDialog(autoAddCard: VideoCard? = null) {
        val input = EditText(this).apply {
            hint = "Tên playlist mới (vd: Nhạc học bài)"
            setPadding(32, 24, 32, 24)
        }
        AlertDialog.Builder(this)
            .setTitle("Tạo playlist mới")
            .setView(input)
            .setPositiveButton("Tạo") { _, _ ->
                val name = input.text?.toString().orEmpty().trim()
                if (library.createPlaylist(name)) {
                    if (autoAddCard != null) {
                        library.addToPlaylist(name, autoAddCard)
                        Toast.makeText(this, "Đã tạo & lưu vào \"$name\"", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Đã tạo playlist \"$name\"", Toast.LENGTH_SHORT).show()
                    }
                    scheduleCloudSync()
                    if (currentTab == TAB_LIBRARY && currentLibKey == LocalLibrary.KEY_PLAYLISTS) {
                        refreshLibrary(LocalLibrary.KEY_PLAYLISTS, pushHistory = false)
                    }
                } else {
                    Toast.makeText(this, "Tên playlist trống hoặc đã tồn tại", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO_PERM && LocalMusicHelper.hasPermission(this)) {
            refreshLibrary(LocalLibrary.KEY_LOCAL_MUSIC, pushHistory = false)
        }
    }

    private fun updateFsQuickBarUi() {
        binding.playerView.findViewById<TextView>(R.id.btnFsSpeed)?.text =
            String.format(java.util.Locale.US, "%.2fx", currentSpeed).replace(".00x", ".0x")
        binding.playerView.findViewById<TextView>(R.id.btnFsPitch)?.apply {
            text = if (syncPitch) "Pitch ON" else "Pitch"
            setBackgroundResource(if (syncPitch) R.drawable.bg_btn_glass_active else R.drawable.bg_btn_glass)
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun setupMiniPlayerAndScrubPreview() {
        binding.miniPlayerBar.setOnClickListener {
            if (!activeVideoUrl.isNullOrBlank()) {
                switchTab(TAB_PLAYER)
                updateBackButtonsVisibility()
            }
        }
        binding.btnMiniPlayPause.setOnClickListener {
            controller?.let { c ->
                if (c.isPlaying) c.pause() else c.play()
                updateMiniPlayerUi()
            }
        }
        binding.btnPlayerMore.setOnClickListener { showPlayerMoreMenu() }
        binding.btnAddToPlaylist.setOnClickListener { showAddToPlaylistDialog() }
        binding.btnMiniClose.setOnClickListener {
            miniPlayerDismissed = true
            controller?.pause()
            binding.miniPlayerBar.visibility = View.GONE
        }

        val timeBar = binding.playerView.findViewById<ZigzagTimeBar>(androidx.media3.ui.R.id.exo_progress)
        val previewCard = binding.playerView.findViewById<View>(R.id.scrubPreviewCard)
        val previewThumb = binding.playerView.findViewById<android.widget.ImageView>(R.id.ivScrubPreviewThumb)
        val previewTime = binding.playerView.findViewById<TextView>(R.id.tvScrubPreviewTime)

        timeBar?.onScrubPreviewChanged = { scrubbing, posMs, frac ->
            if (previewCard != null) {
                if (scrubbing) {
                    previewCard.visibility = View.VISIBLE
                    val totalSec = (posMs / 1000L).coerceAtLeast(0L)
                    val hh = totalSec / 3600L
                    val mm = (totalSec % 3600L) / 60L
                    val ss = totalSec % 60L
                    previewTime?.text = if (hh > 0L) {
                        String.format(java.util.Locale.US, "%d:%02d:%02d", hh, mm, ss)
                    } else {
                        String.format(java.util.Locale.US, "%d:%02d", mm, ss)
                    }
                    val frameset = currentStream?.previewFrameset
                    if (frameset != null && previewThumb != null) {
                        val hit = StoryboardPreviewCache.getCachedFrame(frameset, posMs)
                        val frameKey = "sb:${currentStream?.videoId ?: activeVideoUrl}:${hit?.first ?: -1}"
                        if (hit?.second != null) {
                            previewThumb.tag = frameKey
                            previewThumb.setImageBitmap(hit.second)
                        } else if (previewThumb.tag != frameKey) {
                            previewThumb.tag = frameKey
                            lifecycleScope.launch {
                                val bmp = StoryboardPreviewCache.loadFrame(frameset, posMs)
                                if (bmp != null && previewThumb.tag == frameKey) {
                                    previewThumb.setImageBitmap(bmp)
                                }
                            }
                        }
                    } else {
                        val thumbUrl = currentStream?.thumbnailUrl.orEmpty()
                        if (thumbUrl.isNotBlank() && previewThumb != null && previewThumb.tag != thumbUrl) {
                            previewThumb.tag = thumbUrl
                            val cached = Images.cache.get(thumbUrl)
                            if (cached != null) {
                                previewThumb.setImageBitmap(cached)
                            } else {
                                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                    val bmp = runCatching { Images.download(thumbUrl, 320) }.getOrNull()
                                    if (bmp != null) {
                                        Images.cache.put(thumbUrl, bmp)
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                            if (previewThumb.tag == thumbUrl) previewThumb.setImageBitmap(bmp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val parentW = (previewCard.parent as? View)?.width ?: 0
                    val cardW = previewCard.width.takeIf { it > 0 } ?: 160
                    if (parentW > cardW) {
                        val maxShift = (parentW - cardW - 24).coerceAtLeast(0).toFloat()
                        previewCard.translationX = (frac * maxShift).coerceIn(0f, maxShift)
                    }
                } else {
                    previewCard.visibility = View.GONE
                }
            }
        }
    }

    private fun updateMiniPlayerUi() {
        val showOnTab = (currentTab == TAB_HOME || currentTab == TAB_LIBRARY)
        val hasVideo = !activeVideoUrl.isNullOrBlank() && controller != null
        if (!showOnTab || !hasVideo || miniPlayerDismissed) {
            binding.miniPlayerBar.visibility = View.GONE
            return
        }
        binding.miniPlayerBar.visibility = View.VISIBLE
        binding.tvMiniTitle.text = activeVideoTitle.ifBlank { "Đang phát" }
        binding.tvMiniChannel.text = currentStream?.channel?.ifBlank { "Đang phát nền" } ?: "Music Local"
        val playing = controller?.isPlaying == true
        binding.btnMiniPlayPause.setImageResource(
            if (playing) R.drawable.ic_pause_big else R.drawable.ic_play_circle
        )
        val thumbUrl = currentStream?.thumbnailUrl.orEmpty()
        if (thumbUrl.isNotBlank() && binding.ivMiniThumb.tag != thumbUrl) {
            binding.ivMiniThumb.tag = thumbUrl
            val cached = Images.cache.get(thumbUrl)
            if (cached != null) {
                binding.ivMiniThumb.setImageBitmap(cached)
            } else {
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val bmp = runCatching { Images.download(thumbUrl, 240) }.getOrNull()
                    if (bmp != null) {
                        Images.cache.put(thumbUrl, bmp)
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            if (binding.ivMiniThumb.tag == thumbUrl) binding.ivMiniThumb.setImageBitmap(bmp)
                        }
                    }
                }
            }
        }
    }
}
