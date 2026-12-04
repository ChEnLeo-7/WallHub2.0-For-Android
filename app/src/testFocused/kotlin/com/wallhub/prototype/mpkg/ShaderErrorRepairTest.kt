package com.wallhub.prototype.mpkg

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class ShaderErrorRepairTest {
    @Test
    fun `a reported integer operand error promotes that line`() {
        val source = "v_PointerUV.xyz = mul(vec4(pointer * 2 - 1, 0.0, 1.0), g_Matrix).xyw;"
        val log =
            "ERROR: 0:1: '*' : wrong operand types - no operation '*' exists that takes a left-hand " +
                "operand of type 'mediump 2-component vector of float' and a right-hand operand of type " +
                "'const int' (or there is no acceptable conversion)\n"

        val repaired = ShaderErrorRepair.apply(source, log)

        assertTrue(repaired != null && repaired.contains("pointer * 2.0 - 1.0"), repaired.orEmpty())
    }

    @Test
    fun `a conversion error promotes vector constructor arguments`() {
        val source = "albedo = vec4(0, 0, 0, 1);"
        val log = "ERROR: 0:1: '=' : cannot convert from 'const int' to 'mediump 4-component vector of float'\n"

        val repaired = ShaderErrorRepair.apply(source, log)

        assertTrue(repaired != null && repaired.contains("vec4(0.0, 0.0, 0.0, 1.0)"), repaired.orEmpty())
    }

    @Test
    fun `an integer expression error wraps the array index`() {
        val source = "float value = spectrum[index];"
        val log = "ERROR: 0:1: '[]' : integer expression required\n"

        val repaired = ShaderErrorRepair.apply(source, log)

        assertTrue(repaired != null && repaired.contains("spectrum[int(index)]"), repaired.orEmpty())
    }

    @Test
    fun `an unmatched endif is removed`() {
        val source = "x = 1.0;\n#endif\n"
        val log = "ERROR: 0:2: 'endif' : unexpected #endif found without a matching #if\n"

        val repaired = ShaderErrorRepair.apply(source, log)

        assertTrue(repaired != null && !repaired.contains("#endif"), repaired.orEmpty())
    }

    @Test
    fun `an unknown error produces no repair`() {
        val source = "void main() { gl_FragColor = vec4(1.0); }"
        val log = "ERROR: 0:1: something entirely unexpected\n"

        assertNull(ShaderErrorRepair.apply(source, log))
    }

    @Test
    fun `the error count drives the accept or reject decision`() {
        val log =
            "ERROR: 0:1: first\nerror: not counted\nERROR: 0:2: second\n"

        assertEquals(2, ShaderErrorRepair.errorCount(log))
    }
}
