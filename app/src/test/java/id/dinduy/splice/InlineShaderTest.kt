package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

/** Titik sisip efek warna inline di shader utama harus selalu ketemu; bila shader utama diubah, tes ini gagal alih-alih jalur inline mati diam-diam. */
class InlineShaderTest {
    @Test fun inlineVariantAddsOpsAndKeepsOriginalIntact() {
        val plain = glFsBody(false); val inl = glFsBody(true)
        assertNotEquals(plain, inl)
        assertFalse(plain.contains("uFxN"))
        for (k in listOf("uniform int uFxN", "fxLight", "fxColor", "fxCurves", "fxLut", "oColor = oc;")) assertTrue(k, inl.contains(k))
        assertFalse("tidak boleh ada dua penugasan oColor akhir", inl.contains("oColor = c * uTint * cov;"))
    }

    @Test fun bracesAndParensBalance() {
        for (src in listOf(glFsBody(false), glFsBody(true))) {
            assertEquals(src.count { it == '{' }, src.count { it == '}' })
            assertEquals(src.count { it == '(' }, src.count { it == ')' })
        }
    }
}
