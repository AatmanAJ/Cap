package so.cap.mobile.features.studio

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import java.io.File
import kotlin.math.roundToLong
import so.cap.kit.ColourFix
import so.cap.kit.ExportFrame
import so.cap.kit.HiddenArea
import so.cap.kit.HideCover
import so.cap.kit.Hiding
import so.cap.kit.SampleTimes
import so.cap.kit.StudioProject
import so.cap.kit.onWholeFrames

/**
 * Hides a project's private areas. It belongs first in the chain, on the recording's own pixels, so
 * zooming, framing and the background all happen to an already covered picture.
 */
@OptIn(UnstableApi::class)
internal class HideEffect(
    private val colours: () -> ColourFix?,
    private val covers: (timeUs: Long) -> List<HideCover>,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram =
        HideProgram(useHdr, colours(), covers)
}

/**
 * Hides a project's private areas in an export. What is covered depends only on which recorded
 * picture is on show, so cuts, clip speed and pictures drawn again can't move a cover off it.
 */
internal class HiddenPictures
private constructor(private val areas: List<HiddenArea>, private val samples: SampleTimes) :
    PictureEffect {
    private val shader = HideShader()

    private fun covers(shot: ExportFrame): List<HideCover> {
        val time = samples.times[shot.screen] / 1_000_000.0
        return Hiding.covers(areas, time, time)
    }

    override fun active(shot: ExportFrame): Boolean = covers(shot).isNotEmpty()

    override fun draw(picture: Int, width: Int, height: Int, shot: ExportFrame) {
        shader.draw(picture, width, height, false, covers(shot))
    }

    override fun release() = shader.release()

    companion object {
        fun of(project: StudioProject, samples: SampleTimes): HiddenPictures? {
            if (project.hidden.isEmpty()) return null
            return HiddenPictures(project.hidden.onWholeFrames(samples), samples)
        }
    }
}

internal fun List<HiddenArea>.onWholeFrames(samples: SampleTimes): List<HiddenArea> =
    onWholeFrames { time ->
        samples.times[samples.showing((time * 1_000_000).roundToLong())] / 1_000_000.0
    }

/** The recorded frames each area has to cover, down to the one already on show when it starts. */
internal fun List<HiddenArea>.onWholeFrames(screen: File): List<HiddenArea> =
    if (isEmpty()) this else FrameTimes.open(screen).use { times -> onWholeFrames(times::shownAt) }

@OptIn(UnstableApi::class)
private class HideProgram(
    useHdr: Boolean,
    colours: ColourFix?,
    private val covers: (Long) -> List<HideCover>,
) : BaseGlShaderProgram(useHdr, 1) {
    private val fixed: FixedPicture?
    private val shader =
        try {
            fixed = colours?.let(::FixedPicture)
            HideShader()
        } catch (failure: GlUtil.GlException) {
            throw VideoFrameProcessingException(failure)
        }
    private var width = 0
    private var height = 0

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val picture = fixed?.of(inputTexId, width, height) ?: inputTexId
            shader.draw(picture, width, height, false, covers(presentationTimeUs))
        } catch (failure: GlUtil.GlException) {
            throw VideoFrameProcessingException(failure, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            fixed?.release()
            shader.release()
        } catch (failure: GlUtil.GlException) {
            throw VideoFrameProcessingException(failure)
        }
    }
}

/** The playing picture with its colours put right, for phones that read them wrongly. */
@OptIn(UnstableApi::class)
private class FixedPicture(private val fix: ColourFix) {
    private val program =
        GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
        }
    private var size = Size.UNKNOWN
    private var texture = 0
    private var target = 0

    fun of(picture: Int, width: Int, height: Int): Int {
        val bound = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, bound, 0)
        if (size != Size(width, height)) {
            delete()
            texture = GlUtil.createTexture(width, height, false)
            target = GlUtil.createFboForTexture(texture)
            size = Size(width, height)
        }
        GlUtil.focusFramebufferUsingCurrentContext(target, width, height)
        program.use()
        program.setSamplerTexIdUniform("uPicture", picture, 0)
        program.setFloatsUniform("uFix", fix.columns)
        program.setFloatsUniform("uShift", fix.shift)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.focusFramebufferUsingCurrentContext(bound[0], width, height)
        return texture
    }

    fun release() {
        program.delete()
        delete()
    }

    private fun delete() {
        if (size == Size.UNKNOWN) return
        GlUtil.deleteFbo(target)
        GlUtil.deleteTexture(texture)
    }

    private companion object {
        const val VERTEX =
            """
attribute vec4 aFramePosition;
varying highp vec2 vAt;
void main() {
  gl_Position = aFramePosition;
  vAt = aFramePosition.xy * 0.5 + 0.5;
}
"""

        const val FRAGMENT =
            """
precision highp float;
uniform sampler2D uPicture;
uniform mat3 uFix;
uniform vec3 uShift;
varying highp vec2 vAt;
void main() {
  gl_FragColor = vec4(uFix * texture2D(uPicture, vAt).rgb + uShift, 1.0);
}
"""
    }
}
