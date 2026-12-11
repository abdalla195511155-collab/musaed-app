package dev.musaed.app

import dev.musaed.app.data.ApiKey
import dev.musaed.app.data.KeyHealth
import dev.musaed.app.data.KeyOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyOrderTest {

    private fun key(id: String, enabled: Boolean = true) =
        ApiKey(id = id, label = id, apiKey = "sk-$id", enabled = enabled)

    private val now = 1_000_000L

    @Test
    fun activeKeyGoesFirst() {
        val keys = listOf(key("a"), key("b"), key("c"))
        val ordered = KeyOrder.ordered(keys, emptyMap(), activeId = "c", now = now)
        assertEquals(listOf("c", "a", "b"), ordered.map { it.id })
    }

    @Test
    fun cooledDownKeyIsSkipped() {
        val keys = listOf(key("a"), key("b"))
        val health = mapOf("a" to KeyHealth(status = "limited", cooldownUntil = now + 30_000))
        val ordered = KeyOrder.ordered(keys, health, activeId = "a", now = now)
        assertEquals(listOf("b"), ordered.map { it.id })
    }

    @Test
    fun expiredCooldownIsEligibleAgain() {
        val keys = listOf(key("a"), key("b"))
        val health = mapOf("a" to KeyHealth(status = "limited", cooldownUntil = now - 1))
        val ordered = KeyOrder.ordered(keys, health, activeId = "a", now = now)
        assertEquals(listOf("a", "b"), ordered.map { it.id })
    }

    @Test
    fun whenEveryKeyCoolsDownTheCooldownIsIgnored() {
        val keys = listOf(key("a"), key("b"))
        val health = mapOf(
            "a" to KeyHealth(status = "limited", cooldownUntil = now + 30_000),
            "b" to KeyHealth(status = "limited", cooldownUntil = now + 30_000)
        )
        val ordered = KeyOrder.ordered(keys, health, activeId = "b", now = now)
        assertEquals(listOf("b", "a"), ordered.map { it.id })
    }

    @Test
    fun noCooldownFieldMeansNoCooldown() {
        val keys = listOf(key("a"))
        val ordered = KeyOrder.ordered(keys, mapOf("a" to KeyHealth(status = "ok")), null, now)
        assertEquals(listOf("a"), ordered.map { it.id })
    }
}
