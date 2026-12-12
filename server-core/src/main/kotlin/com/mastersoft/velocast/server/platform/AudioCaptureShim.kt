package com.mastersoft.velocast.server.platform

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import com.mastersoft.velocast.server.Logger
import java.io.Closeable
import java.lang.reflect.InvocationTargetException

/**
 * Thrown when host playback audio capture is unavailable, denied by the OEM/ROM, or unsupported on
 * the current Android API level (`S18B`). Callers must degrade gracefully without breaking video.
 */
class AudioCaptureUnavailableException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/** Streaming PCM audio capture handle backed by `AudioRecord` or a unit-test double. */
interface AudioCaptureSource : Closeable {
    val sampleRateHz: Int
    val channelCount: Int

    fun start()

    /** Reads up to [length] PCM16 bytes into [buffer] at [offset]. Returns bytes read or `<= 0`. */
    fun read(buffer: ByteArray, offset: Int, length: Int): Int
}

/** Factory creating an [AudioCaptureSource] for internal playback capture. */
interface AudioCaptureFactory {
    fun isSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean

    @Throws(AudioCaptureUnavailableException::class)
    fun open(sampleRateHz: Int, channelCount: Int, bufferSizeBytes: Int): AudioCaptureSource
}

/**
 * Hidden-API reflection shim for capturing host playback audio as `com.android.shell` on
 * Android 11+ (API 30+) using `REMOTE_SUBMIX` (`CAPTURE_AUDIO_OUTPUT`).
 */
class ShellAudioCaptureFactory(
    private val platformContext: PlatformContext = FakeContext(),
    private val logger: Logger
) : AudioCaptureFactory {
    override fun isSupported(sdkInt: Int): Boolean = sdkInt >= MIN_AUDIO_CAPTURE_SDK

    @SuppressLint("MissingPermission")
    override fun open(
        sampleRateHz: Int,
        channelCount: Int,
        bufferSizeBytes: Int
    ): AudioCaptureSource {
        if (!isSupported()) {
            failUnavailable(
                "Host audio capture requires Android 11+ (API $MIN_AUDIO_CAPTURE_SDK)"
            )
        }
        val channelMask = if (channelCount == 1) {
            AudioFormat.CHANNEL_IN_MONO
        } else {
            AudioFormat.CHANNEL_IN_STEREO
        }
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRateHz,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            failUnavailable("Unsupported audio format (minBuf=$minBuf)")
        }
        val effectiveBufferSize = maxOf(bufferSizeBytes, minBuf * BUFFER_MULTIPLIER)
        val record = buildShellAudioRecord(
            sampleRateHz = sampleRateHz,
            channelMask = channelMask,
            bufferSizeBytes = effectiveBufferSize
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            failUnavailable("AudioRecord failed to initialize (state=${record.state})")
        }
        logger.info(
            TAG,
            "Opened shell REMOTE_SUBMIX AudioRecord (${sampleRateHz}Hz, ch=$channelCount)"
        )
        return AndroidAudioCaptureSource(record, sampleRateHz, channelCount)
    }

    @SuppressLint("MissingPermission")
    private fun buildShellAudioRecord(
        sampleRateHz: Int,
        channelMask: Int,
        bufferSizeBytes: Int
    ): AudioRecord {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRateHz)
            .setChannelMask(channelMask)
            .build()
        val attributes = buildInternalCaptureAttributes()
        return try {
            val builder = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSizeBytes)
            applyBuilderHiddenOptions(builder, attributes)
            builder.build()
        } catch (e: ReflectiveOperationException) {
            failUnavailable("AudioRecord reflection failed", e)
        } catch (e: SecurityException) {
            failUnavailable("Audio capture permission denied", e)
        } catch (e: UnsupportedOperationException) {
            failUnavailable("Audio capture unsupported on this ROM", e)
        } catch (e: IllegalArgumentException) {
            failUnavailable("AudioRecord rejected parameters", e)
        } catch (e: IllegalStateException) {
            failUnavailable("AudioRecord illegal state", e)
        }
    }

    private fun failUnavailable(message: String, cause: Throwable? = null): Nothing =
        throw AudioCaptureUnavailableException(message, cause)

    private fun buildInternalCaptureAttributes(): AudioAttributes {
        val attrBuilder = AudioAttributes.Builder()
        try {
            val method = AudioAttributes.Builder::class.java.getMethod(
                "setInternalCapturePreset",
                Int::class.javaPrimitiveType
            )
            method.invoke(attrBuilder, MediaRecorder.AudioSource.REMOTE_SUBMIX)
        } catch (e: InvocationTargetException) {
            throw AudioCaptureUnavailableException(
                "setInternalCapturePreset rejected REMOTE_SUBMIX",
                e.cause ?: e
            )
        } catch (e: ReflectiveOperationException) {
            throw AudioCaptureUnavailableException(
                "AudioAttributes.Builder.setInternalCapturePreset unavailable",
                e
            )
        }
        return attrBuilder.build()
    }

    private fun applyBuilderHiddenOptions(
        builder: AudioRecord.Builder,
        attributes: AudioAttributes
    ) {
        val setAttrs = AudioRecord.Builder::class.java.getMethod(
            "setAudioAttributes",
            AudioAttributes::class.java
        )
        setAttrs.invoke(builder, attributes)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val setContext = AudioRecord.Builder::class.java.getMethod(
                "setContext",
                Context::class.java
            )
            setContext.invoke(builder, platformContext.asAndroidContext())
        }
    }

    companion object {
        const val MIN_AUDIO_CAPTURE_SDK = Build.VERSION_CODES.R
        private const val BUFFER_MULTIPLIER = 2
        private const val TAG = "AudioCaptureShim"
    }
}

private class AndroidAudioCaptureSource(
    private val record: AudioRecord,
    override val sampleRateHz: Int,
    override val channelCount: Int
) : AudioCaptureSource {
    override fun start() {
        record.startRecording()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        record.read(buffer, offset, length)

    override fun close() {
        try {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                record.stop()
            }
        } catch (_: IllegalStateException) {
            // Best-effort stop during teardown.
        } finally {
            record.release()
        }
    }
}
