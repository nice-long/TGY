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
        private val thumbCache = object : LruCache<String, Bitmap>(48) {}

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
        return VH(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.tvTitle.text = item.title
        holder.tvMeta.text = item.channel.ifBlank { "YouTube" }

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
                        URL(thumbUrl).openStream().use { BitmapFactory.decodeStream(it) }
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
