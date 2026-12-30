package com.vincenthzr.locationspoofer.xposed.utils

import com.vincenthzr.locationspoofer.xposed.hooks.network.REAL_ROUTER_OUIS
import com.vincenthzr.locationspoofer.xposed.hooks.network.generateDeterministicValidBssid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class XposedHelpersTest {

    private class OverloadTarget {
        fun onLocationChanged(single: String): String = "single:$single"
        fun onLocationChanged(batch: List<*>): String = "batch:${batch.size}"
        fun acceptPrimitive(value: Int): String = "int:$value"
        fun acceptPrimitive(value: String): String = "str:$value"

        companion object {
            @JvmStatic
            fun formatValue(v: Int): String = "static-int:$v"

            @JvmStatic
            fun formatValue(v: String): String = "static-str:$v"
        }
    }

    private class MultiCtorTarget {
        val kind: String

        constructor(value: Int) {
            kind = "int:$value"
        }

        constructor(value: String) {
            kind = "str:$value"
        }
    }

    @Test
    fun callMethodDistinguishesSameArityOverloads() {
        val target = OverloadTarget()
        assertEquals("single:loc", XposedHelpers.callMethod(target, "onLocationChanged", "loc"))
        assertEquals("batch:2", XposedHelpers.callMethod(target, "onLocationChanged", listOf("a", "b")))
        assertEquals("int:7", XposedHelpers.callMethod(target, "acceptPrimitive", 7))
        assertEquals("str:ok", XposedHelpers.callMethod(target, "acceptPrimitive", "ok"))
    }

    @Test
    fun callStaticMethodDistinguishesSameArityOverloads() {
        assertEquals("static-int:9", XposedHelpers.callStaticMethod(OverloadTarget::class.java, "formatValue", 9))
        assertEquals("static-str:hi", XposedHelpers.callStaticMethod(OverloadTarget::class.java, "formatValue", "hi"))
    }

    @Test
    fun newInstanceDistinguishesSameArityConstructors() {
        val intObj = XposedHelpers.newInstance(MultiCtorTarget::class.java, 42) as MultiCtorTarget
        val strObj = XposedHelpers.newInstance(MultiCtorTarget::class.java, "abc") as MultiCtorTarget
        assertEquals("int:42", intObj.kind)
        assertEquals("str:abc", strObj.kind)
    }

    @Test
    fun generatedFallbackBssidsAreUnicastWithRealOui() {
        val rng = Random(12345L)
        repeat(50) {
            val bssid = generateDeterministicValidBssid(rng)
            val parts = bssid.split(":")
            assertEquals(6, parts.size)
            val oui = parts.take(3).joinToString(":")
            assertTrue("Expected real OUI, got $bssid", REAL_ROUTER_OUIS.contains(oui))
            val firstOctet = parts[0].toInt(16)
            assertEquals("BSSID must be unicast (LSB of first octet == 0): $bssid", 0, firstOctet and 1)
        }
    }
}
