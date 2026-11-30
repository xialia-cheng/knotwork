package app.knotwork.android.data.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.knotwork.android.di.ApplicationScope
import app.knotwork.android.domain.services.AudioCaptureStore
import app.knotwork.android.domain.services.AudioRecorder
import app.knotwork.android.domain.services.RecordingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * [AudioRecorder] backed by the platform [AudioRecord]. Captures 16 kHz mono
 * 16-bit PCM from the mic into a WAV ([WavHeader]) inside the ephemeral
 * [AudioCaptureStore], publishing a ticking elapsed time and auto-stopping at the
 * caller's limit.
 *
 * The mic is opened only after the chat composer's runtime-permission gate, so
 * the [AudioRecord] construction is annotated [SuppressLint] for `MissingPermission`.
 *
 * Each capture owns an isolated [CaptureSession] token so cancelling one
 * capture and immediately calling [start] never races or lets the retiring
 * coroutine clobber the new session's state or open a second [AudioRecord]
 * before the previous hardware handle has released.
 *
 * @property audioCaptureStore allocates the clip path and cleans up on cancel.
 */
@Singleton
class AudioRecorderImpl internal constructor(
    private val audioCaptureStore: AudioCaptureStore,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val audioRecordFactory: (bufferSize: Int) -> AudioRecord,
) : AudioRecorder {

    /** Production Hilt entry point using the platform microphone [AudioRecord]. */
    @Inject
    constructor(
        audioCaptureStore: AudioCaptureStore,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        audioCaptureStore = audioCaptureStore,
        scope = scope,
        ioDispatcher = Dispatchers.IO,
        audioRecordFactory = ::createPlatformAudioRecord,
    )

    private class CaptureSession(val path: String) {
        val stopRequested = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)

        @Volatile
        var job: Job? = null
    }

    private val _state = MutableStateFlow<RecordingState>(RecordingState.Idle)
    override val state: StateFlow<RecordingState> = _state.asStateFlow()

    private val controlMutex = Mutex()
    private val sessionLock = Any()
    private val activeSession = AtomicReference<CaptureSession?>(null)
    private val retiringCleanupJob = AtomicReference<Job?>(null)

    override suspend fun start(maxDurationSec: Int) = controlMutex.withLock {
        if (activeSession.get() != null) return@withLock
        // Wait for any cancelled capture's AudioRecord release and temp-file delete before
        // opening the mic for the next take.
        retiringCleanupJob.getAndSet(null)?.join()
        if (activeSession.get() != null) return@withLock

        val path = audioCaptureStore.newRecordingFile()
        val session = CaptureSession(path)
        synchronized(sessionLock) {
            activeSession.set(session)
            _state.value = RecordingState.Recording(elapsedSec = 0, maxSec = maxDurationSec)
        }
        // Launch outside synchronized so job assignment is visible before completion.
        session.job = scope.launch(ioDispatcher) { captureLoop(session, maxDurationSec) }
    }

    override suspend fun stop(): String? = controlMutex.withLock {
        val session = activeSession.get() ?: return@withLock (_state.value as? RecordingState.Finished)?.path
        session.stopRequested.set(true)
        session.job?.join()
        return@withLock (_state.value as? RecordingState.Finished)?.path?.takeIf { !session.cancelled.get() }
    }

    override fun cancel() {
        val cleanup = synchronized(sessionLock) {
            val previous = activeSession.getAndSet(null)
            _state.value = RecordingState.Idle
            if (previous == null) return
            previous.cancelled.set(true)
            previous.stopRequested.set(true)
            val previousCleanup = retiringCleanupJob.get()
            scope.launch(ioDispatcher, start = CoroutineStart.LAZY) {
                previousCleanup?.join()
                previous.job?.cancel()
                previous.job?.join()
                audioCaptureStore.delete(previous.path)
            }.also { retiringCleanupJob.set(it) }
        }
        cleanup.start()
    }

    private suspend fun captureLoop(session: CaptureSession, maxDurationSec: Int) {
        val minBuffer = AudioRecord.getMinBufferSize(
            WavHeader.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val bufferSize = if (minBuffer > 0) minBuffer else FALLBACK_BUFFER_BYTES
        val record = try {
            audioRecordFactory(bufferSize)
        } catch (e: IllegalArgumentException) {
            Timber.e(e, "Failed to construct AudioRecord")
            failCapture(session)
            return
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            Timber.e("AudioRecord failed to initialize")
            record.release()
            failCapture(session)
            return
        }

        try {
            captureToWav(record, session, maxDurationSec, bufferSize)
            synchronized(sessionLock) {
                if (!session.cancelled.get() && activeSession.compareAndSet(session, null)) {
                    _state.value = RecordingState.Finished(session.path)
                }
            }
        } catch (e: CancellationException) {
            // A cancel() aborts the capture; cleanup deletes the partial file.
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Audio capture failed")
            failCapture(session)
        } finally {
            runCatching { record.stop() }
            record.release()
        }
    }

    @SuppressLint("MissingPermission") // Mic is opened only after the composer permission gate.
    private suspend fun captureToWav(
        record: AudioRecord,
        session: CaptureSession,
        maxDurationSec: Int,
        bufferSize: Int,
    ) {
        record.startRecording()
        val maxBytes = WavHeader.SAMPLE_RATE_HZ * BYTES_PER_SAMPLE * maxDurationSec
        var totalBytes = 0
        var lastSecond = 0
        RandomAccessFile(session.path, "rw").use { file ->
            // Reserve the header; patched with real sizes once capture ends.
            file.write(ByteArray(WavHeader.HEADER_BYTES))
            val buffer = ByteArray(bufferSize)
            while (!session.stopRequested.get() &&
                !session.cancelled.get() &&
                totalBytes < maxBytes &&
                coroutineContext.isActive
            ) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0) {
                    file.write(buffer, 0, read)
                    totalBytes += read
                    val second = totalBytes / (WavHeader.SAMPLE_RATE_HZ * BYTES_PER_SAMPLE)
                    if (second != lastSecond) {
                        lastSecond = second
                        synchronized(sessionLock) {
                            if (!session.cancelled.get() && activeSession.get() === session) {
                                _state.value = RecordingState.Recording(elapsedSec = second, maxSec = maxDurationSec)
                            }
                        }
                    }
                } else if (read < 0) {
                    break
                }
            }
            file.seek(0)
            file.write(WavHeader.build(totalBytes))
        }
    }

    private suspend fun failCapture(session: CaptureSession) {
        audioCaptureStore.delete(session.path)
        synchronized(sessionLock) {
            if (!session.cancelled.get() && activeSession.compareAndSet(session, null)) {
                _state.value = RecordingState.Failed
            }
        }
    }

    private companion object {
        /** Bytes per 16-bit mono PCM sample. */
        const val BYTES_PER_SAMPLE = 2

        /** Fallback capture buffer when the platform min-size query fails. */
        const val FALLBACK_BUFFER_BYTES = 4096

        @SuppressLint("MissingPermission") // Mic is opened only after the composer permission gate.
        fun createPlatformAudioRecord(bufferSize: Int): AudioRecord = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            WavHeader.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize,
        )
    }
}
