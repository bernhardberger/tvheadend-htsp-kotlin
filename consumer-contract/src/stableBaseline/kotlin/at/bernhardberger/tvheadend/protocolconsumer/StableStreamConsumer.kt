package at.bernhardberger.tvheadend.protocolconsumer

import at.bernhardberger.tvheadend.htsp.messages.HtspSubscriptionStream

object StableStreamConsumer {
    fun stream() = HtspSubscriptionStream(
        1, "AAC", "eng", null, null, null, null, null, null, null, 3, null, 2, null, false,
    )

    fun rename(stream: HtspSubscriptionStream) = stream.copy(language = "deu")
}
