// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car

import android.content.Context
import android.graphics.Bitmap
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import io.github.aedev.flow.data.engagement.VideoEngagementUseCase
import io.github.aedev.flow.data.local.LikedVideosRepository
import io.github.aedev.flow.data.model.SponsorBlockSegment
import io.github.aedev.flow.data.model.Video
import io.github.aedev.flow.player.EnhancedMusicPlayerManager
import io.github.aedev.flow.player.EnhancedPlayerManager
import io.github.aedev.flow.player.GlobalPlayerState
import io.github.aedev.flow.player.subtitle.SubtitleChoice
import io.github.aedev.flow.player.subtitle.toRollingCaptionText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import net.rulla.app.account.FlowAccount
import java.nio.ByteBuffer
import java.util.Locale

/** The GLOW grid of a thumbnail; film: the id of the film that it was made of. */
internal class Grid(@JvmField val film: String, @JvmField val columns: Int, @JvmField val rows: Int, @JvmField val colours: ByteArray)

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface CarEntryPoint {
    fun engagement(): VideoEngagementUseCase
}

/**
 * The player of Flow as the car shows and controls it. Main thread. The only place of the car link that reads the
 * names, chapters and subtitle texts of a film: it must not write a log (tests/privacy.sh).
 */
internal object CarPlayer {
    private val manager get() = EnhancedPlayerManager.getInstance()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The player of the media session knows the queue of Flow, as the buttons of the notification do. */
    private val session get() = manager.getVideoMediaSession()?.player

    private val fresh = Fresh()
    /** The quality that was chosen before the car's limit changed it, and for which film; -1: nothing was changed. */
    private var before = -1
    private var beforeOf: String? = null
    private var limited: String? = null
    private var chaptersOf: String? = null
    private var chapterMarks = emptyList<Looks.Mark>()
    private var segmentFlow: StateFlow<List<SponsorBlockSegment>>? = null
    private var segmentJob: Job? = null
    private var segments = emptyList<SponsorBlockSegment>()
    private var likeOf: String? = null
    private var likeJob: Job? = null
    private var liked = false
    private var grid: Grid? = null
    private var lastSubtitle: String? = null

    fun close() {
        scope.coroutineContext.cancelChildren()
        segmentFlow = null
        likeOf = null
        grid = null
        coverOf = null
        cover = null
    }

    /** The MEDIA of this moment, through the gap between two films. */
    fun media(context: Context, shown: Shown, now: Long): Media {
        if (Car.song) return shown.media(songMedia(), null, null, false, now)
        val film = GlobalPlayerState.currentVideo.value
        val state = manager.playerState.value
        // after a change of film the player is stopped, and the state of Flow says "buffering", until the streams are there
        return shown.media(playing(context), film?.title, film?.channelName, state.isBuffering && state.error == null, now)
    }

    /** Which film or song this is, only to compare it. */
    fun film(): String? =
        if (Car.song) EnhancedMusicPlayerManager.currentTrack.value?.videoId else GlobalPlayerState.currentVideo.value?.id

    /**
     * True while Flow gets the streams of a film or a song; the player is stopped in this time. Of both kinds: at a
     * change from a film to a song, the film is gone before the song is there.
     */
    fun loading(): Boolean =
        EnhancedMusicPlayerManager.playerState.value.isBuffering ||
            manager.playerState.value.let { it.isBuffering && it.error == null }

    /** What the music player has, or null while it has nothing. */
    private fun songMedia(): Media? {
        val player = Car.music ?: return null
        val track = EnhancedMusicPlayerManager.currentTrack.value
        if (player.mediaItemCount == 0 || player.playbackState == Player.STATE_IDLE) return null
        val queue = EnhancedMusicPlayerManager.queue.value
        val at = EnhancedMusicPlayerManager.currentQueueIndex.value
        return Media.song(
            track?.title ?: player.mediaMetadata.title?.toString().orEmpty(),
            track?.artist ?: player.mediaMetadata.artist?.toString().orEmpty(),
            player.playWhenReady && player.playbackState != Player.STATE_ENDED,
            player.playbackState == Player.STATE_BUFFERING,
            player.currentPosition,
            player.duration.takeIf { it != C.TIME_UNSET } ?: 0,
            at >= 0 && at < queue.size - 1,
            at > 0,
        )
    }

    private var coverOf: String? = null
    private var cover: Bitmap? = null

    /** The picture of the song for the car. A dark one with our mark while there is no cover. */
    fun cover(context: Context): Bitmap {
        val track = EnhancedMusicPlayerManager.currentTrack.value
        val url = track?.highResThumbnailUrl.orEmpty()
        if (url != coverOf) {
            coverOf = url
            cover = Cover.plain()
            if (url.isNotBlank()) {
                scope.launch {
                    val request = ImageRequest.Builder(context).data(url).size(720, 720).allowHardware(false).build()
                    val result = SingletonImageLoader.get(context).execute(request)
                    val image = (result as? SuccessResult)?.image?.toBitmap() ?: return@launch
                    if (coverOf == url) cover = Cover.of(image)
                }
            }
        }
        return checkNotNull(cover)
    }

    /** A command of the car for the music player. */
    private fun songCommand(what: String, position: Long) {
        val player = Car.music ?: return
        if (player.mediaItemCount == 0) return
        val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        when (what) {
            "toggle" -> if (playing) EnhancedMusicPlayerManager.pause() else EnhancedMusicPlayerManager.play()
            "play" -> EnhancedMusicPlayerManager.play()
            "pause" -> EnhancedMusicPlayerManager.pause()
            "next", "chapter_next" -> EnhancedMusicPlayerManager.playNext()
            "previous", "chapter_previous" -> EnhancedMusicPlayerManager.playPrevious()
            "seek" -> if (position >= 0) EnhancedMusicPlayerManager.seekTo(position)
            "forward" -> EnhancedMusicPlayerManager.seekTo(player.currentPosition + 30000)
            "back" -> EnhancedMusicPlayerManager.seekTo(maxOf(0, player.currentPosition - 10000))
        }
    }

    /** What the player has, or null while it has nothing. */
    private fun playing(context: Context): Media? {
        val media = Media()
        val player = manager.getPlayer() ?: return null
        if (player.mediaItemCount == 0 || player.playbackState == Player.STATE_IDLE) return null
        val film = GlobalPlayerState.currentVideo.value
        media.name = film?.title ?: player.mediaMetadata.title?.toString().orEmpty()
        media.author = film?.channelName ?: player.mediaMetadata.artist?.toString().orEmpty()
        media.playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        media.loading = player.playbackState == Player.STATE_BUFFERING
        media.live = player.isCurrentMediaItemLive
        if (film != null && fresh.stale(film.id, player.currentMediaItem)) {
            media.loading = true    // position and duration stay 0
        } else {
            media.position = player.currentPosition
            media.duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
        }
        media.next = session?.hasNextMediaItem() ?: manager.hasNext()
        media.previous = manager.hasPrevious()
        media.speed = Math.round(player.playbackParameters.speed * 100)
        val state = manager.playerState.value
        media.subtitles =
            when {
                state.availableSubtitles.isEmpty() -> 0
                state.selectedSubtitleUrl == null -> 1
                else -> 2
            }
        if (FlowAccount.get(context).key.value != null && film != null) {
            watchLike(context, film.id)
            media.like = if (liked) 1 else 0
        }
        return media
    }

    /**
     * While a car takes the film: a source above the limit is changed by the quality switch of Flow, once for each
     * film and size. Auto with several qualities is left alone: its selection keeps to the limit by itself, without a
     * new start. A film that is small enough is not touched.
     */
    fun limitSource() {
        val player = manager.getPlayer() ?: return
        val film = manager.playerState.value.currentVideoId ?: return
        val size = player.videoSize
        val most = Car.sourceMost()
        if (most == 0) {
            restoreSource()
            return
        }
        if (size.width <= 0 || Looks.fitsSource(size.width, size.height, most)) return
        val once = "$film ${size.width}x${size.height} $most"
        if (once == limited) return
        limited = once
        val adaptive =
            manager.playerState.value.currentQualityKey == null &&
                player.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO && it.isSelected && it.length > 1 }
        if (adaptive) return
        val to = manager.playerState.value.availableQualities.map { it.height }.filter { it in 1..most }.maxOrNull() ?: return
        if (beforeOf != film) {
            beforeOf = film
            val state = manager.playerState.value
            before = if (state.currentQualityKey == null) 0 else state.currentQuality
        }
        manager.switchQualityByHeight(to)
    }

    /** After the stream, or without a limit: the choice from before comes back, if the film is still the same. */
    fun restoreSource() {
        limited = null
        if (before >= 0 && beforeOf == manager.playerState.value.currentVideoId) manager.switchQualityByHeight(before)
        before = -1
        beforeOf = null
    }

    private fun watchLike(context: Context, id: String) {
        if (id == likeOf) return
        likeOf = id
        liked = false
        likeJob?.cancel()
        likeJob = scope.launch {
            LikedVideosRepository.getInstance(context.applicationContext).getLikeState(id).collect { liked = it == "LIKED" }
        }
    }

    fun chapters(videoId: String, starts: IntArray, names: Array<String>) {
        chaptersOf = videoId
        chapterMarks = starts.indices.map { Looks.Mark.chapter(starts[it] * 1000L, names[it]) }
    }

    private fun marksNow(): List<Looks.Mark> {
        val film = GlobalPlayerState.currentVideo.value?.id
        val player = manager.getPlayer()
        if (player == null || player.mediaItemCount == 0 || film == null) return emptyList()
        // the flow of the segments has a value only while somebody collects it, and the screen of the phone may be off
        val flow = manager.sponsorSegments
        if (flow !== segmentFlow) {
            segmentFlow = flow
            segmentJob?.cancel()
            segmentJob = scope.launch { flow.collect { segments = it } }
        }
        val parts =
            if (manager.playerState.value.currentVideoId == film) {
                segments.map { Looks.Mark.part((it.startTime * 1000).toLong(), (it.endTime * 1000).toLong(), it.category) }
            } else {
                emptyList()
            }
        return (if (chaptersOf == film) chapterMarks else emptyList()) + parts
    }

    /** The payload of MARKS; the context is not used, it keeps the calls of the service alike. */
    fun marks(context: Context): String = Looks.marks(marksNow())

    /** The text that the player of Flow shows for these cues, lines parted by "\n"; empty: nothing. */
    fun subtitle(cues: List<Cue>): String {
        val state = manager.playerState.value
        val track = state.availableSubtitles.firstOrNull { it.url == state.selectedSubtitleUrl } ?: return ""
        return if (track.isAutoGenerated) {
            cues.toRollingCaptionText().orEmpty()
        } else {
            cues.mapNotNull { it.text?.toString()?.trim()?.takeIf(String::isNotEmpty) }.joinToString("\n")
        }
    }

    /**
     * The GLOW grid of the thumbnail of the film, or null while there is none. It is loaded here; a thumbnail that
     * fails is asked again only after a while.
     */
    fun thumbnail(context: Context, shown: Shown, now: Long): Grid? {
        val film = GlobalPlayerState.currentVideo.value ?: return null
        grid?.takeIf { it.film == film.id }?.let { return it }
        val url = film.thumbnailUrl.takeIf(String::isNotBlank) ?: return null
        if (!shown.ask(film.id, now)) return null
        scope.launch {
            val request = ImageRequest.Builder(context).data(url).size(320, 180).allowHardware(false).build()
            val result = SingletonImageLoader.get(context).execute(request)
            val image = (result as? SuccessResult)?.image?.toBitmap() ?: return@launch
            val size = Glow.grid(image.width, image.height)
            grid = Grid(film.id, size[0], size[1], colours(image, size[0], size[1]))
        }
        return null
    }

    private fun colours(image: Bitmap, columns: Int, rows: Int): ByteArray {
        val w = columns * Glow.POINTS
        val h = rows * Glow.POINTS
        val small = Bitmap.createScaledBitmap(image, w, h, true)
        // as OpenGL gives the points: red, green, blue, the bottom row first
        val points = ByteBuffer.allocate(w * h * 4)
        for (y in h - 1 downTo 0) {
            for (x in 0 until w) {
                val c = small.getPixel(x, y)
                points.put((c shr 16).toByte()).put((c shr 8).toByte()).put(c.toByte()).put(0)
            }
        }
        return Glow.mean(points, columns, rows)
    }

    /** A command of the car, after the choice of its buttons; position: of "seek", in ms of the film, or -1. */
    fun command(context: Context, what: String, position: Long) {
        if (Car.song) {
            songCommand(what, position)
            return
        }
        val player = manager.getPlayer() ?: return
        if (player.mediaItemCount == 0) return
        val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        val seekable = !player.isCurrentMediaItemLive
        when (what) {
            "toggle" -> if (playing) manager.pause() else play()
            "play" -> play()
            "pause" -> manager.pause()
            "next" -> session?.seekToNext() ?: manager.playNext()
            // without an earlier film in the queue, "previous" goes to the start of this one
            "previous" -> if (!manager.playPrevious()) manager.seekTo(0, true)
            "seek" -> if (position >= 0 && seekable) manager.seekTo(position, true)
            "forward" -> if (seekable) manager.seekTo(player.currentPosition + 30000, true)
            "back" -> if (seekable) manager.seekTo(maxOf(0, player.currentPosition - 10000), true)
            "chapter_next", "chapter_previous" -> {
                val next = what == "chapter_next"
                val to = Looks.chapter(marksNow(), player.currentPosition, next)
                when {
                    to >= 0 -> manager.seekTo(to, true)
                    !next -> manager.seekTo(0, true)
                }
            }
            "speed" -> manager.setPlaybackSpeed(Looks.nextSpeed(Math.round(player.playbackParameters.speed * 100)) / 100f)
            "subtitles" -> subtitles()
            "like" -> like(context)
        }
    }

    private fun subtitles() {
        val state = manager.playerState.value
        val selected = state.selectedSubtitleUrl
        if (selected != null) {
            lastSubtitle = selected
            manager.selectSubtitle(null)
        } else {
            val options = state.availableSubtitles
            val next =
                options.firstOrNull { it.url == lastSubtitle }
                    ?: SubtitleChoice.preferred(options, Locale.getDefault().toLanguageTag())
            next?.let { manager.selectSubtitle(it.url) }
        }
    }

    private fun like(context: Context) {
        val film = GlobalPlayerState.currentVideo.value ?: return
        if (FlowAccount.get(context).key.value == null) return
        val engagement =
            EntryPointAccessors.fromApplication(context.applicationContext, CarEntryPoint::class.java).engagement()
        val video: Video = film
        val take = liked
        scope.launch { if (take) engagement.removeLike(video.id) else engagement.like(video) }
    }

    private fun play() {
        if (manager.getPlayer()?.playbackState == Player.STATE_ENDED) manager.seekTo(0, true)
        manager.play()
    }
}
