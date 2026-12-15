@file:Suppress("TooGenericExceptionThrown")

package ca.pkay.rcloneexplorer.rcd

import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.util.FLog
import com.fasterxml.jackson.annotation.JsonAutoDetect
import com.fasterxml.jackson.annotation.PropertyAccessor
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import okhttp3.Response

private const val TAG = "RcloneRcd"

/** Encodes RC request parameters and decodes RC responses. */
internal class RcdRequestCodec(
    private val mapper: ObjectMapper = createMapper(),
) {
    fun encode(
        method: String,
        params: RcOpParam,
    ): ByteArray =
        try {
            mapper.writeValueAsBytes(params)
        } catch (e: JsonProcessingException) {
            val response = RcloneRcd.ErrorResponse()
            response.operation = method
            response.error = e.message
            throw RcloneRcd.RcdOpException(response)
        }

    fun <T> decode(
        response: Response,
        responseType: Class<T>,
    ): T = decode(response, null, responseType)

    fun <T> decode(
        response: Response,
        typeReference: TypeReference<T>,
    ): T = decode(response, typeReference, null)

    private fun <T> decode(
        response: Response,
        typeReference: TypeReference<T>?,
        responseType: Class<T>?,
    ): T {
        try {
            if (isErrorCode(response.code)) {
                val error =
                    mapper.readValue(
                        response.body!!.byteStream(),
                        RcloneRcd.ErrorResponse::class.java,
                    )
                throw RcloneRcd.RcdOpException(error)
            }
            return if (typeReference != null) {
                mapper.readValue(response.body!!.byteStream(), typeReference)
            } else {
                mapper.readValue(response.body!!.byteStream(), responseType!!)
            }
        } catch (e: JsonProcessingException) {
            FLog.e(TAG, "performRcCall: ", e)
            throw RuntimeException(e)
        }
    }

    private fun isErrorCode(code: Int): Boolean = 400 <= code

    companion object {
        fun createMapper(): ObjectMapper =
            ObjectMapper().apply {
                configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
                setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.NON_PRIVATE)
            }
    }
}
