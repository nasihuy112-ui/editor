package com.deprau.editor

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.ui.PlayerView
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    companion object {
        const val FOLDER = "Deprau Editor"
        val FX_NAMES = listOf(
            "Tanpa efek", "Hitam putih", "Sepia", "Invert", "Blur", "Pixelate",
            "RGB split", "Glitch (animasi)", "Film grain (animasi)", "Gelombang (animasi)",
            "Sharpen", "Glow", "Neon edge", "Cermin", "Zoom denyut (animasi)"
        )
    }

    private val ovs = ArrayList<Ov>()
    private var sel = -1
    private var player: ExoPlayer? = null
    private var transformer: Transformer? = null
    private var outFile: File? = null
    private var exporting = false
    private var previewFx = false
    private var silCounter = 0
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var pv: PlayerView
    private lateinit var iv: ImageView
    private lateinit var chips: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var tTotal: TextView
    private lateinit var tStatus: TextView
    private lateinit var pbar: ProgressBar
    private lateinit var bExport: Button
    private lateinit var bCancel: Button
    private lateinit var spA: Spinner
    private lateinit var spQ: Spinner
    private lateinit var spM: Spinner

    // ---------- helper UI ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun fmtMs(ms: Long): String {
        val s = (ms / 1000).toInt()
        return String.format(Locale.US, "%d:%02d.%d", s / 60, s % 60, ((ms % 1000) / 100).toInt())
    }

    private fun fmtSec(v: Int): String = String.format(Locale.US, "%.1f dtk", v / 10.0)

    private fun status(s: String) {
        runOnUiThread { tStatus.text = s }
    }

    private fun label(t: String) = TextView(this).apply { text = t }

    private fun sectionTitle(t: String) = TextView(this).apply {
        text = t
        textSize = 16f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.parseColor("#1976D2"))
        setPadding(0, dp(16), 0, dp(4))
    }

    private fun btn(t: String, a: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        setOnClickListener { a() }
    }

    private fun rowOf(vararg v: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        for (x in v) addView(x, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun listen(sb: SeekBar, f: (Int, Boolean) -> Unit) {
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                f(p, u)
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    private fun slider(
        title: String, min: Int, max: Int, value: Int,
        show: (Int) -> String, onChange: (Int) -> Unit
    ): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tv = TextView(this)
        val sb = SeekBar(this)
        sb.max = (max - min).coerceAtLeast(1)
        sb.progress = (value - min).coerceIn(0, sb.max)
        tv.text = title + ": " + show(value)
        listen(sb) { p, u ->
            val v = p + min
            tv.text = title + ": " + show(v)
            if (u) onChange(v)
        }
        box.addView(tv)
        box.addView(sb)
        return box
    }

    private fun spinner(items: List<String>, selected: Int, onSel: (Int) -> Unit): Spinner {
        val sp = Spinner(this)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        sp.setSelection(selected)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                onSel(pos)
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        return sp
    }

    private fun cur(): Ov? = if (sel in ovs.indices) ovs[sel] else null

    // ---------- lifecycle ----------

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        installCrashLogger()

        player = ExoPlayer.Builder(this).build()
        player?.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                status("Preview error: " + error.errorCodeName)
                logCrash(error)
                previewFx = false
                try {
                    player?.setVideoEffects(ArrayList<Effect>())
                } catch (e: Throwable) {
                    logCrash(e)
                }
            }
        })

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(22), dp(14), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "Deprau Editor"
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
        })

        pv = PlayerView(this).apply {
            player = this@MainActivity.player
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(240))
        }
        iv = ImageView(this).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(240))
        }
        root.addView(pv)
        root.addView(iv)

        root.addView(sectionTitle("Overlay (urutan timeline)"))
        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(HorizontalScrollView(this).apply { addView(chips) })
        tTotal = label("Total durasi: 0:00.0")
        root.addView(tTotal)
        root.addView(
            rowOf(
                btn("+ Overlay") { pick(1, arrayOf("video/*", "image/*"), true) },
                btn("Hapus") { removeCurrent() },
                btn("◀") { moveCurrent(-1) },
                btn("▶") { moveCurrent(1) }
            )
        )

        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(panel)

        root.addView(sectionTitle("Output"))
        spA = spinner(listOf("16:9 (landscape)", "9:16 (portrait)", "1:1 (kotak)"), 0) {}
        spQ = spinner(listOf("720p", "1080p", "480p"), 0) {}
        spM = spinner(listOf("Fit (ada bar hitam)", "Crop (penuh layar)"), 0) {}
        root.addView(label("Rasio"))
        root.addView(spA)
        root.addView(label("Kualitas"))
        root.addView(spQ)
        root.addView(label("Mode isi frame"))
        root.addView(spM)
        root.addView(label("Hasil disimpan di: /storage/emulated/0/$FOLDER"))

        bExport = btn("Export") { export() }
        bCancel = btn("Batal") { cancelExport() }
        bCancel.isEnabled = false
        root.addView(rowOf(bExport, bCancel))
        pbar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        root.addView(pbar)
        tStatus = TextView(this)
        root.addView(tStatus)

        setContentView(ScrollView(this).apply { addView(root) })

        refreshAll()
        askStorage()
    }

    override fun onPause() {
        player?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        try {
            transformer?.cancel()
        } catch (e: Throwable) {
        }
        player?.release()
        super.onDestroy()
    }

    // ---------- izin & log ----------

    private fun hasAllFiles(): Boolean {
        return if (Build.VERSION.SDK_INT >= 30) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun askStorage() {
        if (hasAllFiles()) return
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (e2: Exception) {
                    logCrash(e2)
                }
            }
        } else {
            requestPermissions(
                arrayOf(
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ), 77
            )
        }
    }

    private fun installCrashLogger() {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            logCrash(e)
            old?.uncaughtException(th, e)
        }
    }

    private fun logCrash(t: Throwable) {
        try {
            val sw = StringWriter()
            t.printStackTrace(PrintWriter(sw))
            val txt = "[" + Date() + "]\n" + sw.toString() + "\n"
            try {
                File(getExternalFilesDir(null), "log.txt").appendText(txt)
            } catch (e: Throwable) {
            }
            if (hasAllFiles()) {
                val d = File(Environment.getExternalStorageDirectory(), FOLDER)
                d.mkdirs()
                File(d, "log.txt").appendText(txt)
            }
        } catch (e: Throwable) {
        }
    }

    // ---------- pilih file ----------

    private fun pick(code: Int, types: Array<String>, multi: Boolean) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, types)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multi)
        }
        startActivityForResult(i, code)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        val cd = data.clipData
        if (cd != null) {
            for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri)
        } else {
            data.data?.let { uris.add(it) }
        }
        if (req == 1) addOverlays(uris)
        else if (req == 2) uris.firstOrNull()?.let { loadMusic(it) }
    }

    private fun queryName(u: Uri): String {
        var name = "file"
        try {
            contentResolver.query(u, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
            }
        } catch (e: Throwable) {
        }
        return name
    }

    private fun addOverlays(uris: List<Uri>) {
        val wasEmpty = ovs.isEmpty()
        var added = 0
        for (u in uris) {
            try {
                val mime = contentResolver.getType(u) ?: ""
                val name = queryName(u)
                if (mime.startsWith("image")) {
                    val o = Ov(u, true, name, mime, 0L, false)
                    o.end = 5000L
                    ovs.add(o)
                } else {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(this, u)
                        val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        if (d <= 0L) throw IllegalStateException("durasi video tidak terbaca")
                        val hasA = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                        if (wasEmpty && added == 0) {
                            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                            val portrait = if (rot == 90 || rot == 270) w > h else h > w
                            if (portrait) spA.setSelection(1)
                        }
                        ovs.add(Ov(u, false, name, mime, d, hasA))
                    } finally {
                        r.release()
                    }
                }
                added++
            } catch (e: Throwable) {
                logCrash(e)
                status("Gagal membuka file: " + e.message)
            }
        }
        if (added > 0) {
            sel = ovs.size - 1
            refreshAll()
        }
    }

    private fun loadMusic(u: Uri) {
        val o = cur() ?: return
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(this, u)
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (d <= 0L) throw IllegalStateException("durasi audio tidak terbaca")
            o.music = u
            o.musicName = queryName(u)
            o.musicDur = d
            o.mStart = 0L
            buildPanel()
        } catch (e: Throwable) {
            logCrash(e)
            status("Gagal membuka audio: " + e.message)
        } finally {
            r.release()
        }
    }

    // ---------- timeline ----------

    private fun removeCurrent() {
        if (sel !in ovs.indices) return
        ovs.removeAt(sel)
        sel = if (ovs.isEmpty()) -1 else sel.coerceAtMost(ovs.size - 1)
        refreshAll()
    }

    private fun moveCurrent(d: Int) {
        val j = sel + d
        if (sel !in ovs.indices || j !in ovs.indices) return
        val t = ovs[sel]
        ovs[sel] = ovs[j]
        ovs[j] = t
        sel = j
        refreshChips()
    }

    private fun select(i: Int) {
        sel = i
        refreshAll()
    }

    private fun refreshAll() {
        refreshChips()
        buildPanel()
        showPreview()
    }

    private fun refreshChips() {
        chips.removeAllViews()
        for ((i, o) in ovs.withIndex()) {
            val b = Button(this)
            b.isAllCaps = false
            b.textSize = 12f
            b.text = (i + 1).toString() + (if (o.isImage) " Foto " else " Video ") + fmtMs(o.outMs())
            if (i == sel) {
                b.setBackgroundColor(Color.parseColor("#1976D2"))
                b.setTextColor(Color.WHITE)
            }
            b.setOnClickListener { select(i) }
            chips.addView(b)
        }
        var total = 0L
        for (o in ovs) total += o.outMs()
        tTotal.text = "Total durasi: " + fmtMs(total)
    }

    // ---------- preview ----------

    private fun showPreview() {
        val o = cur()
        player?.pause()
        if (o == null) {
            pv.visibility = View.GONE
            iv.visibility = View.GONE
            return
        }
        if (o.isImage) {
            pv.visibility = View.GONE
            iv.visibility = View.VISIBLE
            try {
                val src = ImageDecoder.createSource(contentResolver, o.uri)
                val bmp = ImageDecoder.decodeBitmap(src) { dec, info, _ ->
                    val m = maxOf(info.size.width, info.size.height)
                    dec.setTargetSampleSize(if (m > 1280) m / 1280 else 1)
                }
                iv.setImageBitmap(bmp)
            } catch (e: Throwable) {
                logCrash(e)
                try {
                    iv.setImageURI(o.uri)
                } catch (e2: Throwable) {
                    logCrash(e2)
                }
            }
        } else {
            iv.visibility = View.GONE
            pv.visibility = View.VISIBLE
            player?.setMediaItem(MediaItem.fromUri(o.uri))
            player?.prepare()
            player?.seekTo(o.start)
            applyPreviewFx()
        }
    }

    private fun applyPreviewFx() {
        val o = cur() ?: return
        try {
            val l = ArrayList<Effect>()
            if (previewFx && !o.isImage && !o.fx.neutral()) l.add(DeprauFx(o.fx.copy()))
            player?.setVideoEffects(l)
        } catch (e: Throwable) {
            logCrash(e)
            status("Preview efek gagal: " + e.message)
        }
    }

    // ---------- panel pengaturan overlay ----------

    private fun buildPanel() {
        panel.removeAllViews()
        val o = cur()
        if (o == null) {
            panel.addView(label("Belum ada overlay. Tekan + Overlay untuk tambah video / foto."))
            return
        }
        panel.addView(sectionTitle("Overlay " + (sel + 1) + ": " + o.name))

        // potong / durasi
        if (o.isImage) {
            panel.addView(slider("Durasi foto", 5, 300, (o.end / 100).toInt(), { fmtSec(it) }) {
                o.end = it * 100L
                refreshChips()
            })
        } else {
            val src = o.srcDur.toInt().coerceAtLeast(1)
            val tS = TextView(this)
            val tE = TextView(this)
            val sbS = SeekBar(this)
            val sbE = SeekBar(this)
            sbS.max = src
            sbE.max = src
            sbS.progress = o.start.toInt()
            sbE.progress = o.end.toInt()
            fun upd() {
                tS.text = "Mulai: " + fmtMs(o.start)
                tE.text = "Selesai: " + fmtMs(o.end) + "  (durasi " + fmtMs(o.end - o.start) + ")"
            }
            upd()
            listen(sbS) { p, u ->
                if (u) {
                    val v = p.coerceAtMost((o.end - 500L).coerceAtLeast(0L).toInt())
                    if (v != p) sbS.progress = v
                    o.start = v.toLong()
                    upd()
                    player?.seekTo(o.start)
                    refreshChips()
                }
            }
            listen(sbE) { p, u ->
                if (u) {
                    val v = p.coerceAtLeast((o.start + 500L).coerceAtMost(src.toLong()).toInt())
                    if (v != p) sbE.progress = v
                    o.end = v.toLong()
                    upd()
                    refreshChips()
                }
            }
            panel.addView(tS)
            panel.addView(sbS)
            panel.addView(tE)
            panel.addView(sbE)
        }

        // audio asli
        if (!o.isImage) {
            panel.addView(sectionTitle("Audio asli video"))
            if (!o.hasAudio) {
                panel.addView(label("Video ini tidak punya audio."))
            } else {
                val cb = CheckBox(this)
                cb.text = "Mute audio asli"
                cb.isChecked = o.mute
                cb.setOnCheckedChangeListener { _, c -> o.mute = c }
                panel.addView(cb)
                panel.addView(slider("Volume", 0, 200, o.vol, { "$it%" }) { o.vol = it })
                panel.addView(slider("Fade in", 0, 100, (o.fIn / 100).toInt(), { fmtSec(it) }) { o.fIn = it * 100L })
                panel.addView(slider("Fade out", 0, 100, (o.fOut / 100).toInt(), { fmtSec(it) }) { o.fOut = it * 100L })
            }
        }

        // musik
        panel.addView(sectionTitle("Musik / audio tambahan"))
        panel.addView(label("Audio: " + (if (o.music == null) "-" else o.musicName)))
        panel.addView(
            rowOf(
                btn("Pilih audio") { pick(2, arrayOf("audio/*"), false) },
                btn("Hapus audio") {
                    o.music = null
                    o.musicName = ""
                    buildPanel()
                }
            )
        )
        if (o.music != null) {
            val maxStart = (o.musicDur / 100).toInt().coerceAtLeast(1)
            panel.addView(slider("Mulai dari detik ke", 0, maxStart, (o.mStart / 100).toInt(), { fmtSec(it) }) { o.mStart = it * 100L })
            panel.addView(slider("Volume musik", 0, 200, o.mVol, { "$it%" }) { o.mVol = it })
            panel.addView(slider("Fade in musik", 0, 100, (o.mIn / 100).toInt(), { fmtSec(it) }) { o.mIn = it * 100L })
            panel.addView(slider("Fade out musik", 0, 100, (o.mOut / 100).toInt(), { fmtSec(it) }) { o.mOut = it * 100L })
        }

        // efek shader
        panel.addView(sectionTitle("Efek shader"))
        panel.addView(spinner(FX_NAMES, o.fx.fx) { o.fx.fx = it })
        panel.addView(slider("Intensitas efek", 0, 100, o.fx.intensity, { "$it%" }) { o.fx.intensity = it })
        panel.addView(slider("Kecepatan (efek animasi)", 0, 100, o.fx.speed, { "$it%" }) { o.fx.speed = it })
        panel.addView(label("Koreksi warna"))
        panel.addView(slider("Kecerahan", -100, 100, o.fx.bright, { "$it" }) { o.fx.bright = it })
        panel.addView(slider("Kontras", -100, 100, o.fx.contrast, { "$it" }) { o.fx.contrast = it })
        panel.addView(slider("Saturasi", -100, 100, o.fx.sat, { "$it" }) { o.fx.sat = it })
        panel.addView(slider("Hangat / dingin", -100, 100, o.fx.warm, { "$it" }) { o.fx.warm = it })
        panel.addView(slider("Vignette", 0, 100, o.fx.vig, { "$it" }) { o.fx.vig = it })
        panel.addView(
            rowOf(
                btn("Terapkan preview") {
                    previewFx = true
                    applyPreviewFx()
                    if (o.isImage) status("Preview efek hanya untuk video, foto tetap kena efek saat export.")
                },
                btn("Matikan preview") {
                    previewFx = false
                    applyPreviewFx()
                }
            )
        )
        panel.addView(btn("Reset efek") {
            o.fx = FxParams()
            buildPanel()
            applyPreviewFx()
        })
    }

    // ---------- export ----------

    private fun outSize(): Pair<Int, Int> {
        val q = when (spQ.selectedItemPosition) {
            0 -> 720
            1 -> 1080
            else -> 480
        }
        val lg = when (q) {
            720 -> 1280
            1080 -> 1920
            else -> 854
        }
        return when (spA.selectedItemPosition) {
            0 -> Pair(lg, q)
            1 -> Pair(q, lg)
            else -> Pair(q, q)
        }
    }

    private fun clip(s: Long, e: Long): MediaItem.ClippingConfiguration =
        MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(s)
            .setEndPositionMs(e)
            .build()

    private fun noAudioProcs(): List<AudioProcessor> = ArrayList<AudioProcessor>()

    private fun videoItem(o: Ov, w: Int, h: Int, crop: Boolean, keepAudio: Boolean): EditedMediaItem {
        val mi = if (o.isImage) {
            MediaItem.Builder().setUri(o.uri).setMimeType(o.mime).build()
        } else {
            MediaItem.Builder().setUri(o.uri).setClippingConfiguration(clip(o.start, o.end)).build()
        }
        val eb = EditedMediaItem.Builder(mi)
        if (o.isImage) {
            eb.setDurationUs(o.outMs() * 1000L).setFrameRate(30)
        } else if (!keepAudio) {
            eb.setRemoveAudio(true)
        }
        val layout = if (crop) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT
        val vfx = ArrayList<Effect>()
        vfx.add(Presentation.createForWidthAndHeight(w, h, layout))
        if (!o.fx.neutral()) vfx.add(DeprauFx(o.fx.copy()))
        eb.setEffects(Effects(noAudioProcs(), vfx))
        return eb.build()
    }

    private fun audioItem(
        uri: Uri, s: Long, e: Long, vol: Int, fIn: Long, fOut: Long,
        removeVideo: Boolean
    ): EditedMediaItem {
        val mi = MediaItem.Builder().setUri(uri).setClippingConfiguration(clip(s, e)).build()
        val eb = EditedMediaItem.Builder(mi)
        if (removeVideo) eb.setRemoveVideo(true)
        val procs = ArrayList<AudioProcessor>()
        procs.add(FadeAudioProcessor(vol / 100f, fIn, fOut, e - s))
        eb.setEffects(Effects(procs, ArrayList<Effect>()))
        return eb.build()
    }

    private fun writeSilence(f: File, ms: Long) {
        val rate = 44100
        val ch = 2
        val frames = ms * rate / 1000L
        val dataBytes = frames * ch * 2L
        FileOutputStream(f).use { os ->
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray())
            h.putInt((36L + dataBytes).toInt())
            h.put("WAVE".toByteArray())
            h.put("fmt ".toByteArray())
            h.putInt(16)
            h.putShort(1.toShort())
            h.putShort(ch.toShort())
            h.putInt(rate)
            h.putInt(rate * ch * 2)
            h.putShort((ch * 2).toShort())
            h.putShort(16.toShort())
            h.put("data".toByteArray())
            h.putInt(dataBytes.toInt())
            os.write(h.array())
            val zero = ByteArray(64 * 1024)
            var left = dataBytes
            while (left > 0) {
                val n = minOf(left, zero.size.toLong()).toInt()
                os.write(zero, 0, n)
                left -= n
            }
        }
    }

    private fun silenceItem(ms: Long): EditedMediaItem {
        val dir = File(cacheDir, "sil")
        dir.mkdirs()
        val f = File(dir, "s" + (silCounter++) + "_" + ms + ".wav")
        writeSilence(f, ms)
        return EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(f))).build()
    }

    private fun buildComposition(snap: List<Ov>, w: Int, h: Int, crop: Boolean): Composition {
        File(cacheDir, "sil").deleteRecursively()
        silCounter = 0

        var anyOrig = false
        var anyMusic = false
        var simple = true
        for (o in snap) {
            if (o.music != null) anyMusic = true
            if (!o.isImage && o.hasAudio && !o.mute) anyOrig = true
            if (o.isImage || !o.hasAudio || !o.audioUntouched()) simple = false
        }
        if (anyMusic) simple = false

        val vItems = ArrayList<EditedMediaItem>()
        val aItems = ArrayList<EditedMediaItem>()
        val mItems = ArrayList<EditedMediaItem>()

        for (o in snap) {
            val outMs = o.outMs()
            vItems.add(videoItem(o, w, h, crop, simple))
            if (simple) continue

            if (anyOrig) {
                if (!o.isImage && o.hasAudio && !o.mute) {
                    aItems.add(audioItem(o.uri, o.start, o.end, o.vol, o.fIn, o.fOut, true))
                } else {
                    aItems.add(silenceItem(outMs))
                }
            }
            if (anyMusic) {
                val mu = o.music
                var used = 0L
                if (mu != null) {
                    used = minOf(outMs, (o.musicDur - o.mStart).coerceAtLeast(0L))
                    if (used >= 100L) {
                        mItems.add(audioItem(mu, o.mStart, o.mStart + used, o.mVol, o.mIn, o.mOut, false))
                    } else {
                        used = 0L
                    }
                }
                val rest = outMs - used
                if (rest >= 20L) mItems.add(silenceItem(rest))
            }
        }

        val seqs = ArrayList<EditedMediaItemSequence>()
        seqs.add(EditedMediaItemSequence(vItems))
        if (aItems.isNotEmpty()) seqs.add(EditedMediaItemSequence(aItems))
        if (mItems.isNotEmpty()) seqs.add(EditedMediaItemSequence(mItems))
        return Composition.Builder(seqs).build()
    }

    private fun export() {
        if (exporting) return
        if (ovs.isEmpty()) {
            status("Tambah overlay dulu")
            return
        }
        exporting = true
        bExport.isEnabled = false
        bCancel.isEnabled = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        pbar.progress = 0
        status("Menyiapkan...")
        player?.pause()

        val snap = ArrayList<Ov>()
        for (o in ovs) snap.add(o.snapshot())
        val size = outSize()
        val crop = spM.selectedItemPosition == 1

        Thread {
            try {
                val comp = buildComposition(snap, size.first, size.second, crop)
                runOnUiThread { startTransform(comp) }
            } catch (t: Throwable) {
                logCrash(t)
                runOnUiThread { fail("Gagal menyiapkan: " + t.message) }
            }
        }.start()
    }

    private fun startTransform(comp: Composition) {
        try {
            val out = File(cacheDir, "out.mp4")
            if (out.exists()) out.delete()
            outFile = out

            val t = Transformer.Builder(this)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        handler.removeCallbacks(ticker)
                        pbar.progress = 100
                        status("Menyimpan ke folder $FOLDER ...")
                        val f = outFile
                        Thread {
                            val saved = if (f != null) saveOutput(f) else null
                            runOnUiThread {
                                finishExport()
                                tStatus.text = if (saved != null) {
                                    "Selesai ✔\nTersimpan: $saved"
                                } else {
                                    "Export jadi tapi gagal menyimpan. Aktifkan izin 'Akses semua file' untuk Deprau Editor."
                                }
                            }
                        }.start()
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        logCrash(exportException)
                        fail("Error export: " + exportException.errorCodeName + " - " + exportException.message)
                    }
                })
                .build()
            transformer = t
            t.start(comp, out.absolutePath)
            status("Memproses...")
            handler.postDelayed(ticker, 400)
        } catch (e: Throwable) {
            logCrash(e)
            fail("Gagal mulai export: " + e.message)
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            val t = transformer ?: return
            try {
                val ph = ProgressHolder()
                val st = t.getProgress(ph)
                if (st == Transformer.PROGRESS_STATE_AVAILABLE) {
                    pbar.progress = ph.progress
                    tStatus.text = "Memproses... " + ph.progress + "%"
                }
            } catch (e: Throwable) {
            }
            handler.postDelayed(this, 400)
        }
    }

    private fun cancelExport() {
        try {
            transformer?.cancel()
        } catch (e: Throwable) {
            logCrash(e)
        }
        handler.removeCallbacks(ticker)
        finishExport()
        status("Export dibatalkan")
    }

    private fun fail(msg: String) {
        handler.removeCallbacks(ticker)
        finishExport()
        tStatus.text = msg
    }

    private fun finishExport() {
        exporting = false
        bExport.isEnabled = true
        bCancel.isEnabled = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try {
            File(cacheDir, "sil").deleteRecursively()
        } catch (e: Throwable) {
        }
    }

    // ---------- simpan hasil ----------

    private fun saveOutput(f: File): String? {
        val name = "edit_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"

        try {
            if (hasAllFiles()) {
                val dir = File(Environment.getExternalStorageDirectory(), FOLDER)
                if (!dir.exists()) dir.mkdirs()
                val dst = File(dir, name)
                f.inputStream().use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
                MediaScannerConnection.scanFile(this, arrayOf(dst.absolutePath), arrayOf("video/mp4"), null)
                f.delete()
                return dst.absolutePath
            }
        } catch (e: Throwable) {
            logCrash(e)
        }

        try {
            val v = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/$FOLDER")
            }
            val u = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v) ?: return null
            contentResolver.openOutputStream(u)?.use { o ->
                f.inputStream().use { it.copyTo(o) }
            }
            f.delete()
            return "Movies/$FOLDER/$name (izin akses semua file belum aktif)"
        } catch (e: Throwable) {
            logCrash(e)
        }
        return null
    }
}
