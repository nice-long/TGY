package com.tgy.player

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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class LibraryAdapter(
    private val onClick: (VideoCard) -> Unit,
    private val onDelete: ((VideoCard) -> Unit)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    sealed class Row {
        data class Header(val title: String) : Row()
        data class Item(val card: VideoCard, val showTime: Boolean, val showDelete: Boolean) : Row()
    }

    private val rows = mutableListOf<Row>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ITEM = 1
        private val thumbCache get() = Images.cache

        private fun startOfDayMs(timeMs: Long): Long {
            val cal = Calendar.getInstance()
            cal.timeInMillis = timeMs
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            return cal.timeInMillis
        }

        private fun formatGroupLabel(timestampMs: Long, nowMs: Long): String {
            if (timestampMs <= 0L) return "Trước đó"
            val itemDay = startOfDayMs(timestampMs)
            val today = startOfDayMs(nowMs)
            val oneDay = 24L * 60L * 60L * 1000L
            val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale("vi", "VN")).format(Date(timestampMs))
            return when {
                itemDay >= today -> "Hôm nay • $dateStr"
                itemDay >= today - oneDay -> "Hôm qua • $dateStr"
                else -> dateStr
            }
        }

        private fun formatClockDateTime(timestampMs: Long): String {
            if (timestampMs <= 0L) return ""
            return SimpleDateFormat("HH:mm • dd/MM/yyyy", Locale("vi", "VN")).format(Date(timestampMs))
        }
    }

    fun submitGrouped(items: List<VideoCard>, showTime: Boolean, allowDelete: Boolean = true) {
        rows.clear()
        if (items.isNotEmpty()) {
            val nowMs = System.currentTimeMillis()
            val hasAnyTimestamp = items.any { it.lastWatchedAt > 0L }
            if (!hasAnyTimestamp) {
                items.forEach { rows.add(Row.Item(it, showTime = false, showDelete = allowDelete)) }
            } else {
                var lastHeader: String? = null
                for (item in items) {
                    val label = formatGroupLabel(item.lastWatchedAt, nowMs)
                    if (label != lastHeader) {
                        rows.add(Row.Header(label))
                        lastHeader = label
                    }
                    rows.add(Row.Item(item, showTime = showTime, showDelete = allowDelete))
                }
            }
        }
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int {
        return when (rows[position]) {
            is Row.Header -> TYPE_HEADER
            is Row.Item -> TYPE_ITEM
        }
    }

    override fun getItemCount(): Int = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderVH(inflater.inflate(R.layout.item_library_header, parent, false))
        } else {
            ItemVH(inflater.inflate(R.layout.item_video_compact, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.Header -> (holder as HeaderVH).tvDateHeader.text = row.title
            is Row.Item -> bindItem(holder as ItemVH, row.card, row.showTime, row.showDelete)
        }
    }

    private fun bindItem(holder: ItemVH, item: VideoCard, showTime: Boolean, showDelete: Boolean) {
        holder.tvTitle.text = item.title
        val ch = item.channel.ifBlank { "YouTube" }
        val time = if (showTime) formatClockDateTime(item.lastWatchedAt) else ""
        holder.tvMeta.text = if (time.isNotEmpty()) "$ch • $time" else ch

        val durText = if (item.isLive) "LIVE" else VideoAdapter.formatDuration(item.durationSec)
        if (item.isLive) {
            holder.tvDuration.setBackgroundColor(android.graphics.Color.parseColor("#E53935"))
        } else {
            holder.tvDuration.setBackgroundResource(R.drawable.bg_badge_duration)
        }
        if (durText.isNotEmpty()) {
            holder.tvDuration.text = durText
            holder.tvDuration.visibility = View.VISIBLE
        } else {
            holder.tvDuration.visibility = View.GONE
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

        if (showDelete && onDelete != null) {
            holder.btnDeleteItem.visibility = View.VISIBLE
            holder.btnDeleteItem.setOnClickListener { onDelete.invoke(item) }
        } else {
            holder.btnDeleteItem.visibility = View.GONE
            holder.btnDeleteItem.setOnClickListener(null)
        }

        holder.itemView.setOnClickListener { onClick(item) }
    }

    class HeaderVH(view: View) : RecyclerView.ViewHolder(view) {
        val tvDateHeader: TextView = view.findViewById(R.id.tvDateHeader)
    }

    class ItemVH(view: View) : RecyclerView.ViewHolder(view) {
        val ivThumb: ImageView = view.findViewById(R.id.ivThumb)
        val tvDuration: TextView = view.findViewById(R.id.tvDuration)
        val tvTitle: TextView = view.findViewById(R.id.tvTitle)
        val tvMeta: TextView = view.findViewById(R.id.tvMeta)
        val btnDeleteItem: ImageView = view.findViewById(R.id.btnDeleteItem)
    }
}
