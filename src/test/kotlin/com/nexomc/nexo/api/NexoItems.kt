package com.nexomc.nexo.api

import com.nexomc.nexo.items.ItemBuilder

/**
 * Transcription of what `javap -public` shows in nexo-1.29.1.jar (the real classes are not on the test classpath: the jar
 * carries Kotlin 2.4 metadata). Only the names OmniGUI's Nexo reader calls: a test that finds one of them missing here
 * means the reader and this transcription drifted apart. `NexoPackReaderRealJarTest` checks the same names against the
 * real jar when it is given one.
 *
 * ```
 * public static final com.nexomc.nexo.items.ItemBuilder itemFromId(java.lang.String);
 * public static final boolean exists(java.lang.String);
 * ```
 */
object NexoItems {
    @JvmStatic
    fun itemFromId(id: String): ItemBuilder? = null

    @JvmStatic
    fun exists(id: String): Boolean = false
}
