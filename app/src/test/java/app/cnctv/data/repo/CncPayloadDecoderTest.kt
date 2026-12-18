package app.cnctv.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class CncPayloadDecoderTest {

    @Test
    fun decodes_jioTvPlus_array_payload_with_standard_base64() {
        val payload = """JioTvPlus::[{"url":"https://sxcce.dpdns.org/jtv/sun/301007.mpd","title":"IND 24","poster":"https://img.media.jio.com/a.jpg","nation":"News","licenseUrl":"https://sxcce.dpdns.org/jtv/ck/301007","userAgent":"","cookie":"","headers":{}},{"url":"https://sxcce.dpdns.org/jtv/301007.m3u8","title":"IND 24","poster":"https://img.media.jio.com/a.jpg","nation":"News","licenseUrl":"","userAgent":"","cookie":"","headers":{}}]"""
        val id = "cnc:" + Base64.getEncoder().encodeToString(payload.toByteArray(Charsets.UTF_8))

        val decoded = CncPayloadDecoder.decode(id)
        assertNotNull(decoded)
        assertEquals("JioTvPlus", decoded!!.first)
        assertEquals(2, decoded.second.size)
        assertEquals("https://sxcce.dpdns.org/jtv/sun/301007.mpd", decoded.second[0].url)
        assertEquals("News", decoded.second[0].nation)
        assertEquals("https://sxcce.dpdns.org/jtv/ck/301007", decoded.second[0].licenseUrl)
        assertEquals("https://sxcce.dpdns.org/jtv/301007.m3u8", decoded.second[1].url)
    }

    @Test
    fun decodes_jioHotstar2_single_object_payload_with_urlsafe_base64_and_cookie() {
        val payload = """JioHotstar2::{"url":"https://livetv.hotstar.com/mp1/index.mpd?hdntl=abc~def","title":"Star Suvarna","poster":"https://img10.hotstar.com/a","nation":"Entertainment","userAgent":"Hotstar;in.startv.hotstar/25 (Android/15)","cookie":"hdntl=exp=123","licenseUrl":"https://alex4528.site/jiohotstar/license?id=126","headers":{"X-Custom":"1"}}"""
        val urlSafeB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray(Charsets.UTF_8))
        val id = "cnc:$urlSafeB64"

        val decoded = CncPayloadDecoder.decode(id)
        assertNotNull(decoded)
        assertEquals("JioHotstar2", decoded!!.first)
        assertEquals(1, decoded.second.size)
        val spec = decoded.second[0]
        assertEquals("Entertainment", spec.nation)
        assertEquals("Hotstar;in.startv.hotstar/25 (Android/15)", spec.userAgent)
        assertEquals("hdntl=exp=123", spec.cookie)
        assertEquals("https://alex4528.site/jiohotstar/license?id=126", spec.licenseUrl)
        assertEquals("1", spec.headers["X-Custom"])
    }

    @Test
    fun returns_null_for_non_cnc_or_malformed_id() {
        assertNull(CncPayloadDecoder.decode("tt1234567"))
        assertNull(CncPayloadDecoder.decode("cnc:not-valid-base64!!!"))
        assertNull(CncPayloadDecoder.decode("cnc:" + Base64.getEncoder().encodeToString("NoSeparator".toByteArray())))
    }
}
