package com.wallhub.prototype.mpkg

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

class ShaderDialectRepairTest {
    @Test
    fun `a trailing token after a conditional directive is removed`() {
        val source = "#if AUDIOSAMPLES == 16\nx\n#elif AUDIOSAMPLES == 32;\ny\n#elif AUDIOSAMPLES == 64;\nz\n#endif"

        val repaired = ShaderDialectRepair.repair(source)

        assertTrue(repaired.contains("#elif AUDIOSAMPLES == 32\n"), repaired)
        assertTrue(repaired.contains("#elif AUDIOSAMPLES == 64\n"), repaired)
    }

    @Test
    fun `an integer macro assigned to float is wrapped`() {
        val source = "float len = AUDIOSAMPLES;"

        val repaired = ShaderDialectRepair.repair(source)

        assertEquals("float len = float(AUDIOSAMPLES);", repaired)
    }

    @Test
    fun `an integer literal assigned to a vector component is promoted`() {
        val source = "vec4 albedo = texSample2D(g_Texture0, uv);\nalbedo.a = 0;"

        val repaired = ShaderDialectRepair.repair(source)

        assertTrue(repaired.contains("albedo.a = 0.0;"), repaired)
    }

    @Test
    fun `a float literal multiplied by an integer macro is wrapped`() {
        val source = "float gap = u_gap / (100.0 * AUDIOSAMPLES);"

        val repaired = ShaderDialectRepair.repair(source)

        assertTrue(repaired.contains("100.0 * float(AUDIOSAMPLES)"), repaired)
    }

    @Test
    fun `a spectrum array copy becomes an element loop`() {
        val source = "float left[AUDIOSAMPLES] = g_AudioSpectrum32Left;"

        val repaired = ShaderDialectRepair.repair(source)

        assertTrue(repaired.contains("float left[AUDIOSAMPLES];"), repaired)
        assertTrue(repaired.contains("left[wi] = g_AudioSpectrum32Left[wi]"), repaired)
    }

    @Test
    fun `a runtime index into a spectrum array becomes a lookup loop`() {
        val source =
            "float left[AUDIOSAMPLES] = g_AudioSpectrum32Left;\n" +
                "float right[AUDIOSAMPLES] = g_AudioSpectrum32Right;\n" +
                "float l = saturate(mix(left[i], right[i], 0.5));"

        val repaired = ShaderDialectRepair.repair(source)

        assertTrue(repaired.contains("float l = 0.0;"), repaired)
        assertTrue(repaired.contains("left[wi]"), repaired)
        assertTrue(repaired.contains("right[wi]"), repaired)
        assertTrue(!repaired.contains("left[i]"), repaired)
    }

    @Test
    fun `shaders without the desktop dialect are left untouched`() {
        val source = "void main() { gl_FragColor = vec4(1.0); }"

        assertEquals(source, ShaderDialectRepair.repair(source))
    }

    @Test
    fun `a float expression used as an array index is wrapped`() {
        val source =
            """
            uniform float spectrum[64];
            float index = floor(v_TexCoord.x * 64.0);
            float value = spectrum[index];
            """.trimIndent()

        val repaired = ShaderDialectRepair.repair(source)

        assertTrue(repaired.contains("spectrum[int(index)]"), repaired)
    }

    @Test
    fun `a packed two dimensional float index becomes a flat index`() {
        val source = "uniform float arr[64];\nfloat value = arr[i / 4][i % 4];"

        val repaired = ShaderDialectRepair.repair(source)

        assertTrue(repaired.contains("arr[int((i / 4)) * 4 + int((i % 4))]"), repaired)
    }

    @Test
    fun `an unmatched endif is dropped while matched pairs survive`() {
        val source =
            """
            #if A == 1
            float a = 1.0;
            #endif
            float b = 2.0;
            #endif
            """.trimIndent()

        val repaired = ShaderDialectRepair.repair(source)

        assertEquals(1, Regex("""(?m)^\s*#\s*endif""").findAll(repaired).count(), repaired)
        assertTrue(repaired.contains("#if A == 1"), repaired)
    }
}
