package dk.betterlectio.android.feature.attachments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class AttachmentCacheTest {

    @Test
    fun keyIsStable() {
        val a = AttachmentCache.sha256Hex("https://lectio.dk/a")
        val b = AttachmentCache.sha256Hex("https://lectio.dk/a")
        val c = AttachmentCache.sha256Hex("https://lectio.dk/b")
        assertEquals(a, b)
        assertTrue(a != c)
        assertEquals(64, a.length)
    }

    @Test
    fun putFindClearAndEvict() {
        val dir = createTempDirectory(prefix = "att-cache").toFile()
        try {
            val cache = AttachmentCache(dir)
            val url = "https://www.lectio.dk/lectio/1/GetFile.aspx?documentid=1"
            assertNull(cache.find(url))
            val file = cache.put(url, "Skema.pdf", "%PDF".toByteArray())
            assertTrue(file.exists())
            assertNotNull(cache.find(url))
            assertEquals("%PDF", cache.find(url)!!.readText())

            cache.evictIfNeeded(maxBytes = 0, maxFiles = 0)
            assertNull(cache.find(url))

            cache.put(url, "Skema.pdf", "%PDF".toByteArray())
            cache.clear()
            assertNull(cache.find(url))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun putReplacesSameUrlDifferentName() {
        val dir = createTempDirectory(prefix = "att-cache2").toFile()
        try {
            val cache = AttachmentCache(dir)
            val url = "https://www.lectio.dk/file"
            cache.put(url, "a.pdf", byteArrayOf(1))
            cache.put(url, "b.pdf", byteArrayOf(2))
            val found = cache.find(url)!!
            assertEquals("b.pdf", found.name)
            assertEquals(1, File(dir, cache.keyFor(url)).listFiles()?.count { it.isFile })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun putRecreatesDirectoryClearedByTheOs() {
        val parent = createTempDirectory(prefix = "att-cache-parent").toFile()
        try {
            val dir = java.io.File(parent, "attachments")
            val cache = AttachmentCache(dir)
            // Regression: FileNotFoundException when the OS cleared cacheDir.
            dir.deleteRecursively()
            val url = "https://www.lectio.dk/lectio/1/GetFile.aspx?documentid=2"
            val file = cache.put(url, "Noter.pdf", "%PDF".toByteArray())
            assertTrue(file.exists())
            assertEquals("%PDF", cache.find(url)!!.readText())
        } finally {
            parent.deleteRecursively()
        }
    }

    @Test
    fun filesAreStoredUnderTheirRealNameInAFolderPerUrl() {
        val dir = createTempDirectory(prefix = "att-layout").toFile()
        try {
            val cache = AttachmentCache(dir)
            val url = "https://www.lectio.dk/lectio/1/dokumenthent.aspx?documentid=7"
            val file = cache.put(url, "Formelsamling.pdf", "%PDF".toByteArray())
            // What the viewer, "Gem" and "Del" show: the real name, not a hash.
            assertEquals("Formelsamling.pdf", file.name)
            assertEquals(cache.keyFor(url), file.parentFile!!.name)
            assertEquals(dir.canonicalFile, file.parentFile!!.parentFile!!.canonicalFile)
            assertEquals(file, cache.find(url))
            assertEquals("Formelsamling.pdf", AttachmentCache.storedName(file))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unsafeNamesAreSanitizedInsideTheFolder() {
        val dir = createTempDirectory(prefix = "att-unsafe").toFile()
        try {
            val cache = AttachmentCache(dir)
            val url = "https://www.lectio.dk/x"
            val file = cache.put(url, "../../ud/af:mappen?.pdf", byteArrayOf(1))
            assertEquals(File(dir, cache.keyFor(url)).canonicalFile, file.parentFile!!.canonicalFile)
            assertFalse(file.name.contains('/'))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun legacyFlatFilesAreReadAndMovedOnAccess() {
        val dir = createTempDirectory(prefix = "att-legacy").toFile()
        try {
            val cache = AttachmentCache(dir)
            val url = "https://www.lectio.dk/lectio/1/GetFile.aspx?documentid=3"
            val key = cache.keyFor(url)
            val legacy = File(dir, key + AttachmentCache.LEGACY_SEP + "Noter.pdf").apply { writeText("%PDF-old") }
            assertEquals("Noter.pdf", AttachmentCache.storedName(legacy))

            val found = cache.find(url)!!
            assertEquals("Noter.pdf", found.name)
            assertEquals(key, found.parentFile!!.name)
            assertEquals("%PDF-old", found.readText())
            assertFalse("the flat file is moved, not copied", legacy.exists())
            // Next access finds it in the new layout directly.
            assertEquals(found, cache.find(url))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun anEmptyLegacyFileIsNotAHit() {
        val dir = createTempDirectory(prefix = "att-legacy-empty").toFile()
        try {
            val cache = AttachmentCache(dir)
            val url = "https://www.lectio.dk/empty"
            File(dir, cache.keyFor(url) + AttachmentCache.LEGACY_SEP + "tom.pdf").createNewFile()
            assertNull(cache.find(url))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun putRemovesTheLegacyFileOfTheSameUrl() {
        val dir = createTempDirectory(prefix = "att-legacy-put").toFile()
        try {
            val cache = AttachmentCache(dir)
            val url = "https://www.lectio.dk/same"
            val legacy = File(dir, cache.keyFor(url) + AttachmentCache.LEGACY_SEP + "gammel.pdf").apply { writeText("old") }
            val file = cache.put(url, "ny.pdf", "new".toByteArray())
            assertFalse(legacy.exists())
            assertEquals(file, cache.find(url))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun evictionCountsOneEntryPerDownloadAndRemovesWholeFolders() {
        val dir = createTempDirectory(prefix = "att-evict").toFile()
        try {
            val cache = AttachmentCache(dir)
            val old = cache.put("https://www.lectio.dk/1", "a.pdf", ByteArray(10))
            old.setLastModified(1_000L)
            val legacyUrl = "https://www.lectio.dk/2"
            File(dir, cache.keyFor(legacyUrl) + AttachmentCache.LEGACY_SEP + "b.pdf").apply {
                writeBytes(ByteArray(10))
                setLastModified(2_000L)
            }
            cache.put("https://www.lectio.dk/3", "c.pdf", ByteArray(10))

            cache.evictIfNeeded(maxBytes = Long.MAX_VALUE, maxFiles = 2)
            assertFalse(old.parentFile!!.exists())
            assertNull(cache.find("https://www.lectio.dk/1"))
            assertNotNull(cache.find(legacyUrl))
            assertNotNull(cache.find("https://www.lectio.dk/3"))

            cache.clear()
            assertEquals(0, dir.listFiles()?.size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
