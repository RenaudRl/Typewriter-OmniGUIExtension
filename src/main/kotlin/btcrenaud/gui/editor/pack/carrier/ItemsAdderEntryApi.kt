package btcrenaud.gui.editor.pack.carrier

import btcrenaud.gui.editor.pack.PackFingerprint
import java.io.IOException
import java.lang.reflect.Method
import java.nio.file.Path
import java.util.zip.ZipFile

/**
 * What ItemsAdder 5.x lets a handler of `ItemsAdderPackCompressedEvent` do to the pack it is building: read and set
 * the entries of the pack before they are zipped. Found by reflection, so that ItemsAdder 4.x (which has no such
 * method) is told apart from 5.x without a compile-time dependency on either.
 *
 * Source: `javap -public` on ItemsAdder_5.0.0-beta-2.jar,
 * ```
 * public java.util.Map getEntries();
 * public ...ItemsAdderPackCompressedEvent$PackEntry getEntry(java.lang.String);     // null when absent
 * public void setEntry(java.lang.String, byte[]);                                   // PackEntry.bytes(path, bytes), replaces
 * public void setTextEntry(java.lang.String, java.lang.String);                     // setEntry on the UTF-8 bytes
 * public void removeEntry(java.lang.String);
 * ```
 * and `javap -c` on the obfuscated class `dev.lone.itemsadder.resourcepack.ck`: the event is built over the entry map
 * of the pack being collected (`new ItemsAdderPackCompressedEvent(map)`, an asynchronous event), fired, and only then
 * are the entries validated and written to a `ZipOutputStream`, those flagged removed skipped. An entry set from the
 * handler is therefore in the pack of the build that fired the event. Only [getEntry] and [setEntry] are used: the map
 * is collected afresh by every build, so there is nothing of an earlier build to remove. The class `PackEntry` is not
 * needed (`getEntry` is only compared with null).
 * Not run: a bench with ItemsAdder 5.x must confirm that `iazip` reaches this code path.
 */
internal class ItemsAdderEntryApi private constructor(private val getEntry: Method, private val setEntry: Method) {

    /**
     * Sets, in the pack [event] is building, every `assets/` file of the zip at [zip] (the GUI pack OmniGUI wrote:
     * `pack.mcmeta` and `pack.png` stay out, ItemsAdder owns them). A path the pack already holds is kept and
     * said through [warn]. Returns the stamp of the content that went in, or null when [zip] could not be read or
     * when something was kept out, so that the receipt never claims more than the pack holds.
     *
     * Reads the disk: the handler of an asynchronous event, never a game thread.
     */
    fun inject(event: Any, zip: Path, warn: (String) -> Unit): String? {
        val assets = try {
            readAssets(zip)
        } catch (failure: IOException) {
            warn("[GUI] The GUI pack '$zip' could not be read, ItemsAdder's pack is built without it: $failure")
            return null
        }
        var kept = false
        for ((path, bytes) in assets) {
            if (getEntry.invoke(event, path) != null) {
                warn("[GUI] ItemsAdder's pack already holds '$path': kept, the GUI file is not injected.")
                kept = true
                continue
            }
            setEntry.invoke(event, path, bytes)
        }
        return if (kept) null else PackFingerprint.of(assets[PackFingerprint.PATH])
    }

    private fun readAssets(zip: Path): Map<String, ByteArray> = ZipFile(zip.toFile()).use { archive ->
        archive.entries().asSequence()
            .filter { !it.isDirectory && it.name.startsWith("assets/") }
            .associate { it.name to archive.getInputStream(it).use { stream -> stream.readAllBytes() } }
    }

    companion object {

        /**
         * The API of [eventClassName] as found through [loader], or null when it is not there, or lacks one of the
         * two methods (ItemsAdder 4.x). The class is looked up with the loader of the ItemsAdder plugin, which the
         * extension's own loader does not see; a null [loader] (plugin not enabled) is null.
         */
        fun probe(loader: ClassLoader?, eventClassName: String = ItemsAdderCarrier.PACK_COMPRESSED_EVENT): ItemsAdderEntryApi? {
            loader ?: return null
            return try {
                val event = Class.forName(eventClassName, false, loader)
                ItemsAdderEntryApi(
                    event.getMethod("getEntry", String::class.java),
                    event.getMethod("setEntry", String::class.java, ByteArray::class.java),
                )
            } catch (_: ClassNotFoundException) {
                null
            } catch (_: NoSuchMethodException) {
                null
            } catch (_: LinkageError) {
                null
            }
        }
    }
}
