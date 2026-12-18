package app.cnctv.data.prefs

import app.cnctv.data.model.RefreshInterval
import app.cnctv.data.repo.CatalogRepository
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshPolicyTest {

    @Test
    fun shouldRefresh_respects_auto_6h_day_24h_week_7d_and_never() {
        val now = 1_000_000_000L
        val hour = 60L * 60L * 1000L

        assertTrue(CatalogRepository.shouldRefresh(now, now - hour, RefreshInterval.AUTO, hasCache = false))
        assertFalse(CatalogRepository.shouldRefresh(now, now - 5 * hour, RefreshInterval.AUTO, hasCache = true))
        assertTrue(CatalogRepository.shouldRefresh(now, now - 7 * hour, RefreshInterval.AUTO, hasCache = true))

        assertFalse(CatalogRepository.shouldRefresh(now, now - 23 * hour, RefreshInterval.EVERY_DAY, hasCache = true))
        assertTrue(CatalogRepository.shouldRefresh(now, now - 25 * hour, RefreshInterval.EVERY_DAY, hasCache = true))

        assertFalse(CatalogRepository.shouldRefresh(now, now - 6 * 24 * hour, RefreshInterval.EVERY_WEEK, hasCache = true))
        assertTrue(CatalogRepository.shouldRefresh(now, now - 8 * 24 * hour, RefreshInterval.EVERY_WEEK, hasCache = true))

        assertFalse(CatalogRepository.shouldRefresh(now, 0L, RefreshInterval.NEVER, hasCache = true))
        assertTrue(CatalogRepository.shouldRefresh(now, 0L, RefreshInterval.NEVER, hasCache = false))
    }
}
