package dk.betterlectio.android.core.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HttpStatusTextTest {
    @Test
    fun `only a bare HTTP status becomes the friendly error text`() {
        assertEquals(503, httpStatus("HTTP 503"))
        assertEquals(404, httpStatus(" HTTP 404 "))
        assertNull(httpStatus("Lectio svarede ikke"))
        assertNull(httpStatus("HTTP 503 Service Unavailable"))
        assertNull(httpStatus(null))
    }
}
