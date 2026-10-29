package btcrenaud.gui.editor.web

/**
 * Every name of the editor host that becomes irreversible at the first release (L5 plan, § 5): the
 * `gui_editor.yml` keys, the command, the permission, the cookie, the request header and the capabilities.
 * They are still provisional (Renaud decides them before the release, R2), so they live here and nowhere else:
 * renaming one is a one-line change.
 */
internal object EditorNames {
    /** File in the Typewriter data folder (`plugins/Typewriter/`), never resolved against the working directory. */
    const val SETTINGS_FILE = "gui_editor.yml"

    const val KEY_ENABLED = "editor.enabled"
    const val KEY_BIND = "editor.bind"
    const val KEY_PORT = "editor.port"
    const val KEY_AUTH_TOKEN = "editor.auth-token"
    const val KEY_PUBLIC_URL = "editor.public-url"
    const val KEY_ALLOWED_HOSTS = "editor.allowed-hosts"

    /** `/tw omnigui editor`. */
    const val COMMAND = "omnigui"
    const val SUBCOMMAND_EDITOR = "editor"
    const val PERMISSION_EDITOR = "typewriter.omnigui.editor"

    /** `/tw omnigui demo`: writes the demo pages into the staging. */
    const val SUBCOMMAND_DEMO = "demo"
    const val PERMISSION_DEMO = "typewriter.omnigui.demo"

    /** Cookie name over plain http (local use); behind an https `public-url` it gets [HOST_COOKIE_PREFIX]. */
    const val SESSION_COOKIE = "omnigui_session"

    /** `__Host-`: the browser only accepts the cookie Secure, on Path=/, without Domain, so no subdomain can plant one. */
    const val HOST_COOKIE_PREFIX = "__Host-"

    /** Required on every request that changes state: a cross-site form cannot set it, and no CORS preflight grants it. */
    const val REQUEST_HEADER = "X-OmniGUI-Request"

    /** Fragment key of the one-time link (`<public-url>/#code=…`): a fragment never leaves the browser. */
    const val LINK_CODE_KEY = "code"

    /** Snippet paths of the command replies (editable texts, rule 13). */
    const val SNIPPET_PREFIX = "content.omnigui.editor"

    /** Snippet paths of the demo command replies. */
    const val DEMO_SNIPPET_PREFIX = "content.omnigui.demo"

    const val CAPABILITY_AUTH_SESSION = "auth.session"

    /** `POST /api/assets/custom/{id}`: the raw PNG of a custom image. */
    const val CAPABILITY_ASSETS_UPLOAD = "assets.upload"

    /** The `testMenuInGame` and `fetchOnlinePlayers` requests: open a staged menu on a connected player. */
    const val CAPABILITY_TEST_IN_GAME = "menus.test-in-game"

    /** The state conditions are decided in three values (`StateEvaluator`, `stateCases.json`): the front previews them the same way. */
    const val CAPABILITY_STATES_THREE_VALUED = "states.three-valued"

    /** `GET /materials/{id}.png`: the material icons of Typewriter's panel, present only when its jar really has them. */
    const val CAPABILITY_ICONS_TYPEWRITER = "icons.typewriter"

    /** `GET /item-textures?id=`: the flat icon of a custom item of CraftEngine, Nexo or ItemsAdder, present only when one of their readers was found. */
    const val CAPABILITY_ICONS_PACK_ITEMS = "icons.pack-items"
}
