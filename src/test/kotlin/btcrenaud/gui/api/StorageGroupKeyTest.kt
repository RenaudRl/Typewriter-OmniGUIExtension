package btcrenaud.gui.api

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class StorageGroupKeyTest {

    private val alice = UUID.fromString("00000000-0000-0000-0000-00000000000a")
    private val bob = UUID.fromString("00000000-0000-0000-0000-00000000000b")

    @Test
    fun `the default key gives each player their own storage without PlaceholderAPI`() {
        val noPlaceholderApi: (String) -> String = { it }
        val aliceKey = StorageGroupKey.resolve(StorageGroupKey.PLAYER_UUID_TOKEN, alice, noPlaceholderApi)
        val bobKey = StorageGroupKey.resolve(StorageGroupKey.PLAYER_UUID_TOKEN, bob, noPlaceholderApi)

        assertEquals(alice.toString(), aliceKey)
        assertNotEquals(aliceKey, bobKey)
    }

    @Test
    fun `other placeholders go through the parser and a fixed key stays shared`() {
        val parser: (String) -> String = { it.replace("%team%", "red") }

        assertEquals("guild_red_$alice", StorageGroupKey.resolve("guild_%team%_%player_uuid%", alice, parser))
        assertEquals("town_hall", StorageGroupKey.resolve("town_hall", bob, parser))
    }
}
