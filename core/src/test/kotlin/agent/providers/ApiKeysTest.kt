package agent.providers

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ApiKeysTest {
    @Test
    fun `normalize strips whitespace quotes and bearer prefix`() {
        val key = "sk-a6e9291d6046435c98c3f602deaaa5c0ds"
        assertEquals(key, ApiKeys.normalize("  $key\n"))
        assertEquals(key, ApiKeys.normalize("sk-a6e9291d6046\n435c98c3f602deaaa5c0ds\t"))
        assertEquals(key, ApiKeys.normalize("Bearer $key"))
        assertEquals(key, ApiKeys.normalize("  bearer   $key\r\n"))
        assertEquals(key, ApiKeys.normalize("\"$key\""))
        assertEquals(key, ApiKeys.normalize("`Bearer \"$key\"`"))
        assertEquals("", ApiKeys.normalize("  \n\t "))
    }

    @Test
    fun `cleanup notice only fires when input was altered`() {
        assertNull(ApiKeys.cleanupNotice("sk-abcdef123456"))
        assertNull(ApiKeys.cleanupNotice(""))
        assertNotNull(ApiKeys.cleanupNotice("sk-abcdef123456\n"))
        assertNotNull(ApiKeys.cleanupNotice("Bearer sk-abcdef123456"))
        assertTrue(ApiKeys.cleanupNotice("sk-abc\ndef123456")!!.contains("清理"))
    }

    @Test
    fun `format hint rejects blank and non ascii keys`() {
        assertNotNull(ApiKeys.formatHint(""))
        assertTrue(ApiKeys.formatHint("sk-中文key")!!.contains("中文"))
        assertNull(ApiKeys.formatHint("sk-a6e9291d6046435c98c3f602deaaa5c0ds"))
    }

    @Test
    fun `redact removes provider keys and bearer values`() {
        val raw = "refresh failed for 'opencode-go': Unexpected char 0x0a in header value: Bearer sk-a6e9291d6046435c98c3f602deaaa5c0ds"
        val redacted = ApiKeys.redact(raw)
        assertFalse(redacted.contains("sk-a6e9291d6046435c98c3f602deaaa5c0ds"), redacted)
        assertFalse(redacted.contains("Bearer sk-"), redacted)
        assertTrue(redacted.contains("Bearer ***"), redacted)

        val oc = ApiKeys.redact("bad key oc_sk_27920fb3536b__Amkkkk82dDs078PRl8sSSbQ9Xfd0cwb rejected")
        assertFalse(oc.contains("oc_sk_27920"), oc)
        val kv = ApiKeys.redact("api_key=secret123456 token: abcdef123456")
        assertFalse(kv.contains("secret123456") || kv.contains("abcdef123456"), kv)
    }

    @Test
    fun `explain maps auth model rate limit and network errors`() {
        assertTrue(ApiKeys.explain(IllegalStateException("refresh failed: HTTP 401")).orEmpty().contains("Key 无效"))
        assertTrue(ApiKeys.explain(RuntimeException("HTTP 403 Forbidden")).orEmpty().contains("无权访问"))
        assertTrue(ApiKeys.explain(RuntimeException("HTTP 429 Too Many Requests")).orEmpty().contains("429"))
        val missing = ApiKeys.explain(RuntimeException("HTTP 400 Bad Request: Model Not Exist")).orEmpty()
        assertTrue(missing.contains("模型") || missing.contains("400"), missing)
        val model = ApiKeys.explain(RuntimeException("model_not_found: no such model deepseek-x")).orEmpty()
        assertTrue(model.contains("模型 id 不存在"), model)
        assertTrue(ApiKeys.explain(RuntimeException("UnknownHostException: api.example.com")).orEmpty().contains("网络连接失败"))
        val header = ApiKeys.explain(RuntimeException("Unexpected char 0x0a at 42 in header value")).orEmpty()
        assertTrue(header.contains("API Key 格式不正确"), header)
        assertNull(ApiKeys.explain(RuntimeException("write blocked: denied by permission rule")))
    }

    @Test
    fun `friendly and chat errors never leak keys`() {
        val e = RuntimeException("refresh failed for 'opencode-go': Unexpected char 0x0a at 42 in header value: Bearer sk-a6e9291d6046435c98c3f602deaaa5c0ds")
        val friendly = ApiKeys.friendlyError("opencode-go", e)
        assertFalse(friendly.contains("sk-a6e9"), friendly)
        assertTrue(friendly.contains("API Key 格式不正确"), friendly)

        val fallback = ApiKeys.friendlyError("groq", RuntimeException("unexpected Bearer sk-a6e9291d6046435c98c3f602deaaa5c0ds"))
        assertFalse(fallback.contains("sk-a6e9"), fallback)
        assertTrue(fallback.startsWith("请求失败（groq）"), fallback)

        val tool = ApiKeys.chatError(IllegalStateException("write blocked: denied by permission rule (x.txt)"))
        assertEquals("write blocked: denied by permission rule (x.txt)", tool)
    }
}
