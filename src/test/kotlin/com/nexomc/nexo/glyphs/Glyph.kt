package com.nexomc.nexo.glyphs

import net.kyori.adventure.key.Key

/**
 * Transcription of the getters of `com.nexomc.nexo.glyphs.Glyph` the glyph reader calls (javap, nexo-1.29.1.jar):
 * ```
 * public final java.lang.String getId();
 * public net.kyori.adventure.key.Key getTexture();
 * public final int getHeight();
 * public java.util.List<java.lang.String> getUnicodes();
 * ```
 * The class is open as in Nexo (its animated glyphs override [getTexture] and [getUnicodes]).
 */
open class Glyph(private val id: String, private val texture: Key, private val height: Int, private val unicodes: List<String>) {
    fun getId(): String = id

    open fun getTexture(): Key = texture

    fun getHeight(): Int = height

    open fun getUnicodes(): List<String> = unicodes
}
