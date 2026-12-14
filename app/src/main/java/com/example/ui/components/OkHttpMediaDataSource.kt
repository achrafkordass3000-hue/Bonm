package com.example.ui.components

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpUtil
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.Locale

/**
 * Media3 HttpDataSource backed by OkHttp (NetworkClient.mediaHttpClient).
 *
 * Key advantages over Android's legacy DefaultHttpDataSource (HttpURLConnection):
 * 1. Shares NetworkClient.ipv4FirstDns with VideoResolvers so IP-bound CDN tokens
 *    (such as Pornhub `ipa=<IPv4>` signed HLS/MP4 streams) never fail with HTTP 403/410
 *    due to dual-stack IPv6 vs IPv4 mismatches.
 * 2. Uses HTTP/2, OkHttp's TLS/ALPN stack, and the shared ConnectionPool for fast HLS segments.
 * 3. Applies host-scoped header hygiene (e.g. guaranteeing Referer/Origin on Pornhub CDN hosts
 *    while never leaking `www.pornhub.com` session cookies to `*.phncdn.com`).
 */
@OptIn(UnstableApi::class)
class OkHttpMediaDataSource(
    private val callFactory: Call.Factory,
    private val userAgent: String,
    private val defaultRequestProperties: HttpDataSource.RequestProperties? = null
) : BaseDataSource(/* isNetwork = */ true), HttpDataSource {

    private val requestProperties = HttpDataSource.RequestProperties()

    private var dataSpec: DataSpec? = null
    private var response: Response? = null
    private var responseByteStream: InputStream? = null
    private var opened: Boolean = false
    private var bytesToRead: Long = 0L
    private var bytesRead: Long = 0L

    override fun getUri(): Uri? {
        return response?.request?.url?.toString()?.let { Uri.parse(it) } ?: dataSpec?.uri
    }

    override fun getResponseCode(): Int {
        return response?.code ?: -1
    }

    override fun getResponseHeaders(): Map<String, List<String>> {
        return response?.headers?.toMultimap() ?: emptyMap()
    }

    override fun setRequestProperty(name: String, value: String) {
        requestProperties.set(name, value)
    }

    override fun clearRequestProperty(name: String) {
        requestProperties.remove(name)
    }

    override fun clearAllRequestProperties() {
        requestProperties.clear()
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        bytesRead = 0L
        bytesToRead = 0L
        transferInitializing(dataSpec)

        val request = buildOkHttpRequest(dataSpec)
        val executedResponse = try {
            callFactory.newCall(request).execute()
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN
            )
        }

        response = executedResponse
        val responseBody = executedResponse.body
        val responseCode = executedResponse.code

        if (!executedResponse.isSuccessful) {
            val errorBodyBytes = try {
                responseBody?.bytes() ?: ByteArray(0)
            } catch (_: IOException) {
                ByteArray(0)
            }
            val headersMap = executedResponse.headers.toMultimap()
            closeConnectionQuietly()

            if (responseCode == 416) {
                val documentSize = HttpUtil.getDocumentSize(
                    executedResponse.header("Content-Range")
                )
                if (dataSpec.position == documentSize) {
                    opened = true
                    transferStarted(dataSpec)
                    return if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else 0L
                }
            }

            val cause = if (responseCode == 416) {
                androidx.media3.datasource.DataSourceException(
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                )
            } else {
                null
            }
            throw HttpDataSource.InvalidResponseCodeException(
                responseCode,
                executedResponse.message,
                cause,
                headersMap,
                dataSpec,
                errorBodyBytes
            )
        }

        responseByteStream = responseBody?.byteStream()

        // Determine bytes to skip if the server ignored our Range request (HTTP 200 instead of 206)
        val bytesToSkip = if (responseCode == 200 && dataSpec.position != 0L) {
            dataSpec.position
        } else {
            0L
        }

        val contentLength = responseBody?.contentLength() ?: C.LENGTH_UNSET.toLong()
        bytesToRead = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            contentLength != C.LENGTH_UNSET.toLong() -> (contentLength - bytesToSkip).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }

        opened = true
        transferStarted(dataSpec)

        if (bytesToSkip > 0L) {
            try {
                skipFully(bytesToSkip, dataSpec)
            } catch (e: HttpDataSource.HttpDataSourceException) {
                closeConnectionQuietly()
                throw e
            }
        }

        return bytesToRead
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            val bytesRemaining = bytesToRead - bytesRead
            if (bytesRemaining <= 0L) return C.RESULT_END_OF_INPUT
        }

        val readLength = if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            minOf(length.toLong(), bytesToRead - bytesRead).toInt()
        } else {
            length
        }

        val stream = responseByteStream ?: return C.RESULT_END_OF_INPUT
        val readResult = try {
            stream.read(buffer, offset, readLength)
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec ?: DataSpec(Uri.EMPTY),
                HttpDataSource.HttpDataSourceException.TYPE_READ
            )
        }

        if (readResult == -1) {
            return C.RESULT_END_OF_INPUT
        }

        bytesRead += readResult.toLong()
        bytesTransferred(readResult)
        return readResult
    }

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
            closeConnectionQuietly()
        } else {
            closeConnectionQuietly()
        }
        dataSpec = null
    }

    private fun closeConnectionQuietly() {
        try {
            responseByteStream?.close()
        } catch (_: Exception) {
        } finally {
            responseByteStream = null
        }
        try {
            response?.close()
        } catch (_: Exception) {
        } finally {
            response = null
        }
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    private fun skipFully(bytesToSkip: Long, dataSpec: DataSpec) {
        val stream = responseByteStream ?: return
        var remaining = bytesToSkip
        val skipBuffer = ByteArray(4096)
        while (remaining > 0L) {
            if (Thread.currentThread().isInterrupted) {
                throw HttpDataSource.HttpDataSourceException(
                    InterruptedIOException(),
                    dataSpec,
                    PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN
                )
            }
            val read = try {
                stream.read(skipBuffer, 0, minOf(remaining, skipBuffer.size.toLong()).toInt())
            } catch (e: IOException) {
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    e,
                    dataSpec,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN
                )
            }
            if (read == -1) {
                throw HttpDataSource.HttpDataSourceException(
                    dataSpec,
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN
                )
            }
            remaining -= read.toLong()
            bytesTransferred(read)
        }
    }

    private fun buildOkHttpRequest(dataSpec: DataSpec): Request {
        val rawUrl = dataSpec.uri.toString()
        val parsedUrl = rawUrl.toHttpUrlOrNull()
            ?: throw HttpDataSource.HttpDataSourceException(
                "Malformed URL: $rawUrl",
                dataSpec,
                PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN
            )

        val mergedHeaders = buildEffectiveHeaders(
            requestUrl = rawUrl,
            userAgent = userAgent,
            defaultHeaders = defaultRequestProperties?.snapshot.orEmpty(),
            instanceHeaders = requestProperties.snapshot,
            specHeaders = dataSpec.httpRequestHeaders
        )

        val builder = Request.Builder().url(parsedUrl)
        mergedHeaders.forEach { (k, v) ->
            builder.header(k, v)
        }

        val rangeHeader = HttpUtil.buildRangeRequestHeader(dataSpec.position, dataSpec.length)
        if (!rangeHeader.isNullOrBlank()) {
            builder.header("Range", rangeHeader)
        }

        if (!dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP)) {
            builder.header("Accept-Encoding", "identity")
        }

        val method = dataSpec.httpMethodString
        val body = when {
            dataSpec.httpBody != null -> dataSpec.httpBody!!.toRequestBody(null)
            dataSpec.httpMethod == DataSpec.HTTP_METHOD_POST -> ByteArray(0).toRequestBody("application/octet-stream".toMediaTypeOrNull())
            else -> null
        }
        builder.method(method, body)
        return builder.build()
    }

    class Factory(
        private val callFactory: Call.Factory
    ) : HttpDataSource.Factory {
        private val defaultRequestProperties = HttpDataSource.RequestProperties()
        private var userAgent: String = PlayerFactory.DEFAULT_UA

        fun setUserAgent(userAgent: String): Factory {
            this.userAgent = userAgent
            return this
        }

        override fun setDefaultRequestProperties(defaultRequestProperties: Map<String, String>): Factory {
            this.defaultRequestProperties.clearAndSet(defaultRequestProperties)
            return this
        }

        override fun createDataSource(): HttpDataSource {
            return OkHttpMediaDataSource(
                callFactory = callFactory,
                userAgent = userAgent,
                defaultRequestProperties = defaultRequestProperties
            )
        }
    }

    companion object {
        /**
         * Returns true if the URL belongs to a Pornhub media CDN host where
         * `www.pornhub.com` session cookies should NOT be forwarded cross-domain.
         */
        fun isPornhubCdnHost(url: String): Boolean {
            val host = url.toHttpUrlOrNull()?.host?.lowercase(Locale.US)
                ?: return url.contains("phncdn.com", ignoreCase = true) ||
                    url.contains("phprcdn.com", ignoreCase = true) ||
                    url.contains("pornhubcdn.com", ignoreCase = true)
            return host == "phncdn.com" ||
                host.endsWith(".phncdn.com") ||
                host == "phprcdn.com" ||
                host.endsWith(".phprcdn.com") ||
                host == "pornhubcdn.com" ||
                host.endsWith(".pornhubcdn.com")
        }

        /**
         * Builds clean, host-scoped HTTP headers for a media request.
         * Strips foreign `pornhub.com` cookies when targeting `*.phncdn.com` CDN hosts and guarantees
         * browser-matching `Referer`, `Origin`, `Accept`, and `User-Agent` headers.
         */
        fun buildEffectiveHeaders(
            requestUrl: String,
            userAgent: String,
            defaultHeaders: Map<String, String> = emptyMap(),
            instanceHeaders: Map<String, String> = emptyMap(),
            specHeaders: Map<String, String> = emptyMap()
        ): Map<String, String> {
            val merged = LinkedHashMap<String, String>()

            fun putCaseInsensitive(key: String, value: String) {
                val existingKey = merged.keys.firstOrNull { it.equals(key, ignoreCase = true) }
                if (existingKey != null && existingKey != key) {
                    merged.remove(existingKey)
                }
                merged[key] = value
            }

            defaultHeaders.forEach { (k, v) -> putCaseInsensitive(k, v) }
            instanceHeaders.forEach { (k, v) -> putCaseInsensitive(k, v) }
            specHeaders.forEach { (k, v) -> putCaseInsensitive(k, v) }

            if (merged.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                putCaseInsensitive("User-Agent", userAgent)
            }
            if (merged.keys.none { it.equals("Accept", ignoreCase = true) }) {
                putCaseInsensitive("Accept", "*/*")
            }

            if (isPornhubCdnHost(requestUrl)) {
                // Never forward www.pornhub.com cookies cross-domain to *.phncdn.com CDN edge servers
                val cookieKey = merged.keys.firstOrNull { it.equals("Cookie", ignoreCase = true) }
                if (cookieKey != null) {
                    merged.remove(cookieKey)
                }
                if (merged.keys.none { it.equals("Referer", ignoreCase = true) }) {
                    putCaseInsensitive("Referer", "https://www.pornhub.com/")
                }
                if (merged.keys.none { it.equals("Origin", ignoreCase = true) }) {
                    putCaseInsensitive("Origin", "https://www.pornhub.com")
                }
            }

            return merged
        }
    }
}
