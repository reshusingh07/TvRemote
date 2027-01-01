package com.tvremote.app

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.tvremote.androidtv.AtvAddress
import com.tvremote.androidtv.AtvPairing
import com.tvremote.androidtv.AtvSession
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.FakeTv
import com.tvremote.androidtv.TestIdentity
import com.tvremote.androidtv.codeFor
import com.tvremote.androidtv.proto.OuterMessage
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExpiredCodeTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val codesShown = AtomicInteger()
    private val firstExpires = CountDownLatch(1)

    /** Ends the first pairing without a code, and the second one right after the code, like a real TV. */
    private val tv = FakeTv {
        repeat(3) { agree() }
        if (codesShown.incrementAndGet() == 1) firstExpires.await() else agree()
    }
    private val viewModel = RemoteViewModel(
        application,
        loadIdentity = { TestIdentity.phone.client },
        openPairing = { AtvPairing(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.port) },
        openSession = { tv, _ -> AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.key, port = 1) },
    )
    private val state get() = viewModel.state.value
    private val screen get() = screenFor(state, isAllowed = true)

    private fun FakeTv.Peer.agree() {
        read(OuterMessage.ADAPTER)
        write(OuterMessage.ADAPTER, OuterMessage(protocol_version = 2, status = OuterMessage.Status.STATUS_OK))
    }

    @AfterTest
    fun stop() {
        viewModel.viewModelScope.cancel()
        application.finishSaving()
        tv.close()
    }

    @Test
    fun `an expired code is noticed without typing, and a new one pairs`() {
        application.inStore { saved.first().tvs.forEach { forget(it.key) } }
        waitFor("the saved TVs") { state.saved?.tvs?.isEmpty() == true }
        viewModel.choose(DiscoveredTv("Bedroom", "127.0.0.1", network = null))
        waitFor("the code") { state.awaitingCode }
        assertFalse(state.hasCodeExpired)

        firstExpires.countDown()
        waitFor("the end of the code") { state.hasCodeExpired }
        assertEquals(Screen.ENTER_CODE, screen)

        viewModel.requestNewCode()
        waitFor("the new code") { state.awaitingCode && !state.hasCodeExpired }
        assertEquals(2, codesShown.get())
        assertEquals("Bedroom", state.pairingWith?.name)

        viewModel.submitCode(codeFor(TestIdentity.phone.certificate.publicKey as RSAPublicKey, TestIdentity.tv.certificate.publicKey as RSAPublicKey))
        waitFor("the pairing") { state.saved?.tvs?.map { it.key } == listOf(TestIdentity.tv.fingerprint) && state.pairingWith == null }
        assertEquals(Screen.REMOTE, screen)
        assertFalse(state.hasCodeExpired)
        assertFalse(state.pairingFailed)
    }
}
