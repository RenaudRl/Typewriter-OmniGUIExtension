package btcrenaud.gui

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The extension is compiled against paper-api 1.21.x and runs on Paper 26.x: a method whose signature changed there
 * (`BookMeta.pages(List)` returned Adventure's `Book` on 1.21 and `BookMeta` on 26) compiles, then throws
 * `NoSuchMethodError` the first time a player reaches it. This test links every Paper, Bukkit and Adventure member the
 * compiled classes reference against the class files of the Paper 26 API (`paper26Api` in build.gradle.kts), as the
 * JVM would: by owner, name and exact descriptor, through the owner's supertypes.
 */
class PaperLinkageTest {

    private val serverPackages = listOf("org/bukkit/", "io/papermc/", "com/destroystokyo/", "net/kyori/", "net/md_5/")

    private val api: Map<String, ClassFile> = System.getProperty("omnigui.paper26Api")
        .orEmpty()
        .split(File.pathSeparator)
        .filter { it.endsWith(".jar") }
        .flatMap { path -> ZipFile(path).use { zip -> zip.entries().asSequence().filter(::isClassEntry).map { ClassFile.parse(zip.getInputStream(it).readBytes()) }.toList() } }
        .associateBy { it.name }

    private val jdk = HashMap<String, ClassFile?>()

    private fun isClassEntry(entry: java.util.zip.ZipEntry) =
        entry.name.endsWith(".class") && !entry.name.startsWith("META-INF/") && !entry.name.endsWith("module-info.class")

    private fun classFile(name: String): ClassFile? = api[name] ?: jdk.getOrPut(name) {
        ClassLoader.getPlatformClassLoader().getResourceAsStream("$name.class")?.use { ClassFile.parse(it.readBytes()) }
    }

    private fun hasMember(owner: String, member: String, constructor: Boolean): Boolean {
        val file = classFile(owner) ?: return false
        if (member in file.members) return true
        if (constructor) return false
        return (listOfNotNull(file.superName) + file.interfaces).any { hasMember(it, member, constructor = false) }
    }

    private fun isServerClass(name: String) = serverPackages.any(name::startsWith)

    /** `[[Lorg/bukkit/Material;` to `org/bukkit/Material`; null for an array of primitives. */
    private fun elementClass(name: String): String? {
        if (!name.startsWith("[")) return name
        val element = name.trimStart('[')
        return if (element.startsWith("L")) element.substring(1, element.length - 1) else null
    }

    private fun mainClasses(): List<ClassFile> {
        val root = File(GuiFactory::class.java.protectionDomain.codeSource.location.toURI())
        return root.walkTopDown().filter { it.isFile && it.extension == "class" }.map { ClassFile.parse(it.readBytes()) }.toList()
    }

    @Test
    fun `every Paper and Adventure member the extension uses exists in the Paper 26 API`() {
        check(api.containsKey("org/bukkit/inventory/meta/BookMeta")) { "the Paper 26 API is not on the test (omnigui.paper26Api)" }

        val unresolved = mainClasses().flatMap { file ->
            val classes = file.classRefs.mapNotNull(::elementClass).filter(::isServerClass)
                .filter { classFile(it) == null }
                .map { "${file.name}: class $it" }
            val members = file.memberRefs.filter { isServerClass(it.owner) && !it.owner.startsWith("[") }
                .filterNot { hasMember(it.owner, it.name + it.descriptor, constructor = it.name == "<init>") }
                .map { "${file.name}: ${it.owner}.${it.name}${it.descriptor}" }
            classes + members
        }.distinct().sorted()

        assertTrue(unresolved.isEmpty(), "missing on Paper 26 (NoSuchMethodError / NoSuchFieldError / NoClassDefFoundError at run time):\n" + unresolved.joinToString("\n"))
    }
}

/** A member reference of the constant pool: what `invoke*`, `get*` and `put*` link against. */
internal data class MemberRef(val owner: String, val name: String, val descriptor: String)

/** A class file reduced to what linking needs: its supertypes, its members (`name + descriptor`) and its references. */
internal class ClassFile(
    val name: String,
    val superName: String?,
    val interfaces: List<String>,
    val members: Set<String>,
    val classRefs: List<String>,
    val memberRefs: List<MemberRef>,
) {
    companion object {
        private const val MAGIC = 0xCAFEBABE.toInt()

        /** JVMS 4.1; throws on a constant tag this parser does not know, rather than misreading the pool. */
        fun parse(bytes: ByteArray): ClassFile {
            val input = DataInputStream(ByteArrayInputStream(bytes))
            check(input.readInt() == MAGIC) { "not a class file" }
            input.readUnsignedShort()
            input.readUnsignedShort()

            val count = input.readUnsignedShort()
            val tags = IntArray(count)
            val first = IntArray(count)
            val second = IntArray(count)
            val utf = arrayOfNulls<String>(count)
            var index = 1
            while (index < count) {
                val tag = input.readUnsignedByte()
                tags[index] = tag
                when (tag) {
                    1 -> utf[index] = input.readUTF()
                    3, 4 -> input.readInt()
                    5, 6 -> { input.readLong(); index++ }
                    7, 8, 16, 19, 20 -> first[index] = input.readUnsignedShort()
                    9, 10, 11, 12, 17, 18 -> { first[index] = input.readUnsignedShort(); second[index] = input.readUnsignedShort() }
                    15 -> { input.readUnsignedByte(); first[index] = input.readUnsignedShort() }
                    else -> error("unknown constant tag $tag")
                }
                index++
            }
            fun className(classIndex: Int) = utf[first[classIndex]]!!

            input.readUnsignedShort()
            val name = className(input.readUnsignedShort())
            val superIndex = input.readUnsignedShort()
            val interfaces = List(input.readUnsignedShort()) { className(input.readUnsignedShort()) }
            val members = HashSet<String>()
            repeat(2) { // fields, then methods: a field descriptor never starts with '(', so the two cannot clash
                repeat(input.readUnsignedShort()) {
                    input.readUnsignedShort()
                    members += utf[input.readUnsignedShort()] + utf[input.readUnsignedShort()]
                    repeat(input.readUnsignedShort()) {
                        input.readUnsignedShort()
                        input.skipNBytes(input.readInt().toLong())
                    }
                }
            }

            val classRefs = (1 until count).filter { tags[it] == 7 }.map(::className)
            val memberRefs = (1 until count).filter { tags[it] in 9..11 }.map {
                val nameAndType = second[it]
                MemberRef(className(first[it]), utf[first[nameAndType]]!!, utf[second[nameAndType]]!!)
            }
            return ClassFile(name, if (superIndex == 0) null else className(superIndex), interfaces, members, classRefs, memberRefs)
        }
    }
}
