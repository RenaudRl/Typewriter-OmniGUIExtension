package btcrenaud.gui.editor.pack

/**
 * Decides, for one pack plugin, whether the GUI content in its pack is current and what to do when it is not.
 *
 * The plugin only merges the content while it builds its pack, so a changed content needs a rebuild. That is
 * asked once per fingerprint: a plugin that builds again without our content (its merge dropped it) would
 * otherwise be asked for ever. The ask is [request] (automatic) or a line in the log for the admin.
 *
 * Not thread-safe by itself: every method is synchronized, the callbacks run under the lock and must not block.
 *
 * @param automatic false: never run the rebuild, tell the admin which command to run.
 * @param command the rebuild command, for the log.
 * @param request asks the plugin to rebuild; it must return quickly (it is scheduled, not run).
 * @param log receives the lines an admin reads.
 */
class PackRebuildCycle(
    private val automatic: Boolean,
    private val command: String,
    private val request: () -> Unit,
    private val log: (String) -> Unit,
) {
    enum class Outcome {
        /** The pack of the plugin already holds this content. */
        UP_TO_DATE,

        /** A rebuild was asked. */
        REBUILD_REQUESTED,

        /** The admin must run the command (automatic rebuild is off, or it did not bring the content). */
        ADMIN_ACTION_NEEDED,

        /** This content was already asked or announced: nothing more is done. */
        ALREADY_HANDLED,
    }

    /** The fingerprint a rebuild was asked for or announced, to never ask twice. */
    private var handled: String? = null

    /** The content [fingerprint] was handed to the plugin; [built] is what its last pack holds (null: unknown). */
    @Synchronized
    fun published(fingerprint: String, built: String?): Outcome {
        if (built == fingerprint) {
            handled = null
            return Outcome.UP_TO_DATE
        }
        if (handled == fingerprint) return Outcome.ALREADY_HANDLED
        handled = fingerprint
        if (!automatic) {
            log("[GUI] The GUI resource pack changed: run '$command' to put it in the pack of your pack plugin.")
            return Outcome.ADMIN_ACTION_NEEDED
        }
        request()
        return Outcome.REBUILD_REQUESTED
    }

    /**
     * The plugin finished a pack: [built] is what it holds, [published] the content last handed over (null: none yet).
     * A pack without the current content is reported, never rebuilt again.
     */
    @Synchronized
    fun built(published: String?, built: String?): Outcome {
        if (published == null) return Outcome.ALREADY_HANDLED
        if (built == published) {
            handled = null
            return Outcome.UP_TO_DATE
        }
        // A pack built before our content was handed over is not a failure: the rebuild asked for it comes next.
        if (handled != published) return Outcome.ALREADY_HANDLED
        log("[GUI] Your pack plugin built its pack without the current GUI content: check that it merges external content, then run '$command'.")
        return Outcome.ADMIN_ACTION_NEEDED
    }
}
