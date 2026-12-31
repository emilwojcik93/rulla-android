package app.rulla.account

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthTest {
    private val server = StandIn()
    private val store = MemoryTokenStore()
    private var now = 1_000_000L
    private val waits = mutableListOf<Long>()
    private val auth = Auth(server.http, store, server.endpoints, { now }) { waits += it; now += it }

    @AfterTest
    fun stop() = server.close()

    private val codeAnswer =
        """{"device_code":"dev-secret","user_code":"ABCD-EFGH","expires_in":1800,"interval":5,"verification_url":"https://www.google.com/device"}"""
    private val pending = Reply("""{"error":"authorization_pending"}""")
    private val tokens = Reply("""{"access_token":"acc-1","refresh_token":"ref-1","expires_in":3600}""")

    private suspend fun code(): DeviceCode {
        server.televisionPage()
        server.on("/o/oauth2/device/code", codeAnswer)
        return auth.requestCode()
    }

    /** An update must keep the sign-in: the text that version 0.3.4 encrypted and stored is still read. */
    @Test
    fun theStoredSignInOfVersion034IsRead() {
        val stored = """{"accessToken":"a","refreshToken":"r","expiresAtMs":5,"clientId":"i","clientSecret":"s"}"""
        val read = kotlinx.serialization.json.Json.decodeFromString(Token.serializer(), stored)
        assertEquals(listOf("a", "r", "5", "i", "s"), listOf(read.accessToken, read.refreshToken, "${read.expiresAtMs}", read.clientId, read.clientSecret))
    }

    private fun token(expiresAt: Long = now + 3_600_000) = Token("acc-1", "ref-1", expiresAt, "id", "sec")

    @Test
    fun codeComesBack() = runBlocking {
        val code = code()
        assertEquals("ABCD-EFGH", code.userCode)
        assertEquals("https://www.google.com/device", code.verificationUrl)
        val sent = server.requests("/o/oauth2/device/code").single().body
        assertTrue("invented-1.apps.googleusercontent.com" in sent)
    }

    @Test
    fun codeRefused() = runBlocking<Unit> {
        server.televisionPage()
        server.on("/o/oauth2/device/code", Reply("""{"error":"invalid_client"}""", 401))
        assertFailsWith<AccountException.Server> { auth.requestCode() }
    }

    @Test
    fun televisionPageWithoutClient() = runBlocking<Unit> {
        server.on("/tv", "<html></html>")
        assertFailsWith<AccountException.BadAnswer> { auth.requestCode() }
    }

    @Test
    fun scriptOnForeignHostIsNotFetched() = runBlocking<Unit> {
        server.on("/tv", """<script id="base-js" src="https://example.invalid/s.js"></script>""")
        assertFailsWith<AccountException.BadAnswer> { auth.requestCode() }
    }

    @Test
    fun confirmedAfterPendingAndSlowDown() = runBlocking {
        val code = code()
        server.on("/o/oauth2/token", pending, Reply("""{"error":"slow_down"}""", 403), pending, tokens)
        assertEquals(SignInResult.SIGNED_IN, auth.awaitConfirmation(code))
        assertEquals(listOf(5000L, 5000, 10000, 10000), waits)
        assertEquals("ref-1", store.load()!!.refreshToken)
    }

    @Test
    fun denied() = runBlocking {
        val code = code()
        server.on("/o/oauth2/token", Reply("""{"error":"access_denied"}""", 400))
        assertEquals(SignInResult.DENIED, auth.awaitConfirmation(code))
        assertNull(store.load())
    }

    @Test
    fun expiredByServer() = runBlocking {
        val code = code()
        server.on("/o/oauth2/token", Reply("""{"error":"expired_token"}"""))
        assertEquals(SignInResult.EXPIRED, auth.awaitConfirmation(code))
    }

    @Test
    fun expiredByTime() = runBlocking {
        val code = code()
        server.on("/o/oauth2/token", pending)
        assertEquals(SignInResult.EXPIRED, auth.awaitConfirmation(code))
        assertEquals(359, server.requests("/o/oauth2/token").size)
    }

    @Test
    fun otherErrorAndAnswerWithoutTokenFail() = runBlocking {
        val code = code()
        server.on("/o/oauth2/token", Reply("""{"error":"invalid_client"}"""))
        assertEquals(SignInResult.FAILED, auth.awaitConfirmation(code))
        server.on("/o/oauth2/token", """{"access_token":"a"}""")
        assertEquals(SignInResult.FAILED, auth.awaitConfirmation(code))
    }

    @Test
    fun unreadableAnswerIsAskedAgain() = runBlocking {
        val code = code()
        server.on("/o/oauth2/token", Reply("<html>", 502), tokens)
        assertEquals(SignInResult.SIGNED_IN, auth.awaitConfirmation(code))
    }

    @Test
    fun freshTokenIsNotRefreshed() = runBlocking {
        store.save(token())
        assertEquals("acc-1", auth.accessToken())
        assertTrue(server.seen.isEmpty())
    }

    @Test
    fun oldTokenIsRefreshed() = runBlocking {
        store.save(token(expiresAt = now + 1000))
        server.on("/o/oauth2/token", """{"access_token":"acc-2","expires_in":3600}""")
        assertEquals("acc-2", auth.accessToken())
        assertEquals("ref-1", store.load()!!.refreshToken)
        assertEquals(now + 3_600_000, store.load()!!.expiresAtMs)
        assertTrue("\"grant_type\":\"refresh_token\"" in server.requests("/o/oauth2/token").single().body)
    }

    @Test
    fun takenBackInTheGoogleAccount() = runBlocking {
        store.save(token(expiresAt = 0))
        server.on("/o/oauth2/token", Reply("""{"error":"invalid_grant"}""", 400))
        assertNull(auth.accessToken())
        assertNull(store.load())
    }

    @Test
    fun serverFailureKeepsTheToken() = runBlocking<Unit> {
        store.save(token(expiresAt = 0))
        server.on("/o/oauth2/token", Reply("busy", 503))
        assertFailsWith<AccountException.Server> { auth.accessToken() }
        assertNotNull(store.load())
    }

    @Test
    fun signOutRevokes() = runBlocking {
        store.save(token())
        server.on("/revoke", "{}")
        assertTrue(auth.signOut())
        assertEquals("token=ref-1", server.requests("/revoke").single().body)
        assertNull(store.load())
    }

    @Test
    fun signOutOfARevokedToken() = runBlocking {
        store.save(token())
        server.on("/revoke", Reply("""{"error":"invalid_token"}""", 400))
        assertTrue(auth.signOut())
    }

    @Test
    fun signOutWithoutConfirmationStillDeletes() = runBlocking {
        store.save(token())
        server.on("/revoke", Reply("", 500))
        assertFalse(auth.signOut())
        assertNull(store.load())
        store.save(token())
        server.close()
        assertFalse(auth.signOut())
        assertNull(store.load())
    }

    @Test
    fun signOutOfACancelledCaller() = runBlocking {
        store.save(token())
        // as the store of the app, which writes its file on another thread
        val files = object : TokenStore by store {
            override suspend fun clear() = withContext(Dispatchers.IO) { store.clear() }
        }
        server.on("/revoke", Reply("{}", waitMs = 500))
        val job = launch(Dispatchers.IO) { Auth(server.http, files, server.endpoints, { now }).signOut() }
        while (server.requests("/revoke").isEmpty()) delay(10)
        job.cancelAndJoin() // the screen closes during the request
        assertNull(store.load())
    }

    @Test
    fun nothingSecretInText() = runBlocking {
        val texts = listOf(code().toString(), token().toString())
        for (secret in listOf("dev-secret", "ABCD", "acc-1", "ref-1", "sec", "invented")) {
            assertTrue(texts.none { secret in it }, secret)
        }
    }
}
