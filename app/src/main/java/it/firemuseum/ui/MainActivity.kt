package it.firemuseum.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import it.firemuseum.App
import it.firemuseum.R
import it.firemuseum.catalog.Filter
import it.firemuseum.catalog.Sort
import it.firemuseum.model.Artwork
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Galleria: ricerca libera (anche con il microfono della tastiera Fire TV), filtri, griglia. */
class MainActivity : AppCompatActivity() {

    private val app get() = App.instance
    private lateinit var search: EditText
    private lateinit var grid: RecyclerView
    private lateinit var count: TextView
    private lateinit var storageLabel: TextView
    private lateinit var adapter: ArtworkAdapter
    private val filters = LinkedHashSet<Filter>()
    private var sort = Sort.CATALOG
    private var searchJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // niente salvaschermo/standby mentre l'app è in primo piano (anche nella galleria)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        search = findViewById(R.id.search)
        grid = findViewById(R.id.grid)
        count = findViewById(R.id.count)
        storageLabel = findViewById(R.id.storage)

        adapter = ArtworkAdapter(ThumbLoader(lifecycleScope), { a, pos -> openViewer(a, pos, null) }, { a -> itemMenu(a) })
        grid.layoutManager = GridLayoutManager(this, 5)
        grid.adapter = adapter
        grid.setItemViewCacheSize(30)

        buildChips()

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchJob?.cancel()
                searchJob = lifecycleScope.launch { delay(250); refresh() }
            }
        })
        search.setOnEditorActionListener { v, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH || id == EditorInfo.IME_ACTION_DONE) {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
                grid.requestFocus(); true
            } else false
        }

        lifecycleScope.launch {
            app.catalog.load()
            refresh()
            grid.postDelayed({ (grid.getChildAt(0) ?: grid).requestFocus() }, 150)  // non lasciare il focus sulla ricerca (apre la tastiera)
            // arricchimento Wikidata in background (autore, anno, stile, museo, obiettivi, finestre)
            app.catalog.all.forEach { a ->
                if (a.qid != null || a.targets.isEmpty()) {
                    app.wikidata.enrich(a)
                }
            }
            adapter.notifyDataSetChanged()
        }
    }

    override fun onResume() {
        super.onResume()
        app.storage.refresh()
        storageLabel.text = app.storage.describe()
        adapter.notifyDataSetChanged()
        app.lastViewedId?.let { id -> app.lastViewedId = null; selectArtwork(id) }
    }

    /** Di ritorno dal visualizzatore: scorre la griglia fino al quadro appena visto e gli dà il focus. */
    private fun selectArtwork(id: String) {
        val pos = adapter.items.indexOfFirst { it.id == id }
        if (pos < 0) return
        (grid.layoutManager as GridLayoutManager).scrollToPositionWithOffset(pos, grid.height / 3)
        grid.post {
            grid.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus()
                ?: grid.postDelayed({ grid.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus() }, 120)
        }
    }

    private fun chip(text: String, selected: Boolean = false, onClick: (TextView) -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 16f
            isFocusable = true
            isSelected = selected
            setPadding(28, 12, 28, 12)
            setBackgroundResource(R.drawable.chip_bg)
            setTextColor(getColor(R.color.text))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = 14 }
            setOnClickListener { onClick(this) }
        }

    private fun buildChips() {
        val row = findViewById<LinearLayout>(R.id.chips)
        row.addView(chip("▶ Slideshow") { startSlideshow() })
        row.addView(chip("🎲 Sorpresa") { current().randomOrNull()?.let { openViewer(it, 0, null) } })
        Filter.values().forEach { f ->
            row.addView(chip(f.label, f in filters) { v ->
                if (!filters.add(f)) filters.remove(f)
                v.isSelected = f in filters
                refresh()
            })
        }
        row.addView(chip("↕ " + sort.label) { v ->
            sort = Sort.values()[(sort.ordinal + 1) % Sort.values().size]
            v.text = "↕ " + sort.label
            refresh()
        })
        row.addView(chip("⚙ Impostazioni") { settingsDialog() })
    }

    private fun current(): List<Artwork> = app.catalog.search(search.text.toString(), filters, sort)

    private fun refresh() {
        val list = current()
        adapter.items = list
        count.text = "${list.size} opere · OK apri · tieni premuto OK per altre azioni · ⏯ slideshow"
    }

    private fun openViewer(a: Artwork, pos: Int, mode: String?) {
        val ids = adapter.items.map { it.id }
        startActivity(Intent(this, ViewerActivity::class.java).apply {
            putExtra(ViewerActivity.EXTRA_ID, a.id)
            putExtra(ViewerActivity.EXTRA_LIST, ids.toTypedArray())
            mode?.let { putExtra(ViewerActivity.EXTRA_MODE, it) }
        })
    }

    private fun startSlideshow() {
        val list = current()
        if (list.isEmpty()) return
        val first = list.first()
        startActivity(Intent(this, ViewerActivity::class.java).apply {
            putExtra(ViewerActivity.EXTRA_ID, first.id)
            putExtra(ViewerActivity.EXTRA_LIST, list.map { it.id }.toTypedArray())
            putExtra(ViewerActivity.EXTRA_MODE, "slideshow")
        })
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) { startSlideshow(); return true }
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            val v = currentFocus
            val pos = v?.let { grid.findContainingViewHolder(it)?.bindingAdapterPosition } ?: -1
            if (pos >= 0) itemMenu(adapter.items[pos]) else settingsDialog()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun itemMenu(a: Artwork) {
        val fav = a.id in app.settings.favorites
        val opts = arrayOf("Esplora", "▶ Slideshow da qui", if (fav) "★ Togli dai preferiti" else "☆ Aggiungi ai preferiti")
        AlertDialog.Builder(this).setTitle(a.title).setItems(opts) { _, w ->
            when (w) {
                0 -> openViewer(a, 0, null)
                1 -> openViewer(a, 0, "slideshow")
                2 -> { app.settings.toggleFavorite(a.id); adapter.notifyDataSetChanged() }
            }
        }.show()
    }

    private fun paceName(p: Float) = when {
        p < 0.12f -> "molto lento"; p < 0.2f -> "lento"; p < 0.4f -> "medio"; else -> "vivace"
    }

    private fun settingsDialog() {
        val s = app.settings
        fun gb(b: Long) = if (b <= 0) "automatico" else "${b shr 30} GB"
        val items = arrayOf(
            "Velocità movimento: ${"%.1f".format(s.speed)}×",
            "Solo opere adatte ai bambini: ${if (s.kidsOnly) "sì" else "no"}",
            "Secondi per opera nello slideshow: ${s.slideSeconds}",
            "Ritmo dello slideshow: ${paceName(s.slidePace)}",
            "Limite cache su disco esterno: ${gb(s.tileCacheMaxBytes)}",
            "Cache interna se manca il disco: ${if (s.allowInternalFallback) "sì (${s.internalFallbackBytes shr 20} MB)" else "no"}",
            "Server LAN piramidi: ${s.lanServer.ifBlank { "nessuno" }}",
            "User-Agent / contatto per Wikimedia",
            "Archivio MEGA: ${if (s.megaLink.isBlank()) "spento" else app.mega.describe()}",
            "Svuota cache tasselli",
            "Stato archivio",
        )
        AlertDialog.Builder(this).setTitle("Impostazioni").setItems(items) { _, w ->
            when (w) {
                0 -> { val v = listOf(0.6f, 0.8f, 1f, 1.25f, 1.6f, 2f); s.speed = v[(v.indexOfFirst { it >= s.speed - 0.01f } + 1) % v.size]; settingsDialog() }
                1 -> { s.kidsOnly = !s.kidsOnly; refresh(); settingsDialog() }
                2 -> { val v = listOf(30, 60, 120, 180, 300, 600); s.slideSeconds = v[(v.indexOf(s.slideSeconds) + 1) % v.size]; settingsDialog() }
                3 -> { val v = listOf(0.1f, 0.15f, 0.25f, 0.5f); s.slidePace = v[(v.indexOfFirst { it >= s.slidePace - 0.01f } + 1) % v.size]; settingsDialog() }
                4 -> { val v = listOf(0L, 2L, 5L, 10L, 20L, 50L, 100L).map { it shl 30 }; s.tileCacheMaxBytes = v[(v.indexOf(s.tileCacheMaxBytes) + 1) % v.size]; app.governor.trimAsync(); settingsDialog() }
                5 -> { s.allowInternalFallback = !s.allowInternalFallback; app.storage.refresh(); settingsDialog() }
                6 -> textDialog("Server LAN (es. http://192.168.1.10:8000/)", s.lanServer) { s.lanServer = it }
                7 -> textDialog("User-Agent (metti un contatto tuo)", s.userAgent) { s.userAgent = it.ifBlank { Settings.DEFAULT_UA } }
                8 -> textDialog("Link cartella MEGA (vuoto = spento)", s.megaLink) { s.megaLink = it; recreate() }
                9 -> { lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) { app.tiles.clear() }; app.memory.clear() }
                10 -> AlertDialog.Builder(this).setTitle("Archivio").setMessage(
                    "${app.storage.describe()}\n\nPercorso: ${app.storage.current?.root}\n" +
                        "Tasselli: ${app.tiles.totalBytes shr 20} MB in ${app.tiles.segmentCount} segmenti\n" +
                        "Originali/anteprime: ${app.blobs.totalBytes shr 20} MB\n\n" +
                        "Piramidi preparate sul PC: copiale in\n${app.storage.current?.root}/pyramids/<id>.zip"
                ).setPositiveButton("OK", null).show()
            }
        }.show()
    }

    private fun textDialog(title: String, value: String, onOk: (String) -> Unit) {
        val et = EditText(this).apply { setText(value); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        AlertDialog.Builder(this).setTitle(title).setView(et)
            .setPositiveButton("OK") { _, _ -> onOk(et.text.toString().trim()) }
            .setNegativeButton("Annulla", null).show()
    }

    @Suppress("unused") private fun View.hide() { visibility = View.GONE }
}
