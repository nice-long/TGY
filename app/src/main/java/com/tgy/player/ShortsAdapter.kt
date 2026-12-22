package com.tgy.player

import android.content.res.ColorStateList
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ShortsAdapter(
    private val scope: CoroutineScope,
    private val isLiked: (String) -> Boolean,
    private val isSaved: (String) -> Boolean,
    private val isMuted: () -> Boolean,
    private val isOverlayHidden: () -> Boolean,
    private val onToggleOverlay: () -> Boolean,
    private val onTapTogglePlay: () -> Boolean,
    private val onLike: (VideoCard, Boolean) -> Boolean,
    private val onSave: (VideoCard) -> Boolean,
    private val onToggleMute: () -> Boolean,
    private val onOpenFull: (VideoCard) -> Unit
) : RecyclerView.Adapter<ShortsAdapter.VH>() {

    private val items = mutableListOf<VideoCard>()
    private val holders = HashMap<Int, VH>()

    fun submitList(newItems: List<VideoCard>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun appendItems(more: List<VideoCard>) {
        if (more.isEmpty()) return
        val start = items.size
        items.addAll(more)
        notifyItemRangeInserted(start, more.size)
    }

    fun getItem(position: Int): VideoCard? = items.getOrNull(position)

    fun getHolder(position: Int): VH? = holders[position]

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_short_video, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val card = items[position]
        holders[position] = holder
        holder.tvTitle.text = card.title
        holder.tvChannel.text = if (card.channel.isNotBlank()) "@${card.channel}" else "Shorts"
        holder.pbLoading.visibility = View.GONE
        holder.ivThumb.visibility = View.VISIBLE
        holder.ivThumb.setImageDrawable(null)
        holder.ivCenterState.visibility = View.GONE
        holder.ivHeartBurst.visibility = View.GONE

        val thumbUrl = card.thumbnailUrl
        holder.ivThumb.tag = thumbUrl
        if (thumbUrl.isNotBlank()) {
            val cached = Images.cache.get(thumbUrl)
            if (cached != null) {
                holder.ivThumb.setImageBitmap(cached)
            } else {
                scope.launch(Dispatchers.IO) {
                    val bmp = runCatching { Images.download(thumbUrl, 1080) }.getOrNull()
                    if (bmp != null) {
                        Images.cache.put(thumbUrl, bmp)
                        withContext(Dispatchers.Main) {
                            if (holder.ivThumb.tag == thumbUrl) {
                                holder.ivThumb.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }
        }

        val ctx = holder.itemView.context
        val pink = ContextCompat.getColor(ctx, R.color.neon_pink_soft)
        val white = ContextCompat.getColor(ctx, android.R.color.white)

        fun styleLike(liked: Boolean) {
            holder.ivLike.setImageResource(if (liked) R.drawable.ic_heart_filled else R.drawable.ic_heart)
            ImageViewCompat.setImageTintList(holder.ivLike, ColorStateList.valueOf(if (liked) pink else white))
            holder.tvLike.text = if (liked) "Đã thích" else "Thích"
        }

        fun styleSave(saved: Boolean) {
            holder.ivSave.setImageResource(if (saved) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark)
            ImageViewCompat.setImageTintList(holder.ivSave, ColorStateList.valueOf(if (saved) pink else white))
            holder.tvSave.text = if (saved) "Đã lưu" else "Lưu"
        }

        fun styleMute(muted: Boolean) {
            ImageViewCompat.setImageTintList(holder.ivMute, ColorStateList.valueOf(if (muted) pink else white))
            holder.tvMute.text = if (muted) "Tắt tiếng" else "Tiếng"
        }

        fun applyOverlayVisibility(hidden: Boolean) {
            val alpha = if (hidden) 0f else 1f
            holder.rightActions.animate().alpha(alpha).setDuration(180L).withEndAction {
                holder.rightActions.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
            }.start()
            holder.bottomInfo.animate().alpha(alpha).setDuration(180L).withEndAction {
                holder.bottomInfo.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
            }.start()
            ImageViewCompat.setImageTintList(holder.btnEye, ColorStateList.valueOf(if (hidden) pink else white))
        }

        fun showPlayPausePulse(isNowPlaying: Boolean) {
            holder.ivCenterState.setImageResource(
                if (isNowPlaying) R.drawable.ic_play_circle else R.drawable.ic_pause_big
            )
            holder.ivCenterState.animate().cancel()
            holder.ivCenterState.visibility = View.VISIBLE
            holder.ivCenterState.alpha = 0.95f
            holder.ivCenterState.scaleX = 0.78f
            holder.ivCenterState.scaleY = 0.78f
            holder.ivCenterState.animate()
                .scaleX(1.06f).scaleY(1.06f)
                .alpha(if (isNowPlaying) 0f else 0.92f)
                .setDuration(if (isNowPlaying) 380L else 180L)
                .withEndAction {
                    if (isNowPlaying) holder.ivCenterState.visibility = View.GONE
                }.start()
        }

        fun showHeartBurst() {
            holder.ivHeartBurst.animate().cancel()
            holder.ivHeartBurst.visibility = View.VISIBLE
            holder.ivHeartBurst.alpha = 1f
            holder.ivHeartBurst.scaleX = 0.45f
            holder.ivHeartBurst.scaleY = 0.45f
            holder.ivHeartBurst.animate()
                .scaleX(1.22f).scaleY(1.22f)
                .alpha(0f)
                .setDuration(550L)
                .withEndAction { holder.ivHeartBurst.visibility = View.GONE }
                .start()
        }

        styleLike(isLiked(card.url))
        styleSave(isSaved(card.url))
        styleMute(isMuted())
        val hiddenNow = isOverlayHidden()
        holder.rightActions.visibility = if (hiddenNow) View.INVISIBLE else View.VISIBLE
        holder.rightActions.alpha = if (hiddenNow) 0f else 1f
        holder.bottomInfo.visibility = if (hiddenNow) View.INVISIBLE else View.VISIBLE
        holder.bottomInfo.alpha = if (hiddenNow) 0f else 1f
        ImageViewCompat.setImageTintList(holder.btnEye, ColorStateList.valueOf(if (hiddenNow) pink else white))

        val gesture = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val nowPlaying = onTapTogglePlay()
                showPlayPausePulse(nowPlaying)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val likedNow = onLike(card, true)
                styleLike(likedNow)
                showHeartBurst()
                return true
            }
        })

        holder.tapOverlay.setOnTouchListener { _, event ->
            gesture.onTouchEvent(event)
            true
        }

        holder.btnEye.setOnClickListener {
            val hidden = onToggleOverlay()
            applyOverlayVisibility(hidden)
        }
        holder.btnLike.setOnClickListener { styleLike(onLike(card, false)) }
        holder.btnSave.setOnClickListener { styleSave(onSave(card)) }
        holder.btnMute.setOnClickListener { styleMute(onToggleMute()) }
        holder.btnOpenFull.setOnClickListener { onOpenFull(card) }
    }

    override fun onViewRecycled(holder: VH) {
        val pos = holder.bindingAdapterPosition
        if (pos != RecyclerView.NO_POSITION) holders.remove(pos)
        super.onViewRecycled(holder)
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val playerHost: FrameLayout = v.findViewById(R.id.shortPlayerHost)
        val ivThumb: ImageView = v.findViewById(R.id.ivShortThumb)
        val pbLoading: ProgressBar = v.findViewById(R.id.pbShortLoading)
        val tapOverlay: View = v.findViewById(R.id.shortTapOverlay)
        val ivCenterState: ImageView = v.findViewById(R.id.ivShortCenterState)
        val ivHeartBurst: ImageView = v.findViewById(R.id.ivShortHeartBurst)
        val btnEye: ImageView = v.findViewById(R.id.btnShortEye)
        val rightActions: View = v.findViewById(R.id.shortRightActions)
        val bottomInfo: View = v.findViewById(R.id.shortBottomInfo)
        val tvChannel: TextView = v.findViewById(R.id.tvShortChannel)
        val tvTitle: TextView = v.findViewById(R.id.tvShortTitle)
        val btnLike: View = v.findViewById(R.id.btnShortLike)
        val ivLike: ImageView = v.findViewById(R.id.ivShortLike)
        val tvLike: TextView = v.findViewById(R.id.tvShortLike)
        val btnSave: View = v.findViewById(R.id.btnShortSave)
        val ivSave: ImageView = v.findViewById(R.id.ivShortSave)
        val tvSave: TextView = v.findViewById(R.id.tvShortSave)
        val btnMute: View = v.findViewById(R.id.btnShortMute)
        val ivMute: ImageView = v.findViewById(R.id.ivShortMute)
        val tvMute: TextView = v.findViewById(R.id.tvShortMute)
        val btnOpenFull: View = v.findViewById(R.id.btnShortOpenFull)
    }
}
