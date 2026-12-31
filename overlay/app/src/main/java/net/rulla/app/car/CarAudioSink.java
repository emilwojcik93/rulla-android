// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.SonicAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The sound output of the player, watched: while a car takes the film, what the player gives to its output also
 * goes to the car, and the phone plays it with volume 0. The output of the phone stays the clock of the player.
 * All calls come on the playback thread of the player.
 */
@OptIn(markerClass = UnstableApi.class)
public final class CarAudioSink extends ForwardingAudioSink {
    private final Film film = new Film();
    private final Film.Clock clock = new Film.Clock();
    private int rate;
    private int channels;
    private int encoding;
    private float speed = 1;
    private float volume = 1;
    private boolean playing;
    private boolean muted;
    /** Changes the rate and applies the speed; null while nothing has to be changed. */
    private SonicAudioProcessor sonic;
    private boolean made;
    /** The buffer that the output took only in part, and its frames that were taken before. */
    private long bufferUs = C.TIME_UNSET;
    private int taken;

    /** The sound of the music player, and not of the film. */
    private final boolean song;
    /** False for the player of the end of a crossfade: it is silent while the car has the sound, and sends nothing. */
    private final boolean toCar;

    public CarAudioSink(AudioSink sink) {
        this(sink, false, true);
    }

    public CarAudioSink(AudioSink sink, boolean song, boolean toCar) {
        super(sink);
        this.song = song;
        this.toCar = toCar;
    }

    private boolean sends() {
        return toCar && Car.sends(song);
    }

    @Override
    public void configure(AudioSink.AudioSinkConfig config) throws ConfigurationException {
        super.configure(config);
        Format format = config.format;
        rate = format.sampleRate;
        channels = format.channelCount;
        encoding = format.pcmEncoding;
        made = false;
    }

    @Override
    public boolean handleBuffer(ByteBuffer buffer, long presentationTimeUs, int accessUnits)
            throws InitializationException, WriteException {
        ByteBuffer before = buffer.duplicate().order(buffer.order());
        boolean done = super.handleBuffer(buffer, presentationTimeUs, accessUnits);
        int bytes = buffer.position() - before.position();
        int frame = channels * (encoding == C.ENCODING_PCM_FLOAT ? 4 : 2);
        if (presentationTimeUs != bufferUs) {
            bufferUs = presentationTimeUs;
            taken = 0;
        }
        if (bytes > 0 && sends() && rate > 0 && frame > 0
                && (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT)) {
            before.limit(before.position() + bytes);
            byte[] stereo = stereo(before, bytes / frame);
            long at = presentationTimeUs + taken * 1000000L / rate;
            byte[] made48 = resample(stereo);
            if (sonic != null) {
                at = clock.out(at, stereo.length / 4, rate, made48.length / 4, speed);
            }
            if (made48.length > 0) {
                film.add(at, speed, made48);
            }
        }
        taken += frame > 0 ? bytes / frame : 0;
        if (done) {
            bufferUs = C.TIME_UNSET;
        }
        return done;
    }

    /** Stereo, 16 bit. Of more channels: front, plus the centre and the rear at a lower level. */
    private byte[] stereo(ByteBuffer in, int frames) {
        boolean floats = encoding == C.ENCODING_PCM_FLOAT;
        ByteBuffer out = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN);
        in.order(ByteOrder.nativeOrder());
        float[] s = new float[channels];
        for (int i = 0; i < frames; i++) {
            for (int c = 0; c < channels; c++) {
                s[c] = floats ? in.getFloat() * 32767 : in.getShort();
            }
            float left = s[0];
            float right = channels > 1 ? s[1] : s[0];
            if (channels >= 6) {
                left += 0.7f * s[2] + 0.7f * s[4];
                right += 0.7f * s[2] + 0.7f * s[5];
            }
            out.putShort((short) Math.max(-32768, Math.min(32767, left)));
            out.putShort((short) Math.max(-32768, Math.min(32767, right)));
        }
        return out.array();
    }

    private byte[] resample(byte[] stereo) {
        if (!made) {
            made = true;
            sonic = null;
            clock.clear();
            if (rate != Film.RATE || speed != 1) {
                sonic = new SonicAudioProcessor();
                sonic.setSpeed(speed);
                sonic.setPitch(1);
                sonic.setOutputSampleRateHz(Film.RATE);
                try {
                    sonic.configure(new AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT));
                    sonic.flush(AudioProcessor.StreamMetadata.DEFAULT);
                } catch (AudioProcessor.UnhandledAudioFormatException e) {
                    Journal.error("sound rate", e);
                    sonic = null;
                }
            }
        }
        if (sonic == null) {
            return rate == Film.RATE ? stereo : new byte[0];
        }
        ByteBuffer in = ByteBuffer.allocateDirect(stereo.length).order(ByteOrder.nativeOrder());
        in.put(stereo).flip();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        sonic.queueInput(in);
        for (ByteBuffer b = sonic.getOutput(); b.hasRemaining(); b = sonic.getOutput()) {
            byte[] part = new byte[b.remaining()];
            b.get(part);
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }

    @Override
    public long getCurrentPositionUs(boolean sourceEnded) {
        long position = super.getCurrentPositionUs(sourceEnded);
        apply();
        if (!sends()) {
            film.clear();
        } else if (playing && position != CURRENT_POSITION_NOT_SET) {
            film.drain(position, System.nanoTime() / 1000, Car::audio);
        }
        return position;
    }

    private void apply() {
        boolean mute = Car.takes();
        if (mute != muted) {
            muted = mute;
            super.setVolume(mute ? 0 : volume);
        }
    }

    @Override
    public void setVolume(float next) {
        volume = next;
        super.setVolume(muted ? 0 : next);
    }

    @Override
    public void setPlaybackParameters(PlaybackParameters parameters) {
        super.setPlaybackParameters(parameters);
        if (parameters.speed != speed) {
            speed = parameters.speed;
            made = false;
        }
    }

    @Override
    public void play() {
        playing = true;
        apply();
        super.play();
    }

    @Override
    public void pause() {
        playing = false;
        super.pause();
    }

    private void drop() {
        film.clear();
        made = false;
        bufferUs = C.TIME_UNSET;
        if (sends()) {
            Car.flush();
        }
    }

    @Override
    public void flush() {
        super.flush();
        drop();
    }

    @Override
    public void reset() {
        super.reset();
        playing = false;
        drop();
    }
}
