package app.knotwork.android.data.audio

import android.media.AudioRecord
import app.knotwork.android.domain.services.AudioCaptureStore
import app.knotwork.android.domain.services.RecordingState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit tests for [AudioRecorderImpl] covering normal start/stop capture and the
 * cancel-followed-immediately-by-start serialization contract.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AudioRecorderImplTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `cancelling recording before immediate start waits for release and isolates session`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val appScope = CoroutineScope(SupervisorJob() + testDispatcher)
        val store = mockk<AudioCaptureStore>()
        val files = listOf(File(tempFolder.root, "first.wav"), File(tempFolder.root, "second.wav"))
        val nextFileIndex = AtomicInteger(0)
        coEvery { store.newRecordingFile() } answers { files[nextFileIndex.getAndIncrement()].absolutePath }
        coEvery { store.delete(any()) } answers {
            File(firstArg<String>()).delete()
            Result.success(Unit)
        }

        val firstReadStarted = CountDownLatch(1)
        val releaseFirstRead = CountDownLatch(1)
        val createdRecords = AtomicInteger(0)
        val releasedRecords = AtomicInteger(0)

        val firstRecord = fakeAudioRecord(
            onRead = { buffer ->
                firstReadStarted.countDown()
                releaseFirstRead.await(5, TimeUnit.SECONDS)
                buffer.size
            },
            onRelease = { releasedRecords.incrementAndGet() },
        )
        val secondRecord = fakeAudioRecord(
            onRead = { buffer -> buffer.size.coerceAtMost(64) },
            onRelease = { releasedRecords.incrementAndGet() },
        )
        val recorder = AudioRecorderImpl(
            audioCaptureStore = store,
            scope = appScope,
            ioDispatcher = Dispatchers.IO,
            audioRecordFactory = {
                if (createdRecords.getAndIncrement() == 0) firstRecord else secondRecord
            },
        )

        try {
            recorder.start(maxDurationSec = 10)
            advanceUntilIdle()
            assertTrue("first AudioRecord did not enter read loop", firstReadStarted.await(5, TimeUnit.SECONDS))

            recorder.cancel()
            assertEquals(RecordingState.Idle, recorder.state.value)

            // Immediately start the next take while the first read is still blocked.
            val restartDeferred = async { recorder.start(maxDurationSec = 10) }
            advanceUntilIdle()
            assertEquals("second AudioRecord must wait for first release", 1, createdRecords.get())

            // Unblock the retiring capture: it must release and clean up without emitting Finished(first.wav).
            releaseFirstRead.countDown()
            val deadline = System.currentTimeMillis() + 5_000L
            while (createdRecords.get() < 2 && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
                advanceUntilIdle()
            }
            restartDeferred.await()

            assertEquals(2, createdRecords.get())
            assertTrue(recorder.state.value is RecordingState.Recording)

            val secondPath = recorder.stop()
            assertEquals(files[1].absolutePath, secondPath)
            assertEquals(RecordingState.Finished(files[1].absolutePath), recorder.state.value)
            coVerify(exactly = 1) { store.delete(files[0].absolutePath) }
            assertEquals(2, releasedRecords.get())
        } finally {
            releaseFirstRead.countDown()
            appScope.cancel()
        }
    }

    private fun fakeAudioRecord(onRead: (ByteArray) -> Int, onRelease: () -> Unit): AudioRecord {
        val record = mockk<AudioRecord>(relaxed = true)
        every { record.state } returns AudioRecord.STATE_INITIALIZED
        every { record.read(any<ByteArray>(), any(), any()) } answers { onRead(firstArg()) }
        every { record.release() } answers { onRelease() }
        return record
    }
}
