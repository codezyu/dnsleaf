package app.dnsleaf

import com.ybblab.jiumi.dns.DnsPacket
import org.junit.Assert.*
import org.junit.Test

class RulesTest {
    private val suffix = Rule("example.org", suffix = true)
    private val allow = Rule("help.example.org", deny = false)
    private val specific = Rule("example.org", suffix = true, pkg = "sample.app")
    private val rules = Rules(listOf(suffix, allow, specific))

    @Test fun matchLabelBoundaries() {
        assertNull(rules.match("notexample.org", emptyList()))
        assertEquals(suffix, rules.match("example.org", emptyList()))
        assertEquals(suffix, rules.match("a.Example.org.", emptyList()))
        assertEquals(allow, rules.match("help.example.org", emptyList()))
    }
    @Test fun singleUidOnly() {
        assertEquals(specific, rules.match("help.example.org", listOf("sample.app")))
        assertEquals(allow, rules.match("help.example.org", listOf("sample.app", "another.app")))
    }
    @Test fun disabledDoesNotBlock() {
        assertNull(Rules(listOf(suffix.copy(enabled = false))).match("example.org", emptyList()))
    }
    @Test fun onlyAppRulesNeedPackageResolution() {
        val global = Rules(listOf(suffix, allow, specific.copy(enabled = false)))
        assertTrue(global.blocks("a.example.org") { error("unexpected app lookup") })
        assertFalse(global.blocks("help.example.org") { error("unexpected app lookup") })
        assertTrue(rules.blocks("help.example.org") { listOf("sample.app") })
        assertFalse(rules.blocks("help.example.org") { listOf("other.app") })
        assertFalse(Rules(emptyList()).blocks("example.org") { error("unexpected app lookup") })
    }

    @Test fun domainInput() {
        assertEquals("example.org", normalize(" ExAMPLe.ORG. "))
        assertTrue(runCatching { normalize("https://example.org/path") }.isFailure)
        assertTrue(runCatching { normalize("1.2.3.4") }.isFailure)
    }
    @Test fun blockedPacketKeepsTransactionAndQuestion() {
        for (type in listOf(1, 28, 65)) {
            val name = byteArrayOf(7) + "example".toByteArray() + byteArrayOf(3) + "org".toByteArray()
            val q = byteArrayOf(0, 33, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0) + name + byteArrayOf(0, 0, type.toByte(), 0, 1)
            val r = DnsPacket.readMessage(DnsPacket.errorReply(q, 3))!!
            assertEquals(33, r.id)
            assertEquals("example.org", r.name)
            assertEquals(type, r.type)
            assertTrue(r.response)
            assertEquals(3, r.rcode)
            assertTrue(r.addresses.isEmpty())
        }
    }
}
