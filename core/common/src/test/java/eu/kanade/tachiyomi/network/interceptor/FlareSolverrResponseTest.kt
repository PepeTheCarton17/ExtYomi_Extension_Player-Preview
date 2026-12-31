package eu.kanade.tachiyomi.network.interceptor

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FlareSolverrResponseTest {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    @Test
    fun `parses a FlareSolverr solution with cookies and user agent`() {
        val response = json.decodeFromString<FlareSolverrInterceptor.CFClearance.FlareSolverResponse>(
            """
            {
              "solution": {
                "url": "https://www.google.com/",
                "status": 200,
                "headers": { "content-type": "text/html" },
                "response": "",
                "cookies": [
                  {
                    "name": "cf_clearance",
                    "value": "clearance",
                    "domain": ".google.com",
                    "path": "/",
                    "expires": 1767225600.0,
                    "size": 30,
                    "httpOnly": true,
                    "secure": true,
                    "session": false,
                    "sameSite": "None"
                  }
                ],
                "userAgent": "Mozilla/5.0"
              },
              "status": "ok",
              "message": "Challenge solved!",
              "startTimestamp": 1767225600000,
              "endTimestamp": 1767225601000,
              "version": "v3.3.21",
              "unknownField": true
            }
            """.trimIndent(),
        )

        assertEquals(200, response.solution.status)
        assertEquals("Mozilla/5.0", response.solution.userAgent)
        assertEquals(1, response.solution.cookies.size)
        assertEquals("cf_clearance", response.solution.cookies.single().name)
        assertEquals(".google.com", response.solution.cookies.single().domain)
        assertEquals("ok", response.status)
    }
}
