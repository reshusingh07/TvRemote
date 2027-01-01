package com.tvremote.app

import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.SavedTv
import kotlin.test.Test
import kotlin.test.assertEquals

class ScreensTest {
    private val tv = SavedTv("key-1", "R3G", "10.0.0.1")
    private val paired = RemoteState(saved = Saved(listOf(tv)))
    private val pairing = DiscoveredTv("R3G", "10.0.0.1", network = null)

    private fun RemoteState.screen(isAllowed: Boolean = true) = screenFor(this, isAllowed)

    @Test
    fun `nothing shows until the saved TVs are known`() {
        assertEquals(null, RemoteState().screen())
        assertEquals(null, RemoteState().screen(isAllowed = false))
    }

    @Test
    fun `the first time goes from choosing through the code to the remote, after the permission`() {
        val new = RemoteState(saved = Saved())
        assertEquals(Screen.WELCOME, new.screen(isAllowed = false))
        assertEquals(Screen.CHOOSE_TV, new.screen())
        assertEquals(Screen.CHOOSE_TV, new.copy(isChoosingTv = true).screen())
        assertEquals(Screen.CHOOSE_TV, new.copy(isChoosingTv = true, pairingWith = pairing).screen())
        assertEquals(Screen.ENTER_CODE, new.copy(isChoosingTv = true, pairingWith = pairing, awaitingCode = true).screen())
        assertEquals(Screen.REMOTE, paired.screen())
    }

    @Test
    fun `a paired TV opens the remote, unless the permission is gone or another TV is being added`() {
        assertEquals(Screen.WELCOME, paired.screen(isAllowed = false))
        assertEquals(Screen.CHOOSE_TV, paired.copy(isChoosingTv = true).screen())
        assertEquals(Screen.ENTER_CODE, paired.copy(pairingWith = pairing, awaitingCode = true).screen())
    }

    @Test
    fun `a broken phone key comes before everything that needs it, but after the permission`() {
        for (state in listOf(RemoteState(saved = Saved()), paired, paired.copy(isChoosingTv = true))) {
            assertEquals(Screen.PHONE_KEY, state.copy(hasPhoneKeyFailed = true).screen())
            assertEquals(Screen.WELCOME, state.copy(hasPhoneKeyFailed = true).screen(isAllowed = false))
        }
    }

    @Test
    fun `the remote falls back to the last used TV when the current one is forgotten`() {
        val other = tv.copy(key = "key-2")
        assertEquals(other, RemoteState(saved = Saved(listOf(tv, other), lastUsed = other.key), currentKey = "forgotten").current)
        // Lists from before the last used TV was saved have it first.
        assertEquals(tv, RemoteState(saved = Saved(listOf(tv, other))).current)
        assertEquals(null, RemoteState(saved = Saved(), currentKey = "forgotten").current)
    }

    @Test
    fun `pairing again never guesses between two TVs with the same name`() {
        val moved = pairing.copy(host = "10.0.0.8")
        val twin = pairing.copy(host = "10.0.0.9")
        assertEquals(moved, RemoteState(nearby = listOf(moved)).locationToPairAgain(tv))
        assertEquals(pairing, RemoteState(nearby = listOf(moved, pairing)).locationToPairAgain(tv))
        assertEquals(pairing, RemoteState(nearby = listOf(moved, twin)).locationToPairAgain(tv))
    }

    @Test
    fun `only a TV that was reset replaces the saved one`() {
        val changed = RemoteState(saved = Saved(listOf(tv)), nearby = listOf(pairing), connection = ConnectionState(Phase.IDENTITY_CHANGED))
        assertEquals(tv, changed.replacedBy(pairing))
        assertEquals(null, changed.replacedBy(pairing.copy(name = "Bedroom")))
        assertEquals(null, changed.copy(nearby = listOf(pairing, pairing.copy(host = "10.0.0.9"))).replacedBy(pairing))
        assertEquals(null, changed.copy(connection = ConnectionState(Phase.PAIR_AGAIN)).replacedBy(pairing))
    }
}
