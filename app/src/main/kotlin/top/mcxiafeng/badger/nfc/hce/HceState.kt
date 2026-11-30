package top.mcxiafeng.badger.nfc.hce

internal sealed interface HceExchangeResult {
    data class Complete(val profile: BadgerExchangePayload) : HceExchangeResult
    data object SentOnly : HceExchangeResult
    data class ReceivedOnly(val profile: BadgerExchangePayload, val issue: Failure? = null) : HceExchangeResult
    data class PublicLink(val url: String) : HceExchangeResult
    data class Unsupported(val incompatibleVersion: Boolean = false) : HceExchangeResult
    data class Failed(val reason: Failure) : HceExchangeResult

    enum class Failure { COMMUNICATION, PROTOCOL, NO_PROFILE, INBOX, REJECTED, DELIVERY_UNKNOWN, STORAGE, DIFFERENT_PEER, RETRY_PENDING }
}
