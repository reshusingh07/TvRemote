package com.tvremote.androidtv

import java.io.IOException

/** Failures the UI has to explain differently. Any other [IOException] means the TV could not be reached. */
sealed class AtvException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    class WrongCode : AtvException("The code does not match the one on the TV")
    class PairingRejected(status: Int) : AtvException("The TV rejected pairing (status $status)")
    class NotPaired(cause: Throwable) : AtvException("The TV does not accept this phone", cause)
    class IdentityChanged(cause: Throwable) : AtvException("The TV's identity changed since pairing", cause)
    class NotReady : AtvException("The TV never said it is ready")
    class NoPhoneKey(cause: Throwable) : AtvException("This phone's pairing key cannot be used", cause)
}
