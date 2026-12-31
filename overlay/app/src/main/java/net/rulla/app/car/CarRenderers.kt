// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car

import android.content.Context
import android.os.Handler
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.VideoRendererEventListener
import io.github.aedev.flow.player.renderer.CustomRenderersFactory
import io.github.aedev.flow.player.renderer.SpeedHold
import io.github.aedev.flow.player.subtitle.SubtitleDelay

/** The renderers of the main player: those of Flow, with the picture and the sound watched for a car. */
@OptIn(UnstableApi::class)
internal class CarRenderersFactory(
    context: Context,
    audioProcessors: Array<AudioProcessor>,
    subtitleDelay: SubtitleDelay,
    speedHold: SpeedHold,
) : CustomRenderersFactory(context, audioProcessors, subtitleDelay, speedHold) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink? = super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)?.let { CarAudioSink(it) }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        val first = out.size
        super.buildVideoRenderers(
            context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
            eventHandler, eventListener, allowedVideoJoiningTimeMs, out,
        )
        for (i in first until out.size) out[i] = CarVideoRenderer(out[i])
    }
}

/** The surface that the phone asked for stays known; the car takes its place while it takes the film. */
@OptIn(UnstableApi::class)
private class CarVideoRenderer(phone: Renderer) : ForwardingRenderer(phone) {
    private var asked: Any? = null

    init {
        Car.renderer(this)
    }

    override fun handleMessage(
        messageType: Int,
        message: Any?,
    ) {
        when (messageType) {
            Renderer.MSG_SET_VIDEO_OUTPUT -> {
                asked = message
                super.handleMessage(messageType, Car.output() ?: message)
            }

            Car.MSG_OUTPUT -> {
                val phone = asked?.takeUnless { it is Surface && !it.isValid }
                super.handleMessage(Renderer.MSG_SET_VIDEO_OUTPUT, Car.output() ?: phone)
            }

            else -> super.handleMessage(messageType, message)
        }
    }
}
