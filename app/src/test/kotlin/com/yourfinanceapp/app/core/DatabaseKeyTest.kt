package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.db.DatabaseKey
import com.yourfinanceapp.app.core.db.DerivedKey
import kotlin.test.Test
import kotlin.test.assertEquals

/** What opens the local database without the 256,000 rounds of each start; with the real library, in LocalDataKeysTest. */
class DatabaseKeyTest {
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test
    fun `ADR-0046 the key of an older install is the one that comes out of its passphrase`() {
        // The published values of PBKDF2 with HMAC-SHA512, first 32 bytes.
        fun derived(rounds: Int) = DerivedKey.of("password".toByteArray(), "salt".toByteArray(), rounds).hex()
        assertEquals("867f70cf1ade02cff3752599a3a53dc4af34c7a669815ae5d513554e1c8cf252", derived(1))
        assertEquals("e1d9c16aa681708a45f5c7c4e215ceb66e011a2e9f0040713f18aefdb866d53c", derived(2))
        assertEquals("d197b1b33db0143e018b12f3d1d1479e6cdebdcc97c5c0f87f6902e072f457b5", derived(4096))
        assertEquals(256_000, DerivedKey.ROUNDS)
    }

    @Test
    fun `ADR-0046 a passphrase of bytes that are not text is taken as it is`() {
        val passphrase = ByteArray(32) { (200 + it).toByte() }
        val salt = ByteArray(16) { it.toByte() }
        assertEquals("574e3e1e8cb4483a0570f075a99f7bd3d0a85f80c9e1ef363426efe9e401c38d", DerivedKey.of(passphrase, salt, 1000).hex())
    }

    @Test
    fun `ADR-0046 the key itself is told in hexadecimal, apart from any passphrase`() {
        val told = String(DatabaseKey.asKey(ByteArray(32) { (it * 8).toByte() }), Charsets.US_ASCII)
        assertEquals("x'0008101820283038404850586068707880889098a0a8b0b8c0c8d0d8e0e8f0f8'", told)
        assertEquals(67, told.length)
    }
}
