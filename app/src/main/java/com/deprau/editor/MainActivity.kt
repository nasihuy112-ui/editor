package com.deprau.editor

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.common.MimeTypes
import androidx.media3.ui.PlayerView
import java.io.File

class MainActivity : Activity() {

    private var media: Uri? = null
    private var audio: Uri? = null
    private var image = false
    private var dur = 0
    private var player: ExoPlayer? = null

    private lateinit var pv: PlayerView
    private lateinit var iv: ImageView
    private lateinit var sStart: SeekBar
    private lateinit var sEnd: SeekBar
    private lateinit var tStart: TextView
    private lateinit var tEnd: TextView
    private lateinit var tAudio: TextView
    private lateinit var tStatus: TextView
    private lateinit var bExport: Button

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun fmt(ms: Int): String {
        val s = ms / 1000
        return "%d:%02d.%d".format(s / 60, s % 60, (ms % 1000) / 100)
    }

    private fun bar(onChange: (Int) -> Unit) = SeekBar(this).apply {
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) = onChange(p)
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    private fun btn(t: String, a: () -> Unit) = Button(this).apply {
        text = t
        setOnClickListener { a() }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }

        player = ExoPlayer.Builder(this).build()
        pv = PlayerView(this).apply {
            player = this@MainActivity.player
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260))
        }
        iv = ImageView(this).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260))
        }
        tStart = TextView(this).apply { text = "Mulai: 0:00.0" }
        tEnd = TextView(this).apply { text = "Selesai: 0:00.0" }
        tAudio = TextView(this).apply { text = "Audio: -" }
        tStatus = TextView(this)

        sStart = bar { p ->
            val limit = (sEnd.progress - 500).coerceAtLeast(0)
            if (p > limit) sStart.progress = limit
            tStart.text = "Mulai: " + fmt(sStart.progress)
            if (!image) player?.seekTo(sStart.progress.toLong())
        }
        sEnd = bar { p ->
            val limit = (sStart.progress + 500).coerceAtMost(dur)
            if (p < limit) sEnd.progress = limit
            tEnd.text = (if (image) "Durasi: " else "Selesai: ") + fmt(sEnd.progress - sStart.progress.takeIf { image }.let { 0 })
        }

        bExport = btn("Export") { export() }

        root.addView(btn("Pilih Video / Foto") { pick(1, arrayOf("video/*", "image/*")) })
        root.addView(pv)
        root.addView(iv)
        root.addView(tStart)
        root.addView(sStart)
        root.addView(tEnd)
        root.addView(sEnd)
        root.addView(btn("Pilih Audio") { pick(2, arrayOf("audio/*")) })
        root.addView(tAudio)
        root.addView(btn("Hapus Audio") {
            audio = null
            tAudio.text = "Audio: -"
        })
        root.addView(bExport)
        root.addView(tStatus)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun pick(code: Int, types: Array<String>) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, types)
        }
        startActivityForResult(i, code)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val u = data?.data
        if (res != RESULT_OK || u == null) return
        if (req == 1) loadMedia(u) else loadAudio(u)
    }

    private fun loadAudio(u: Uri) {
        audio = u
        var name = "audio"
        contentResolver.query(u, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
        }
        tAudio.text = "Audio: $name"
    }

    private fun loadMedia(u: Uri) {
        media = u
        image = contentResolver.getType(u)?.startsWith("image") == true
        sStart.progress = 0
        if (image) {
            dur = 10000
            player?.stop()
            pv.visibility = View.GONE
            iv.visibility = View.VISIBLE
            iv.setImageURI(u)
            sStart.isEnabled = false
            sStart.max = dur
            sEnd.max = dur
            sEnd.progress = 5000
            tStart.text = "Foto dijadikan video"
        } else {
            val r = MediaMetadataRetriever()
            r.setDataSource(this, u)
            dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull() ?: 0
            r.release()
            iv.visibility = View.GONE
            pv.visibility = View.VISIBLE
            player?.setMediaItem(MediaItem.fromUri(u))
            player?.prepare()
            sStart.isEnabled = true
            sStart.max = dur
            sEnd.max = dur
            sEnd.progress = dur
            tStart.text = "Mulai: " + fmt(0)
        }
        tEnd.text = (if (image) "Durasi: " else "Selesai: ") + fmt(sEnd.progress)
    }

    private fun export() {
        val src = media
        if (src == null) {
            tStatus.text = "Pilih video atau foto dulu"
            return
        }
        val s = sStart.progress.toLong()
        val e = sEnd.progress.toLong()
        val outMs = e - s

        val item = if (image) {
            MediaItem.fromUri(src)
        } else {
            MediaItem.Builder()
                .setUri(src)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(s)
                        .setEndPositionMs(e)
                        .build()
                )
                .build()
        }

        val eb = EditedMediaItem.Builder(item)
        if (image) {
            eb.setDurationUs(outMs * 1000).setFrameRate(30)
        }
        if (audio != null) eb.setRemoveAudio(true)

        val seqs = mutableListOf(EditedMediaItemSequence(listOf(eb.build())))

        audio?.let { a ->
            val ai = MediaItem.Builder()
                .setUri(a)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(0)
                        .setEndPositionMs(outMs)
                        .build()
                )
                .build()
            seqs.add(EditedMediaItemSequence(listOf(EditedMediaItem.Builder(ai).build())))
        }

        val out = File(cacheDir, "out.mp4")
        if (out.exists()) out.delete()

        bExport.isEnabled = false
        tStatus.text = "Memproses..."
        player?.pause()

        val t = Transformer.Builder(this)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    val ok = saveToGallery(out)
                    tStatus.text = if (ok) "Selesai, tersimpan di Movies/DepraEditor" else "Gagal menyimpan"
                    bExport.isEnabled = true
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    tStatus.text = "Error: " + exportException.message
                    bExport.isEnabled = true
                }
            })
            .build()

        t.start(Composition.Builder(seqs).build(), out.absolutePath)
    }

    private fun saveToGallery(f: File): Boolean {
        return try {
            val v = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "edit_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/DepraEditor")
            }
            val u = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v) ?: return false
            contentResolver.openOutputStream(u)?.use { o ->
                f.inputStream().use { it.copyTo(o) }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    override fun onDestroy() {
        player?.release()
        super.onDestroy()
    }
}
