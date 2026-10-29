package btcrenaud.gui.editor.web

import kotlin.test.Test
import kotlin.test.assertEquals

class EditorAccessRulesTest {

    @Test
    fun `offline - a banned player is REVOKED, one who is not banned is OWNER_OFFLINE`() {
        assertEquals(EditorAccess.Verdict.REVOKED, EditorAccessRules.offline(banned = true))
        assertEquals(EditorAccess.Verdict.OWNER_OFFLINE, EditorAccessRules.offline(banned = false))
    }

    @Test
    fun `online - the permission decides between GRANTED and REVOKED`() {
        assertEquals(EditorAccess.Verdict.GRANTED, EditorAccessRules.online(hasPermission = true))
        assertEquals(EditorAccess.Verdict.REVOKED, EditorAccessRules.online(hasPermission = false))
    }

    @Test
    fun `retired - a player who left between the two schedulers is OWNER_OFFLINE`() {
        assertEquals(EditorAccess.Verdict.OWNER_OFFLINE, EditorAccessRules.retired())
    }
}
