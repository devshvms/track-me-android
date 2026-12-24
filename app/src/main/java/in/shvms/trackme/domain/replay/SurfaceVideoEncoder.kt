package `in`.shvms.trackme.domain.replay

import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.view.Surface
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/**
 * What the shared H.264 encoder is asked to produce.
 *
 * [explicitTimestamps] decides where each frame's presentation time comes from:
 * - `false`: the input Surface stamps every frame with the time it was posted. This is how the
 *   ride replay has always encoded, so its output is unchanged by the extraction (TASK-464).
 * - `true`: frame `n` is stamped `n / fps` seconds. A recap (SCOPE_1.9.8 §13) must last exactly its
 *   planned length however fast or slow the phone renders, so it uses this.
 */
internal data class VideoEncoderSpec(
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitRate: Int,
    val iFrameIntervalSeconds: Int = 1,
    val explicitTimestamps: Boolean = false,
    val hardwareCanvas: Boolean = false,
) {
    init {
        require(width > 0 && height > 0) { "Video dimensions must be positive" }
        require(fps in 1..60) { "Video fps must be between 1 and 60" }
        require(bitRate > 0) { "Video bit rate must be positive" }
    }
}

/** Presentation time of frame [frame] at [fps], in microseconds. */
internal fun presentationTimeUsForFrame(frame: Int, fps: Int): Long {
    require(frame >= 0) { "Frame index must not be negative" }
    require(fps > 0) { "fps must be positive" }
    return frame * 1_000_000L / fps
}

/**
 * Encodes [frameCount] frames, each drawn by [drawFrame] on the encoder's input Surface, into an
 * MP4 at [output]. Shared by the ride replay ([MediaCodecReplayExporter]) and the recap video.
 *
 * The caller owns [output]: on failure or cancellation it deletes the partial file.
 */
internal suspend fun encodeSurfaceVideo(
    output: File,
    spec: VideoEncoderSpec,
    frameCount: Int,
    onProgress: (Float) -> Unit = {},
    drawFrame: (canvas: Canvas, frame: Int) -> Unit,
) {
    require(frameCount > 0) { "At least one frame is required" }
    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, spec.width, spec.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, spec.bitRate)
        setInteger(MediaFormat.KEY_FRAME_RATE, spec.fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, spec.iFrameIntervalSeconds)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    var inputSurface: Surface? = null
    var muxerStarted = false
    var trackIndex = -1
    var samplesWritten = 0
    try {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = codec.createInputSurface()
        codec.start()

        fun drain(endOfStream: Boolean) {
            if (endOfStream) codec.signalEndOfInputStream()
            val info = MediaCodec.BufferInfo()
            while (true) {
                when (val index = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!muxerStarted) { "Encoder format changed twice" }
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    // INFO_OUTPUT_BUFFERS_CHANGED is deprecated and never returned since API 21
                    // (minSdk is 24); a negative index falls through here and is re-polled.
                    else -> if (index >= 0) {
                        if (info.size > 0 && muxerStarted) {
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (spec.explicitTimestamps && !isConfig) {
                                // The AVC encoders TrackMe targets emit no B-frames, so output
                                // order is frame order and the n-th sample is frame n.
                                info.presentationTimeUs = presentationTimeUsForFrame(samplesWritten, spec.fps)
                            }
                            codec.getOutputBuffer(index)?.let { buffer ->
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIndex, buffer, info)
                            }
                            if (!isConfig) samplesWritten++
                        }
                        codec.releaseOutputBuffer(index, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                    }
                }
            }
        }

        repeat(frameCount) { frame ->
            coroutineContext.ensureActive()
            val surface = inputSurface!!
            val canvas = if (spec.hardwareCanvas) surface.lockHardwareCanvas() else surface.lockCanvas(null)
            try {
                drawFrame(canvas, frame)
            } finally {
                surface.unlockCanvasAndPost(canvas)
            }
            drain(false)
            onProgress((frame + 1).toFloat() / frameCount)
        }
        drain(true)
    } finally {
        inputSurface?.release()
        runCatching { codec.stop() }
        codec.release()
        if (muxerStarted) runCatching { muxer.stop() }
        muxer.release()
    }
}
