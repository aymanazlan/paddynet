package com.paddynet.app

import android.content.Context
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewTreeObserver

/**
 * The muted paddy-field loop behind the Home hero card (the same clip as the admin dashboard).
 * It plays only while the card is on screen, and never on battery saver, with animations turned off,
 * or when the farmer switched it off in Profile; the still photo underneath shows instead.
 */
class HeroVideo(private val context: Context, private val card: View, private val texture: TextureView) {

    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var resumed = false
    private val visibleRect = Rect()

    private val scrollListener = ViewTreeObserver.OnScrollChangedListener { updatePlayback() }

    init {
        card.clipToOutline = true // keep the video inside the rounded corners
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) = openPlayer(st)
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = fitCenterCrop()
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                release()
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
        card.viewTreeObserver.addOnScrollChangedListener(scrollListener)
    }

    fun onResume() {
        resumed = true
        // Switched off in Profile, or battery saver came on: back to the still photo
        if (!allowed()) release()
        if (player == null && texture.isAvailable) texture.surfaceTexture?.let { openPlayer(it) }
        updatePlayback()
    }

    fun onPause() {
        resumed = false
        updatePlayback()
    }

    fun onDestroy() {
        if (card.viewTreeObserver.isAlive) card.viewTreeObserver.removeOnScrollChangedListener(scrollListener)
        release()
    }

    private fun allowed(): Boolean {
        val power = context.getSystemService(PowerManager::class.java)
        val animationsOff = Settings.Global.getFloat(
            context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f
        return Prefs.heroVideo(context) && power?.isPowerSaveMode != true && !animationsOff
    }

    private fun openPlayer(st: SurfaceTexture) {
        if (!allowed() || player != null) return
        val s = Surface(st)
        val mp = MediaPlayer()
        val ok = runCatching {
            mp.setDataSource(context, Uri.parse("android.resource://${context.packageName}/${R.raw.home_bg}"))
            mp.setSurface(s)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
        }.isSuccess
        if (!ok) {
            mp.release()
            s.release()
            return
        }
        surface = s
        player = mp
        mp.setOnPreparedListener {
            prepared = true
            fitCenterCrop()
            updatePlayback()
        }
        mp.setOnErrorListener { _, _, _ ->
            release()
            true
        }
        mp.prepareAsync()
    }

    /** Plays only when Home is in front, the card can be seen and the video is allowed. */
    private fun updatePlayback() {
        val p = player ?: return
        if (!prepared) return
        val onScreen = card.isShown && card.getLocalVisibleRect(visibleRect)
        if (resumed && onScreen && allowed()) {
            if (!p.isPlaying) {
                p.start()
                if (texture.alpha < 1f) texture.animate().alpha(1f).setDuration(600).start()
            }
        } else if (p.isPlaying) {
            p.pause()
        }
    }

    /** Fills the card like centerCrop: TextureView stretches the video by default. */
    private fun fitCenterCrop() {
        val p = player ?: return
        if (!prepared) return
        val vw = p.videoWidth.toFloat()
        val vh = p.videoHeight.toFloat()
        val w = texture.width.toFloat()
        val h = texture.height.toFloat()
        if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return
        val scale = maxOf(w / vw, h / vh)
        texture.setTransform(Matrix().apply { setScale(vw * scale / w, vh * scale / h, w / 2, h / 2) })
    }

    private fun release() {
        prepared = false
        player?.runCatching { release() }
        player = null
        surface?.release()
        surface = null
        texture.alpha = 0f
    }
}
