package com.notdxbi.dxbi.tv.lumenphone

import android.media.MediaCodecList
import com.notdxbi.dxbi.tv.phone.StreamChoices
import com.notdxbi.dxbi.tv.phone.StreamOption

/**
 * What this phone can decode, so the stream Play picks is one it can show. The page's pick knows nothing of the
 * device: it ranks a Dolby Vision-only release (no HDR10 under it) just below HDR10 ones, but a Pixel has no Dolby
 * Vision decoder, so such a stream either fails to start or shows green and purple. Streams that carry HDR10
 * (Dolby Vision profile 8, the usual kind) are fine: they play as HDR10.
 */
object PlayerCaps {
    private val decoders: Set<String> by lazy {
        runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }.flatMap { it.supportedTypes.toList() }.map { it.lowercase() }.toSet()
        }.getOrDefault(emptySet())
    }

    val dolbyVision: Boolean get() = "video/dolby-vision" in decoders

    private fun videoDecoders(mime: String) = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { c -> !c.isEncoder && c.supportedTypes.any { it.equals(mime, true) } }
    }.getOrDefault(emptyList())

    /** 10-bit HEVC (Main10): every HDR and Dolby Vision file is, and most 4K. (True when the phone can't say) */
    private val hevcMain10: Boolean by lazy {
        val list = videoDecoders("video/hevc")
        list.isEmpty() || list.any { c ->
            c.getCapabilitiesForType("video/hevc").profileLevels.any {
                it.profile == android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                    it.profile == android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10
            }
        }
    }

    /** Whether a decoder for [mime] takes a 4K picture (true when the phone can't say) */
    private val fourK = mutableMapOf<String, Boolean>()
    private fun decodes4K(mime: String): Boolean = synchronized(fourK) {
        fourK.getOrPut(mime) {
            val list = videoDecoders(mime)
            list.isEmpty() || list.any { c -> runCatching { c.getCapabilitiesForType(mime).videoCapabilities?.isSizeSupported(3840, 2160) }.getOrNull() != false }
        }
    }

    private fun mimeOf(codec: String) = when (codec) { "HEVC" -> "video/hevc"; "AV1" -> "video/av01"; else -> "video/avc" }

    /** Why [s] won't play well on this phone (null: it should) */
    fun problem(s: StreamOption): String? = when {
        s.dvOnly && !dolbyVision -> "Dolby Vision only: this phone can't show it properly"
        s.codec == "AV1" && "video/av01" !in decoders -> "AV1: this phone can't decode it"
        s.codec == "HEVC" && "video/hevc" !in decoders -> "HEVC: this phone can't decode it"
        // (HDR and Dolby Vision are 10-bit; a phone without a 10-bit decoder shows nothing but sound)
        (s.hdr || s.dv) && !hevcMain10 -> "HDR: this phone can't decode 10-bit video"
        s.res >= 2160 && !decodes4K(mimeOf(s.codec)) -> "4K: this phone can't decode it"
        else -> null
    }

    /**
     * The stream to play for [c]: the page's pick when this phone can show it, else the best one it can, ready streams
     * first and none heavier than the connection allows when that's known. The page's pick stays the answer when
     * nothing better exists (a failed stream is passed over in the player anyway).
     */
    fun pick(c: StreamChoices): StreamOption? {
        val picked = c.picked ?: return null
        if (problem(picked) == null) return picked
        val fine = c.items.filter {
            it.index != picked.index && !it.pending && it.source != "CAM" && !it.lesser && problem(it) == null &&
                (c.speed <= 0 || it.mbps <= 0 || it.mbps <= c.speed * 0.8)
        }
        val next = fine.sortedWith(compareByDescending<StreamOption> { it.instant }.thenComparing(StreamOption.BEST)).firstOrNull() ?: return picked
        android.util.Log.i("lumen-phone", "pick ${picked.index} (${picked.quality}) is ${problem(picked)}; playing ${next.index} (${next.quality}) instead")
        return next.copy(ownPick = true)
    }
}
