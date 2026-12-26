package com.aes.gcm

import com.aes.gcm.source.SourceCheck
import com.aes.gcm.source.SourceCheck.State
import com.aes.gcm.source.SourceCheck.Verdict
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/** Who may put a reading into the app. App names here are made up. */
class SourceCheckTest {
    private val allowed = setOf("org.example.sender")

    @Test
    fun off_acceptsEverythingAsBefore() {
        for (sender in listOf(null, "", "org.example.sender", "org.example.other")) {
            assertEquals(Verdict.ACCEPT, SourceCheck.broadcast(State.OFF, sender, emptySet()))
        }
    }

    @Test
    fun onAndUnreadable_acceptOnlyAnAllowedAppThatAndroidNames() {
        for (state in listOf(State.ON, State.UNREADABLE)) {
            assertEquals(Verdict.ACCEPT, SourceCheck.broadcast(state, "org.example.sender", allowed))
            assertEquals(Verdict.REFUSE_NOT_ALLOWED, SourceCheck.broadcast(state, "org.example.sender", emptySet()))
            for (name in listOf("org.example.other", "org.example.sender2", "org.example", "Org.Example.Sender", " org.example.sender", "org.example.sender\n")) {
                assertEquals(name, Verdict.REFUSE_NOT_ALLOWED, SourceCheck.broadcast(state, name, allowed))
            }
            for (name in listOf(null, "", "  ")) assertEquals(Verdict.REFUSE_NO_NAME, SourceCheck.broadcast(state, name, allowed + "" + "  "))
        }
    }

    @Test
    fun state_isOffOnlyWhenBothCopiesSaySo_orNothingWasEverChosen() {
        assertEquals(State.OFF, SourceCheck.state(null, null))
        assertEquals(State.OFF, SourceCheck.state("off", "off"))
        assertEquals(State.ON, SourceCheck.state("on", "on"))
        for ((a, b) in listOf("on" to null, null to "on", "off" to null, null to "off", "on" to "off", "off" to "on", "" to "off", "off" to "", "rubbish" to "rubbish")) {
            assertEquals("$a / $b", State.UNREADABLE, SourceCheck.state(a, b))
        }
    }

    /** A new door into the app must be a decision: this fails when a part is opened to other apps. */
    @Test
    fun manifest_opensOnlyTheThreeKnownParts() {
        val ns = "http://schemas.android.com/apk/res/android"
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val open = listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).map { nodes.item(it) as Element }
        }.filter { it.getAttributeNS(ns, "exported") != "false" }.map { it.getAttributeNS(ns, "name") }
        assertEquals(setOf(".ui.MainActivity", ".service.BootReceiver", ".source.XdripBroadcastReceiver"), open.toSet())
    }
}
