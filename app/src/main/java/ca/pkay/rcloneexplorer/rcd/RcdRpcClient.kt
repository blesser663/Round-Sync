package ca.pkay.rcloneexplorer.rcd

import ca.pkay.rcloneexplorer.RcloneRcd
import com.fasterxml.jackson.core.type.TypeReference
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import java.io.IOException

private val JSON: MediaType? = "application/json".toMediaType()

/** HTTP transport for the local rclone rc listener. */
internal class RcdRpcClient(
    private val user: String,
    private val password: String,
    private val port: () -> Int,
    private val codec: RcdRequestCodec = RcdRequestCodec(),
) {
    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .authenticator { _, response ->
                val credential = Credentials.basic(user, password)
                response.request
                    .newBuilder()
                    .header("Authorization", credential)
                    .build()
            }.build()
    }

    fun <T> call(
        method: String,
        params: RcOpParam,
        responseType: Class<T>,
    ): T = execute(method, params) { response -> codec.decode(response, responseType) }

    fun <T> call(
        method: String,
        params: RcOpParam,
        typeReference: TypeReference<T>,
    ): T = execute(method, params) { response -> codec.decode(response, typeReference) }

    private fun <T> execute(
        method: String,
        params: RcOpParam,
        decode: (Response) -> T,
    ): T {
        val url =
            HttpUrl
                .Builder()
                .scheme("http")
                .host("localhost")
                .port(port())
                .addPathSegments(method)
                .build()
        val callParams = codec.encode(method, params)
        val body = RequestBody.create(JSON, callParams)
        val request =
            Request
                .Builder()
                .url(url)
                .post(body)
                .build()
        try {
            okHttpClient.newCall(request).execute().use { response ->
                return decode(response)
            }
        } catch (e: IOException) {
            throw RcloneRcd.RcdIOException(e)
        }
    }
}
