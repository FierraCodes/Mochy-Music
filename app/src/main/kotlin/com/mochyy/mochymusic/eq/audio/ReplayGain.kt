package com.mochyy.mochymusic.eq.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import kotlin.math.min
import kotlin.math.pow

enum class ReplayGainMode { Track, Album }

/** how replaygain is applied: which of the file's two gains, and a preamp on top */
data class ReplayGainParams(
    val mode: ReplayGainMode = ReplayGainMode.Track,
    /** monochrome's default: replaygain's 89 db reference sits a little quiet for phones */
    val preampDb: Float = 3f,
    /** auto-gain: the audio itself is measured live and kept near the target, instead of one volume per song */
    val autoGain: Boolean = false,
) {
    /** the loudness every song is brought to: replaygain 2's -18 lufs reference plus the preamp, so the preamp is the target */
    val targetLufs: Float get() = REPLAYGAIN_LUFS + preampDb

    /** added to youtube's loudnessDb gain, which on its own brings a song to youtube's -14 lufs */
    val youtubeOffsetDb: Float get() = targetLufs - YOUTUBE_LUFS

    companion object {
        const val REPLAYGAIN_LUFS = -18f
        const val YOUTUBE_LUFS = -14f
    }
}

/** one player's song replaygain from its file (monochrome flacs, many local files), read from vorbis comments on track change; it can only bring a song down and never takes a peak past full scale */
class ReplayGainTags {
    @Volatile var trackGain: Float? = null
        private set
    @Volatile var trackPeak: Float? = null
        private set
    @Volatile var albumGain: Float? = null
        private set
    @Volatile var albumPeak: Float? = null
        private set

    val present: Boolean get() = trackGain != null || albumGain != null

    @OptIn(UnstableApi::class)
    fun update(tracks: Tracks) {
        val comments = ArrayList<Pair<String, String>>()
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                val metadata = group.getTrackFormat(i).metadata ?: continue
                for (e in 0 until metadata.length()) {
                    val entry = metadata.get(e) as? VorbisComment ?: continue
                    comments += entry.key to entry.value
                }
            }
        }
        update(comments)
    }

    /** from the song's vorbis comments (key, value); a song without any clears the last one's */
    fun update(comments: List<Pair<String, String>>) {
        var tg: Float? = null
        var tp: Float? = null
        var ag: Float? = null
        var ap: Float? = null
        for ((key, text) in comments) {
            val value = number(text) ?: continue
            when (key.uppercase()) {
                "REPLAYGAIN_TRACK_GAIN" -> tg = value
                "REPLAYGAIN_TRACK_PEAK" -> tp = value
                "REPLAYGAIN_ALBUM_GAIN" -> ag = value
                "REPLAYGAIN_ALBUM_PEAK" -> ap = value
            }
        }
        trackGain = tg
        trackPeak = tp
        albumGain = ag
        albumPeak = ap
    }

    /** the volume factor for params; 1 when there's nothing to apply */
    fun linear(params: ReplayGainParams, normalize: Boolean): Float {
        if (!normalize || params.autoGain) return 1f
        val gainDb = gainDb(params) ?: return 1f
        val album = params.mode == ReplayGainMode.Album
        val peak = if (album) albumPeak ?: trackPeak else trackPeak ?: albumPeak
        var factor = 10f.pow(gainDb / 20f)
        if (peak != null && peak > 0f) factor = min(factor, 1f / peak)
        return factor.coerceIn(0.03f, 1f)
    }

    /** db that takes this song to params' target, before the peak and full scale limits; null without tags */
    fun gainDb(params: ReplayGainParams): Float? {
        val album = params.mode == ReplayGainMode.Album
        val gain = (if (album) albumGain ?: trackGain else trackGain ?: albumGain) ?: return null
        return gain + params.preampDb
    }

    companion object {
        /** "-8.89 db", "1.000000", "+2.1 db" */
        internal fun number(text: String): Float? =
            Regex("""[-+]?\d+(?:\.\d+)?""").find(text)?.value?.toFloatOrNull()
    }
}
