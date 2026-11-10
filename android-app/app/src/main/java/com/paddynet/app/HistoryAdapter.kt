package com.paddynet.app

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Scan cards. With [showDayHeaders] the list is split into Today, Yesterday and older dates. */
class HistoryAdapter(
    private val onClick: (Diagnosis) -> Unit,
    private val onLongClick: (Diagnosis) -> Unit = {},
    showDayHeaders: Boolean = false,
) : ListAdapter<Diagnosis, HistoryAdapter.Holder>(Diff) {

    /** Day headers only make sense when the list is in date order, so History turns them off for other sorts. */
    var showDayHeaders: Boolean = showDayHeaders
        set(value) {
            if (field != value) {
                field = value
                notifyItemRangeChanged(0, itemCount)
            }
        }

    private val dateFormat = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault())
    private val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val dayFormat = SimpleDateFormat("EEEE, d MMM yyyy", Locale.getDefault())

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val header: TextView = view.findViewById(R.id.dayHeader)
        val card: View = view.findViewById(R.id.itemCard)
        val thumb: ImageView = view.findViewById(R.id.thumb)
        val label: TextView = view.findViewById(R.id.itemLabel)
        val confidence: TextView = view.findViewById(R.id.itemConfidence)
        val date: TextView = view.findViewById(R.id.itemDate)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_history, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val d = getItem(position)
        val context = holder.itemView.context
        val index = PaddyClassifier.LABELS.indexOf(d.label).coerceAtLeast(0)

        val newDay = showDayHeaders && (position == 0 || dayKey(getItem(position - 1).timestamp) != dayKey(d.timestamp))
        holder.header.visibility = if (newDay) View.VISIBLE else View.GONE
        if (newDay) holder.header.text = dayLabel(context, d.timestamp)

        holder.label.text = DiseaseInfo.nameForLabel(context, d.label)
        holder.label.setTextColor(DiseaseInfo.color(context, index))
        ViewCompat.setBackgroundTintList(holder.label, ColorStateList.valueOf(DiseaseInfo.tint(context, index)))

        holder.confidence.text = context.getString(R.string.history_item_conf, d.confidence * 100)
        val time = (if (showDayHeaders) timeFormat else dateFormat).format(Date(d.timestamp))
        holder.date.text = if (d.usedTta) time + " · " + context.getString(R.string.tta) else time
        // Small sub-sampled decode keeps scrolling smooth
        holder.thumb.setImageBitmap(ImageUtils.decodeFile(d.imagePath, maxSide = 160))
        holder.card.translationX = 0f // a recycled card may still be offset from a swipe
        holder.card.setOnClickListener { onClick(d) }
        holder.card.setOnLongClickListener { onLongClick(d); true }
    }

    private fun dayKey(timestamp: Long): Int {
        val c = Calendar.getInstance().apply { timeInMillis = timestamp }
        return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
    }

    private fun dayLabel(context: Context, timestamp: Long): String {
        val today = dayKey(System.currentTimeMillis())
        val yesterday = dayKey(System.currentTimeMillis() - 24L * 60 * 60 * 1000)
        return when (dayKey(timestamp)) {
            today -> context.getString(R.string.today)
            yesterday -> context.getString(R.string.yesterday)
            else -> dayFormat.format(Date(timestamp))
        }
    }

    private object Diff : DiffUtil.ItemCallback<Diagnosis>() {
        override fun areItemsTheSame(a: Diagnosis, b: Diagnosis) = a.id == b.id
        override fun areContentsTheSame(a: Diagnosis, b: Diagnosis) = a == b
    }
}
