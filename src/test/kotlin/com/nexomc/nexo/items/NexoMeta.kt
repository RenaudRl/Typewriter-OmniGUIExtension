package com.nexomc.nexo.items

import net.kyori.adventure.key.Key
import team.unnamed.creative.model.ModelTexture

/**
 * Transcription of the three getters of `com.nexomc.nexo.items.NexoMeta` the Nexo reader calls (javap, nexo-1.29.1.jar):
 * ```
 * public final net.kyori.adventure.key.Key getModel();
 * public final java.util.List<team.unnamed.creative.model.ModelTexture> getTextureLayers();
 * public final java.util.Map<java.lang.String, team.unnamed.creative.model.ModelTexture> getTextureVariables();
 * ```
 */
class NexoMeta {
    fun getModel(): Key? = null

    fun getTextureLayers(): List<ModelTexture> = emptyList()

    fun getTextureVariables(): Map<String, ModelTexture> = emptyMap()
}
