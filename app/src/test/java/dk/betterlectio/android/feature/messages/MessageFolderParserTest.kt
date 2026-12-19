package dk.betterlectio.android.feature.messages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageFolderParserTest {

    private fun corpus(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("test-corpus/fixtures/beskeder-list/$name")
            ?.bufferedReader(Charsets.UTF_8)?.readText()
            ?: error("missing test-corpus/fixtures/beskeder-list/$name")

    private fun MessageFolderTree.inGroup(group: MessageFolderGroup) = folders.filter { it.group == group }

    // region corpus

    @Test
    fun corpus_nyeste_readsFixedHoldAndGroupFolders() {
        val tree = MessageFolderParser.parse(corpus("24.092-real.html"))

        assertTrue(tree.fromLectio)
        assertEquals("-70", tree.selectedFolderId)
        // Fixed folders: the app's names and order, never Lectio's "Alle ulæste" wording.
        assertEquals(MessageFolder.defaults.map { it.id }, tree.folders.filter { it.isFixed }.map { it.id })
        assertEquals(MessageFolder.defaults.map { it.displayName }, tree.folders.filter { it.isFixed }.map { it.displayName })

        val hold = tree.inGroup(MessageFolderGroup.HOLD)
        assertEquals(13, hold.size)
        assertEquals(MessageFolder("45747027339", "2v Ma", MessageFolderGroup.HOLD), hold.single { it.displayName == "2v Ma" })
        assertEquals("2g SP 2", hold.first().displayName)

        val builtIn = tree.inGroup(MessageFolderGroup.BUILT_IN_GROUPS)
        assertEquals(listOf("Alle 2. STX-elever", "Alle 2v-elever"), builtIn.map { it.displayName })
        assertEquals(listOf("32797346601", "24644147271"), builtIn.map { it.id })

        val own = tree.inGroup(MessageFolderGroup.OWN_GROUPS)
        assertEquals(10, own.size)
        assertTrue(own.any { it.displayName == "26-27 RU 2.g" && it.id == "98091852257" })

        // The three header nodes are not openable folders.
        val ids = tree.folders.map { it.id }
        assertFalse(ids.contains(MessageFolderParser.HOLD_NODE_ID))
        assertFalse(ids.contains(MessageFolderParser.BUILT_IN_GROUPS_NODE_ID))
        assertFalse(ids.contains(MessageFolderParser.OWN_GROUPS_NODE_ID))
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(tree.folders.none { it.group == MessageFolderGroup.OTHER })
    }

    @Test
    fun corpus_ulaeste_readsUnreadCountsAndSelectedFolder() {
        val tree = MessageFolderParser.parse(corpus("24.031-real-ulaeste.html"))

        assertEquals("-40", tree.selectedFolderId)
        val inbox = tree.folders.single { it.id == MessageFolder.INBOX.id }
        assertEquals("Egne beskeder", inbox.displayName)
        assertEquals(1, inbox.unreadCount)
        assertEquals(0, tree.folders.single { it.id == MessageFolder.NEWEST.id }.unreadCount)

        val stx = tree.folders.single { it.id == "79869378498" }
        assertEquals("Alle 2. STX-elever", stx.displayName)
        assertEquals(MessageFolderGroup.BUILT_IN_GROUPS, stx.group)
        assertEquals(1, stx.unreadCount)
        assertEquals(2, tree.folders.single { it.id == "38897473481" }.unreadCount)
        assertEquals(13, tree.inGroup(MessageFolderGroup.HOLD).size)
        assertEquals(8, tree.inGroup(MessageFolderGroup.OWN_GROUPS).size)
    }

    @Test
    fun corpus_sections_fixedFirstThenHeadersAlphabetical() {
        val sections = MessageFolderParser.parse(corpus("24.092-real.html")).sections()

        assertEquals(
            listOf(
                MessageFolderGroup.FIXED,
                MessageFolderGroup.HOLD,
                MessageFolderGroup.BUILT_IN_GROUPS,
                MessageFolderGroup.OWN_GROUPS,
            ),
            sections.map { it.group },
        )
        assertEquals(MessageFolder.defaults.map { it.id }, sections[0].folders.map { it.id })
        val own = sections.single { it.group == MessageFolderGroup.OWN_GROUPS }.folders.map { it.displayName }
        // Danish order: Å after everything else.
        assertEquals("Åbent imo på fadapapufe", own.last())
        val hold = sections.single { it.group == MessageFolderGroup.HOLD }.folders.map { it.displayName }
        assertEquals(hold.sortedWith(java.text.Collator.getInstance(java.util.Locale.forLanguageTag("da-DK"))), hold)
    }

    @Test
    fun corpus_threadListStillParsesNextToTheTree() {
        val html = corpus("24.092-real.html")
        val threads = MessageParser.parseThreadList(html, MessageFolder.NEWEST.id)
        assertTrue(threads.isNotEmpty())
        assertTrue(threads.all { it.folderId == "-70" })
        assertEquals(MessageFolderParser.parse(html).folders, MessageParser.parseMessageFolders(html))
    }

    // endregion

    // region other layouts

    @Test
    fun selectFallback_headerOptionsStartGroups() {
        val html = """
            <html><body><form>
            <select name="s${'$'}m${'$'}Content${'$'}Content${'$'}ListGridSelectionTree${'$'}foldersDD" id="s_m_Content_Content_ListGridSelectionTree_foldersDD">
              <option value="-70" selected>Nyeste</option>
              <option value="-40">Alle ulæste (4)</option>
              <option value="-10">Egne beskeder</option>
              <option value="-20">Hold</option>
              <option value="111">&nbsp;&nbsp;2v Ma (2)</option>
              <option value="112">&nbsp;&nbsp;2v Da</option>
              <option value="-30">Indbyggede grupper</option>
              <option value="211">&nbsp;&nbsp;Alle 2v-elever</option>
              <option value="-35">Egne grupper</option>
              <option value="311">&nbsp;&nbsp;Kor</option>
              <option value="-90">Arkiv</option>
            </select>
            </form></body></html>
        """.trimIndent()

        val tree = MessageFolderParser.parse(html)

        assertTrue(tree.fromLectio)
        assertEquals(
            listOf(MessageFolder("111", "2v Ma", MessageFolderGroup.HOLD, 2), MessageFolder("112", "2v Da", MessageFolderGroup.HOLD)),
            tree.inGroup(MessageFolderGroup.HOLD),
        )
        assertEquals(listOf("211"), tree.inGroup(MessageFolderGroup.BUILT_IN_GROUPS).map { it.id })
        assertEquals(listOf("311"), tree.inGroup(MessageFolderGroup.OWN_GROUPS).map { it.id })
        assertEquals(4, tree.folders.single { it.id == MessageFolder.UNREAD.id }.unreadCount)
        // A fixed folder the app doesn't know is kept, after the known ones, with Lectio's name.
        val fixed = tree.folders.filter { it.isFixed }
        assertEquals(MessageFolder.defaults.map { it.id } + "-90", fixed.map { it.id })
        assertEquals("Arkiv", fixed.last().displayName)
    }

    @Test
    fun selectFallback_optgroupsNameTheGroup() {
        val html = """
            <select id="ListGridSelectionTree_mobile">
              <option value="-70">Nyeste</option>
              <optgroup label="Hold"><option value="1">1x Ma</option></optgroup>
              <optgroup label="Egne grupper"><option value="2">Kor</option></optgroup>
              <optgroup label="Noget nyt"><option value="3">Ukendt</option></optgroup>
            </select>
        """.trimIndent()

        val tree = MessageFolderParser.parse(html)

        assertEquals(MessageFolderGroup.HOLD, tree.folders.single { it.id == "1" }.group)
        assertEquals(MessageFolderGroup.OWN_GROUPS, tree.folders.single { it.id == "2" }.group)
        assertEquals(MessageFolderGroup.OTHER, tree.folders.single { it.id == "3" }.group)
        assertTrue(tree.folders.none { it.id.startsWith("optgroup") })
    }

    @Test
    fun postbackAnchors_valuePathNamesTheParent() {
        val target = "s${'$'}m${'$'}Content${'$'}Content${'$'}ListGridSelectionTree"
        val html = """
            <div id="tree">
              <a href="javascript:__doPostBack('$target','s-70')">Nyeste</a>
              <a href="javascript:__doPostBack('$target','t-20')"><img alt="Udvid"></a>
              <a href="javascript:__doPostBack('$target','s-20')">Hold</a>
              <a href="javascript:__doPostBack('$target','s-20\\5551')">3g Bi</a>
              <a onclick="__doPostBack('$target','s-35\\5552'); return false;" href="#">Fodbold (3)</a>
              <a href="javascript:__doPostBack('$target','-60')">Alle slettede</a>
            </div>
        """.trimIndent()

        val tree = MessageFolderParser.parse(html)

        assertEquals(MessageFolder("5551", "3g Bi", MessageFolderGroup.HOLD), tree.folders.single { it.id == "5551" })
        assertEquals(MessageFolder("5552", "Fodbold", MessageFolderGroup.OWN_GROUPS, 3), tree.folders.single { it.id == "5552" })
        assertFalse(tree.folders.any { it.id == "-20" })
        assertEquals(MessageFolder.defaults.map { it.id }, tree.folders.filter { it.isFixed }.map { it.id })
    }

    // endregion

    // region broken input

    @Test
    fun garbage_fallsBackToDefaults() {
        for (html in listOf("", "   ", "<html><body><p>Fejl</p></body></html>", "<<<>>>&&&\u0000", "{\"json\":true}")) {
            val tree = MessageFolderParser.parse(html)
            assertFalse(html, tree.fromLectio)
            assertEquals(html, MessageFolder.defaults, tree.folders)
        }
    }

    @Test
    fun treeWithOnlyHeaders_fallsBackToDefaults() {
        val html = """
            <div id="s_m_Content_Content_ListGridSelectionTree">
              <div lec-role="treeviewnodecontainer" lec-node-id="-20"><div class="TreeNode-container"><a class="TreeNode"><div class="TreeNode-title">Hold</div></a></div></div>
              <div lec-role="treeviewnodecontainer" lec-node-id="-35"><div class="TreeNode-container"><a class="TreeNode"><div class="TreeNode-title">Egne grupper</div></a></div></div>
            </div>
        """.trimIndent()
        val tree = MessageFolderParser.parse(html)
        assertFalse(tree.fromLectio)
        assertEquals(MessageFolder.defaults, tree.folders)
    }

    @Test
    fun nodesWithoutIdOrName_areSkipped() {
        val html = """
            <div id="s_m_Content_Content_ListGridSelectionTree">
              <div lec-role="treeviewnodecontainer" lec-node-id="-70"><div class="TreeNode-container"><a class="TreeNode selectedFolder"><div class="TreeNode-title">Nyeste</div></a></div></div>
              <div lec-role="treeviewnodecontainer" lec-node-id="-20"><div class="TreeNode-container"><a class="TreeNode"><div class="TreeNode-title">Hold</div></a></div>
                <div lec-role="ltv-sublist">
                  <div lec-role="treeviewnodecontainer" lec-node-id="abc"><div class="TreeNode-container"><a class="TreeNode"><div class="TreeNode-title">Ikke et id</div></a></div></div>
                  <div lec-role="treeviewnodecontainer" lec-node-id="77"><div class="TreeNode-container"><a class="TreeNode"><div class="TreeNode-title">   </div></a></div></div>
                  <div lec-role="treeviewnodecontainer" lec-node-id="78"><div class="TreeNode-container"><a class="TreeNode"><div class="TreeNode-title">1x  Ma&nbsp;A</div></a></div></div>
                </div>
              </div>
            </div>
        """.trimIndent()
        val tree = MessageFolderParser.parse(html)
        assertEquals(listOf(MessageFolder("78", "1x Ma A", MessageFolderGroup.HOLD)), tree.inGroup(MessageFolderGroup.HOLD))
        // No hidden field: the node marked selectedFolder tells which folder is open.
        assertEquals("-70", tree.selectedFolderId)
    }

    @Test
    fun splitUnread_onlyStripsATrailingNumber() {
        assertEquals("2v Ma" to 3, MessageFolderParser.splitUnread("2v Ma (3)"))
        assertEquals("Kor (sopran)" to 0, MessageFolderParser.splitUnread("Kor (sopran)"))
        assertEquals("26-27 RU 2.g" to 0, MessageFolderParser.splitUnread("26-27 RU 2.g"))
    }

    // endregion

    // region cache + demo

    @Test
    fun codec_roundTripsAndRejectsJunk() {
        val folders = MessageFolderParser.parse(corpus("24.031-real-ulaeste.html")).folders
        assertEquals(folders, MessageFolderTreeCodec.decode(MessageFolderTreeCodec.encode(folders)))
        assertNull(MessageFolderTreeCodec.decode(null))
        assertNull(MessageFolderTreeCodec.decode(""))
        assertNull(MessageFolderTreeCodec.decode("<html>"))
        assertNull(MessageFolderTreeCodec.decode("[]"))
        // A group name from a newer app version still decodes.
        val future = MessageFolderTreeCodec.decode("""[{"id":"1","name":"X","group":"SOMETHING_NEW","unread":2,"extra":1}]""")
        assertEquals(listOf(MessageFolder("1", "X", MessageFolderGroup.OTHER, 2)), future)
    }

    @Test
    fun demo_hasHoldAndGroupFoldersWithThreads() {
        val demo = DemoMessageState()
        val folders = demo.folders()
        val sections = MessageFolderSections.of(folders).map { it.group }
        assertEquals(
            listOf(MessageFolderGroup.FIXED, MessageFolderGroup.HOLD, MessageFolderGroup.BUILT_IN_GROUPS, MessageFolderGroup.OWN_GROUPS),
            sections,
        )
        val ma = folders.single { it.displayName == "1x Ma A" }
        assertEquals(listOf("m2"), demo.listForFolder(ma).map { it.id })
        val empty = folders.single { it.displayName == "1x Fy B" }
        assertTrue(demo.listForFolder(empty).isEmpty())
        val allX = folders.single { it.displayName == "Alle 1x-elever" }
        assertEquals(1, allX.unreadCount)
        demo.markRead("m3")
        assertEquals(0, demo.folders().single { it.id == allX.id }.unreadCount)
    }

    // endregion
}
