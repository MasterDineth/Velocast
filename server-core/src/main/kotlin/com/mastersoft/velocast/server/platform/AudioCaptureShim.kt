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
    @Suppress("TooGenericExceptionCaught")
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
            buildAudioRecordWithContext(
                format = format,
                attributes = attributes,
                bufferSizeBytes = bufferSizeBytes,
                context = platformContext.asAndroidContext()
            )
        } catch (e: SecurityException) {
            retryWithFallbackContext(format, attributes, bufferSizeBytes, "permission denied", e)
        } catch (e: UnsupportedOperationException) {
            retryWithFallbackContext(format, attributes, bufferSizeBytes, "unsupported", e)
        } catch (e: InvocationTargetException) {
            failUnavailable("AudioRecord reflection invocation failed", e.cause ?: e)
        } catch (e: ReflectiveOperationException) {
            failUnavailable("AudioRecord reflection failed", e)
        } catch (e: RuntimeException) {
            failUnavailable("AudioRecord creation failed (${e.javaClass.simpleName})", e)
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("TooGenericExceptionCaught")
    private fun retryWithFallbackContext(
        format: AudioFormat,
        attributes: AudioAttributes,
        bufferSizeBytes: Int,
        reason: String,
        primaryError: RuntimeException
    ): AudioRecord {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            failUnavailable("Audio capture $reason", primaryError)
        }
        val fallbackPackage = if (platformContext.callerPackage ==
            ShellIdentity.DEFAULT_PACKAGE_NAME
        ) {
            FALLBACK_SHELL_PACKAGE
        } else {
            ShellIdentity.DEFAULT_PACKAGE_NAME
        }
        logger.warn(
            TAG,
            "AudioRecord build $reason for package=${platformContext.callerPackage}; " +
                "retrying with package=$fallbackPackage",
            primaryError
        )
        val fallbackContext = FakeContext(requestedPackageName = fallbackPackage)
        return try {
            buildAudioRecordWithContext(format, attributes, bufferSizeBytes, fallbackContext)
        } catch (e: InvocationTargetException) {
            failUnavailable(
                "Audio capture fallback ($fallbackPackage) reflection failed",
                e.cause ?: e
            )
        } catch (e: ReflectiveOperationException) {
            failUnavailable("Audio capture fallback ($fallbackPackage) reflection failed", e)
        } catch (e: RuntimeException) {
            failUnavailable(
                "Audio capture fallback ($fallbackPackage) failed (${e.javaClass.simpleName})",
                e
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun buildAudioRecordWithContext(
        format: AudioFormat,
        attributes: AudioAttributes,
        bufferSizeBytes: Int,
        context: Context
    ): AudioRecord {
        val builder = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSizeBytes)
        applyBuilderHiddenOptions(builder, attributes, context)
        return builder.build()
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
        attributes: AudioAttributes,
        context: Context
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
            setContext.invoke(builder, context)
        }
    }

    companion object {
        const val MIN_AUDIO_CAPTURE_SDK = Build.VERSION_CODES.R
        private const val FALLBACK_SHELL_PACKAGE = "shell"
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
