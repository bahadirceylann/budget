@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package erp.app

import erp.core.ai.AiException
import erp.core.ai.AiNoKeyException
import erp.core.ai.AiOfflineException
import erp.core.ai.AiTransport
import erp.core.ai.OpenRouter
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** OpenRouter'a NSURLSession ile istek (iOS). Anahtar her istekte [key]'den okunur; uygulamaya gömülü değildir. */
class IosAiTransport(private val key: () -> String?) : AiTransport {
    private val session = NSURLSession.sessionWithConfiguration(NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
        timeoutIntervalForRequest = 300.0
        timeoutIntervalForResource = 300.0
    })

    override suspend fun post(body: String): String {
        val k = key() ?: throw AiNoKeyException()
        val request = NSMutableURLRequest.requestWithURL(NSURL(string = OpenRouter.URL)).apply {
            setHTTPMethod("POST")
            setValue("Bearer $k", forHTTPHeaderField = "Authorization")
            setValue("application/json", forHTTPHeaderField = "Content-Type")
            setValue("Budget", forHTTPHeaderField = "X-Title")
            setHTTPBody(body.encodeToByteArray().toNSData())
        }
        return suspendCancellableCoroutine { cont ->
            val task = session.dataTaskWithRequest(request) { data, response, error ->
                when {
                    error != null -> cont.resumeWithException(
                        if (error.domain == NSURLErrorDomain) AiOfflineException() else AiException(error.localizedDescription)
                    )
                    else -> {
                        val status = (response as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0
                        val text = data?.let { NSString.create(data = it, encoding = NSUTF8StringEncoding)?.toString() }.orEmpty()
                        if (status in 200..299) cont.resume(text) else cont.resumeWithException(OpenRouter.errorOf(status, text))
                    }
                }
            }
            cont.invokeOnCancellation { task.cancel() }
            task.resume()
        }
    }
}
