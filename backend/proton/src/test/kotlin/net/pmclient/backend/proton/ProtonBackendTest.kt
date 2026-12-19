package net.pmclient.backend.proton

import app.k9mail.backend.testing.InMemoryBackendStorage
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsOnly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isTrue
import assertk.assertions.prop
import com.fsck.k9.backend.api.FolderInfo
import com.fsck.k9.backend.api.updateFolders
import com.fsck.k9.mail.FolderType
import com.fsck.k9.mail.MessageDownloadState
import com.fsck.k9.mail.internet.BinaryTempFileBody
import com.fsck.k9.mail.internet.MimeMessage
import java.io.File
import java.io.IOException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.test.runTest
import net.thunderbird.components.core.logging.testing.TestLogger
import net.thunderbird.core.common.exception.MessagingException
import net.thunderbird.core.common.mail.Flag
import org.junit.Before
import org.junit.Test

class ProtonBackendTest {
    private val storage = InMemoryBackendStorage(TestLogger())
    private val engine = FakeProtonEngine()
    private val cipher = FakeSessionCipher()
    private val pendingSessions = PendingSessions()
    private val testSubject = backend(engine)

    @Before
    fun setUp() {
        BinaryTempFileBody.setTempDirectory(File(System.getProperty("java.io.tmpdir")))
        storeSession("s1")
        storage.updateFolders {
            createFolders(
                listOf(
                    FolderInfo(INBOX, "Inbox", FolderType.INBOX),
                    FolderInfo(TRASH, "Trash", FolderType.TRASH),
                ),
            )
        }
    }

    @Test
    fun setFlagSeenCallsSetRead() {
        testSubject.setFlag(INBOX, listOf("m1"), Flag.SEEN, true)

        assertThat(mutations()).containsExactly("setRead [m1] true")
    }

    @Test
    fun setFlagFlaggedCallsSetStarred() {
        testSubject.setFlag(INBOX, listOf("m1", "m2"), Flag.FLAGGED, false)

        assertThat(mutations()).containsExactly("setStarred [m1, m2] false")
    }

    @Test
    fun setFlagOtherFlagIgnored() {
        testSubject.setFlag(INBOX, listOf("m1"), Flag.ANSWERED, true)

        assertThat(mutations()).isEmpty()
    }

    @Test
    fun moveReturnsSameIds() {
        val result = testSubject.moveMessages(INBOX, ARCHIVE, listOf("m1", "m2"))

        assertThat(result).isEqualTo(mapOf("m1" to "m1", "m2" to "m2"))
        assertThat(mutations()).containsExactly("move [m1, m2] $INBOX $ARCHIVE")
    }

    @Test
    fun moveAndMarkAsRead() {
        val result = testSubject.moveMessagesAndMarkAsRead(INBOX, ARCHIVE, listOf("m1"))

        assertThat(result).isEqualTo(mapOf("m1" to "m1"))
        assertThat(mutations()).containsExactly("move [m1] $INBOX $ARCHIVE", "setRead [m1] true")
    }

    @Test
    fun deleteCallsDelete() {
        testSubject.deleteMessages(TRASH, listOf("m1"))

        assertThat(mutations()).containsExactly("delete [m1]")
    }

    @Test
    fun deleteAllMessagesDeletesEveryRemoteMessageOfTheFolder() {
        engine.messages[TRASH] = listOf(meta("m1"), meta("m2"))

        testSubject.deleteAllMessages(TRASH)

        assertThat(engine.lastListLimit).isEqualTo(Int.MAX_VALUE)
        assertThat(mutations()).containsExactly("delete [m1, m2]")
    }

    @Test
    fun markAllAsReadMarksUnreadMessagesOnTheServer() = runTest {
        // m3 is older than the local window: only the server knows it.
        saveLocal("m1")
        engine.messages[INBOX] = listOf(meta("m1"), meta("m2", unread = false), meta("m3"))

        testSubject.markAllAsRead(INBOX)

        assertThat(engine.lastListLimit).isEqualTo(Int.MAX_VALUE)
        assertThat(mutations()).containsExactly("setRead [m1, m3] true")
    }

    @Test
    fun markAllAsReadWithNothingUnreadMakesNoCall() {
        engine.messages[INBOX] = listOf(meta("m1", unread = false))

        testSubject.markAllAsRead(INBOX)

        assertThat(mutations()).isEmpty()
    }

    @Test
    fun downloadCompleteMessageSavesFullAndKeepsLocalFlags() = runTest {
        saveLocal("m1", Flag.SEEN, Flag.FLAGGED)
        engine.rfc822["m1"] = rfc822("m1")

        testSubject.downloadCompleteMessage(INBOX, "m1")

        val flags = storage.getFolder(INBOX).getMessageFlags("m1")
        assertThat(flags).containsOnly(Flag.SEEN, Flag.FLAGGED, Flag.X_DOWNLOADED_FULL)
    }

    @Test
    fun networkErrorOnMutationIsRetryable() {
        engine.mutationError = IOException("PMNET: offline")

        assertFailure { testSubject.setFlag(INBOX, listOf("m1"), Flag.SEEN, true) }
            .isInstanceOf<MessagingException>()
            .prop(MessagingException::isPermanentFailure).isFalse()
    }

    @Test
    fun sessionErrorOnMutationIsRetryable() {
        storeSession("revoked")
        engine.resumeError = ProtonAuthException("PMAUTH: refresh rejected")

        assertFailure { testSubject.moveMessages(INBOX, ARCHIVE, listOf("m1")) }
            .isInstanceOf<MessagingException>()
            .prop(MessagingException::isPermanentFailure).isFalse()
    }

    @Test
    fun cipherErrorOnMutationIsRetryable() {
        // Resuming rotates the session, persisting the new one fails in the cipher.
        engine.rotateOnResume = "s2"
        cipher.failEncrypt = true

        assertFailure { testSubject.setFlag(INBOX, listOf("m1"), Flag.SEEN, true) }
            .isInstanceOf<MessagingException>()
            .prop(MessagingException::isPermanentFailure).isFalse()
    }

    @Test
    fun unexpectedEngineErrorIsPermanent() {
        engine.mutationError = IllegalStateException("422 message does not exist")

        assertFailure { testSubject.deleteMessages(TRASH, listOf("m1")) }
            .isInstanceOf<MessagingException>()
            .prop(MessagingException::isPermanentFailure).isTrue()
    }

    @Test
    fun searchFindsNothing() {
        assertThat(testSubject.search(INBOX, "x", null, null, false)).isEmpty()
        assertThat(testSubject.findByMessageId(INBOX, "<m1@example.org>")).isNull()
    }

    @Test
    fun sendMessageFailsPermanently() {
        assertFailure { testSubject.sendMessage(MimeMessage()) }
            .isInstanceOf<MessagingException>()
            .prop(MessagingException::isPermanentFailure).isTrue()
    }

    @Test
    fun capabilities() {
        assertThat(testSubject.supportsFlags).isTrue()
        assertThat(testSubject.supportsMove).isTrue()
        assertThat(testSubject.supportsTrashFolder).isTrue()
        assertThat(testSubject.supportsCopy).isFalse()
        assertThat(testSubject.supportsUpload).isFalse()
        assertThat(testSubject.supportsExpunge).isFalse()
        assertThat(testSubject.isPushCapable).isFalse()
    }

    private fun backend(engine: FakeProtonEngine): ProtonBackend {
        val sessions = ProtonSessionManager(storage, USER, cipher, pendingSessions) { engine }
        return ProtonBackend(storage, sessions, TestLogger())
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun storeSession(json: String) {
        val encrypted = cipher.encrypt(json.encodeToByteArray())
        storage.setExtraString("proton.session", "v1:" + Base64.Default.encode(encrypted))
    }

    /** Engine calls other than session start. */
    private fun mutations() = engine.calls.filterNot { it.startsWith("resume ") || it.startsWith("login ") }

    private suspend fun saveLocal(id: String, vararg flags: Flag) {
        val message = MimeMessage.parseMimeMessage(rfc822(id).inputStream(), false, TestLogger())
        message.uid = id
        for (flag in flags) message.setFlag(flag, true)
        storage.getFolder(INBOX).saveMessage(message, MessageDownloadState.PARTIAL)
    }

    private fun meta(id: String, unread: Boolean = true) =
        ProtonMessageMeta(id, time = 1_764_835_200, unread = unread, starred = false, replied = false)

    private fun rfc822(id: String): ByteArray =
        (
            "From: Sender <sender@example.org>\r\n" +
                "To: user@proton.me\r\n" +
                "Subject: $id\r\n" +
                "Message-ID: <$id@example.org>\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "\r\n" +
                "body of $id\r\n"
            ).toByteArray()

    private companion object {
        const val USER = "user@proton.me"
        const val INBOX = "0"
        const val TRASH = "3"
        const val ARCHIVE = "6"
    }
}
