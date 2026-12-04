package com.wallhub.prototype.mpkg

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Compiles a rewritten shader on an offscreen GLES 2 context and returns the driver's info log.
 *
 * The conversion used to rewrite shaders blind: a desktop-only construct reached the package, Wallpaper
 * Engine silently dropped the pass on the device, and the layer underneath it rendered as a solid block of
 * its base colour. Compiling here is the only way to know whether the rewrite is actually accepted, and the
 * info log is the evidence a repair step needs.
 *
 * The context is created lazily, kept for the current thread, and released by [release]. Every entry point is
 * defensive: a device that cannot create an offscreen context returns null rather than failing a conversion.
 */
internal object ShaderCompileVerifier {
    private const val FRAGMENT = "frag"
    private const val VERTEX = "vert"

    private val initialized = AtomicBoolean(false)
    @Volatile private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    @Volatile private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    @Volatile private var surface: EGLSurface = EGL14.EGL_NO_SURFACE

    /** Null when the shader compiles, or the driver log when it does not. Null when GL is unavailable. */
    fun verify(
        path: String,
        source: String,
    ): String? {
        if (!ensureContext()) return null
        val shaderType =
            when {
                path.endsWith(FRAGMENT) -> GLES20.GL_FRAGMENT_SHADER
                path.endsWith(VERTEX) -> GLES20.GL_VERTEX_SHADER
                else -> return null
            }
        val prepared = prepare(source, shaderType == GLES20.GL_FRAGMENT_SHADER)
        val shader = GLES20.glCreateShader(shaderType)
        if (shader == 0) return null
        return try {
            GLES20.glShaderSource(shader, prepared.text)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] != 0) {
                null
            } else {
                val log = GLES20.glGetShaderInfoLog(shader).trim().ifEmpty { "shader failed to compile" }
                // The driver counts the prologue lines; a repair edits the packaged source, which has none.
                rebaseLogLines(log, prepared.lineOffset)
            }
        } catch (_: Throwable) {
            null
        } finally {
            GLES20.glDeleteShader(shader)
        }
    }

    /**
     * The application's own prologue is not available here, so the dialect macros Wallpaper Engine injects
     * are supplied and the combo defaults declared in the shader's own comments are defined. `#include` is
     * skipped: the only include used by these effects is the blending helper, whose entry point is defined
     * below with the same argument shape.
     */
    private fun prepare(
        source: String,
        fragment: Boolean,
    ): Prepared {
        val defines = StringBuilder()
        if (fragment) defines.append("precision mediump float;\n")
        defines.append("#define texSample2D(s, uv) texture2D(s, uv)\n")
        defines.append("#define saturate(x) clamp((x), 0.0, 1.0)\n")
        defines.append("#define ApplyBlending(mode, base, blend, factor) mix(base, blend, factor)\n")
        defines.append("#define frac fract\n")
        defines.append("#define texSample2DLod(s, uv, lod) texture2D(s, uv)\n")
        defines.append("#define CAST2(x) vec2(x)\n")
        defines.append("#define CAST3(x) vec3(x)\n")
        defines.append("#define CAST4(x) vec4(x)\n")
        defines.append("vec4 mul(vec4 v, mat4 m) { return m * v; }\n")
        defines.append("vec3 mul(vec3 v, mat3 m) { return m * v; }\n")
        defines.append("vec2 mul(vec2 v, mat2 m) { return m * v; }\n")
        // Engine/common-header helpers used by effect shaders. Without them every include-based shader looked
        // broken, which hid the errors the repair pass can actually fix.
        defines.append("vec2 rotateVec2(vec2 v, float a) { float s = sin(a); float c = cos(a); return vec2(v.x * c - v.y * s, v.x * s + v.y * c); }\n")
        defines.append("mat2 inverse(mat2 m) { return m; }\n")
        defines.append("mat3 inverse(mat3 m) { return m; }\n")
        defines.append("mat4 inverse(mat4 m) { return m; }\n")
        defines.append("mat3 squareToQuad(vec2 a, vec2 b, vec2 c, vec2 d) { return mat3(1.0); }\n")
        defines.append("mat3 squareToQuad(vec2 a, vec2 b, vec2 c) { return mat3(1.0); }\n")
        comboDefaults.findAll(source).forEach { match ->
            val name = match.groupValues[1]
            val value = match.groupValues[2]
            if (name.matches(Regex("[A-Z_][A-Z0-9_]*"))) defines.append("#define $name $value\n")
        }
        val body =
            source
                .lineSequence()
                .filterNot { it.trimStart().startsWith("#include") }
                .joinToString("\n")
        val lineOffset = 1 + defines.count { it == '\n' }
        return Prepared("#version 100\n$defines$body", lineOffset)
    }

    private data class Prepared(
        val text: String,
        val lineOffset: Int,
    )

    private val logLocation = Regex("""(ERROR|WARNING):\s*0:(\d+):""")

    private fun rebaseLogLines(
        log: String,
        lineOffset: Int,
    ): String =
        logLocation.replace(log) { match ->
            val line = (match.groupValues[2].toInt() - lineOffset).coerceAtLeast(1)
            "${match.groupValues[1]}: 0:$line:"
        }

    private val comboDefaults =
        Regex(
            """//\s*\[COMBO\].*?"combo"\s*:\s*"([A-Za-z_][A-Za-z0-9_]*)".*?"default"\s*:\s*(-?[0-9.]+)""",
        )

    private fun ensureContext(): Boolean {
        if (initialized.get()) return context != EGL14.EGL_NO_CONTEXT
        synchronized(this) {
            if (initialized.get()) return context != EGL14.EGL_NO_CONTEXT
            runCatching {
                val localDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                if (localDisplay == EGL14.EGL_NO_DISPLAY) return@synchronized
                val version = IntArray(2)
                if (!EGL14.eglInitialize(localDisplay, version, 0, version, 1)) return@synchronized
                val attributes =
                    intArrayOf(
                        EGL14.EGL_RENDERABLE_TYPE,
                        EGL14.EGL_OPENGL_ES2_BIT,
                        EGL14.EGL_SURFACE_TYPE,
                        EGL14.EGL_PBUFFER_BIT,
                        EGL14.EGL_RED_SIZE,
                        8,
                        EGL14.EGL_GREEN_SIZE,
                        8,
                        EGL14.EGL_BLUE_SIZE,
                        8,
                        EGL14.EGL_NONE,
                    )
                val configs = arrayOfNulls<EGLConfig>(1)
                val count = IntArray(1)
                if (!EGL14.eglChooseConfig(localDisplay, attributes, 0, configs, 0, 1, count, 0) || count[0] < 1) {
                    return@synchronized
                }
                val config = configs[0] ?: return@synchronized
                val contextAttributes = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
                val localContext =
                    EGL14.eglCreateContext(localDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttributes, 0)
                if (localContext == EGL14.EGL_NO_CONTEXT) return@synchronized
                val surfaceAttributes = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
                val localSurface = EGL14.eglCreatePbufferSurface(localDisplay, config, surfaceAttributes, 0)
                if (localSurface == EGL14.EGL_NO_SURFACE) return@synchronized
                if (!EGL14.eglMakeCurrent(localDisplay, localSurface, localSurface, localContext)) return@synchronized
                display = localDisplay
                context = localContext
                surface = localSurface
            }
            initialized.set(true)
        }
        return context != EGL14.EGL_NO_CONTEXT
    }

    fun release() {
        synchronized(this) {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
            display = EGL14.EGL_NO_DISPLAY
            context = EGL14.EGL_NO_CONTEXT
            surface = EGL14.EGL_NO_SURFACE
            initialized.set(false)
        }
    }

    /** A fragment shader that contributes nothing, used when a rewritten audio effect cannot compile. */
    const val TRANSPARENT_STUB_MARKER = "// wallhub-transparent-stub"

    const val AUDIO_FALLBACK_MARKER = "// wallhub-audio-bars-fallback"

    /**
     * Mobile-safe replacement for a workshop audio visualizer whose fragment shader the device rejects.
     *
     * The original effects routinely depend on desktop-only dialect and combos, and Wallpaper Engine drops the
     * whole pass when one of its shaders fails, leaving the solid layer underneath visible as an opaque block.
     * This implementation only uses the spectrum uniforms the engine always binds and plain GLSL ES 1.0, so the
     * pass keeps rendering and the bars still react to audio.
     */
    fun audioBarFallbackFragment(): String =
        listOf(
            AUDIO_FALLBACK_MARKER,
            "precision mediump float;",
            "uniform sampler2D g_Texture0;",
            "varying vec2 v_TexCoord;",
            "uniform float g_AudioSpectrum32Left[32];",
            "uniform float g_AudioSpectrum32Right[32];",
            "void main() {",
            "    vec4 base = texture2D(g_Texture0, v_TexCoord);",
            "    float cell = 1.0 / 32.0;",
            "    float d = abs(v_TexCoord.y - 0.5) * 2.0;",
            "    float w = max(0.35 * cell * 0.5, 0.001);",
            "    float mask = 0.0;",
            "    for (int i = 0; i < 32; i++) {",
            "        float band = clamp((g_AudioSpectrum32Left[i] + g_AudioSpectrum32Right[i]) * 0.5, 0.0, 1.0);",
            "        float bx = abs(v_TexCoord.x - (float(i) + 0.5) * cell);",
            "        float barH = band * 0.5;",
            "        float barX = 1.0 - smoothstep(w - 0.01, w + 0.01, bx);",
            "        float barY = 1.0 - smoothstep(barH - 0.01, barH + 0.01, d);",
            "        mask = max(mask, barX * barY);",
            "    }",
            "    vec3 bar = vec3(0.10, 0.75, 1.0);",
            "    gl_FragColor = vec4(mix(base.rgb, bar, mask), base.a);",
            "}",
        ).joinToString("\n") + "\n"
    fun transparentFragmentStub(): String =
        String.format(
            Locale.ROOT,
            "$TRANSPARENT_STUB_MARKER\nprecision mediump float;\nuniform sampler2D g_Texture0;\nvarying vec2 v_TexCoord;\n" +
                "void main() { gl_FragColor = vec4(0.0); }\n",
        )
}
