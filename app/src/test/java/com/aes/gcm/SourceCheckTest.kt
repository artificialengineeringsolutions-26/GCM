package com.aes.gcm

import com.aes.gcm.source.SourceCheck
import com.aes.gcm.source.SourceCheck.Verdict
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** Who may put a reading into the app. App names here are made up. */
class SourceCheckTest {
    private val allowed = setOf("org.example.sender")

    @Test
    fun off_isTheDefault_andAcceptsEverythingAsBefore() {
        assertFalse(SourceCheck.DEFAULT_ON)
        for (sender in listOf(null, "", "org.example.sender", "org.example.other")) {
            assertEquals(Verdict.ACCEPT, SourceCheck.broadcast(false, sender, emptySet()))
        }
        assertTrue(SourceCheck.historyAllowed(checkOn = false))
    }

    @Test
    fun on_acceptsOnlyAnAllowedApp() {
        assertEquals(Verdict.ACCEPT, SourceCheck.broadcast(true, "org.example.sender", allowed))
        assertEquals(Verdict.REFUSE_NOT_ALLOWED, SourceCheck.broadcast(true, "org.example.other", allowed))
        assertEquals(Verdict.REFUSE_NOT_ALLOWED, SourceCheck.broadcast(true, "org.example.sender", emptySet()))
    }

    @Test
    fun on_refusesNamesThatOnlyLookAlike() {
        for (name in listOf("org.example.sender2", "org.example", "Org.Example.Sender", " org.example.sender", "org.example.sender\n")) {
            assertEquals(name, Verdict.REFUSE_NOT_ALLOWED, SourceCheck.broadcast(true, name, allowed))
        }
    }

    @Test
    fun on_refusesASenderAndroidDoesNotName() {
        for (sender in listOf(null, "", "  ")) {
            assertEquals(Verdict.REFUSE_NO_NAME, SourceCheck.broadcast(true, sender, allowed))
            assertEquals(Verdict.REFUSE_NO_NAME, SourceCheck.broadcast(true, sender, setOf("", "  ")))
        }
    }

    @Test
    fun on_refusesHistoryImport() = assertFalse(SourceCheck.historyAllowed(checkOn = true))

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

    /** The check must come before anything from the message is read or stored. */
    @Test
    fun receiver_asksTheCheckFirst() {
        val body = File("src/main/java/com/aes/gcm/source/XdripBroadcastReceiver.kt").readText().substringAfter("override fun onReceive")
        val check = body.indexOf("SourceCheck.broadcast(")
        assertTrue(check > 0)
        for (use in listOf("Extra(", "getSharedPreferences(", "ReadingRepository.")) assertTrue(use, body.indexOf(use) > check)
    }
}
