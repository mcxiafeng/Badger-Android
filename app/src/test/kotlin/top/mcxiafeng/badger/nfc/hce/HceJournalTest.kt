package top.mcxiafeng.badger.nfc.hce

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.utils.EncryptedPrefs
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HceJournalTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val scope = AccountScope.local(UUID.randomUUID().toString())
    private val alice = BadgerExchangePayload("Alice", "Hello", "https://example.com/alice")
    private val bob = BadgerExchangePayload("Bob", null, null)

    @Before
    fun setUp() {
        mockkObject(EncryptedPrefs)
        every { EncryptedPrefs.open(any(), HcePrefs.ENCRYPTED_PREFS_NAME) } returns
            context.getSharedPreferences("hce-test-${scope.key}", Context.MODE_PRIVATE)
    }

    @After
    fun tearDown() = unmockkObject(EncryptedPrefs)

    @Test
    fun confirmedPutIsIdempotentAfterDismissalAndCannotChangePayload() {
        val first = record("first", alice)
        assertThat(HcePrefs.receive(context, scope, first)).isEqualTo(HcePrefs.Acceptance.ACCEPTED)
        assertThat(HcePrefs.clearPending(context, scope, first.id)).isTrue()
        assertThat(HcePrefs.receive(context, scope, first, allowNew = false)).isEqualTo(HcePrefs.Acceptance.DUPLICATE)
        assertThat(HcePrefs.receive(context, scope, record("new", bob), allowNew = false)).isEqualTo(HcePrefs.Acceptance.UNAVAILABLE)
        assertThat(HcePrefs.receive(context, scope, first.copy(profile = bob))).isEqualTo(HcePrefs.Acceptance.CONFLICT)
        assertThat(HcePrefs.pending(context, scope)).isNull()
    }

    @Test
    fun distinctPendingRecordsStayInOrderAndClearingOnePreservesTheNext() {
        val first = record("first", alice)
        val second = record("second", bob)
        HcePrefs.receive(context, scope, first)
        HcePrefs.receive(context, scope, first.copy(id = "another-id-for-alice"))
        HcePrefs.receive(context, scope, second)
        assertThat(HcePrefs.pending(context, scope)).isEqualTo(first)
        assertThat(HcePrefs.clearPending(context, scope, first.id)).isTrue()
        assertThat(HcePrefs.pending(context, scope)).isEqualTo(second)
        assertThat(HcePrefs.clearPending(context, scope, first.id)).isTrue()
        assertThat(HcePrefs.pending(context, scope)).isEqualTo(second)
    }

    @Test
    fun failedCommitIsNeitherPublishedNorConsideredADuplicate() {
        val backing = EncryptedPrefs.open(context, HcePrefs.ENCRYPTED_PREFS_NAME)
        val storage = object : SharedPreferences by backing {
            override fun edit(): SharedPreferences.Editor {
                val delegate = backing.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                        delegate.putString(key, value)
                        return this
                    }

                    override fun commit(): Boolean {
                        delegate.apply()
                        return false
                    }
                }
            }
        }
        every { EncryptedPrefs.open(any(), HcePrefs.ENCRYPTED_PREFS_NAME) } returns storage

        val first = record("first", alice)
        assertThat(HcePrefs.receive(context, scope, first)).isEqualTo(HcePrefs.Acceptance.UNAVAILABLE)
        assertThat(HcePrefs.pending(context, scope)).isNull()
        every { EncryptedPrefs.open(any(), HcePrefs.ENCRYPTED_PREFS_NAME) } returns backing
        assertThat(HcePrefs.receive(context, scope, first)).isEqualTo(HcePrefs.Acceptance.ACCEPTED)
        assertThat(HcePrefs.pending(context, scope)).isEqualTo(first)
    }

    @Test
    fun sameNameFromDistinctExchangeIdsCanRemainDistinct() {
        val first = record("first", bob)
        val second = record("second", bob)
        HcePrefs.receive(context, scope, first)
        HcePrefs.receive(context, scope, second)
        assertThat(HcePrefs.clearPending(context, scope, first.id)).isTrue()
        assertThat(HcePrefs.pending(context, scope)).isEqualTo(second)
    }

    @Test
    fun legacyGlobalProfileAndPendingCardNeverAppearInAnotherScope() {
        EncryptedPrefs.open(context, HcePrefs.ENCRYPTED_PREFS_NAME).edit()
            .putBoolean("hce_enabled", true)
            .putString("hce_profile_v2", """{"name":"Old"}""")
            .putString("hce_pending_incoming_v2", """{"name":"Old incoming"}""")
            .commit()
        assertThat(HcePrefs.isEnabled(context, scope)).isFalse()
        assertThat(HcePrefs.loadProfile(context, scope)).isNull()
        assertThat(HcePrefs.pending(context, scope)).isNull()
    }

    @Test
    fun receiveAndRetryBelongToTheirAccount() {
        val other = AccountScope.remote("server", "receiver", "generation", "name", "https://example.com")
        val outgoing = HcePrefs.Outgoing(UUID.randomUUID(), checkNotNull(BadgerExchangePayload.serialize(alice)), null)
        HcePrefs.receive(context, scope, record("first", alice))
        assertThat(HcePrefs.saveOutgoing(context, scope, outgoing)).isTrue()
        assertThat(HcePrefs.pending(context, other)).isNull()
        assertThat(HcePrefs.outgoing(context, other)).isNull()
        assertThat(HcePrefs.outgoing(context, scope)?.id).isEqualTo(outgoing.id)
    }

    private fun record(id: String, profile: BadgerExchangePayload) = HcePrefs.Pending(id, profile, "nfc_hce")
}
