package app.cnctv.data.epg

import app.cnctv.data.repo.HttpStreamFetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPOutputStream

class XmltvParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val sampleXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <tv>
          <channel id="star.plus.in">
            <display-name>Star Plus HD</display-name>
          </channel>
          <programme start="20261218100000 +0530" stop="20261218110000 +0530" channel="star.plus.in">
            <title>Morning Drama</title>
            <desc>Episode 101</desc>
          </programme>
          <programme start="20261218110000 +0530" stop="20261218120000 +0530" channel="star.plus.in">
            <title>Midday Special</title>
            <desc>Live show</desc>
          </programme>
        </tv>
    """.trimIndent()

    @Test
    fun parses_plain_xmltv_and_resolves_now_and_next() {
        val parsed = XmltvParser.parse(ByteArrayInputStream(sampleXml.toByteArray(Charsets.UTF_8)))
        assertTrue(parsed.channelAliases.containsKey("star.plus.in"))
        val progs = parsed.programsByChannelId["star.plus.in"]
        assertNotNull(progs)
        assertEquals(2, progs!!.size)
        assertEquals("Morning Drama", progs[0].title)
        assertEquals("Midday Special", progs[1].title)
        assertTrue(progs[0].endMs == progs[1].startMs)
    }

    @Test
    fun parses_gzipped_xmltv_and_serves_epg_repository_now_next_and_cache() {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(sampleXml.toByteArray(Charsets.UTF_8)) }
        val gzBytes = baos.toByteArray()

        val fetcher = object : HttpStreamFetcher {
            override fun openStream(url: String): InputStream = ByteArrayInputStream(gzBytes)
        }
        val cacheFile = tempFolder.newFile("epg_cache.json")
        val repo = EpgRepository(cacheFile, fetcher)

        val tenThirtyIst = XmltvParser.parseXmltvTimestamp("20261218103000 +0530")
        val res = repo.refreshFromUrls(listOf("https://example.org/guide.xml.gz"), nowMs = tenThirtyIst)
        assertTrue(res.isSuccess)
        assertTrue(res.getOrThrow() >= 1)

        val nowNext = repo.getNowNext("Star Plus", nowMs = tenThirtyIst)
        assertNotNull(nowNext)
        assertEquals("Morning Drama", nowNext!!.now?.title)
        assertEquals("Midday Special", nowNext.next?.title)
        assertEquals(50, nowNext.now?.progressPercent(tenThirtyIst))
    }
}
