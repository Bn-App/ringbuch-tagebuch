package de.ringbuch.bridge

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeTitleTest {
    @Test fun erlaubtNurYoutubeAdressen() {
        assertTrue(YoutubeTitle.isAllowed("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(YoutubeTitle.isAllowed("https://youtu.be/dQw4w9WgXcQ"))
        assertTrue(YoutubeTitle.isAllowed("https://m.youtube.com/shorts/abcdef12345"))
    }

    @Test fun lehntAndereAdressenAb() {
        assertFalse(YoutubeTitle.isAllowed("https://example.com/watch?v=1"))
        assertFalse(YoutubeTitle.isAllowed("https://youtube.com.evil.example/watch?v=1"))
        assertFalse(YoutubeTitle.isAllowed("file:///etc/passwd"))
        assertFalse(YoutubeTitle.isAllowed("kein link"))
    }
}
