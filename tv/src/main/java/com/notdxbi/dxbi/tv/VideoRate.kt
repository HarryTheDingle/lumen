package com.notdxbi.dxbi.tv

import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.mp4.StraightMp4Extractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import kotlin.math.abs

/**
 * The frame rate an MKV says its video has, for Match Frame Rate. ExoPlayer gives an MP4's but never an MKV's (it reads
 * the length of a frame and leaves it out of the format), and most films are MKVs: the TV stayed at 60 Hz for them.
 */
class VideoRate { @Volatile var fps = 0f }

/** ExoPlayer's own file readers, with the MKV one noting the video's frame rate in [rate] as it reads the header, and
 * the MP4 one reading straight on past subtitles stored further along (StraightMp4Extractor) */
@OptIn(UnstableApi::class)
class RateExtractors(private val rate: VideoRate) : ExtractorsFactory {
    private val usual = DefaultExtractorsFactory()
    private var parsers: SubtitleParser.Factory = DefaultSubtitleParserFactory()
    private var transcoding = true

    @Synchronized
    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory {
        parsers = subtitleParserFactory
        usual.setSubtitleParserFactory(subtitleParserFactory)
        return this
    }

    @Deprecated("As ExoPlayer's own")
    @Suppress("DEPRECATION")
    @Synchronized
    override fun experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled: Boolean): ExtractorsFactory {
        transcoding = textTrackTranscodingEnabled
        usual.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled)
        return this
    }

    override fun createExtractors(): Array<Extractor> = withRate(usual.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        withRate(usual.createExtractors(uri, responseHeaders))

    @Synchronized
    private fun withRate(all: Array<Extractor>): Array<Extractor> {
        for (i in all.indices) if (all[i] is MatroskaExtractor)
            all[i] = RateMatroska(rate, parsers, if (transcoding) 0 else MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA)
        else if (all[i] is Mp4Extractor) all[i] = StraightMp4Extractor(parsers, if (transcoding) 0 else Mp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA)
        return all
    }
}

@OptIn(UnstableApi::class)
private class RateMatroska(private val rate: VideoRate, parsers: SubtitleParser.Factory, flags: Int) : MatroskaExtractor(parsers, flags) {
    private var type = 0L
    private var frameNs = 0L
    private var found = false

    override fun startMasterElement(id: Int, contentPosition: Long, contentSize: Long) {
        if (id == TRACK_ENTRY) { type = 0; frameNs = 0 }
        super.startMasterElement(id, contentPosition, contentSize)
    }

    override fun integerElement(id: Int, value: Long) {
        if (id == TRACK_TYPE) type = value else if (id == DEFAULT_DURATION) frameNs = value
        super.integerElement(id, value)
    }

    override fun endMasterElement(id: Int) {
        // (before the track's handed on, so it's known by the time the player asks. 10 to 120 fps: a cover's isn't a rate)
        if (id == TRACK_ENTRY && !found && type == VIDEO && frameNs in 8_000_000L..100_000_000L) {
            found = true
            rate.fps = (1e9 / frameNs).toFloat()
        }
        super.endMasterElement(id)
    }

    private companion object {
        const val TRACK_ENTRY = 0xAE
        const val TRACK_TYPE = 0x83
        const val DEFAULT_DURATION = 0x23E383
        const val VIDEO = 1L
    }
}

/**
 * For a file that doesn't say its frame rate: works it out from the times of the frames as they're shown, over three
 * seconds of even ones (long enough to tell 23.976 from 24 when an MKV's times are whole milliseconds). [done] is
 * called once, on the player's thread; never, for a video with no steady rate.
 */
@OptIn(UnstableApi::class)
class RateMeter(private val done: (Float) -> Unit) : VideoFrameMetadataListener {
    private var first = 0L
    private var last = -1L
    private var step = 0L
    private var steps = 0
    private var seen = 0
    private var finished = false

    override fun onVideoFrameAboutToBeRendered(presentationTimeUs: Long, releaseTimeNs: Long, format: Format, mediaFormat: MediaFormat?) {
        if (finished) return
        if (++seen > MAX_FRAMES) { finished = true; return }
        val gap = presentationTimeUs - last
        if (last < 0 || gap <= 0 || (steps > 0 && abs(gap - step) > UNEVEN_US)) {
            // (the first frame, a seek, or one left out: counted again from here)
            first = presentationTimeUs
            steps = 0
        } else {
            if (steps == 0) step = gap
            steps++
        }
        last = presentationTimeUs
        val span = last - first
        if (steps == 0 || span < SPAN_US) return
        finished = true
        val fps = steps * 1e6 / span
        USUAL.minByOrNull { abs(it - fps) }?.takeIf { abs(it - fps) / it < 0.001 }?.let { done(it.toFloat()) }
    }

    private companion object {
        const val SPAN_US = 3_000_000L
        const val UNEVEN_US = 2_500L
        const val MAX_FRAMES = 3_000
        val USUAL = doubleArrayOf(24000 / 1001.0, 24.0, 25.0, 30000 / 1001.0, 30.0, 50.0, 60000 / 1001.0, 60.0).toList()
    }
}
