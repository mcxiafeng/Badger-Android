package top.mcxiafeng.badger.ocr

import android.content.Context
import android.content.SharedPreferences
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import top.mcxiafeng.badger.ai.AiServiceTransport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import top.mcxiafeng.badger.ai.AiTagGenerator
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.utils.EncryptedPrefs

class AiTagAuthorizationTest {
    @get:Rule val temporary = TemporaryFolder()
    private val account = mockk<AccountContext>()
    private val prefs = mutableMapOf<String, Any>("tag_privacy_agreed" to true, "privacy_agreed" to true)
    private val keys = mutableMapOf<String, Any>()
    private val generator = AiTagGenerator(account)
    private val config = AiOcrConfig

    @Before
    fun setUp() {
        val settings = memoryPrefs(prefs)
        val credentials = memoryPrefs(keys)
        every { account.scope } returns AccountScope.local("fixture")
        every { account.noBackupFilesDir } returns temporary.root
        every { account.getSharedPreferences("ai_ocr_config", Context.MODE_PRIVATE) } returns settings
        mockkObject(EncryptedPrefs)
        every { EncryptedPrefs.open(account, "ai_ocr_credentials") } returns credentials
        config.setApiEndpoint(account, URL)
        config.setApiKey(account, KEY)
        config.setTagModel(account, MODEL)
        config.setAiTagEnabled(account, true)
    }

    @After
    fun tearDown() = unmockkObject(EncryptedPrefs)

    @Test
    fun legacyFlagsAndBackupOfSettingsDoNotGrantAccess() = runBlocking {
        assertNull(generator.authorizationTarget())
        assertFalse(config.setAiTagPrivacyAgreed(account, true))
        val before = prefs.toMap()
        authorize()
        val target = requireNotNull(generator.authorizationTarget())
        assertEquals("https://tags.example.invalid:8443", target.origin)
        assertEquals(MODEL, target.model)
        assertEquals(before, prefs)
        val proof = temporary.root.listFiles()!!.single().readText()
        assertTrue(listOf(KEY, URL, MODEL, account.scope.key).none(proof::contains))
        every { account.noBackupFilesDir } returns temporary.newFolder("second-installation")
        assertNull(generator.authorizationTarget())
    }

    @Test
    fun onlyExactAccountAndTargetCanGrantAndChangingBackDoesNotRestorePermission() = runBlocking {
        val preview = requireNotNull(config.configuredTagTarget(account))
        config.setApiPath(account, "/v2/completions")
        assertFalse(config.setAiTagPrivacyAgreed(account, true, preview))
        authorize()
        val first = requireNotNull(generator.authorizationTarget())
        config.setModel(account, "independent-ocr-model")
        config.setApiKey(account, KEY)
        assertEquals(first, generator.authorizationTarget())
        val revocations = mutableListOf<String>()
        config.observeAiTagRevocations { revocations.add(it) }.use {
            val changes = listOf<() -> Unit>(
                { config.setApiPath(account, "/v3") },
                { config.setApiEndpoint(account, "https://other.example.invalid") },
                { config.setApiKey(account, "different-key") },
                { config.setTagModel(account, "different-model") },
                { config.setAiTagEnabled(account, false) },
                { config.setAiTagPrivacyAgreed(account, false) },
            )
            changes.forEachIndexed { index, change ->
                change()
                assertNull(generator.authorizationTarget())
                assertEquals(List(index + 1) { "local_fixture" }, revocations)
                config.setAiTagEnabled(account, true)
                authorize()
            }
        }
        config.setTagModel(account, MODEL)
        config.setTagModel(account, "different-model")
        assertNull(generator.authorizationTarget())
        authorize()
        assertNotEquals(first, generator.authorizationTarget())
        val last = requireNotNull(generator.authorizationTarget())
        every { account.scope } returns AccountScope.local("other")
        assertNull(generator.authorizationTarget())
        every { account.scope } returns AccountScope.local("fixture")
        assertEquals(last, generator.authorizationTarget())
    }

    @Test
    fun incompleteOrUnsafeServiceCannotBeAuthorizedAndNeverUsesOcrModel() {
        val invalid = listOf("http://a.example.invalid", "https://u:p@a.example.invalid", "$URL?k=fixture", "$URL#path")
        invalid.forEach {
            config.setApiEndpoint(account, it)
            assertNull(config.configuredTagTarget(account))
        }
        config.setApiEndpoint(account, URL)
        config.setTagModel(account, "")
        assertNull(config.configuredTagTarget(account))
        config.setTagModel(account, MODEL)
        config.setApiKey(account, "invalid\nheader")
        assertNull(config.configuredTagTarget(account))
    }

    @Test
    fun photoConsentIsSeparateAndBoundToModeModelAndSharedService() {
        prefs["ai_ocr_enabled"] = true
        assertFalse(config.isAiOcrEnabled(account))
        assertFalse(config.setAiOcrEnabled(account, true))
        authorize()
        assertFalse(config.isPrivacyAgreed(account))
        authorizePhoto()
        config.setSupportsVision(account, true)
        assertFalse(config.isAiOcrEnabled(account))
        assertTrue(config.isAiTagReady(account))
        authorizePhoto()
        config.setAiTagPrivacyAgreed(account, false)
        assertTrue(config.isPrivacyAgreed(account))
        config.setAutoFallback(account, true)
        assertFalse(config.isPrivacyAgreed(account))
        authorizePhoto()
        config.setModel(account, "another-model")
        assertFalse(config.isPrivacyAgreed(account))
        authorizePhoto()
        config.setApiKey(account, "second-synthetic-value")
        assertFalse(config.isPrivacyAgreed(account))
        authorizePhoto()
        config.setApiPath(account, "/other")
        assertFalse(config.isPrivacyAgreed(account))
        authorizePhoto()
        config.setAiOcrEnabled(account, false)
        assertFalse(config.isPrivacyAgreed(account))
        config.setApiEndpoint(account, "http://invalid.example.invalid")
        assertNull(config.configuredOcrService(account))
    }

    @Test
    fun ocrDeniesWrongModeAndNeverReturnsProviderErrorText() = runBlocking {
        val call = mockk<Call>()
        mockkObject(AiServiceTransport)
        try {
            every { AiServiceTransport.newCall(any()) } returns call
            coEvery { AiServiceTransport.readAnswer(call, any()) } returns """{"error":{"message":"$KEY"}}"""
            config.setSupportsVision(account, true)
            authorizePhoto()
            val denied = AiOcrService.recognizeFromTextWithFallback(account, "synthetic")
            assertTrue(denied is AiOcrServiceResult.Error)
            coVerify(exactly = 0) { AiServiceTransport.readAnswer(any(), any()) }
            config.setSupportsVision(account, false)
            authorizePhoto()
            val failed = AiOcrService.recognizeFromTextWithFallback(account, "synthetic")
            assertTrue(failed is AiOcrServiceResult.Error)
            assertFalse((failed as AiOcrServiceResult.Error).message.contains(KEY))
            coVerify(exactly = 1) { AiServiceTransport.readAnswer(call, any()) }
        } finally {
            unmockkObject(AiServiceTransport)
        }
    }

    private fun authorizePhoto() {
        val shown = requireNotNull(config.configuredOcrService(account)).endpoint.target
        assertTrue(config.setAiOcrEnabled(account, true, shown))
        assertTrue(config.isAiOcrEnabled(account))
    }

    private fun authorize() {
        val shown = requireNotNull(config.configuredTagTarget(account))
        assertTrue(config.setAiTagPrivacyAgreed(account, true, shown))
        assertNotNull(config.authorizedTagService(account))
    }

    private fun memoryPrefs(values: MutableMap<String, Any>): SharedPreferences {
        val storage = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { storage.edit() } returns editor
        every { storage.getBoolean(any(), any()) } answers { values[firstArg()] as? Boolean ?: secondArg() }
        every { storage.getString(any(), any()) } answers { values[firstArg()] as? String ?: secondArg() }
        every { editor.putBoolean(any(), any()) } answers { values[firstArg()] = secondArg<Boolean>(); editor }
        every { editor.putString(any(), any()) } answers { values[firstArg()] = secondArg<String>(); editor }
        return storage
    }

    private companion object {
        const val URL = "https://tags.example.invalid:8443/tenant"
        const val KEY = "synthetic-private-value"
        const val MODEL = "tag-model"
    }
}
