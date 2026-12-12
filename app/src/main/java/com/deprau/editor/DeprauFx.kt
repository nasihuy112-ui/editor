package com.deprau.editor

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import java.util.Locale

/** Efek shader per overlay (dipakai untuk export dan preview). */
class DeprauFx(private val p: FxParams) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram {
        return DeprauFxProgram(p, useHdr)
    }
}

class DeprauFxProgram(private val p: FxParams, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {

    private var program: GlProgram? = null
    private val needsTime = DeprauFxShader.needsTime(p.effectiveFx())

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        try {
            program?.delete()
            val gp = GlProgram(DeprauFxShader.VERTEX, DeprauFxShader.fragment(p, inputWidth, inputHeight))
            gp.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
            )
            val id = GlUtil.create4x4IdentityMatrix()
            gp.setFloatsUniform("uTransformationMatrix", id)
            gp.setFloatsUniform("uTexTransformationMatrix", id)
            program = gp
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e)
        }
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val gp = program ?: throw VideoFrameProcessingException("Shader belum dikonfigurasi")
        try {
            gp.use()
            gp.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            if (needsTime) {
                try {
                    gp.setFloatUniform("uTime", (presentationTimeUs / 1000000.0).toFloat())
                } catch (e: Exception) {
                    // uniform dibuang compiler, abaikan
                }
            }
            gp.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            program?.delete()
            program = null
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e)
        }
    }
}

object DeprauFxShader {

    const val VERTEX = """
attribute vec4 aFramePosition;
uniform mat4 uTransformationMatrix;
uniform mat4 uTexTransformationMatrix;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = uTransformationMatrix * aFramePosition;
  vec4 texturePosition = vec4(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5, 0.0, 1.0);
  vTexSamplingCoord = (uTexTransformationMatrix * texturePosition).xy;
}
"""

    fun needsTime(fx: Int): Boolean = fx == 7 || fx == 8 || fx == 9 || fx == 14

    private fun f(v: Float): String = String.format(Locale.US, "%.4f", v)

    private fun effectBody(fx: Int): String = when (fx) {
        1 -> """
float g = dot(c.rgb, vec3(0.299, 0.587, 0.114));
c.rgb = mix(c.rgb, vec3(g), FX_I);
"""
        2 -> """
vec3 s = vec3(dot(c.rgb, vec3(0.393, 0.769, 0.189)), dot(c.rgb, vec3(0.349, 0.686, 0.168)), dot(c.rgb, vec3(0.272, 0.534, 0.131)));
c.rgb = mix(c.rgb, s, FX_I);
"""
        3 -> """
c.rgb = mix(c.rgb, 1.0 - c.rgb, FX_I);
"""
        4 -> """
vec2 o = PX * (FX_I * 5.0 + 0.001);
c = mix(ring(o), ring(o * 2.5), 0.5);
"""
        5 -> """
vec2 g = PX * max(1.0, FX_I * 40.0);
uv = (floor(uv0 / g) + 0.5) * g;
c = T(uv);
"""
        6 -> """
float d = FX_I * 0.02;
c.r = T(uv + vec2(d, 0.0)).r;
c.b = T(uv - vec2(d, 0.0)).b;
"""
        7 -> """
float t = floor(mod(uTime, 1000.0) * FX_S * 6.0);
float row = floor(uv0.y * 24.0);
float n = fract(sin(row * 12.9898 + t * 78.233) * 43758.5453);
float on = step(1.0 - 0.3 * FX_I, n);
float sh = (fract(n * 37.0) - 0.5) * 0.25 * FX_I * on;
vec2 u2 = vec2(uv0.x + sh, uv0.y);
float sp = 0.012 * FX_I * on;
c = vec4(T(u2 + vec2(sp, 0.0)).r, T(u2).g, T(u2 - vec2(sp, 0.0)).b, 1.0);
"""
        8 -> """
float n = fract(sin(dot(uv0 + fract(mod(uTime, 1000.0) * FX_S), vec2(12.9898, 78.233))) * 43758.5453);
c.rgb += (n - 0.5) * FX_I * 0.6;
"""
        9 -> """
float tt = mod(uTime, 1000.0) * FX_S * 3.0;
uv = uv0 + vec2(sin(uv0.y * 22.0 + tt) * 0.02 * FX_I, cos(uv0.x * 22.0 + tt) * 0.012 * FX_I);
c = T(uv);
"""
        10 -> """
vec3 b = (T(uv + vec2(PX.x, 0.0)).rgb + T(uv - vec2(PX.x, 0.0)).rgb + T(uv + vec2(0.0, PX.y)).rgb + T(uv - vec2(0.0, PX.y)).rgb) * 0.25;
c.rgb = c.rgb + (c.rgb - b) * FX_I * 3.0;
"""
        11 -> """
vec3 bl = mix(ring(PX * 4.0).rgb, ring(PX * 10.0).rgb, 0.5);
c.rgb += max(bl - 0.4, 0.0) * FX_I * 2.5;
"""
        12 -> """
float gx = dot(T(uv + vec2(PX.x, 0.0)).rgb - T(uv - vec2(PX.x, 0.0)).rgb, vec3(0.333));
float gy = dot(T(uv + vec2(0.0, PX.y)).rgb - T(uv - vec2(0.0, PX.y)).rgb, vec3(0.333));
float e = clamp(length(vec2(gx, gy)) * 4.0, 0.0, 1.0);
c.rgb = mix(c.rgb, e * vec3(0.3, 0.9, 1.0) * 1.6, FX_I);
"""
        13 -> """
uv.x = mix(uv0.x, 1.0 - uv0.x, step(0.5, uv0.x));
c = T(uv);
"""
        14 -> """
float z = 1.0 - 0.12 * FX_I * (0.5 + 0.5 * sin(mod(uTime, 1000.0) * FX_S * 6.0));
uv = (uv0 - 0.5) * z + 0.5;
c = T(uv);
"""
        else -> ""
    }

    private fun gradeBody(p: FxParams): String {
        if (!p.hasGrade()) return ""
        val br = f(p.bright / 100f * 0.4f)
        val ct = f(1f + p.contrast / 100f)
        val sa = f(1f + p.sat / 100f)
        val wm = f(p.warm / 100f * 0.12f)
        val vg = f(p.vig / 100f)
        return """
c.rgb += vec3($br);
c.rgb = (c.rgb - 0.5) * $ct + 0.5;
float lm = dot(c.rgb, vec3(0.299, 0.587, 0.114));
c.rgb = mix(vec3(lm), c.rgb, $sa);
c.rgb += vec3($wm, $wm * 0.2, -($wm));
float vd = distance(uv0, vec2(0.5));
c.rgb *= 1.0 - $vg * smoothstep(0.25, 0.85, vd);
"""
    }

    fun fragment(p: FxParams, w: Int, h: Int): String {
        val fx = p.effectiveFx()
        val sb = StringBuilder()
        sb.append("#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n")
        sb.append("uniform sampler2D uTexSampler;\n")
        sb.append("varying vec2 vTexSamplingCoord;\n")
        if (needsTime(fx)) sb.append("uniform float uTime;\n")
        sb.append("const float FX_I = ").append(f(p.intensity / 100f)).append(";\n")
        sb.append("const float FX_S = ").append(f(p.speed / 100f * 3f + 0.02f)).append(";\n")
        sb.append("const vec2 PX = vec2(").append(f(1f / w)).append(", ").append(f(1f / h)).append(");\n")
        sb.append("vec4 T(vec2 p) { return texture2D(uTexSampler, p); }\n")
        sb.append(
            """
vec4 ring(vec2 o) {
  vec4 a = T(vTexSamplingCoord) * 0.25;
  a += (T(vTexSamplingCoord + vec2(o.x, 0.0)) + T(vTexSamplingCoord - vec2(o.x, 0.0)) + T(vTexSamplingCoord + vec2(0.0, o.y)) + T(vTexSamplingCoord - vec2(0.0, o.y))) * 0.125;
  a += (T(vTexSamplingCoord + o) + T(vTexSamplingCoord - o) + T(vTexSamplingCoord + vec2(o.x, -o.y)) + T(vTexSamplingCoord + vec2(-o.x, o.y))) * 0.0625;
  return a;
}
"""
        )
        sb.append("void main() {\n")
        sb.append("  vec2 uv0 = vTexSamplingCoord;\n")
        sb.append("  vec2 uv = uv0;\n")
        sb.append("  vec4 c = T(uv);\n")
        sb.append("  {\n").append(effectBody(fx)).append("\n  }\n")
        sb.append("  {\n").append(gradeBody(p)).append("\n  }\n")
        sb.append("  gl_FragColor = vec4(clamp(c.rgb, 0.0, 1.0), c.a);\n")
        sb.append("}\n")
        return sb.toString()
    }
}
