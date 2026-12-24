package com.edge.app

import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.util.Log
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.edge.core.EngineLog
import com.edge.core.EngineVoice
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** The moment of the trip that is being looked at. Video, graphs and values all show this one. */
@Stable
class Look(start: Double = 0.0) {
    var at by mutableDoubleStateOf(start)
        private set
    var playing by mutableStateOf(false)
    /** Counts the jumps, so that the video follows them and not its own progress. */
    var jumps by mutableIntStateOf(0)
        private set

    /** The owner picked a moment. Until then the graphs show how the trip ended. */
    var picked by mutableStateOf(start > 0)
        private set

    fun go(to: Double) {
        at = maxOf(0.0, to)
        picked = true
        jumps++
    }

    fun letGo() {
        playing = false
        picked = false
    }

    /** Before anything was picked, the video waits at its own beginning. The camera needs a second to start, so that is never 0. */
    fun toFirst(films: List<Film>) {
        val first = films.firstOrNull() ?: return
        if (!picked && at < first.from) at = first.from
    }

    /** The video went on by itself. */
    fun runsTo(time: Double) {
        at = time
    }
}

/** The film to go on with after [film]: the next piece if it follows closely. */
internal fun nextFilm(films: List<Film>, film: Film): Film? = films.firstOrNull { it.from > film.from && it.from - film.to in -1.0..3.0 }

internal fun filmAt(films: List<Film>, time: Double): Film? = films.lastOrNull { time >= it.from && time < it.to }

/** Android's own player on a surface. Main thread only. */
private class FilmScreen(private val onEnd: () -> Unit, private val onShape: (Float) -> Unit) : TextureView.SurfaceTextureListener {
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var file: File? = null
    private var ready = false
    private var place = 0
    private var play = false

    /** Null while it is still loading. */
    val position: Int? get() = if (ready) player?.currentPosition else null

    fun show(film: File, millis: Int) {
        place = millis
        if (film == file) {
            if (ready) player?.seekTo(millis.toLong(), MediaPlayer.SEEK_CLOSEST)
            return
        }
        close()
        file = film
        val made = MediaPlayer()
        player = made
        try {
            made.setDataSource(film.path)
            made.setSurface(surface)
            made.setOnPreparedListener {
                ready = true
                if (it.videoWidth > 0 && it.videoHeight > 0) onShape(it.videoWidth.toFloat() / it.videoHeight)
                it.seekTo(place.toLong(), MediaPlayer.SEEK_CLOSEST)
                if (play) it.start()
            }
            made.setOnCompletionListener { onEnd() }
            made.setOnErrorListener { _, _, _ -> onEnd(); true }
            made.prepareAsync()
        } catch (e: IOException) { // Removed in the meantime.
            Log.w("EdgeFilmView", "Cannot play this film", e)
            close()
        }
    }

    fun play(on: Boolean) {
        play = on
        if (ready) player?.let { if (on) it.start() else if (it.isPlaying) it.pause() }
    }

    fun close() {
        player?.release()
        player = null
        file = null
        ready = false
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(texture)
        player?.setSurface(surface)
        if (ready) player?.seekTo(place.toLong(), MediaPlayer.SEEK_CLOSEST) // Else it stays black until played.
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        player?.setSurface(null)
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
}

/** Plays the engine to the video for as long as this runs. */
internal suspend fun playEngine(log: EngineLog, cylinders: Int, look: Look) = withContext(Dispatchers.Default) {
    val voice = EngineVoice(cylinders)
    val piece = ShortArray(voice.rate / 20)
    val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(voice.rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
    val least = AudioTrack.getMinBufferSize(voice.rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
    var track: AudioTrack? = null
    try {
        track = AudioTrack.Builder().setAudioFormat(format).setBufferSizeInBytes(maxOf(least, piece.size * 4))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()).build()
        track.play()
        while (isActive) {
            voice.fill(piece, log.now(look.at))
            if (track.write(piece, 0, piece.size) < 0) break // Waits until there is room, which keeps the time.
        }
    } catch (e: RuntimeException) { // No sound is no reason to lose the picture.
        Log.w("EdgeFilmView", "No engine sound", e)
    } finally {
        track?.release()
    }
}

/** The video at the moment of [look]. A tap starts and stops it. */
@Composable
fun FilmView(films: List<Film>, look: Look) {
    var shape by remember { mutableFloatStateOf(16f / 9) }
    val film = filmAt(films, look.at)
    val screen = remember {
        FilmScreen({ look.playing = false }, { shape = it })
    }
    DisposableEffect(Unit) { onDispose { screen.close() } }
    LaunchedEffect(films) { look.toFirst(films) }
    LaunchedEffect(look.jumps, film?.file) {
        if (film != null) screen.show(film.file, ((look.at - film.from) * 1000).toInt())
    }
    LaunchedEffect(look.playing, film?.file) {
        screen.play(look.playing && film != null)
        if (film == null) look.playing = false
        while (look.playing && film != null) {
            delay(100)
            val place = screen.position ?: continue
            val time = film.from + place / 1000.0
            // The next piece starts a little before the end of this one, which then never has to say that it is over.
            val next = if (time >= film.to - .15) nextFilm(films, film) else null
            if (next != null) look.go(maxOf(next.from, film.to)) else if (time < film.to) look.runsTo(time)
        }
    }
    Box(
        Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black).clickable(enabled = film != null) { look.playing = !look.playing },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.aspectRatio(shape), contentAlignment = Alignment.Center) {
            if (!LocalInspectionMode.current) AndroidView({ TextureView(it).apply { surfaceTextureListener = screen } }, Modifier.fillMaxSize())
            if (film == null) Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) { Text("No video at this moment", color = Ink.dim, fontSize = 14.sp) }
            else if (!look.playing) Icon(Signs.PLAY, "Play", Modifier.size(56.dp).background(Color(0x99000000), RoundedCornerShape(50)).padding(12.dp), tint = Color.White)
        }
    }
}
