package com.zenith.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class ZenithRealtimeBrokerConfigTest {
    private val token = "a".repeat(40)

    @Test
    fun acceptsHttpsSessionEndpointAndTrimsValues() {
        val config = ZenithRealtimeBrokerConfig.parse(" https://broker.example/api/session ", " $token ")
        assertNotNull(config)
        assertEquals("https://broker.example/api/session", config?.endpoint)
        assertEquals(token, config?.token)
    }

    @Test
    fun rejectsHttpAndMissingHost() {
        assertNull(ZenithRealtimeBrokerConfig.parse("http://broker.example/api/session", token))
        assertNull(ZenithRealtimeBrokerConfig.parse("https:///api/session", token))
    }

    @Test
    fun rejectsCredentialsQueriesFragmentsAndWrongPath() {
        assertNull(ZenithRealtimeBrokerConfig.parse("https://user:pass@broker.example/api/session", token))
        assertNull(ZenithRealtimeBrokerConfig.parse("https://broker.example/api/session?next=x", token))
        assertNull(ZenithRealtimeBrokerConfig.parse("https://broker.example/api/session#fragment", token))
        assertNull(ZenithRealtimeBrokerConfig.parse("https://broker.example/other", token))
    }

    @Test
    fun rejectsWeakOrOversizedTokensAndUrls() {
        assertNull(ZenithRealtimeBrokerConfig.parse("https://broker.example/api/session", "short"))
        assertNull(ZenithRealtimeBrokerConfig.parse("https://broker.example/api/session", "x".repeat(513)))
        assertNull(ZenithRealtimeBrokerConfig.parse("https://" + "a".repeat(2050) + "/api/session", token))
    }
}
