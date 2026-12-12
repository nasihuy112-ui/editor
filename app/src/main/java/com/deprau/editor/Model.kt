package com.deprau.editor

import android.net.Uri

data class FxParams(
    var fx: Int = 0,
    var intensity: Int = 60,
    var speed: Int = 35,
    var bright: Int = 0,
    var contrast: Int = 0,
    var sat: Int = 0,
    var warm: Int = 0,
    var vig: Int = 0
) {
    fun effectiveFx(): Int = if (intensity == 0) 0 else fx

    fun hasGrade(): Boolean = bright != 0 || contrast != 0 || sat != 0 || warm != 0 || vig != 0

    fun neutral(): Boolean = effectiveFx() == 0 && !hasGrade()
}

class Ov(
    val uri: Uri,
    val isImage: Boolean,
    val name: String,
    val mime: String,
    val srcDur: Long,
    val hasAudio: Boolean
) {
    var start = 0L
    var end = srcDur

    var mute = false
    var vol = 100
    var fIn = 0L
    var fOut = 0L

    var music: Uri? = null
    var musicName = ""
    var musicDur = 0L
    var mStart = 0L
    var mVol = 100
    var mIn = 0L
    var mOut = 0L

    var fx = FxParams()

    fun outMs(): Long = end - start

    fun audioUntouched(): Boolean = !mute && vol == 100 && fIn == 0L && fOut == 0L

    fun snapshot(): Ov {
        val c = Ov(uri, isImage, name, mime, srcDur, hasAudio)
        c.start = start
        c.end = end
        c.mute = mute
        c.vol = vol
        c.fIn = fIn
        c.fOut = fOut
        c.music = music
        c.musicName = musicName
        c.musicDur = musicDur
        c.mStart = mStart
        c.mVol = mVol
        c.mIn = mIn
        c.mOut = mOut
        c.fx = fx.copy()
        return c
    }
}
