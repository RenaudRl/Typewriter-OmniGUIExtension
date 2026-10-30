package btcrenaud.gui.api

import java.util.UUID

/** The storage group a player reads and writes, from the `groupKey` an author wrote on a storage layout. */
internal object StorageGroupKey {

    /** The default key of a storage layout: one storage per player. */
    const val PLAYER_UUID_TOKEN = "%player_uuid%"

    /**
     * [PLAYER_UUID_TOKEN] becomes the player's UUID without PlaceholderAPI, then [parse] resolves the other placeholders.
     * Read as written, the default key was the same literal for everyone: one storage shared by every player.
     */
    fun resolve(raw: String, playerId: UUID, parse: (String) -> String): String =
        parse(raw.replace(PLAYER_UUID_TOKEN, playerId.toString()))
}
