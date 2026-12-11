package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.AudioConfig
import com.mastersoft.velocast.protocol.Bye
import com.mastersoft.velocast.protocol.ClipboardMessage
import com.mastersoft.velocast.protocol.CodecConfig
import com.mastersoft.velocast.protocol.ControlPacket
import com.mastersoft.velocast.protocol.DeviceInfo
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.protocol.ErrorMessage
import com.mastersoft.velocast.protocol.FrameFlags
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.PingRttTokenCodec
import com.mastersoft.velocast.protocol.Pong
import com.mastersoft.velocast.protocol.ProtocolException
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.protocol.VideoSize
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal sealed interface SessionEndReason {
    data object CleanBye : SessionEndReason
    data class TerminalFailure(val error: SessionError) : SessionEndReason
    data class RecoverableLoss(val error: SessionError.LinkLost) : SessionEndReason
}

private class LinkLostException(message: String) : IOException(message)

/**
 * Runs the active session loops (2s heartbeats, 6s silence watchdog, inbound frame dispatch)
 * for a single authenticated connection.
 */
internal class ActiveSessionMonitor(
    private val stateHolder: SessionStateHolder,
    private val transport: StreamTransport,
    private val config: SessionConfig,
    private val clock: SessionClock,
    private val frameConsumer: SessionFrameConsumer,
    private val unlockBinding: ActiveUnlockSessionBinding? = null
) {
    private val pingSeq = AtomicInteger(1)
    private val pendingPings = ConcurrentHashMap<Int, Long>()
    private val latestMeasuredRttUs = AtomicLong(-1L)
    private val pingPacket = ControlPacket().apply { type = MessageType.PING }

    suspend fun run(): SessionEndReason {
        val lastInboundMs = AtomicLong(clock.monotonicMillis())
        var endReason: SessionEndReason =
            SessionEndReason.RecoverableLoss(SessionError.LinkLost("Connection ended"))
        try {
            coroutineScope {
                val heartbeatJob = launch { sendHeartbeatsLoop() }
                val watchdogJob = launch { silenceWatchdogLoop(lastInboundMs) }
                endReason = readFramesLoop(this, lastInboundMs)
                heartbeatJob.cancel()
                watchdogJob.cancel()
            }
        } catch (e: LinkLostException) {
            endReason = SessionEndReason.RecoverableLoss(SessionError.LinkLost(e.message))
        } catch (e: ProtocolException) {
            endReason = SessionEndReason.TerminalFailure(
                SessionError.fromErrorCode(e.code, e.message)
            )
        } catch (e: IOException) {
            endReason = SessionEndReason.RecoverableLoss(SessionError.LinkLost(e.message))
        }
        return endReason
    }

    private suspend fun sendHeartbeatsLoop() {
        while (true) {
            delay(config.heartbeatIntervalMs)
            val seq = pingSeq.getAndIncrement()
            val rttUs = latestMeasuredRttUs.get().takeIf { it >= 0L }
            val token = PingRttTokenCodec.encode(seq, rttUs)
            if (pendingPings.size >= MAX_PENDING_PINGS) {
                pendingPings.clear()
            }
            pendingPings[token] = clock.monotonicMicros()
            pingPacket.param = token
            transport.writeControlPacket(pingPacket)
        }
    }

    private suspend fun silenceWatchdogLoop(lastInboundMs: AtomicLong) {
        while (true) {
            val elapsed = clock.monotonicMillis() - lastInboundMs.get()
            val remaining = config.silenceTimeoutMs - elapsed
            if (remaining <= 0L) {
                throw LinkLostException(
                    "No frame or PONG received for ${config.silenceTimeoutMs} ms"
                )
            }
            delay(remaining)
        }
    }

    private suspend fun readFramesLoop(
        scope: CoroutineScope,
        lastInboundMs: AtomicLong
    ): SessionEndReason {
        var result: SessionEndReason? = null
        while (result == null) {
            val frame = transport.readFrame()
            if (frame == null) {
                result = SessionEndReason.RecoverableLoss(SessionError.LinkLost("Stream closed"))
            } else {
                lastInboundMs.set(clock.monotonicMillis())
                result = handleInboundFrame(scope, frame)
            }
        }
        return result
    }

    private fun handleInboundFrame(scope: CoroutineScope, frame: ReceivedFrame): SessionEndReason? =
        when (frame.type) {
            MessageType.PONG -> {
                handlePong(Pong.decode(frame.payload, 0, frame.payloadLength))
                null
            }

            MessageType.DEVICE_INFO -> {
                val info = DeviceInfo.decode(frame.payload, 0, frame.payloadLength)
                frameConsumer.onDeviceInfo(info)
                stateHolder.updateStreaming { it.copy(deviceInfo = info) }
                stateHolder.updatePaused { it.copy(deviceInfo = info) }
                null
            }

            MessageType.VIDEO_SIZE -> {
                val size = VideoSize.decode(frame.payload, 0, frame.payloadLength)
                frameConsumer.onVideoSize(size)
                stateHolder.updateStreaming { it.copy(videoSize = size) }
                stateHolder.updatePaused { it.copy(videoSize = size) }
                null
            }

            MessageType.CONFIG -> {
                val codecConfig = CodecConfig.decode(frame.payload, 0, frame.payloadLength)
                frameConsumer.onCodecConfig(codecConfig, frame.flags)
                null
            }

            MessageType.VIDEO -> {
                frameConsumer.onVideoFrame(frame)
                null
            }

            MessageType.AUDIO -> {
                if ((frame.flags and FrameFlags.CONFIG) != 0) {
                    val audioConfig = AudioConfig.decode(frame.payload, 0, frame.payloadLength)
                    frame.release()
                    frameConsumer.onAudioConfig(audioConfig, frame.flags)
                } else {
                    frameConsumer.onAudioFrame(frame)
                }
                null
            }

            MessageType.STATUS -> {
                handleStatus(scope, Status.decode(frame.payload, 0, frame.payloadLength))
                null
            }

            MessageType.CLIPBOARD -> {
                frameConsumer.onClipboard(
                    ClipboardMessage.decode(frame.payload, 0, frame.payloadLength)
                )
                null
            }

            MessageType.ERROR -> handleErrorFrame(
                ErrorMessage.decode(frame.payload, 0, frame.payloadLength)
            )

            MessageType.BYE -> handleByeFrame(Bye.decode(frame.payload, 0, frame.payloadLength))

            else -> throw ProtocolException(
                ErrorCode.UNEXPECTED_MESSAGE,
                "Unexpected frame type ${frame.type} in session phase"
            )
        }

    private fun handlePong(pong: Pong) {
        val sentAtUs = pendingPings.remove(pong.token)
        val receivedAtUs = clock.monotonicMicros()
        val sentAtMs = sentAtUs?.let { it / MICROS_PER_MILLI }
        val receivedAtMs = receivedAtUs / MICROS_PER_MILLI
        frameConsumer.onPong(pong, sentAtMs, receivedAtMs)
        frameConsumer.onPongMicros(pong, sentAtUs, receivedAtUs)
        if (sentAtUs != null) {
            val rttUs = (receivedAtUs - sentAtUs).coerceAtLeast(0L)
            latestMeasuredRttUs.set(rttUs)
            val rtt = rttUs / MICROS_PER_MILLI
            stateHolder.updateStreaming { it.copy(rttMs = rtt) }
        }
    }

    private fun handleStatus(scope: CoroutineScope, status: Status) {
        frameConsumer.onStatus(status)
        when (status.kind) {
            StatusKind.DISPLAY_POWER -> {
                val powerOn = status.value == 1
                val parsedCaps = StatusCapabilityParser.parseDetail(status.detail)
                stateHolder.updateStreaming { current ->
                    if (parsedCaps.isEmpty()) {
                        current.copy(isDisplayPowerOn = powerOn)
                    } else {
                        val mergedCaps = current.serverCapabilities + parsedCaps
                        val degradedFromSummary = parsedCaps.filterValues { !it }.keys
                        val healthyFromSummary = parsedCaps.filterValues { it }.keys
                        val mergedDegraded =
                            (current.degradedCapabilities - healthyFromSummary) +
                                degradedFromSummary
                        current.copy(
                            isDisplayPowerOn = powerOn,
                            serverCapabilities = mergedCaps,
                            degradedCapabilities = mergedDegraded
                        )
                    }
                }
            }

            StatusKind.SCREEN_OFF -> {
                val screenOff = status.value == 1
                stateHolder.updateStreaming { it.copy(isScreenOff = screenOff) }
            }

            StatusKind.SCREEN_LOCKED -> {
                val locked = status.value == 1
                stateHolder.updateStreaming { it.copy(isScreenLocked = locked) }
                unlockBinding?.onLockStatus(scope, locked)
            }

            StatusKind.BITRATE -> stateHolder.updateStreaming { it.copy(bitrateBps = status.value) }

            StatusKind.FPS -> stateHolder.updateStreaming { it.copy(fps = status.value) }

            StatusKind.DEGRADED -> {
                val capName = status.detail.trim()
                if (capName.isNotEmpty()) {
                    stateHolder.updateStreaming { current ->
                        current.copy(
                            serverCapabilities = current.serverCapabilities + (capName to false),
                            degradedCapabilities = current.degradedCapabilities + capName,
                            audioStatus = if (capName == "audio") {
                                AudioPlaybackStatus.Unavailable
                            } else {
                                current.audioStatus
                            }
                        )
                    }
                }
            }

            StatusKind.ROTATION,
            StatusKind.PAUSED,
            StatusKind.DROPPED_FRAMES -> Unit
        }
    }

    private fun handleErrorFrame(message: ErrorMessage): SessionEndReason? {
        val error = SessionError.fromErrorMessage(message)
        return if (!message.fatal) {
            frameConsumer.onNonFatalError(error)
            stateHolder.updateStreaming { it.copy(nonFatalError = error) }
            null
        } else if (error is SessionError.LinkLost) {
            SessionEndReason.RecoverableLoss(error)
        } else {
            SessionEndReason.TerminalFailure(error)
        }
    }

    private fun handleByeFrame(bye: Bye): SessionEndReason {
        val code = bye.code
        return when {
            code == null -> SessionEndReason.CleanBye
            code == ErrorCode.LINK_LOST -> SessionEndReason.RecoverableLoss(SessionError.LinkLost())
            else -> SessionEndReason.TerminalFailure(SessionError.fromErrorCode(code))
        }
    }

    private companion object {
        const val MAX_PENDING_PINGS = 16
        const val MICROS_PER_MILLI = 1_000L
    }
}

internal object StatusCapabilityParser {
    fun parseDetail(detail: String): Map<String, Boolean> {
        if (detail.isBlank() || !detail.contains('=')) return emptyMap()
        val out = LinkedHashMap<String, Boolean>()
        for (entry in detail.split(',')) {
            val eqIdx = entry.indexOf('=')
            if (eqIdx > 0 && eqIdx < entry.length - 1) {
                val key = entry.substring(0, eqIdx).trim()
                val rawVal = entry.substring(eqIdx + 1).trim()
                val flag = when (rawVal) {
                    "1", "true" -> true
                    "0", "false" -> false
                    else -> null
                }
                if (key.isNotEmpty() && flag != null) {
                    out[key] = flag
                }
            }
        }
        return out
    }
}
