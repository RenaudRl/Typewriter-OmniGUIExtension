package btcrenaud.gui

import btcrenaud.gui.api.MenuViewSupport
import btcrenaud.gui.editor.api.ButtonTypeContribution
import btcrenaud.gui.editor.api.ButtonTypeInfo
import btcrenaud.gui.editor.api.ButtonTypeRegistry
import btcrenaud.gui.editor.api.GuiButtonTypeProvider
import btcrenaud.gui.editor.api.MenuEditContext
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ButtonTypeContributionsTest {

    private val context = object : MenuEditContext {
        override val entryId = "menu"
        override val entryType = "open_gui"
        override fun stringField(name: String): String? = null
    }

    private val registered = mutableListOf<String>()
    private val severe = mutableListOf<LogRecord>()
    private val handler = object : Handler() {
        override fun publish(record: LogRecord) {
            if (record.level == Level.SEVERE) severe += record
        }

        override fun flush() = Unit
        override fun close() = Unit
    }
    private val loggers = listOf(Logger.getLogger(ButtonTypeRegistry::class.java.name), Logger.getLogger("gui-test"))

    @BeforeTest
    fun setUp() {
        EngineLoggerStub.install()
        loggers.forEach { it.addHandler(handler) }
    }

    @AfterTest
    fun tearDown() {
        loggers.forEach { it.removeHandler(handler) }
        registered.forEach(ButtonTypeRegistry::unregister)
        ButtonTypeRegistry.unregister(Initializer.VIEW_TABS_EXTENSION_ID)
    }

    private fun contribution(id: String, applies: (MenuEditContext) -> Boolean = { true }) = ButtonTypeContribution(
        extensionId = id,
        displayName = id,
        prefix = "$id:",
        types = listOf(ButtonTypeInfo("TYPE_OF_$id", "A type")),
        appliesTo = applies,
    ).also { registered += id }

    @Test
    fun `the view tab contribution is registered, free-form, and a view tab id is a known type`() {
        Initializer.registerViewTabButtonType()

        val views = assertNotNull(ButtonTypeRegistry.all().singleOrNull { it.extensionId == "GUI-Views" })
        assertEquals(MenuViewSupport.VIEW_TAB_PREFIX, views.prefix)
        assertTrue(views.freeForm)
        assertEquals(
            true,
            ButtonTypeRegistry.isKnownButtonType(MenuViewSupport.VIEW_TAB_PREFIX + "x", MenuViewSupport.VIEW_TAB_PREFIX, context),
        )
        assertTrue(views in ButtonTypeRegistry.contributionsFor(context))
    }

    @Test
    fun `registering the view tabs again keeps one contribution`() {
        repeat(2) { Initializer.registerViewTabButtonType() }

        assertEquals(1, ButtonTypeRegistry.all().count { it.extensionId == "GUI-Views" })
    }

    @Test
    fun `an appliesTo that throws is logged once at SEVERE with its extension id and the others still apply`() {
        val broken = contribution("BrokenApplies") { throw IllegalStateException("boom") }
        val healthy = contribution("HealthyApplies")
        ButtonTypeRegistry.register(broken)
        ButtonTypeRegistry.register(healthy)

        repeat(3) { assertTrue(healthy in ButtonTypeRegistry.contributionsFor(context)) }

        assertTrue(broken !in ButtonTypeRegistry.contributionsFor(context))
        val reports = severe.filter { "BrokenApplies" in it.message }
        assertEquals(1, reports.size, severe.toString())
        assertEquals("boom", reports.single().thrown?.message)
    }

    @Test
    fun `a failing appliesTo is reported again once its extension registers again`() {
        val broken = contribution("BrokenTwice") { throw IllegalStateException("boom") }
        ButtonTypeRegistry.register(broken)
        ButtonTypeRegistry.contributionsFor(context)
        ButtonTypeRegistry.register(broken)
        ButtonTypeRegistry.contributionsFor(context)

        assertEquals(2, severe.count { "BrokenTwice" in it.message })
    }

    @Test
    fun `a provider that throws is logged at SEVERE and the other providers still register`() {
        val before = object : GuiButtonTypeProvider {
            override fun contributions(): List<ButtonTypeContribution> = throw IllegalStateException("provider down")
        }
        val after = object : GuiButtonTypeProvider {
            override fun contributions() = listOf(contribution("AfterTheFailure"))
        }

        Initializer.registerContributionsOf(listOf(before, after))

        assertTrue(ButtonTypeRegistry.all().any { it.extensionId == "AfterTheFailure" })
        val report = severe.single { it.thrown?.message == "provider down" }
        assertTrue(before.javaClass.name in report.message, report.message)
    }
}
