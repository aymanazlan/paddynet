package com.paddynet.app

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryActivity : AppCompatActivity() {

    private val dao by lazy { AppDatabase.get(this).diagnosisDao() }

    private val createCsv =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            if (uri != null) exportCsv(uri)
        }

    private lateinit var adapter: HistoryAdapter
    private lateinit var emptyView: View
    private lateinit var emptyText: TextView
    private var allScans: List<Diagnosis> = emptyList()

    // null = all classes, otherwise the English label stored in the database
    private var filterLabel: String? = null
    private var query: String = ""
    private var sort: Sort = Sort.NEWEST
    private lateinit var sortLabel: TextView
    private val searchDate = SimpleDateFormat("d MMM yyyy EEEE", Locale.getDefault())

    private enum class Sort(val label: Int) {
        NEWEST(R.string.sort_newest), OLDEST(R.string.sort_oldest),
        HIGHEST(R.string.sort_high), LOWEST(R.string.sort_low)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_history)
        BottomNav.setup(this, BottomNav.Tab.HISTORY)

        findViewById<View>(R.id.exportButton).setOnClickListener { createCsv.launch("paddynet_history.csv") }
        findViewById<View>(R.id.clearButton).setOnClickListener { confirmClearAll() }

        emptyView = findViewById(R.id.emptyView)
        emptyText = findViewById(R.id.emptyText)
        adapter = HistoryAdapter(
            onClick = { d ->
                startActivity(
                    Intent(this, ResultActivity::class.java).putExtra(ResultActivity.EXTRA_DIAGNOSIS_ID, d.id)
                )
            },
            onLongClick = { d -> confirmDelete(d) },
            showDayHeaders = true,
        )
        val list = findViewById<RecyclerView>(R.id.historyList).apply {
            layoutManager = LinearLayoutManager(this@HistoryActivity)
            adapter = this@HistoryActivity.adapter
        }
        ItemTouchHelper(SwipeToDelete()).attachToRecyclerView(list)
        buildFilters()

        sortLabel = findViewById(R.id.sortLabel)
        findViewById<EditText>(R.id.searchInput).doAfterTextChanged {
            query = it?.toString()?.trim().orEmpty()
            applyFilter()
        }
        findViewById<View>(R.id.sortButton).setOnClickListener { showSortMenu(it) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                dao.observeAll().collect { list ->
                    allScans = list
                    applyFilter()
                }
            }
        }
    }

    private fun buildFilters() {
        val group = findViewById<ChipGroup>(R.id.filterGroup)
        val labels = listOf<String?>(null) + PaddyClassifier.LABELS
        for (label in labels) {
            val chip = layoutInflater.inflate(R.layout.item_filter_chip, group, false) as Chip
            chip.id = View.generateViewId()
            chip.text = if (label == null) getString(R.string.filter_all) else DiseaseInfo.nameForLabel(this, label)
            chip.tag = label
            group.addView(chip)
            if (label == null) chip.isChecked = true
        }
        group.setOnCheckedStateChangeListener { g, ids ->
            filterLabel = ids.firstOrNull()?.let { g.findViewById<Chip>(it).tag as String? }
            applyFilter()
        }
    }

    private fun showSortMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        Sort.entries.forEachIndexed { i, s -> menu.menu.add(0, i, i, s.label).isCheckable = true }
        menu.menu.setGroupCheckable(0, true, true)
        menu.menu.findItem(sort.ordinal).isChecked = true
        menu.setOnMenuItemClickListener { item ->
            sort = Sort.entries[item.itemId]
            applyFilter()
            true
        }
        menu.show()
    }

    /** Matches the disease name (English or Malay), the stored label, or the date, e.g. "12 Oct" or "Monday". */
    private fun matchesQuery(d: Diagnosis): Boolean {
        if (query.isEmpty()) return true
        val text = listOf(
            d.label,
            DiseaseInfo.nameForLabel(this, d.label),
            searchDate.format(Date(d.timestamp)),
        ).joinToString(" ")
        return text.contains(query, ignoreCase = true)
    }

    private fun applyFilter() {
        val shown = allScans
            .filter { d -> (filterLabel == null || d.label == filterLabel) && matchesQuery(d) }
            .let { list ->
                when (sort) {
                    Sort.NEWEST -> list.sortedByDescending { it.timestamp }
                    Sort.OLDEST -> list.sortedBy { it.timestamp }
                    Sort.HIGHEST -> list.sortedByDescending { it.confidence }
                    Sort.LOWEST -> list.sortedBy { it.confidence }
                }
            }
        adapter.showDayHeaders = sort == Sort.NEWEST || sort == Sort.OLDEST
        // Rebind after the change so day headers stay right when a scan above is removed
        adapter.submitList(shown) { adapter.notifyItemRangeChanged(0, adapter.itemCount) }
        sortLabel.visibility = if (sort == Sort.NEWEST) View.GONE else View.VISIBLE
        sortLabel.text = getString(R.string.sorted_by, getString(sort.label))
        emptyView.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        emptyText.setText(
            when {
                allScans.isEmpty() -> R.string.history_empty
                query.isNotEmpty() -> R.string.search_empty
                else -> R.string.filter_empty
            }
        )
    }

    /** Swipe a card left or right to delete it. The photo is only removed once Undo is no longer offered. */
    private inner class SwipeToDelete :
        ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(this@HistoryActivity, R.color.disease_blast)
        }
        private val icon = ContextCompat.getDrawable(this@HistoryActivity, R.drawable.ic_delete)!!.mutate().apply {
            setTint(ContextCompat.getColor(this@HistoryActivity, R.color.pn_on_primary))
        }
        private val radius = 18 * resources.displayMetrics.density
        private val iconSize = (24 * resources.displayMetrics.density).toInt()
        private val iconMargin = (20 * resources.displayMetrics.density).toInt()

        override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false

        override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
            val position = vh.bindingAdapterPosition
            if (position == RecyclerView.NO_POSITION) return
            deleteWithUndo(adapter.currentList[position])
        }

        // Move only the card, so a day header above it stays in place
        override fun onChildDraw(
            c: Canvas, rv: RecyclerView, vh: RecyclerView.ViewHolder,
            dX: Float, dY: Float, actionState: Int, isActive: Boolean,
        ) {
            val card = (vh as HistoryAdapter.Holder).card
            card.translationX = dX
            if (dX == 0f) return
            val top = vh.itemView.top + card.top.toFloat()
            val bottom = vh.itemView.top + card.bottom.toFloat()
            val left = vh.itemView.left + card.left.toFloat()
            val right = vh.itemView.left + card.right.toFloat()
            paint.alpha = (255 * (kotlin.math.abs(dX) / card.width * 2.5f).coerceAtMost(1f)).toInt()
            c.drawRoundRect(RectF(left, top, right, bottom), radius, radius, paint)
            val iconTop = (top + (bottom - top - iconSize) / 2).toInt()
            val iconLeft = if (dX > 0) left.toInt() + iconMargin else right.toInt() - iconMargin - iconSize
            icon.setBounds(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize)
            icon.draw(c)
        }

        override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
            (vh as HistoryAdapter.Holder).card.translationX = 0f
        }
    }

    private fun deleteWithUndo(diagnosis: Diagnosis) {
        lifecycleScope.launch(Dispatchers.IO) { dao.delete(diagnosis) }
        Snackbar.make(findViewById(R.id.historyList), R.string.deleted_one, Snackbar.LENGTH_LONG)
            .setAnchorView(R.id.bottomNav)
            .setAction(R.string.undo) {
                // Same row back, same id, so sharing and feedback stay linked
                lifecycleScope.launch(Dispatchers.IO) { dao.insert(diagnosis) }
            }
            .addCallback(object : Snackbar.Callback() {
                override fun onDismissed(bar: Snackbar, event: Int) {
                    if (event != Snackbar.Callback.DISMISS_EVENT_ACTION) {
                        // Not lifecycleScope: the photo must still go if the screen closes first
                        Thread { File(diagnosis.imagePath).delete() }.start()
                    }
                }
            })
            .show()
    }

    /** Writes every scan to a CSV file the user picks (e.g. Downloads), handy for Chapter 4 results. */
    private fun exportCsv(uri: Uri) {
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                runCatching {
                    val scans = dao.getAll().sortedBy { it.timestamp }
                    val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                    contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { out ->
                        out.write("id,time,label,confidence,p_blb,p_blast,p_brown_spot,p_normal,tta,inference_ms,latitude,longitude,district,state\n")
                        for (d in scans) {
                            val p = d.probabilityArray()
                            out.write(
                                listOf(
                                    d.id.toString(),
                                    time.format(Date(d.timestamp)),
                                    d.label,
                                    "%.4f".format(Locale.US, d.confidence),
                                    "%.4f".format(Locale.US, p[0]),
                                    "%.4f".format(Locale.US, p[1]),
                                    "%.4f".format(Locale.US, p[2]),
                                    "%.4f".format(Locale.US, p[3]),
                                    d.usedTta.toString(),
                                    d.inferenceMs.toString(),
                                    d.latitude?.toString().orEmpty(),
                                    d.longitude?.toString().orEmpty(),
                                    csv(d.district),
                                    csv(d.state),
                                ).joinToString(",") + "\n"
                            )
                        }
                    } ?: error("Could not open file")
                    scans.size
                }.getOrNull()
            }
            val message = if (count != null) getString(R.string.export_done, count) else getString(R.string.export_failed)
            Toast.makeText(this@HistoryActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmDelete(diagnosis: Diagnosis) {
        AlertDialog.Builder(this)
            .setMessage(R.string.delete_one_msg)
            .setPositiveButton(R.string.delete) { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    dao.delete(diagnosis)
                    File(diagnosis.imagePath).delete()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmClearAll() {
        AlertDialog.Builder(this)
            .setMessage(R.string.delete_all_msg)
            .setPositiveButton(R.string.delete_all) { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        dao.getAll().forEach { File(it.imagePath).delete() }
                        dao.deleteAll()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Quotes a CSV text field when needed (district names can contain commas). */
    private fun csv(value: String?): String = when {
        value == null -> ""
        value.any { it == ',' || it == '"' || it == '\n' } -> "\"" + value.replace("\"", "\"\"") + "\""
        else -> value
    }
}
