package com.yuanzhe.kotomo.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteChatTest {
    @Test
    fun readsWholeAndStreamedAnswers() {
        assertEquals("你好", RemoteChat.answer("""{"choices":[{"index":0,"message":{"role":"assistant","content":"你好"}}]}"""))
        assertEquals("", RemoteChat.answer("""{"error":{"message":"bad key"}}"""))
        assertEquals("，很", RemoteChat.delta("""{"id":"x","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","content":"，很"},"finish_reason":null}]}"""))
        // A role-only or reasoning chunk carries no text.
        assertNull(RemoteChat.delta("""{"choices":[{"index":0,"delta":{"role":"assistant"}}]}"""))
        assertNull(RemoteChat.delta("""{"choices":[{"index":0,"delta":{"reasoning_content":"…"}}]}"""))
    }

    /** Runs [block] and returns why it failed; any exception other than [RemoteChat.Failure] fails the test. */
    private fun reasonOf(block: () -> Unit): RemoteChat.Reason {
        try {
            block()
        } catch (f: RemoteChat.Failure) {
            return f.reason
        }
        throw AssertionError("no failure")
    }

    @Test
    fun badAddressesFailWithoutTheNetwork() { // critic B10: never an exception other than Failure
        assertEquals(RemoteChat.Reason.HTTPS_ONLY, reasonOf { RemoteChat.address("") })
        assertEquals(RemoteChat.Reason.HTTPS_ONLY, reasonOf { RemoteChat.address("api.example.com/v1") })
        assertEquals(RemoteChat.Reason.HTTPS_ONLY, reasonOf { RemoteChat.address("http://api.example.com/v1") })
        assertEquals(RemoteChat.Reason.ADDRESS, reasonOf { RemoteChat.address("https://") })
        assertEquals(RemoteChat.Reason.ADDRESS, reasonOf { RemoteChat.address("https://exa mple.com") })
        // The model list fails at the address, before any connection is opened.
        assertEquals(RemoteChat.Reason.HTTPS_ONLY, reasonOf { RemoteChat.models("", "key") })
        assertEquals(RemoteChat.Reason.HTTPS_ONLY, reasonOf { RemoteChat.models("example.com", "key") })
    }

    @Test
    fun goodAddressesParse() { // positive case of B10
        assertEquals("api.example.com", RemoteChat.address("  https://api.example.com/v1/models ").host)
        assertEquals("api.example.com", RemoteChat.address("HTTPS://api.example.com").host)
    }

    @Test
    fun dropsThinking() {
        assertEquals("答案", RemoteChat.clean("<think>想一想</think>\n答案 "))
        assertEquals("", RemoteChat.clean("<think>还在想"))
    }
}
