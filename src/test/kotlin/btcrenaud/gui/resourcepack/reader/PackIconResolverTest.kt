package btcrenaud.gui.resourcepack.reader

import btcrenaud.gui.editor.assets.PngHeader
import org.junit.Assume
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The icon of an item found in the files of a pack, over folders and zips written the way the plugins write them. */
class PackIconResolverTest {

    private val folder: Path = createTempDirectory("omnigui-icons")
    private val icon = PackTestFixtures.png(0x112233)

    @AfterTest
    fun cleanUp() {
        folder.toFile().deleteRecursively()
    }

    private fun id(raw: String) = assertNotNull(PackItemId.parse(raw), raw)

    private fun icon(files: Map<String, ByteArray>, id: String, hint: PackItemHint = PackItemHint()): ByteArray? =
        PackIconResolver.icon(PackFiles { name, max -> files[name]?.takeIf { it.size <= max } }, id(id), hint)

    private fun json(text: String) = text.toByteArray()

    // --- Chain: item definition, model, texture ---------------------------------------------------------------------

    @Test
    fun `an item definition points to a model whose layer0 is the icon`() {
        assertContentEquals(icon, icon(PackTestFixtures.capPack(icon), "default:cap"))
    }

    @Test
    fun `the same chain is read from a folder and from a zip`() {
        val pack = PackTestFixtures.capPack(icon)
        val directory = DirectoryPackFiles(PackTestFixtures.writeFolder(folder.resolve("dir"), pack))
        val zip = ZipPackFiles(PackTestFixtures.writeZip(folder.resolve("pack.zip"), pack), confinedTo = folder)

        zip.use {
            assertContentEquals(icon, PackIconResolver.icon(directory, id("default:cap"), PackItemHint()))
            assertContentEquals(icon, PackIconResolver.icon(it, id("default:cap"), PackItemHint()))
        }
    }

    @Test
    fun `layer0 wins over the other textures, and a block model gives its first texture`() {
        val other = PackTestFixtures.png(0x445566)
        val files = mapOf(
            "assets/ns/items/two.json" to json("""{"model":{"type":"model","model":"ns:item/two"}}"""),
            "assets/ns/models/item/two.json" to json("""{"textures":{"particle":"ns:item/other","layer0":"ns:item/two"}}"""),
            "assets/ns/textures/item/two.png" to icon,
            "assets/ns/textures/item/other.png" to other,
            "assets/ns/items/torch.json" to json("""{"model":{"type":"model","model":"ns:block/torch"}}"""),
            "assets/ns/models/block/torch.json" to json("""{"parent":"block/template_torch","textures":{"torch":"ns:block/torch"}}"""),
            "assets/ns/textures/block/torch.png" to other,
        )

        assertContentEquals(icon, icon(files, "ns:two"))
        assertContentEquals(other, icon(files, "ns:torch"))
    }

    @Test
    fun `a model without textures is followed through its parent, a few levels deep, and a cycle ends`() {
        val files = mapOf(
            "assets/ns/models/item/a.json" to json("""{"parent":"ns:item/b"}"""),
            "assets/ns/models/item/b.json" to json("""{"parent":"ns:item/c","textures":{"#top":"#x"}}"""),
            "assets/ns/models/item/c.json" to json("""{"textures":{"layer0":"ns:item/c"}}"""),
            "assets/ns/textures/item/c.png" to icon,
            "assets/ns/models/item/loop.json" to json("""{"parent":"ns:item/loop"}"""),
        )

        assertContentEquals(icon, icon(files, "ns:a"))
        assertNull(icon(files, "ns:loop"))
    }

    @Test
    fun `a texture that is a reference to another entry of the model is not a file`() {
        val files = mapOf(
            "assets/ns/models/item/r.json" to json("""{"textures":{"layer0":"#other"}}"""),
            "assets/ns/textures/other.png" to icon,
        )
        assertNull(icon(files, "ns:r"))
    }

    @Test
    fun `without a definition the legacy item model, then the bare texture, are tried`() {
        assertContentEquals(icon, icon(mapOf("assets/ns/models/item/x.json" to json("""{"textures":{"layer0":"ns:item/x"}}"""), "assets/ns/textures/item/x.png" to icon), "ns:x"))
        assertContentEquals(icon, icon(mapOf("assets/ns/textures/item/y.png" to icon), "ns:y"))
        assertContentEquals(icon, icon(mapOf("assets/ns/textures/z.png" to icon), "ns:z"))
    }

    @Test
    fun `the model and the textures a plugin names are used`() {
        val files = mapOf(
            "assets/ns/models/custom/m.json" to json("""{"textures":{"layer0":"ns:custom/m"}}"""),
            "assets/ns/textures/custom/m.png" to icon,
            "assets/ns/textures/loose/t.png" to icon,
        )

        assertContentEquals(icon, icon(files, "ns:anything", PackItemHint(model = "ns:custom/m")))
        assertContentEquals(icon, icon(files, "ns:anything", PackItemHint(textures = listOf("ns:missing.png", "ns:loose/t.png"))))
        assertNull(icon(files, "ns:anything"))
    }

    // --- What is refused ---------------------------------------------------------------------------------------------

    @Test
    fun `an item no file knows is absent`() {
        assertNull(icon(PackTestFixtures.capPack(icon), "default:unknown"))
    }

    @Test
    fun `a texture that is not a PNG, or is over 64 KiB, is refused`() {
        val header = icon.copyOf(PngHeader.LENGTH) // signature and IHDR
        val files = mapOf(
            "assets/ns/textures/item/fake.png" to json("<html>not a png</html>"),
            "assets/ns/textures/item/signature_only.png" to icon.copyOf(8),
            // a real PNG padded after IEND: decodable, and exactly at the limit
            "assets/ns/textures/item/exact.png" to icon + ByteArray(PackIconResolver.MAX_PNG_BYTES - icon.size),
            "assets/ns/textures/item/over.png" to header + ByteArray(PackIconResolver.MAX_PNG_BYTES - header.size + 1),
        )

        assertNull(icon(files, "ns:fake"))
        assertNull(icon(files, "ns:signature_only"), "a signature without an IHDR says nothing of the size")
        assertNotNull(icon(files, "ns:exact"))
        assertNull(icon(files, "ns:over"))
    }

    @Test
    fun `a small PNG that announces more than 1024 pixels a side is refused before any decoder sees it`() {
        val files = mapOf(
            "assets/ns/textures/item/bomb.png" to PackTestFixtures.pngAnnouncing(30_000, 30_000),
            "assets/ns/textures/item/tall.png" to PackTestFixtures.pngAnnouncing(1, PngHeader.MAX_SIDE + 1),
            "assets/ns/textures/item/empty.png" to PackTestFixtures.pngAnnouncing(0, 0),
            "assets/ns/textures/item/edge.png" to PackTestFixtures.pngOfSide(PngHeader.MAX_SIDE),
        )

        assertTrue(files.getValue("assets/ns/textures/item/bomb.png").size < PackIconResolver.MAX_PNG_BYTES)
        assertNull(icon(files, "ns:bomb"))
        assertNull(icon(files, "ns:tall"))
        assertNull(icon(files, "ns:empty"))
        assertNotNull(icon(files, "ns:edge"))
    }

    @Test
    fun `a model that is not JSON, or too large, ends the chain without an error`() {
        val files = mapOf(
            "assets/ns/models/item/bad.json" to json("{not json"),
            "assets/ns/models/item/deep.json" to json("[".repeat(100_000)),
            "assets/ns/models/item/huge.json" to ByteArray(PackIconResolver.MAX_JSON_BYTES + 1) { ' '.code.toByte() },
            "assets/ns/textures/item/bad.png" to icon,
        )

        assertNull(icon(files, "ns:deep"))
        assertNull(icon(files, "ns:huge"))
        // the broken model is skipped, the texture next to it is still found
        assertContentEquals(icon, icon(files, "ns:bad"))
    }

    @Test
    fun `a location written in the pack that leaves the pack is never turned into a file name`() {
        val asked = mutableListOf<String>()
        val files = PackFiles { name, _ -> asked += name; null }
        val hostile = mapOf(
            "assets/ns/items/x.json" to """{"model":{"type":"model","model":"../../../etc/passwd"}}""",
        )
        val served = PackFiles { name, _ -> hostile[name]?.toByteArray().also { asked += name } }

        PackIconResolver.icon(served, id("ns:x"), PackItemHint(model = "ns:../../evil", textures = listOf("..:x", "ns:a/../b", "ns:c\\d", "C:/windows", "/abs")))
        PackIconResolver.icon(files, id("ns:y"), PackItemHint())

        assertTrue(asked.none { ".." in it || "\\" in it || "//" in it || "C:" in it }, asked.toString())
    }

    @Test
    fun `an unreadable source is an exception, not an absence`() {
        val broken = PackFiles { _, _ -> throw IOException("disk gone") }

        assertFailsWith<IOException> { PackIconResolver.icon(broken, id("ns:x"), PackItemHint()) }
    }

    // --- Sources -------------------------------------------------------------------------------------------------------

    @Test
    fun `a folder source refuses traversal, a directory, a file over the bound and a file outside its confinement`() {
        val root = PackTestFixtures.writeFolder(folder.resolve("pack"), mapOf("assets/ns/a.png" to icon, "assets/ns/big.bin" to ByteArray(100)))
        Files.write(folder.resolve("secret.txt"), "secret".toByteArray())
        val files = DirectoryPackFiles(root)

        assertContentEquals(icon, files.read("assets/ns/a.png", 1024))
        assertNull(files.read("../secret.txt", 1024))
        assertNull(files.read("assets/../../secret.txt", 1024))
        assertNull(files.read("/etc/passwd", 1024))
        assertNull(files.read("assets/ns", 1024), "a directory")
        assertNull(files.read("assets/ns/big.bin", 99))
        assertNull(files.read("assets/ns/missing.png", 1024))
    }

    @Test
    fun `a symbolic link inside a pack is refused`() {
        val root = PackTestFixtures.writeFolder(folder.resolve("pack"), mapOf("assets/ns/real.png" to icon))
        val elsewhere = PackTestFixtures.writeFolder(folder.resolve("elsewhere"), mapOf("outside.png" to icon))
        val link = root.resolve("assets/ns/link.png")
        val dirLink = root.resolve("assets/linked")
        val fileLinked = runCatching { Files.createSymbolicLink(link, elsewhere.resolve("outside.png")) }.isSuccess
        // A junction needs no privilege on Windows, a symbolic link does; either leaves the pack through a folder.
        val folderLinked = runCatching { Files.createSymbolicLink(dirLink, elsewhere) }.isSuccess || junction(dirLink, elsewhere)
        try {
            val files = DirectoryPackFiles(root)
            assertNotNull(files.read("assets/ns/real.png", 1024))
            if (fileLinked) assertNull(files.read("assets/ns/link.png", 1024), "a linked file")
            if (folderLinked) assertNull(files.read("assets/linked/outside.png", 1024), "a file behind a linked folder")
            assertTrue(fileLinked || folderLinked || !System.getProperty("os.name").startsWith("Windows"), "no link could be made on Windows: the test proves nothing")
        } finally {
            // Remove the links themselves first, so that the cleanup never walks through them.
            if (fileLinked) Files.deleteIfExists(link)
            if (folderLinked) Files.deleteIfExists(dirLink)
        }
    }

    private fun junction(link: Path, target: Path): Boolean =
        System.getProperty("os.name").startsWith("Windows") &&
            ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).redirectErrorStream(true).start()
                .also { it.inputStream.readAllBytes() }.waitFor() == 0

    @Test
    fun `a zip source reads one entry, bounded, and does not exist or is damaged without being the same thing`() {
        val zip = PackTestFixtures.writeZip(folder.resolve("p.zip"), mapOf("assets/ns/a.png" to icon, "assets/ns/big.bin" to ByteArray(10_000)))
        val files = ZipPackFiles(zip, confinedTo = folder)

        files.use {
            assertContentEquals(icon, it.read("assets/ns/a.png", 1024))
            assertNull(it.read("assets/ns/big.bin", 1024), "an entry over the bound costs the bound, not its size")
            assertNull(it.read("assets/ns/none.png", 1024))
            assertNull(it.read("../a.png", 1024))
        }
        assertNull(ZipPackFiles(folder.resolve("absent.zip"), folder).read("assets/ns/a.png", 1024), "no zip: an absent source")

        val damaged = Files.write(folder.resolve("damaged.zip"), ByteArray(100) { it.toByte() })
        assertFailsWith<IOException> { ZipPackFiles(damaged, folder).read("assets/ns/a.png", 1024) }
    }

    @Test
    fun `a zip source opens the archive once for all its reads and gives the file back when closed`() {
        val zip = PackTestFixtures.writeZip(folder.resolve("once.zip"), mapOf("assets/ns/a.png" to icon, "assets/ns/b.png" to icon))
        val files = ZipPackFiles(zip, confinedTo = folder)

        assertContentEquals(icon, files.read("assets/ns/a.png", 1024))
        // between two reads the handle is held (Windows refuses to delete an open file); elsewhere there is nothing to observe
        if (System.getProperty("os.name").startsWith("Windows")) assertFailsWith<IOException> { Files.delete(zip) }
        assertContentEquals(icon, files.read("assets/ns/b.png", 1024))
        files.close()
        files.close() // idempotent
        assertContentEquals(icon, files.read("assets/ns/b.png", 1024), "a closed source opens again on the next read")
        files.close()
        Files.delete(zip) // fails on Windows if a handle leaked
    }

    @Test
    fun `a zip that is a symbolic link, or sits behind a linked folder, is no source`() {
        val real = PackTestFixtures.writeZip(folder.resolve("elsewhere/real.zip"), mapOf("assets/ns/a.png" to icon))
        val data = Files.createDirectories(folder.resolve("data"))
        val linkedZip = data.resolve("pack.zip")
        val linkedFolder = data.resolve("generated")
        val fileLinked = PackTestFixtures.link(linkedZip, real)
        val folderLinked = PackTestFixtures.link(linkedFolder, real.parent)
        Assume.assumeTrue("this system lets the test create no link", fileLinked || folderLinked)
        try {
            // the control: the same archive, reached without a link, is read
            ZipPackFiles(real, confinedTo = real.parent).use { assertNotNull(it.read("assets/ns/a.png", 1024)) }
            if (fileLinked) ZipPackFiles(linkedZip, confinedTo = data).use { assertNull(it.read("assets/ns/a.png", 1024), "a linked zip") }
            if (folderLinked) ZipPackFiles(linkedFolder.resolve("real.zip"), confinedTo = data).use { assertNull(it.read("assets/ns/a.png", 1024), "a zip behind a linked folder") }
        } finally {
            if (fileLinked) Files.deleteIfExists(linkedZip)
            if (folderLinked) Files.deleteIfExists(linkedFolder)
        }
    }

    @Test
    fun `the ItemsAdder 5 content packs are read as assets, confined to the contents folder`() {
        val contents = folder.resolve("contents")
        PackTestFixtures.writeFolder(
            contents,
            mapOf(
                // ItemsAdder 5 (L7 bench): contents/<pack>/resourcepack/assets/<namespace>/...
                "_iainternal/resourcepack/assets/_iainternal/textures/icons/icon_search.png" to icon,
                "mypack/resourcepack/assets/other/textures/item/b.png" to icon,
            ),
        )
        Files.write(folder.resolve("outside.png"), icon)
        val files = ItemsAdderContentFiles(contents)

        assertContentEquals(icon, files.read("assets/_iainternal/textures/icons/icon_search.png", 1024))
        assertContentEquals(icon, files.read("assets/other/textures/item/b.png", 1024), "a namespace in a pack of another name")
        assertNull(files.read("assets/_iainternal/textures/icons/missing.png", 1024))
        assertNull(files.read("assets/../outside.png", 1024))
        assertNull(files.read("assets/ns/../../outside.png", 1024))
        assertNull(files.read("assets/ns", 1024))
        assertNull(files.read("textures/item/a.png", 1024))
    }

    @Test
    fun `an undecodable PNG is passed over for the next source, and never served`() {
        val path = "assets/ns/textures/item/a.png"
        val broken = PackFiles { name, _ -> PackTestFixtures.pngUndecodable().takeIf { name == path } }
        val good = PackFiles { name, _ -> icon.takeIf { name == path } }

        assertNotNull(PngHeader.dimensions(PackTestFixtures.pngUndecodable()), "its header alone looks fine")
        assertContentEquals(icon, PackIconResolver.icon(PackFiles.first(listOf(broken, good)), id("ns:a"), PackItemHint()))
        assertNull(PackIconResolver.icon(broken, id("ns:a"), PackItemHint()), "no other source: absent, not a broken image")
    }

    @Test
    fun `the first source that holds a file answers`() {
        val first = PackFiles { name, _ -> if (name == "a") byteArrayOf(1) else null }
        val second = PackFiles { name, _ -> byteArrayOf(2).takeIf { name == "a" || name == "b" } }
        val both = PackFiles.first(listOf(first, second))

        assertContentEquals(byteArrayOf(1), both.read("a", 10))
        assertContentEquals(byteArrayOf(2), both.read("b", 10))
        assertNull(both.read("c", 10))
    }

    @Test
    fun `closing a chain of sources closes every one, even when the first fails to close`() {
        val closed = mutableListOf<String>()
        fun source(name: String, failure: IOException? = null) = object : PackFiles {
            override fun read(relative: String, maxBytes: Int): ByteArray? = null
            override fun close() { closed += name; failure?.let { throw it } }
        }

        val chain = PackFiles.first(listOf(source("a", IOException("busy")), source("b"), source("c", IOException("also"))))

        val failure = assertFailsWith<IOException> { chain.close() }
        assertEquals(listOf("a", "b", "c"), closed)
        assertEquals("busy", failure.message)
        assertEquals(listOf("also"), failure.suppressed.map { it.message })
    }
}
