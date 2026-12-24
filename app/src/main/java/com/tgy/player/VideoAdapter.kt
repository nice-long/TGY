package com.tgy.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

class VideoAdapter(
    private val isLargeHomeCard: Boolean = false,
    private val onClick: (VideoCard) -> Unit
) : RecyclerView.Adapter<VideoAdapter.VH>() {

    private val items = mutableListOf<VideoCard>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        var onChannelClick: ((VideoCard) -> Unit)? = null
        var onMoreClick: ((View, VideoCard) -> Unit)? = null

        fun formatCount(n: Long): String {
            fun short(d: Double, unit: String) =
                String.format(java.util.Locale.US, "%.1f", d).removeSuffix(".0").replace('.', ',') + unit
            return when {
                n >= 1_000_000_000L -> short(n / 1e9, " T")
                n >= 1_000_000L -> short(n / 1e6, " Tr")
                n >= 1_000L -> short(n / 1e3, " N")
                else -> n.toString()
            }
        }

        private val thumbCache get() = Images.cache

        fun formatDuration(sec: Long): String {
            if (sec <= 0L) return ""
            val h = sec / 3600
            val m = (sec % 3600) / 60
            val s = sec % 60
            return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
            else String.format(java.util.Locale.US, "%d:%02d", m, s)
        }
    }

    fun submitList(newItems: List<VideoCard>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun appendItems(moreItems: List<VideoCard>) {
        if (moreItems.isEmpty()) return
        val start = items.size
        items.addAll(moreItems)
        notifyItemRangeInserted(start, moreItems.size)
    }

    fun currentItems(): List<VideoCard> = items.toList()

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val ivThumb: ImageView = view.findViewById(R.id.ivThumb)
        val tvDuration: TextView = view.findViewById(R.id.tvDuration)
        val tvTitle: TextView = view.findViewById(R.id.tvTitle)
        val tvMeta: TextView = view.findViewById(R.id.tvMeta)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val layoutRes = if (isLargeHomeCard) R.layout.item_video_home else R.layout.item_video_compact
        val view = LayoutInflater.from(parent.context).inflate(layoutRes, parent, false)
        val thumb = view.findViewById<ImageView>(R.id.ivThumb)
        val bar = android.widget.ProgressBar(parent.context, null, android.R.attr.progressBarStyleHorizontal).apply {
            tag = "resume"
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FF3B9A"))
        }
        val height = (5 * parent.resources.displayMetrics.density).toInt()
        (thumb.parent as android.widget.FrameLayout).addView(
            bar, android.widget.FrameLayout.LayoutParams(-1, height, android.view.Gravity.BOTTOM)
        )
        val dp = parent.resources.displayMetrics.density
        val more = TextView(parent.context).apply {
            tag = "more"
            text = "⋮"
            textSize = 20f
            gravity = android.view.Gravity.CENTER
            setTextColor(Color.WHITE)
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
            contentDescription = "Tuỳ chọn video"
        }
        (thumb.parent as android.widget.FrameLayout).addView(
            more, android.widget.FrameLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt(), android.view.Gravity.TOP or android.view.Gravity.END)
        )
        return VH(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.tvTitle.text = item.title
        holder.itemView.findViewWithTag<View>("more").setOnClickListener { onMoreClick?.invoke(it, item) }
        holder.tvMeta.text = listOfNotNull(
            item.channel.ifBlank { "YouTube" },
            if (item.viewCount >= 0) "${formatCount(item.viewCount)} lượt xem" else null,
            item.uploaded.ifBlank { null }
        ).joinToString(" • ")
        if (item.channelUrl.isNotBlank()) {
            holder.tvMeta.setOnClickListener { onChannelClick?.invoke(item) }
        } else {
            holder.tvMeta.setOnClickListener(null)
            holder.tvMeta.isClickable = false
        }

        if (item.isLive) {
            holder.tvDuration.text = "LIVE"
            holder.tvDuration.setBackgroundColor(Color.parseColor("#E53935"))
            holder.tvDuration.setTextColor(Color.WHITE)
            holder.tvDuration.visibility = View.VISIBLE
        } else {
            holder.tvDuration.setBackgroundResource(R.drawable.bg_badge_duration)
            val durText = formatDuration(item.durationSec)
            if (durText.isNotEmpty()) {
                holder.tvDuration.text = durText
                holder.tvDuration.visibility = View.VISIBLE
            } else {
                holder.tvDuration.visibility = View.GONE
            }
        }

        val percent = WatchProgress.percent(holder.itemView.context, item.url)
        holder.itemView.findViewWithTag<android.widget.ProgressBar>("resume").apply {
            visibility = if (percent > 0) View.VISIBLE else View.GONE
            progress = percent
        }
        if (percent > 0) {
            holder.tvDuration.text = "XEM TIẾP • $percent%"
            holder.tvDuration.visibility = View.VISIBLE
        }

        val thumbUrl = item.thumbnailUrl
        holder.ivThumb.tag = thumbUrl
        if (thumbUrl.isBlank()) {
            holder.ivThumb.setImageDrawable(null)
        } else {
            val cached = thumbCache.get(thumbUrl)
            if (cached != null) {
                holder.ivThumb.setImageBitmap(cached)
            } else {
                holder.ivThumb.setImageDrawable(null)
                scope.launch {
                    val bmp = runCatching {
                        Images.download(thumbUrl, 480)
                    }.getOrNull()
                    if (bmp != null) {
                        thumbCache.put(thumbUrl, bmp)
                        withContext(Dispatchers.Main) {
                            if (holder.ivThumb.tag == thumbUrl) {
                                holder.ivThumb.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }
        }

        holder.itemView.setOnClickListener { onClick(item) }
        holder.itemView.animeTap(1.02f, 0.95f)
    }
}
