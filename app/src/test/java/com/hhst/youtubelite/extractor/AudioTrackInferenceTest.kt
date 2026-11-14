package com.hhst.youtubelite.extractor

import com.hhst.youtubelite.player.datasource.AudioTrackIdentity
import com.hhst.youtubelite.player.datasource.StreamSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.stream.AudioStream

class AudioTrackInferenceTest {

    @Test
    fun inferAudioTrackType_readsXtagsAcontQueryAndPath() {
        assertEquals(
            "original",
            inferAudioTrackType(
                "https://rr1.googlevideo.com/videoplayback?itag=140&xtags=tx%3D24010055%3Aacont%3Doriginal&c=TVHTML5",
                "zh-CN.4",
                "Chinese",
            ),
        )
        assertEquals(
            "dubbed",
            inferAudioTrackType(
                "https://rr1.googlevideo.com/videoplayback?itag=140&xtags=acont%3Ddubbed-auto&c=TVHTML5",
                "en.10",
                "English",
            ),
        )
        assertEquals(
            "original",
            inferAudioTrackType(
                "https://manifest.googlevideo.com/api/manifest/hls_playlist/xtags=acont=original/itag/140",
                null,
                null,
            ),
        )
        assertEquals(
            "descriptive",
            inferAudioTrackType(
                "https://rr1.googlevideo.com/videoplayback?xtags=acont%3Ddescriptive",
                null,
                null,
            ),
        )
        assertEquals(
            "secondary",
            inferAudioTrackType(
                "https://rr1.googlevideo.com/videoplayback?xtags=acont%3Dsecondary",
                null,
                null,
            ),
        )
    }

    @Test
    fun inferAudioTrackType_usesTrackIdSuffixAndLocalizedNames() {
        assertEquals("original", inferAudioTrackType("https://rr1.googlevideo.com/videoplayback", "zh-CN.4", "Chinese"))
        assertEquals("dubbed", inferAudioTrackType("https://rr1.googlevideo.com/videoplayback", "en.10", "English"))
        assertEquals("dubbed", inferAudioTrackType("https://rr1.googlevideo.com/videoplayback", "es.2", "Spanish"))
        assertEquals("descriptive", inferAudioTrackType("https://rr1.googlevideo.com/videoplayback", "en-US.3", "English"))

        assertEquals("original", inferAudioTrackType("https://rr1.googlevideo.com/videoplayback", "zh", "中文（原声）"))
        assertEquals("original", inferAudioTrackType("https://rr1.googlevideo.com/videoplayback", "en", "English (original)"))
        assertEquals("dubbed", inferAudioTrackType("https://rr1.googlevideo.com/videoplayback", "en", "English (auto-dubbed)"))
        assertEquals("dubbed", inferAudioTrackType("https://rr1.googlevideo.com/videoplayback", "ja", "日语（自动配音）"))
        assertEquals("descriptive", inferAudioTrackType("https://rr1.googlevideo.com/videoplayback", "en", "English descriptive"))

        assertNull(inferAudioTrackType("https://rr1.googlevideo.com/videoplayback", null, null))
    }

    @Test
    fun toFormat_prefersChineseOriginalOverHigherBitrateEnglishAiDub() {
        val englishDub = AudioStream.Builder()
            .setId("en-dub")
            .setContent("https://rr1.googlevideo.com/videoplayback?itag=251&c=TV_SIMPLY&xtags=acont%3Ddubbed-auto", true)
            .setMediaFormat(MediaFormat.WEBMA_OPUS)
            .setItagItem(ItagItem.getItag(251).apply { bitrate = 160_000 })
            .setAverageBitrate(160_000)
            .setAudioTrackId("en.10")
            .setAudioTrackName("English (auto-dubbed)")
            .setAudioLocale("en")
            .build()
            .toFormat()

        val chineseOriginal = AudioStream.Builder()
            .setId("zh-orig")
            .setContent("https://rr1.googlevideo.com/videoplayback?itag=140&c=TV_SIMPLY&xtags=acont%3Doriginal", true)
            .setMediaFormat(MediaFormat.M4A)
            .setItagItem(ItagItem.getItag(140).apply { bitrate = 128_000 })
            .setAverageBitrate(128_000)
            .setAudioTrackId("zh-CN.4")
            .setAudioTrackName("Chinese (original)")
            .setAudioLocale("zh")
            .build()
            .toFormat()

        assertTrue(AudioTrackIdentity.isOriginal(chineseOriginal))
        assertEquals("original", chineseOriginal.audioTrackType)
        assertFalse(AudioTrackIdentity.isOriginal(englishDub))
        assertEquals("dubbed", englishDub.audioTrackType)

        // Default selection must choose Chinese original even though English AI dub is first & higher bitrate.
        val selected = StreamSelection.selectAudio(listOf(englishDub, chineseOriginal))
        assertEquals("zh-CN.4", selected?.audioTrackId)

        // Explicit user switch to English dub still works.
        val manual = StreamSelection.selectAudio(listOf(englishDub, chineseOriginal), "id:en.10")
        assertEquals("en.10", manual?.audioTrackId)
    }

    @Test
    fun toFormat_singleTrackLeavesTypeNull() {
        val single = AudioStream.Builder()
            .setId("single")
            .setContent("https://rr1.googlevideo.com/videoplayback?itag=140&c=TV_SIMPLY", true)
            .setMediaFormat(MediaFormat.M4A)
            .setItagItem(ItagItem.getItag(140).apply { bitrate = 128_000 })
            .setAverageBitrate(128_000)
            .build()
            .toFormat()

        assertNull(single.audioTrackType)
        assertFalse(single.audioTrackOriginal)
        assertEquals(single, StreamSelection.selectAudio(listOf(single)))
    }
}
