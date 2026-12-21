package com.ekincare.sec

import android.content.Context
import android.os.SystemClock
import android.webkit.CookieManager
import com.ekincare.BuildConfig
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityManager.PrepareIntegrityTokenRequest
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenProvider
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenRequest
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Proves to the server that this is the Play-installed ekincare app on a device that passes
 * Google's integrity checks. The server checks Google's verdict and answers with a 15-minute
 * pass cookie, which the WebView then sends on every API call (backend: V2::IntegrityController,
 * PlayIntegrityGate). The server, not the app, decides whether a request without a pass is refused.
 *
 * attest() blocks: call it off the main thread.
 */
internal object Attestation {

    enum class Result {
        PASSED,

        /** Google's verdict failed: not the Play app, or the device fails integrity. */
        REFUSED,
        BLOCKED,

        /** Could not get a verdict (network, Play services, server). Says nothing about the device. */
        FAILED,
    }

    private const val CLOUD_PROJECT_NUMBER = 1006237285130L // Play Console > App integrity; not a secret
    private const val TIMEOUT_SECONDS = 15L
    private val REFRESH_AFTER_MS = TimeUnit.MINUTES.toMillis(12) // server pass lasts 15 (PlayIntegrityGate::PASS_TTL)


    @Volatile private var provider: StandardIntegrityTokenProvider? = null
    @Volatile private var passedAt = 0L

    private val client by lazy {
        PinGuard.clientBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    fun refreshInMs() = (passedAt + REFRESH_AFTER_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0L)

    fun isFresh(): Boolean = passedAt != 0L && SystemClock.elapsedRealtime() - passedAt < REFRESH_AFTER_MS

    // Server is not enforcing (log/off): proceed without a pass. The app is usable; the server logs
    // the failed verdict. A later refresh re-attests, so enforcing again takes effect within one cycle.
    private fun softPass(): Result {
        passedAt = SystemClock.elapsedRealtime()
        return Result.PASSED
    }

    @Synchronized
    fun attest(context: Context): Result {
        passedAt = 0L
        if (!EnvGuard.allowProtectedAccess(context)) return Result.FAILED
        return try {
            val challenge = call("challenge", FormBody.Builder().build()).use { response ->
                if (!response.isSuccessful) return Result.FAILED
                JSONObject(response.body()!!.string())
            }
            val nonce = challenge.getString("nonce")
            // Whether the server refuses requests without a pass. Default true (fail closed) if a
            // server does not send it. When false (log/off mode) a failed verdict must not lock the
            // user out: the server is only observing, so the app proceeds without a pass.
            val enforce = challenge.optBoolean("enforce", true)
            val form = FormBody.Builder().add("nonce", nonce)
            // Older servers accept the nonce alone. The upgraded server always requires proof.
            val proof = if (challenge.optBoolean("key_attestation")) KeyProof.generate(nonce) else null
            if (proof != null) {
                form.add("certificate_chain", proof.chain).add("key_signature", proof.signature)
            }
            val requestHash = if (challenge.optBoolean("installation_proof")) {
                val identity = KeyProof.installation(nonce, requireNotNull(proof).requestHash)
                form.add("installation_certificate", identity.chain)
                    .add("installation_key_signature", identity.signature)
                identity.requestHash
            } else proof?.requestHash ?: nonce
            val token = requestToken(context, requestHash)
            call("verify", form.add("token", token).build()).use { response ->
                when (response.code()) {
                    200 -> {
                        if (JSONObject(response.body()!!.string()).get("ok") != true) return Result.FAILED
                        val header = response.headers("Set-Cookie").singleOrNull {
                            PassCookie.valid(it, response.request().url(), System.currentTimeMillis())
                        } ?: return Result.FAILED
                        val cookies = CookieManager.getInstance()
                        cookies.setCookie(BuildConfig.API_URL, header)
                        if (!PassCookie.installed(header, cookies.getCookie(BuildConfig.API_URL))) return Result.FAILED
                        cookies.flush()
                        passedAt = SystemClock.elapsedRealtime()
                        Result.PASSED
                    }
                    403 -> {
                        if (!enforce) return softPass()
                        val code = runCatching { JSONObject(response.body()!!.string()).optString("error_code") }.getOrNull()
                        if (code == "device_blocked") Result.BLOCKED else Result.REFUSED
                    }
                    // 422/503 etc: unavailable or bad request, not a failed verdict.
                    else -> if (enforce) Result.FAILED else softPass()
                }
            }
        } catch (_: Exception) {
            Result.FAILED
        }
    }

    private fun call(path: String, body: FormBody): okhttp3.Response {
        val url = "${BuildConfig.API_URL}/v2/integrity/$path"
        val host = okhttp3.HttpUrl.parse(url)?.host() ?: throw IllegalStateException("Bad API_URL")
        check(PinGuard.validTarget(url, host)) { "API_URL is not a pinned host" }
        return client.newCall(Request.Builder().url(url).post(body).build()).execute()
    }

    // ponytail: a provider can expire; any failure drops it and prepares once more.
    private fun requestToken(context: Context, nonce: String): String {
        val request = StandardIntegrityTokenRequest.builder().setRequestHash(nonce).build()
        return try {
            Tasks.await(provider(context).request(request), TIMEOUT_SECONDS, TimeUnit.SECONDS).token()
        } catch (_: Exception) {
            provider = null
            Tasks.await(provider(context).request(request), TIMEOUT_SECONDS, TimeUnit.SECONDS).token()
        }
    }

    private fun provider(context: Context): StandardIntegrityTokenProvider = provider ?: Tasks.await(
        IntegrityManagerFactory.createStandard(context.applicationContext).prepareIntegrityToken(
            PrepareIntegrityTokenRequest.builder().setCloudProjectNumber(CLOUD_PROJECT_NUMBER).build(),
        ),
        TIMEOUT_SECONDS,
        TimeUnit.SECONDS,
    ).also { provider = it }

    private inline fun <T> okhttp3.Response.use(block: (okhttp3.Response) -> T): T =
        try { block(this) } finally { body()?.close() }
}
