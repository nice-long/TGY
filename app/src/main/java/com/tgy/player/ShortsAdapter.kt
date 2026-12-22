package com.tgy.player

import android.content.res.ColorStateList
import android.view.LayoutInflater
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
    private val onTapTogglePlay: () -> Unit,
    private val onLike: (VideoCard) -> Boolean,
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

        val thumbUrl = card.thumbnailUrl
        holder.ivThumb.tag = thumbUrl
        if (thumbUrl.isNotBlank()) {
            val cached = Images.cache.get(thumbUrl)
            if (cached != null) {
                holder.ivThumb.setImageBitmap(cached)
            } else {
                scope.launch(Dispatchers.IO) {
                    val bmp = runCatching { Images.download(thumbUrl, 720) }.getOrNull()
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

        styleLike(isLiked(card.url))
        styleSave(isSaved(card.url))
        styleMute(isMuted())

        holder.tapOverlay.setOnClickListener { onTapTogglePlay() }
        holder.btnLike.setOnClickListener { styleLike(onLike(card)) }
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
