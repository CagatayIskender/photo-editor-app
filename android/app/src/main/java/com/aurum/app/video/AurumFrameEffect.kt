package com.aurum.app.video

import android.content.Context
import android.graphics.BitmapFactory
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.aurum.core.AnimatedEffect
import com.aurum.core.Clip
import com.aurum.core.FilmGrain
import com.aurum.core.FilmLight
import com.aurum.core.LookOptics
import com.aurum.core.Optics
import com.aurum.core.StillMotion
import com.aurum.core.Transition
import com.aurum.core.VideoProject
import com.aurum.core.VideoRenderPlan
import com.aurum.core.render.VideoGrade
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow

/**
 * Everything the iOS `AurumVideoCompositor` draws before layers, for one
 * frame, in a single GPU pass: the still's push-in, the transition from the
 * outgoing clip (its last frame, prepared on the CPU), the look grade (a baked
 * lookup table plus vignette, light leak, grain and a bloom approximation),
 * or the film pipeline when the look carries a film stock (vignette, leak,
 * halation and grain before the table, dust after it, as in `FilmRenderer`;
 * lens softness is left out; a look's optics are drawn from the same numbers
 * as `OpticsRenderer`, without the stars),
 * then the animated effects (flicker, light leak, glitter, tape tracking,
 * handheld and pulse). Intro and outro cards pass through untouched.
 *
 * Applied as a composition effect, so frame timestamps are timeline time.
 */
@UnstableApi
class AurumFrameEffect(
    private val project: VideoProject,
    private val grade: VideoGrade,
    /** Prepared last frames of outgoing clips, by incoming clip index, at the render size. */
    private val outgoingFrames: Map<Int, File>,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        AurumFrameShaderProgram(project, grade, outgoingFrames, useHdr)
}

@UnstableApi
internal class AurumFrameShaderProgram(
    private val project: VideoProject,
    private val grade: VideoGrade,
    private val outgoingFrames: Map<Int, File>,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {

    private val program: GlProgram
    private val windows = VideoRenderPlan.transitions(project)
    private var width = 1
    private var height = 1
    private var lutTexture = 0
    private var outgoingTexture = 0
    private var outgoingIndex = -1

    init {
        try {
            program = GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        return Size(inputWidth, inputHeight)
    }

    private fun f(name: String, vararg v: Float) = program.setFloatsUniformIfPresent(name, v)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val t = presentationTimeUs / 1_000_000.0
            program.use()
            program.setSamplerTexIdUniform("uTex", inputTexId, 0)
            f("uSize", width.toFloat(), height.toFloat())
            val scale = max(width, height) / 1080f
            f("uScale", scale)

            if (VideoRenderPlan.isBookend(project, t)) {
                f("uBypass", 1f)
                program.setSamplerTexIdUniform("uOutgoing", inputTexId, 1)
                program.setSamplerTexIdUniform("uLut", inputTexId, 2)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                return
            }
            f("uBypass", 0f)

            // Still motion and transition.
            var motion = 1f
            var transition = 0f
            var progress = 0f
            var outMotion = 1f
            var outgoingTex = inputTexId
            project.clipAt(t)?.let { (index, local) ->
                val clip = project.clips[index]
                if (clip.kind == Clip.Kind.photo) motion = pushIn(local, clip).toFloat()
                val w = windows.firstOrNull { it.clipIndex == index && local < it.duration }
                if (w != null) {
                    outgoingTex = outgoing(index)
                    progress = (local / w.duration).coerceIn(0.0, 1.0).toFloat()
                    transition = when (w.transition) {
                        is Transition.Dissolve -> 1f
                        is Transition.DipToBlack -> 2f
                        is Transition.Slide -> 3f
                        is Transition.Zoom -> 4f
                        Transition.Cut -> 0f
                    }
                    val previous = project.clips[index - 1]
                    if (previous.kind == Clip.Kind.photo) {
                        outMotion = (pushIn(w.outgoingLocal + local, previous) / pushIn(w.outgoingLocal, previous)).toFloat()
                    }
                }
            }
            f("uMotion", motion)
            f("uTransition", transition)
            f("uProgress", progress)
            f("uOutMotion", outMotion)
            program.setSamplerTexIdUniform("uOutgoing", outgoingTex, 1)

            // Grade.
            val lut = lutTexture()
            program.setSamplerTexIdUniform("uLut", if (lut != 0) lut else inputTexId, 2)
            f("uHasLut", if (lut != 0) 1f else 0f)
            f("uLutSize", grade.lutSize.toFloat())
            f("uBloom", grade.bloom.toFloat())
            f("uLeak", grade.lightLeak.coerceAtMost(1.0).toFloat())
            f("uVignette", grade.vignette.toFloat())
            f("uGrain", (grade.grain.coerceAtMost(1.0) * 0.35).toFloat())
            f("uGrainCell", (scale * grade.grainSize.coerceIn(0.5, 2.0)).toFloat().coerceAtLeast(1f))
            val seed = seedOf(project)
            f("uGrainOffset", (seed % 4096).toFloat(), ((seed shr 12) % 4096).toFloat())

            setFilm(t, scale)

            setEffects(t, scale)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        } catch (e: OutOfMemoryError) {
            // Media3 owns this thread, outside the renderer coroutine.
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    private fun pushIn(local: Double, clip: Clip): Double =
        StillMotion.pushIn.transform(local / max(clip.duration, 0.01)).first

    /** The film stock's uniforms. Grain and dust change on every film frame, 24 times a second. */
    private fun setFilm(t: Double, scale: Float) {
        val film = grade.film
        f("uFilm", if (film != null) 1f else 0f)
        if (film == null) return
        val cell = FilmGrain.cell(scale.toDouble(), grade.grainSize)
        val amplitude = FilmGrain.amplitude(grade.grain, cell)
        val (shared, own) = FilmGrain.weights(film.grainChroma)
        f("uFilmGrain", (shared * amplitude).toFloat(), (own * amplitude).toFloat(), max(cell, 0.8).toFloat())
        val frame = hash(floor(t * 24).toLong(), seedOf(project).toULong())
        f("uFilmFrame", (frame % 997uL).toFloat(), ((frame shr 16) % 997uL).toFloat())
        f("uHalation", film.halation.toFloat(), (film.halationSize.coerceIn(0.5, 2.0) * scale).toFloat())
        // On video each mark lives for one frame, so a few per frame are plenty.
        f("uDust", (film.dust * 0.35).toFloat())
        val leak = FilmLight.leaks[Math.floorMod(film.leakStyle, FilmLight.leaks.size)]
        f("uLeakShape", leak.centre.toFloat(), leak.spread.toFloat(), leak.reach.toFloat(), leak.phase.toFloat())
        f("uLeakEdge", leak.edge.toFloat())
        setOptics(grade.optics ?: LookOptics(), scale)
    }

    private fun setOptics(o: LookOptics, scale: Float) {
        fun colour(name: String, c: List<Double>) = f(name, c[0].toFloat(), c[1].toFloat(), c[2].toFloat())
        f("uGlass", o.split.toFloat(), o.ghost.toFloat(), o.facets.toFloat())
        f("uTape", o.smear.toFloat(), o.ringing.toFloat(), o.echo.toFloat(), o.tear.toFloat())
        f("uTapeNoise", o.tapeNoise.toFloat())
        f("uMist", o.mist.toFloat(), o.edgeBlur.toFloat(), (Optics.MIST_SIGMA * o.mistSize.coerceIn(0.3, 3.0) * scale).toFloat())
        f("uGlow", o.bloom.toFloat(), (o.bloomSize.coerceIn(0.3, 3.0) * scale).toFloat(), o.bloomThreshold.toFloat())
        colour("uGlowTint", o.bloomTint)
        f("uVeil", o.veil.toFloat(), o.veilShape.toFloat())
        colour("uVeilTint", o.veilTint)
        f("uSpectrum", o.spectrum.toFloat())
        f("uGel", o.gel.toFloat())
        colour("uGelLeft", o.gelLeft)
        colour("uGelRight", o.gelRight)
        val visible = Optics.visible(height)
        f("uTube", (o.lines * 0.60 * visible).toFloat(), (o.phosphor * 0.55 * visible).toFloat(), o.frame.toFloat())
    }

    /** Samples every active effect at [t] and sets the shader's effect uniforms. */
    private fun setEffects(t: Double, scale: Float) {
        var exposure = 1.0
        var leak = 0.0
        var leakPos = 0.5
        var glitter = 0.0
        var glitterSeed = 1uL
        var tracking = 0.0
        var trackingSeed = 1uL
        var offX = 0.0
        var offY = 0.0
        var zoom = 1.0
        for (effect in project.effects) {
            if (!effect.isActive(t) || effect.intensity <= 0) continue
            val s = effect.sample(t)
            exposure *= s.exposure
            if (s.leak > leak) { leak = s.leak; leakPos = s.leakPosition }
            if (s.glitter > glitter) { glitter = s.glitter; glitterSeed = effect.seed }
            if (s.tracking > tracking) { tracking = s.tracking; trackingSeed = effect.seed }
            offX += s.offsetX
            offY += s.offsetY
            zoom *= s.zoom
        }
        f("uExposure", exposure.toFloat())
        f("uFxLeak", (leak.coerceAtMost(1.0) * 0.6).toFloat())
        f("uFxLeakPos", leakPos.coerceIn(0.0, 1.0).toFloat())

        f("uGlitter", (glitter.coerceAtMost(1.0) * 0.8).toFloat())
        val frame12 = floor(t * 12).toLong()
        val gh = hash(frame12, glitterSeed)
        f("uGlitterSeed", (gh % 4096uL).toFloat(), ((gh shr 16) % 4096uL).toFloat(), ((gh shr 32) % 997uL).toFloat())

        // Tape tracking: two or three bands slip sideways; red and blue split.
        val a = tracking.coerceAtMost(1.0)
        val bands = Array(3) { floatArrayOf(0f, 0f, 0f) }
        if (a > 0) {
            val frame = floor(t * 24).toLong()
            val count = 2 + (hash(frame, trackingSeed + 3uL) % 2uL).toInt()
            for (i in 0 until count) {
                val salt = trackingSeed + i.toULong() * 0x632BE59BD9B4E019uL
                val u1 = unit(hash(frame, salt + 11uL))
                val u2 = unit(hash(frame, salt + 23uL))
                val u3 = unit(hash(frame, salt + 37uL))
                val bandHeight = 0.02 + 0.07 * u2
                val y = u1 * (1 - bandHeight)
                val direction = if (i % 2 == 0) 1 else -1
                val dx = a * (0.015 + 0.035 * u3) * direction
                bands[i] = floatArrayOf(y.toFloat(), (y + bandHeight).toFloat(), dx.toFloat())
            }
        }
        f("uTracking", a.toFloat())
        f("uBand0", *bands[0])
        f("uBand1", *bands[1])
        f("uBand2", *bands[2])
        f("uChroma", (a * 4 * scale / width).toFloat())

        val minimumZoom = 1 + max(abs(offX), abs(offY)) * 2
        f("uCamera", offX.toFloat(), offY.toFloat(), maxOf(zoom, minimumZoom, 1.0).toFloat())
    }

    private fun lutTexture(): Int {
        val data = grade.lut ?: return 0
        if (lutTexture != 0) return lutTexture
        val n = grade.lutSize
        val bytes = ByteBuffer.allocateDirect(n * n * n * 4).order(ByteOrder.nativeOrder())
        // Row g holds every blue slice side by side: texel (b * n + r, g).
        for (g in 0 until n) for (b in 0 until n) for (r in 0 until n) {
            val i = ((b * n + g) * n + r) * 3
            bytes.put((data[i] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
            bytes.put((data[i + 1] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
            bytes.put((data[i + 2] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
            bytes.put(255.toByte())
        }
        bytes.position(0)
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, n * n, n, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
        GlUtil.checkGlError()
        lutTexture = ids[0]
        return lutTexture
    }

    /** The outgoing frame for the transition into [index], uploaded once per transition. */
    private fun outgoing(index: Int): Int {
        if (outgoingIndex == index && outgoingTexture != 0) return outgoingTexture
        val bitmap = outgoingFrames[index]?.let { BitmapFactory.decodeFile(it.absolutePath) }
            ?: throw VideoFrameProcessingException(IllegalStateException("transition frame unreadable"))
        try {
            if (outgoingTexture != 0) {
                GlUtil.deleteTexture(outgoingTexture)
                outgoingTexture = 0
            }
            outgoingTexture = GlUtil.createTexture(bitmap)
            outgoingIndex = index
            return outgoingTexture
        } finally {
            bitmap.recycle()
        }
    }

    override fun release() {
        super.release()
        try {
            program.delete()
            if (lutTexture != 0) GlUtil.deleteTexture(lutTexture)
            if (outgoingTexture != 0) GlUtil.deleteTexture(outgoingTexture)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    companion object {
        /** SplitMix64-style hash of a frame number and seed (iOS `EffectRenderer.hash`). */
        fun hash(n: Long, seed: ULong): ULong {
            var h = (n.toULong() * 0x9E3779B97F4A7C15uL) xor seed
            h = h xor (h shr 31)
            h *= 0xBF58476D1CE4E5B9uL
            h = h xor (h shr 29)
            h *= 0x94D049BB133111EBuL
            h = h xor (h shr 32)
            return h
        }

        fun unit(h: ULong): Double = (h shr 11).toDouble() / (1uL shl 53).toDouble()

        private fun seedOf(project: VideoProject): Long =
            com.aurum.core.render.PixelRenderer.seed(project.id).let { if (it < 0) -it else it }.coerceAtLeast(0)

        private const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexCoord;
void main() {
  gl_Position = aFramePosition;
  vTexCoord = aFramePosition.xy * 0.5 + 0.5;
}
"""

        // GL texture space: origin bottom left. Bitmaps uploaded from Android
        // (the outgoing frame) are top-down, so they are sampled flipped.
        private const val FRAGMENT = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying vec2 vTexCoord;
uniform sampler2D uTex;
uniform sampler2D uOutgoing;
uniform sampler2D uLut;
uniform vec2 uSize;
uniform float uScale;
uniform float uBypass;
uniform float uMotion;
uniform float uTransition;
uniform float uProgress;
uniform float uOutMotion;
uniform float uHasLut;
uniform float uLutSize;
uniform float uBloom;
uniform float uLeak;
uniform float uVignette;
uniform float uGrain;
uniform float uGrainCell;
uniform vec2 uGrainOffset;
uniform float uExposure;
uniform float uFxLeak;
uniform float uFxLeakPos;
uniform float uGlitter;
uniform vec3 uGlitterSeed;
uniform float uTracking;
uniform vec3 uBand0;
uniform vec3 uBand1;
uniform vec3 uBand2;
uniform float uChroma;
uniform vec3 uCamera;
uniform float uFilm;
uniform vec3 uFilmGrain;
uniform vec2 uFilmFrame;
uniform vec2 uHalation;
uniform float uDust;
uniform vec4 uLeakShape;
uniform float uLeakEdge;
uniform vec3 uGlass;
uniform vec4 uTape;
uniform float uTapeNoise;
uniform vec3 uMist;
uniform vec3 uGlow;
uniform vec3 uGlowTint;
uniform vec2 uVeil;
uniform vec3 uVeilTint;
uniform float uSpectrum;
uniform float uGel;
uniform vec3 uGelLeft;
uniform vec3 uGelRight;
uniform vec3 uTube;

float hash12(vec2 p) {
  vec3 p3 = fract(vec3(p.xyx) * 0.1031);
  p3 += dot(p3, p3.yzx + 33.33);
  return fract((p3.x + p3.y) * p3.z);
}

vec3 incoming(vec2 uv) {
  vec2 q = 0.5 + (uv - 0.5) / uMotion;
  return texture2D(uTex, clamp(q, 0.0, 1.0)).rgb;
}

vec3 outgoing(vec2 uv) {
  vec2 q = clamp(0.5 + (uv - 0.5) / uOutMotion, 0.0, 1.0);
  return texture2D(uOutgoing, vec2(q.x, 1.0 - q.y)).rgb;
}

// Each frame is read in one place only, so the compiled shader stays small.
vec3 picture(vec2 uv) {
  if (uTransition < 0.5) return incoming(uv);
  float p = uProgress;
  float k = p;
  vec2 into = uv;
  vec2 from = uv;
  if (uTransition > 3.5) {
    from = 0.5 + (uv - 0.5) / (1.0 + 0.25 * p);
  } else if (uTransition > 2.5) {
    float e = p * p * (3.0 - 2.0 * p);
    k = step(1.0 - e, uv.x);
    into.x = uv.x - (1.0 - e);
    from.x = uv.x + e;
  }
  vec3 a = outgoing(from);
  vec3 b = incoming(into);
  if (uTransition > 1.5 && uTransition < 2.5) return a * max(0.0, 1.0 - p * 2.0) + b * max(0.0, p * 2.0 - 1.0);
  return mix(a, b, k);
}

vec3 lut(vec3 c) {
  float n = uLutSize;
  vec3 s = clamp(c, 0.0, 1.0) * (n - 1.0);
  float b0 = floor(s.b);
  float b1 = min(b0 + 1.0, n - 1.0);
  vec2 rg = s.rg + 0.5;
  vec3 c0 = texture2D(uLut, vec2((b0 * n + rg.x) / (n * n), rg.y / n)).rgb;
  vec3 c1 = texture2D(uLut, vec2((b1 * n + rg.x) / (n * n), rg.y / n)).rgb;
  return mix(c0, c1, s.b - b0);
}

float smooth01(float t) {
  float x = clamp(t, 0.0, 1.0);
  return x * x * (3.0 - 2.0 * x);
}

// Where the picture at uv comes from once the facets have moved it.
vec2 facetAt(vec2 uv) {
  if (uGlass.z <= 0.0) return uv;
  vec2 d = uv * 2.0 - 1.0;
  float a = (floor(atan(d.y, d.x) / 1.0471976) + 0.5) * 1.0471976;
  vec2 n = vec2(cos(a), sin(a));
  return uv - n * 0.30 * uGlass.z * step(0.76, dot(d, n));
}

// The picture through the look's glass: pale copies or facets, and drifting colours.
vec3 throughGlass(vec2 uv) {
  if (dot(uGlass, vec3(1.0)) <= 0.0) return picture(clamp(uv, 0.0, 1.0));
  vec2 d = uv * 2.0 - 1.0;
  // A second and a third place are read besides the point itself.
  vec2 g = vec2(0.050, -0.012) * max(uSize.x, uSize.y) / uSize;
  float share = uGlass.y * (0.22 + 0.38 * smooth01((length(d) - 0.15) / 0.65));
  vec3 c = vec3(0.0);
  vec3 most = vec3(0.0);
  vec3 sum = vec3(0.0);
  for (int i = 0; i < 3; i++) {
    if (i > 0 && uGlass.y <= 0.0) break;
    vec2 at = facetAt(i == 0 ? uv : (i == 1 ? uv - g : uv + g));
    vec3 s = vec3(0.0);
    for (int ch = 0; ch < 3; ch++) {
      float grow = 1.0 + (2.0 - float(ch)) * 0.022 * uGlass.x;
      vec3 one = picture(clamp(0.5 + (at - 0.5) / grow, 0.0, 1.0));
      if (ch == 0) s.r = one.r;
      else if (ch == 1) s.g = one.g;
      else s.b = one.b;
    }
    most = max(most, s);
    if (i == 0) c = s;
    else sum += s;
  }
  return uGlass.y > 0.0 ? mix(c, 0.5 * most + 0.25 * sum, share) : c;
}

// How far a badly tracked row slips, as a share of the width. v counts from the top.
float torn(float v) {
  if (v >= 0.80 && v < 0.87) {
    float i = floor((v - 0.80) / 0.07 * 9.0);
    return 0.075 * sin(3.14159 * (i + 0.5) / 9.0) * (0.8 + 0.35 * sin(i * 2.4 + 0.7));
  }
  if (v >= 0.968) return -(0.02 + 0.022 * floor((v - 0.968) / 0.008));
  if (v >= 0.22 && v < 0.228) return 0.018;
  return 0.0;
}

float brightness(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }

// The picture as a tape signal: brightness and colour apart, row by row.
vec3 scene(vec2 uv) {
  if (dot(uTape, vec4(1.0)) <= 0.0) return throughGlass(uv);
  if (uTape.w > 0.0) uv.x = fract(uv.x - torn(1.0 - uv.y) * uTape.w);
  float px = uScale / uSize.x;
  vec3 colour = vec3(0.0);
  float sharp = 0.0;
  float soft = 0.0;
  float late = 0.0;
  // Nine places for the colour, one for the echo and five for the brightness.
  for (int i = 0; i < 15; i++) {
    float k = float(i) - 4.0;
    float x = (k * 0.6 * 17.0 - 10.0) * uTape.x;
    if (i == 9) x = -17.0;
    if (i > 9) x = (float(i) - 12.0) * 2.6;
    vec3 s = picture(vec2(clamp(uv.x + x * px, 0.0, 1.0), uv.y));
    float l = brightness(s);
    if (i < 9) colour += (s - l) * exp(-0.18 * k * k) * 0.2408;
    else if (i == 9) late = l;
    else {
      float w = (float(i) - 12.0) * 0.8667;
      soft += l * exp(-0.5 * w * w) * 0.3547;
      if (i == 12) sharp = l;
    }
  }
  sharp = mix(sharp, soft, 0.25 * uTape.x * uTape.x);
  float l = mix(sharp, late, uTape.z * 0.45);
  l += (sharp - soft) * uTape.y * 1.9;
  return clamp(l + colour, 0.0, 1.0);
}

vec3 screen(vec3 a, vec3 b) { return 1.0 - (1.0 - a) * (1.0 - b); }

float softLight(float b, float s) {
  if (s <= 0.5) return b - (1.0 - 2.0 * s) * b * (1.0 - b);
  float d = b <= 0.25 ? ((16.0 * b - 12.0) * b + 4.0) * b : sqrt(b);
  return b + (2.0 * s - 1.0) * (d - b);
}

vec3 toLinear(vec3 c) {
  return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(0.04045, c));
}

vec3 toEncoded(vec3 c) {
  return mix(c * 12.92, 1.055 * pow(max(c, 0.0), vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c));
}

float lightMask(vec3 linear) {
  return clamp((dot(linear, vec3(0.2126, 0.7152, 0.0722)) - 0.55) / 0.45, 0.0, 1.0);
}

vec3 hash32(vec2 p) {
  vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
  p3 += dot(p3, p3.yxz + 33.33);
  return fract((p3.xxy + p3.yzz) * p3.zyx);
}

// Smooth noise per colour layer, zero mean and about unit variance.
vec3 crystals(vec2 p) {
  vec2 i = floor(p);
  vec2 d = p - i;
  vec3 a = mix(hash32(i), hash32(i + vec2(1.0, 0.0)), d.x);
  vec3 b = mix(hash32(i + vec2(0.0, 1.0)), hash32(i + vec2(1.0, 1.0)), d.x);
  return (mix(a, b, d.y) - 0.5) * 5.2;
}

// Two Gaussian halos gathered along one spiral, turned per pixel so its
// arms disappear into the grain.
vec3 halation(vec2 uv, vec3 own) {
  float near = 0.0;
  float far = 0.0;
  float nearSum = 0.0;
  float farSum = 0.0;
  float turn = hash12(uv * uSize) * 6.2832;
  for (int i = 0; i < 24; i++) {
    float r = (float(i) + 0.5) * 1.8;
    float angle = float(i) * 2.39996 + turn;
    vec2 q = uv + vec2(cos(angle), sin(angle)) * r * uHalation.y / uSize;
    float m = lightMask(toLinear(picture(facetAt(clamp(q, 0.0, 1.0)))));
    float wn = r * exp(-r * r / 50.0);
    float wf = r * exp(-r * r / 800.0);
    near += m * wn;
    far += m * wf;
    nearSum += wn;
    farSum += wf;
  }
  vec3 halo = vec3(1.0, 0.30, 0.05) * (near / nearSum * 0.85) + vec3(1.0, 0.10, 0.02) * (far / farSum * 0.55);
  return clamp(halo * uHalation.x * (1.0 - lightMask(own)), 0.0, 1.0);
}

vec3 filmLeak(vec2 down) {
  float d = uLeakEdge < 0.5 ? 1.0 - down.x : (uLeakEdge < 1.5 ? down.x : (uLeakEdge < 2.5 ? down.y : 1.0 - down.y));
  float t = uLeakEdge < 1.5 ? down.y : down.x;
  float wobble = 0.045 * sin(6.2 * t + uLeakShape.w) + 0.02 * sin(14.0 * t + 2.0 * uLeakShape.w);
  float along = (t - uLeakShape.x) / uLeakShape.y;
  float a = exp(-pow(max(d + wobble, 0.0) / uLeakShape.z, 1.4)) * (0.25 + 0.75 * exp(-along * along)) * uLeak;
  return vec3(min(1.0, a * 1.1), a * a * 0.62, a * a * a * a * 0.30);
}

// Mist, coloured lamps, bloom, lit air and the rainbow band, in linear light.
vec3 air(vec2 uv, vec3 c) {
  vec2 down = vec2(uv.x, 1.0 - uv.y);
  float edge = smooth01((length(uv * 2.0 - 1.0) / 1.41421 - 0.38) / 0.5) * uMist.y;
  float soften = 1.0 - (1.0 - uMist.x) * (1.0 - edge);
  vec3 soft = vec3(0.0);
  vec3 near = vec3(0.0);
  vec3 far = vec3(0.0);
  if (soften > 0.0 || uGlow.x > 0.0) {
    vec3 sums = vec3(0.0);
    vec3 sigma = vec3(max(uMist.z, 0.01), 9.0 * uGlow.y, 38.0 * uGlow.y);
    float reach = 2.4 * max(soften > 0.0 ? sigma.x : 0.0, uGlow.x > 0.0 ? sigma.z : 0.0);
    float turn = hash12(uv * uSize) * 6.2832;
    for (int i = 0; i < 40; i++) {
      // Radii grow faster outwards, so the small blurs get their share of samples.
      float t = (float(i) + 0.5) / 40.0;
      float r = reach * t * t;
      float angle = float(i) * 2.39996 + turn;
      vec2 q = clamp(uv + vec2(cos(angle), sin(angle)) * r / uSize, 0.0, 1.0);
      vec3 s = toLinear(picture(facetAt(q)));
      vec3 w = r * t * exp(-r * r / (2.0 * sigma * sigma));
      vec3 bright = s * clamp((dot(s, vec3(0.2126, 0.7152, 0.0722)) - uGlow.z) / (1.0 - uGlow.z), 0.0, 1.0);
      soft += s * w.x;
      near += bright * w.y;
      far += bright * w.z;
      sums += w;
    }
    soft /= sums.x;
    near /= sums.y;
    far /= sums.z;
  }
  c = mix(c, soft, soften);
  if (uGel > 0.0) {
    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
    vec3 lamp = mix(uGelLeft, uGelRight, smooth01((down.x + 0.18 * (down.y - 0.5) - 0.18) / 0.64));
    c = mix(c, (c + l) * 0.5 * lamp, uGel);
  }
  if (uGlow.x > 0.0) c = screen(min(c, 1.0), min((near * 0.55 + far * 0.65) * uGlow.x * uGlowTint, 1.0));
  if (uVeil.x > 0.0) {
    float k = 1.0;
    if (uVeil.y > 2.5) k = 0.45 + 0.75 * smooth01((length(down - 0.5) - 0.22) / 0.45);
    else if (uVeil.y > 1.5) { vec2 d = (down + vec2(0.12, -0.30)) / vec2(0.55, 0.75); k = 0.22 + exp(-dot(d, d)); }
    else if (uVeil.y > 0.5) k = 0.30 + 0.85 * (1.0 - smooth01(down.y / 0.95));
    c = mix(c, uVeilTint, clamp(uVeil.x * k, 0.0, 1.0));
  }
  if (uSpectrum > 0.0) {
    vec2 d = down - vec2(0.5, 0.86);
    float across = d.x * 0.52 + d.y * 0.854 + 0.10 * d.x * d.x;
    float along = (d.x * 0.854 - d.y * 0.52 + 0.25) / 0.42;
    vec4 q = (vec4(across) - vec4(-0.056, 0.0, 0.056, 0.092)) / vec4(0.042, 0.036, 0.040, 0.032);
    vec4 band = exp(-q * q);
    float flare = 0.12 * exp(-across * across / 0.0676);
    vec3 light = vec3(0.95 * band.x + 0.30 * band.w + flare, 0.62 * band.y + flare * 0.9, 0.95 * band.z + 0.35 * band.w + flare * 1.1);
    c = screen(min(c, 1.0), min(light * uSpectrum * (0.35 + 0.65 * exp(-along * along)), 1.0));
  }
  return c;
}

float grille(float depth, float dark) { return (1.0 - depth * dark) / (1.0 - depth * 0.42); }

// Lines and stripes of a picture tube.
vec3 tube(vec2 down) {
  vec3 k = vec3(1.0);
  if (uTube.x > 0.0) k *= grille(uTube.x, 0.5 + 0.5 * cos(6.2832 * down.y * 150.0));
  if (uTube.y > 0.0) {
    float x = down.x * 150.0 * uSize.x / uSize.y;
    k *= vec3(
      grille(uTube.y, 0.5 - 0.5 * cos(6.2832 * fract(x))),
      grille(uTube.y, 0.5 - 0.5 * cos(6.2832 * fract(x - 0.33333))),
      grille(uTube.y, 0.5 - 0.5 * cos(6.2832 * fract(x - 0.66667)))
    );
  }
  return k;
}

// White dashes of a tape signal, new on every film frame.
float dashes(vec2 px) {
  float row = floor(px.y / max(2.0 * uScale, 1.0));
  float v = px.y / uSize.y;
  float often = v > 0.79 && v < 0.88 ? 1.4 : (v > 0.965 ? 2.0 : 0.02);
  float total = 0.0;
  for (int i = 0; i < 2; i++) {
    vec3 h = hash32(vec2(row, float(i) * 7.0) + uFilmFrame);
    if (h.x > often * 0.5 * uTapeNoise) continue;
    float span = (5.0 + 75.0 * h.y * h.y) * uScale;
    float d = px.x - h.z * uSize.x;
    if (d >= 0.0 && d < span) total = max(total, (0.25 + 0.65 * fract(h.x * 91.7)) * (1.0 - d / span));
  }
  return total;
}

float inFrame(vec2 down) {
  if (uTube.z < 0.5) return 1.0;
  if (uTube.z < 1.5) return smooth01((min(down.x, 1.0 - down.x) - 0.022) * uSize.x / max(1.0, 0.004 * uSize.x) + 0.5);
  vec2 p = abs(down - 0.5) * 2.0;
  float side = min(uSize.x, uSize.y) * 0.5;
  float r = 0.16 * side;
  vec2 q = p * uSize * 0.5 - (uSize * 0.5 * (1.0 - 0.012 * p.yx * p.yx) - 0.012 * side - r);
  float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
  return smooth01(0.5 - d / max(1.0, 0.012 * side));
}

float specks(vec2 px) {
  float g = 60.0 * uScale;
  vec2 cell = floor(px / g);
  vec3 h = hash32(cell + uFilmFrame);
  if (h.x > 0.12 * uDust) return 0.0;
  vec3 k = hash32(cell + uFilmFrame + 41.7);
  float r = max(0.5, (0.5 + 1.7 * h.y * h.y * h.y) * uScale);
  vec2 centre = (cell + 0.1 + 0.8 * k.xy) * g;
  return clamp(r + 0.5 - length(px - centre), 0.0, 1.0) * (0.35 + 0.65 * k.z);
}

// The film pipeline: light first, then grain, the film's response, and dust.
vec3 developed(vec2 uv) {
  vec3 c = scene(uv);
  vec2 down = vec2(uv.x, 1.0 - uv.y);
  vec2 px = down * uSize;
  if (uBloom > 0.0) {
    float l = dot(c, vec3(0.2125, 0.7154, 0.0721));
    c = screen(c, vec3(clamp(max(0.0, (l - 0.55) / 0.45) * uBloom * 0.5, 0.0, 1.0)));
  }
  vec3 e = toLinear(clamp(c, 0.0, 1.0));
  if (uVignette > 0.0) {
    vec2 d = px - uSize * 0.5;
    float k = 1.0 + 1.1 * uVignette * dot(d, d) / dot(uSize * 0.5, uSize * 0.5);
    e /= k * k;
  }
  if (uLeak > 0.0) e = screen(e, filmLeak(down));
  e = air(uv, e);
  if (uHalation.x > 0.0) e = screen(e, halation(uv, e));
  c = toEncoded(clamp(e, 0.0, 1.0));
  if (uGrain > 0.0) {
    vec3 n = crystals(px / uFilmGrain.z + uFilmFrame);
    vec3 m = clamp(0.5 + n.g * uFilmGrain.x + n * uFilmGrain.y, 0.0, 1.0);
    c = vec3(softLight(c.r, m.r), softLight(c.g, m.g), softLight(c.b, m.b));
  }
  c = lut(c);
  if (uDust > 0.0) c = mix(c, vec3(0.97, 0.95, 0.90), specks(px) * 0.8);
  c = min(c * tube(down), 1.0);
  if (uTapeNoise > 0.0) c = mix(c, vec3(0.96), dashes(px));
  return clamp(c, 0.0, 1.0) * inFrame(down);
}

vec3 graded(vec2 uv) {
  if (uFilm > 0.5) return developed(uv);
  vec3 c = picture(uv);
  if (uHasLut > 0.5) c = lut(c);
  vec2 px = vec2(uv.x, 1.0 - uv.y) * uSize;
  if (uBloom > 0.0) {
    float l = dot(c, vec3(0.2125, 0.7154, 0.0721));
    c = screen(c, vec3(clamp(max(0.0, (l - 0.55) / 0.45) * uBloom * 0.5, 0.0, 1.0)));
  }
  if (uLeak > 0.0) {
    float radius = max(uSize.x, uSize.y) * 0.75;
    float t = clamp(length(vec2(uSize.x - px.x, px.y)) / radius, 0.0, 1.0);
    float a = uLeak * 0.75 * (1.0 - t);
    c = screen(c, vec3(1.0, 0.55 - 0.15 * t, 0.25 - 0.05 * t) * a);
  }
  if (uVignette != 0.0) {
    float radius = length(uSize) * 0.42;
    float e = smoothstep(radius * 0.4, radius * 1.6, length(px - uSize * 0.5));
    if (uVignette > 0.0) c *= max(0.0, 1.0 - uVignette * e);
    else c += (1.0 - c) * (-uVignette * e);
  }
  if (uGrain > 0.0) {
    vec2 cell = floor(px / uGrainCell) + uGrainOffset;
    float m = 0.5 - uGrain / 2.0 + uGrain * hash12(cell);
    c = vec3(softLight(c.r, m), softLight(c.g, m), softLight(c.b, m));
  }
  return clamp(c, 0.0, 1.0);
}

float slip(vec3 band, float y, float x) {
  if (band.z != 0.0 && y >= band.x && y < band.y) return x - band.z;
  return x;
}

vec3 sparkle(vec2 px) {
  float g = 12.0 * uScale;
  vec2 cell = floor(px / g);
  float density = 0.08 + 0.10 * uGlitter;
  float total = 0.0;
  for (int j = -1; j <= 1; j++) {
    for (int i = -1; i <= 1; i++) {
      vec2 c = cell + vec2(float(i), float(j));
      vec2 k = c + uGlitterSeed.xy;
      if (hash12(k) < 1.0 - density) continue;
      vec2 pos = (c + vec2(hash12(k + 17.1), hash12(k + 31.7))) * g;
      float v = hash12(k + uGlitterSeed.z + 5.3);
      vec2 d = px - pos;
      float r2 = dot(d, d);
      float s = uScale;
      float core = exp(-r2 / (2.0 * 0.64 * s * s));
      float glow = 0.6 * exp(-r2 / (8.0 * s * s));
      float sx = exp(-d.y * d.y / (0.72 * s * s)) * max(0.0, 1.0 - abs(d.x) / (5.0 * s));
      float sy = exp(-d.x * d.x / (0.72 * s * s)) * max(0.0, 1.0 - abs(d.y) / (5.0 * s));
      total += v * (core + glow + 0.5 * (sx + sy));
    }
  }
  return vec3(0.957, 0.890, 0.749) * min(total, 1.0);
}

void main() {
  vec2 uv = vTexCoord;
  if (uBypass > 0.5) {
    gl_FragColor = texture2D(uTex, uv);
    return;
  }
  // Handheld and pulse: zoom about the centre, then shift (offsets are y down).
  vec2 down = vec2(uv.x, 1.0 - uv.y);
  down = 0.5 + (down - 0.5 - uCamera.xy) / uCamera.z;
  vec2 p = vec2(down.x, 1.0 - down.y);

  vec3 c;
  if (uTracking > 0.0) {
    p.x = slip(uBand0, p.y, slip(uBand1, p.y, slip(uBand2, p.y, p.x)));
  }
  // Tape tracking pulls red and blue apart, so the picture is graded three times.
  for (int i = 0; i < 3; i++) {
    if (uTracking <= 0.0 && i > 0) break;
    float side = i == 1 ? -uChroma : (i == 2 ? uChroma : 0.0);
    vec3 g = graded(clamp(p + vec2(uTracking > 0.0 ? side : 0.0, 0.0), 0.0, 1.0));
    if (i == 0) c = g;
    else if (i == 1) c.r = g.r;
    else c.b = g.b;
  }

  vec2 px = vec2(uv.x, 1.0 - uv.y) * uSize;
  if (uExposure != 1.0) c = pow(pow(c, vec3(2.2)) * uExposure, vec3(1.0 / 2.2));
  if (uFxLeak > 0.0) {
    vec2 centre = vec2(uFxLeakPos * uSize.x, uSize.y * 0.04);
    float radius = uSize.x * 0.8;
    float d = length(px - centre);
    float tr = clamp((d - 0.15 * radius) / (0.85 * radius), 0.0, 1.0);
    float roseA = uFxLeak * 0.7 * (1.0 - tr);
    float ta = clamp(d / (0.55 * radius), 0.0, 1.0);
    float amberA = uFxLeak * (1.0 - ta);
    vec3 amber = mix(vec3(1.0, 0.66, 0.3), vec3(1.0, 0.55, 0.35), ta) * amberA;
    vec3 leak = amber + vec3(1.0, 0.42, 0.5) * roseA * (1.0 - amberA);
    c = screen(c, clamp(leak, 0.0, 1.0));
  }
  if (uGlitter > 0.0) c = screen(c, sparkle(px) * uGlitter);
  gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
"""
    }
}
