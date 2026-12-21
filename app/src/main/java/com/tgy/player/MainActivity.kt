package com.tgy.player

import android.app.DownloadManager
import android.app.PictureInPictureParams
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
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import android.widget.LinearLayout
import androidx.media3.common.C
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

    private lateinit var homeAdapter: VideoAdapter
    private lateinit var relatedAdapter: VideoAdapter
    private lateinit var libraryAdapter: VideoAdapter
    private lateinit var suggestionAdapter: ArrayAdapter<String>

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var pendingMediaItem: MediaItem? = null

    private var currentSpeed = 1.0f
    private var syncPitch = false
    private var currentStream: ExtractedStream? = null
    private var activeVideoUrl: String? = null
    private var activeVideoTitle: String = ""
    private var activeVideoStartedAtMs: Long = 0L
    private var activeVideoEnded: Boolean = false

    private var currentLibKey = LocalLibrary.KEY_HISTORY
    private var currentTab = TAB_HOME
    private var currentScreen: ScreenState = ScreenState.HomeTrending()
    private val backStack = ArrayDeque<ScreenState>()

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
    private var extractJob: Job? = null
    private var abLoopJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var suppressSuggestionWatcher = false

    private var repeatMode = Player.REPEAT_MODE_OFF
    private var isAudioOnly = false
    private var selectedSubtitle: SubtitleOption? = null
    private var repeatPointAMs: Long? = null
    private var repeatPointBMs: Long? = null
    private var sleepUntilMs: Long = 0L
    private var sleepAtEndOfVideo = false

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
                            styleRepeatButton()
                        }
                        controller?.pause()
                        Toast.makeText(this@MainActivity, "Đã dừng phát khi hết video", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        library = LocalLibrary(this)

        setupWindowInsets()
        setupLists()
        setupNavigation()
        setupSearch()
        setupPlayerControls()
        setupLibraryControls()
        setupBackNavigation()
        applyNormalPlayerHeight()
        updateBackButtonsVisibility()

        loadTrending(isRefresh = false)
        handleIncomingShare(intent)
    }

    override fun onStart() {
        super.onStart()
        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture !== future) return@addListener
            val connected = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = connected
            connected.addListener(playerListener)
            binding.playerView.player = connected
            connected.repeatMode = repeatMode
            applyTrackPreferences(connected)
            applySpeedAndPitch()
            startAbLoopMonitor()

            val pending = pendingMediaItem
            if (pending != null) {
                pendingMediaItem = null
                connected.setMediaItem(pending)
                connected.prepare()
                connected.play()
                applySpeedAndPitch()
            }
        }, MoreExecutors.directExecutor())
    }

    override fun onStop() {
        super.onStop()
        abLoopJob?.cancel()
        abLoopJob = null
        controller?.removeListener(playerListener)
        binding.playerView.player = null
        val future = controllerFuture
        controllerFuture = null
        controller = null
        future?.let { MediaController.releaseFuture(it) }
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
                if (!handleBackAction()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        binding.btnBackHome.setOnClickListener { handleBackAction() }
        binding.btnBackPlayer.setOnClickListener { handleBackAction() }
        binding.btnBackLibrary.setOnClickListener { handleBackAction() }
    }

    private fun handleBackAction(): Boolean {
        if (binding.etSearch.isPopupShowing) {
            binding.etSearch.dismissDropDown()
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
                if (state.videoUrl.isNotBlank()) {
                    loadAndPlay(state.videoUrl, pushHistory = false)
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
        val showHomeBack = isHomeSearchMode || backStack.isNotEmpty()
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

    private fun setupLists() {
        homeAdapter = VideoAdapter(isLargeHomeCard = true) { item ->
            openVideo(item.url, titleHint = item.title, pushHistory = true)
        }
        relatedAdapter = VideoAdapter(isLargeHomeCard = false) { item ->
            openVideo(item.url, titleHint = item.title, pushHistory = true)
        }
        libraryAdapter = VideoAdapter(isLargeHomeCard = false) { item ->
            openVideo(item.url, titleHint = item.title, pushHistory = true)
        }

        binding.rvHome.layoutManager = LinearLayoutManager(this)
        binding.rvHome.adapter = homeAdapter

        binding.rvRelated.layoutManager = LinearLayoutManager(this)
        binding.rvRelated.adapter = relatedAdapter

        binding.rvLibrary.layoutManager = LinearLayoutManager(this)
        binding.rvLibrary.adapter = libraryAdapter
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

    private fun switchTab(tab: Int) {
        if (currentTab == TAB_HOME && tab != TAB_HOME) {
            val scroll = binding.rvHome.layoutManager?.onSaveInstanceState()
            if (isHomeSearchMode) homeSearchScrollState = scroll else homeTrendingScrollState = scroll
        }
        currentTab = tab
        binding.tabHome.visibility = if (tab == TAB_HOME) View.VISIBLE else View.GONE
        binding.tabPlayer.visibility = if (tab == TAB_PLAYER) View.VISIBLE else View.GONE
        binding.tabLibrary.visibility = if (tab == TAB_LIBRARY) View.VISIBLE else View.GONE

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

        styleNav(tab == TAB_HOME, binding.pillHome, binding.ivNavHome, binding.tvNavHome)
        styleNav(tab == TAB_PLAYER, binding.pillPlayer, binding.ivNavPlayer, binding.tvNavPlayer)
        styleNav(tab == TAB_LIBRARY, binding.pillLibrary, binding.ivNavLibrary, binding.tvNavLibrary)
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
        binding.btnRefreshHome.animate().rotationBy(360f).setDuration(420L).start()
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
            pushCurrentStateBefore(ScreenState.HomeSearch(query = cleanQuery))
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
                val filtered = library.filterFeed(rawItems, hideRecent24h = false)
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
        currentScreen = ScreenState.HomeTrending()
        updateBackButtonsVisibility()

        binding.tvHomeEmpty.visibility = View.GONE
        binding.tvHomeStatus.text = if (isRefresh) "Đang làm mới đề xuất..." else "Đang tải video đề xuất..."

        homeLoadJob = lifecycleScope.launch {
            YouTubeExtractor.trending().onSuccess { rawItems ->
                val filtered = library.filterFeed(
                    rawItems = rawItems,
                    hideRecent24h = true,
                    sessionShownKeys = if (isRefresh) sessionShownTrendingKeys else emptySet()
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
                    else -> DEFAULT_TRENDING_STATUS
                }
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

    private fun renderHomeList(
        items: List<VideoCard>,
        statusText: String,
        showEmptyCooldown: Boolean
    ) {
        binding.tvHomeStatus.text = statusText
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
                durationSec = stream.durationSec
            )
            val liked = library.toggle(LocalLibrary.KEY_LIKED, card)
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
                durationSec = stream.durationSec
            )
            val saved = library.toggle(LocalLibrary.KEY_SAVED, card)
            styleSaveButton(saved)
            Toast.makeText(this, if (saved) "Đã lưu vào Thư viện" else "Đã bỏ lưu", Toast.LENGTH_SHORT).show()
        }

        binding.btnDownload.setOnClickListener {
            val stream = currentStream ?: return@setOnClickListener
            downloadCurrentStream(stream)
        }

        binding.btnRepeatMode.setOnClickListener { cycleRepeatMode() }
        binding.btnAudioOnly.setOnClickListener { toggleAudioOnly() }
        binding.btnSubtitles.setOnClickListener { showSubtitlesDialog() }
        binding.btnSleepTimer.setOnClickListener { showSleepTimerDialog() }

        binding.btnSetA.setOnClickListener { setRepeatPointA() }
        binding.btnSetB.setOnClickListener { setRepeatPointB() }
        binding.btnClearAb.setOnClickListener { clearAbRepeat() }

        styleRepeatButton()
        styleAudioOnlyButton()
        styleSubtitleButton()
        styleSleepTimerButton()
        updateAbRepeatUi()
    }

    private fun cycleRepeatMode() {
        repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
        controller?.repeatMode = repeatMode
        styleRepeatButton()
    }

    private fun styleRepeatButton() {
        val pink = ContextCompat.getColor(this, R.color.neon_pink_soft)
        val white = ContextCompat.getColor(this, R.color.text_primary)
        val active = repeatMode != Player.REPEAT_MODE_OFF
        binding.btnRepeatMode.setBackgroundResource(if (active) R.drawable.bg_btn_glass_active else R.drawable.bg_btn_glass)
        ImageViewCompat.setImageTintList(binding.ivRepeatMode, ColorStateList.valueOf(if (active) pink else white))
        binding.tvRepeatMode.setTextColor(if (active) pink else white)
        binding.tvRepeatMode.text = when (repeatMode) {
            Player.REPEAT_MODE_ONE -> "Lặp: 1 bài"
            Player.REPEAT_MODE_ALL -> "Lặp: Tất cả"
            else -> "Lặp: Tắt"
        }
    }

    private fun toggleAudioOnly() {
        isAudioOnly = !isAudioOnly
        controller?.let { applyTrackPreferences(it) }
        styleAudioOnlyButton()
        applyAudioOnlyVisual()
    }

    private fun styleAudioOnlyButton() {
        val pink = ContextCompat.getColor(this, R.color.neon_pink_soft)
        val white = ContextCompat.getColor(this, R.color.text_primary)
        binding.btnAudioOnly.setBackgroundResource(if (isAudioOnly) R.drawable.bg_btn_glass_active else R.drawable.bg_btn_glass)
        ImageViewCompat.setImageTintList(binding.ivAudioOnly, ColorStateList.valueOf(if (isAudioOnly) pink else white))
        binding.tvAudioOnly.setTextColor(if (isAudioOnly) pink else white)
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
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, isAudioOnly)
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
                    styleSubtitleButton()
                } else {
                    val chosen = subs[which - 1]
                    selectedSubtitle = chosen
                    styleSubtitleButton()
                    reloadCurrentStreamWithSubtitle(stream, chosen)
                }
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun styleSubtitleButton() {
        val pink = ContextCompat.getColor(this, R.color.neon_pink_soft)
        val white = ContextCompat.getColor(this, R.color.text_primary)
        val active = selectedSubtitle != null
        binding.btnSubtitles.setBackgroundResource(if (active) R.drawable.bg_btn_glass_active else R.drawable.bg_btn_glass)
        ImageViewCompat.setImageTintList(binding.ivSubtitles, ColorStateList.valueOf(if (active) pink else white))
        binding.tvSubtitles.setTextColor(if (active) pink else white)
        val lang = selectedSubtitle?.languageTag?.substringBefore('-')?.uppercase()
        binding.tvSubtitles.text = if (lang.isNullOrBlank()) "CC" else "CC: $lang"
    }

    private fun buildMediaItemForStream(stream: ExtractedStream, subtitle: SubtitleOption?): MediaItem {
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
        return if (h > 0L) String.format("%d:%02d:%02d", h, m, s)
        else String.format("%d:%02d", m, s)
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
                    Toast.makeText(this@MainActivity, "Đã dừng phát theo hẹn giờ", Toast.LENGTH_SHORT).show()
                    break
                }
                binding.tvSleepTimer.text = formatTimeMs(remainMs)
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

    private fun styleSleepTimerButton() {
        val pink = ContextCompat.getColor(this, R.color.neon_pink_soft)
        val white = ContextCompat.getColor(this, R.color.text_primary)
        val active = sleepUntilMs > 0L || sleepAtEndOfVideo
        binding.btnSleepTimer.setBackgroundResource(if (active) R.drawable.bg_btn_glass_active else R.drawable.bg_btn_glass)
        ImageViewCompat.setImageTintList(binding.ivSleepTimer, ColorStateList.valueOf(if (active) pink else white))
        binding.tvSleepTimer.setTextColor(if (active) pink else white)
        binding.tvSleepTimer.text = when {
            sleepAtEndOfVideo -> "Hết bài"
            sleepUntilMs > 0L -> formatTimeMs(sleepUntilMs - System.currentTimeMillis())
            else -> "Hẹn giờ"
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
            library.addToDownloads(
                VideoCard(
                    title = stream.title,
                    url = stream.sourceUrl,
                    channel = stream.channel,
                    thumbnailUrl = stream.thumbnailUrl,
                    durationSec = stream.durationSec
                )
            )
            Toast.makeText(this, "Bắt đầu tải xuống thư mục Download", Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            Toast.makeText(this, "Lỗi tải: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun setupLibraryControls() {
        binding.btnLibHistory.setOnClickListener { refreshLibrary(LocalLibrary.KEY_HISTORY, pushHistory = false) }
        binding.btnLibLiked.setOnClickListener { refreshLibrary(LocalLibrary.KEY_LIKED, pushHistory = false) }
        binding.btnLibSaved.setOnClickListener { refreshLibrary(LocalLibrary.KEY_SAVED, pushHistory = false) }
        binding.btnLibDownloads.setOnClickListener { refreshLibrary(LocalLibrary.KEY_DOWNLOADS, pushHistory = false) }

        binding.btnClearHistory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Xóa lịch sử xem?")
                .setMessage("Toàn bộ video trong mục Lịch sử và bộ lọc ẩn 24h sẽ được đặt lại.")
                .setPositiveButton("Xóa hết") { _, _ ->
                    library.clearKey(LocalLibrary.KEY_HISTORY)
                    refreshLibrary(LocalLibrary.KEY_HISTORY, pushHistory = false)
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
        }
    }

    private fun loadAndPlay(url: String, pushHistory: Boolean, titleHint: String = "") {
        val normalizedUrl = YouTubeUrlUtils.normalizeUrl(url)
        if (pushHistory) {
            pushCurrentStateBefore(ScreenState.Player(normalizedUrl, titleHint))
        }
        recordEarlySkipIfApplicable(normalizedUrl)

        extractJob?.cancel()
        clearAbRepeat()
        selectedSubtitle = null
        styleSubtitleButton()
        renderChapters(emptyList())

        activeVideoUrl = normalizedUrl
        activeVideoTitle = titleHint.ifBlank { "Đang tải..." }
        activeVideoStartedAtMs = 0L
        activeVideoEnded = false
        currentScreen = ScreenState.Player(normalizedUrl, activeVideoTitle)

        binding.tvErrorBanner.visibility = View.GONE
        binding.tvStatus.text = "Đang lấy link video..."
        binding.tvPlayerTopTitle.text = titleHint.ifBlank { "Đang tải video..." }
        binding.playerMetaRow.visibility = View.GONE
        applyAudioOnlyVisual()

        extractJob = lifecycleScope.launch {
            YouTubeExtractor.extract(normalizedUrl).onSuccess { stream ->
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
                    durationSec = stream.durationSec
                )
                library.addToHistory(card)
                updateActionButtons(stream.sourceUrl)

                val currentKey = stream.videoId ?: YouTubeUrlUtils.dedupKey(stream.sourceUrl)
                val filteredRelated = library.filterFeed(
                    rawItems = stream.related,
                    excludeKey = currentKey,
                    hideRecent24h = true
                )
                relatedAdapter.submitList(filteredRelated.items)

                binding.tvStatus.text = stream.title
                binding.tvPlayerTopTitle.text = stream.title
                binding.tvPlayerChannel.text = stream.channel
                binding.tvQualityBadge.text = stream.infoText
                binding.playerMetaRow.visibility = View.VISIBLE
                renderChapters(stream.chapters)
                applyAudioOnlyVisual()

                val mediaItem = buildMediaItemForStream(stream, selectedSubtitle)
                val activeController = controller
                if (activeController != null) {
                    activeController.setMediaItem(mediaItem)
                    activeController.repeatMode = repeatMode
                    applyTrackPreferences(activeController)
                    activeController.prepare()
                    activeController.play()
                    applySpeedAndPitch()
                } else {
                    pendingMediaItem = mediaItem
                }
            }.onFailure { err ->
                binding.tvStatus.text = "Không tải được video"
                binding.tvPlayerTopTitle.text = "Lỗi tải video"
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
    }

    companion object {
        private const val TAB_HOME = 0
        private const val TAB_PLAYER = 1
        private const val TAB_LIBRARY = 2
        private const val MAX_BACK_STACK = 25
        private const val DEFAULT_TRENDING_STATUS = "Đề xuất hôm nay"
    }
}
