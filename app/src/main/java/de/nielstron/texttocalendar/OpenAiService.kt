package de.nielstron.texttocalendar

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class OpenAiService(private val baseUrl: String, private val apiKey: String) {
    
    private val api: OpenAiApi by lazy {
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(OpenAiApi::class.java)
    }

    suspend fun chatCompletion(
        model: String,
        prompt: String,
        reasoning_effort: String,
        forceJson: Boolean = true,
        imageDataUrl: String? = null,
        imageDetail: String? = null,
    ): String {
        val content = if (imageDataUrl == null) JsonPrimitive(prompt) else JsonArray().apply {
            add(JsonObject().apply {
                addProperty("type", "text")
                addProperty("text", prompt)
            })
            add(JsonObject().apply {
                addProperty("type", "image_url")
                add("image_url", JsonObject().apply {
                    addProperty("url", imageDataUrl)
                    imageDetail?.let { addProperty("detail", it) }
                })
            })
        }
        val messages = listOf(RequestMessage(role = "user", content = content))
        
        val responseFormat = if (forceJson) {
            ResponseFormat(type = "json_object")
        } else {
            null
        }
        
        val request = OpenAiRequest(
            model = model,
            messages = messages,
            reasoning_effort,
            response_format = responseFormat
        )
        
        val chatUrl = if (baseUrl.endsWith("/")) {
            "${baseUrl}chat/completions"
        } else {
            "$baseUrl/chat/completions"
        }
        
        val response = api.chatCompletion(
            url = chatUrl,
            authorization = "Bearer $apiKey",
            request = request,
        )
        
        if (response.isSuccessful) {
            val responseBody = response.body()
            if (responseBody == null) {
                throw Exception("Null response body from OpenAI API")
            }
            if (responseBody.choices.isEmpty()) {
                throw Exception("No choices in OpenAI API response")
            }
            val content = responseBody.choices.firstOrNull()?.message?.content
            if (content.isNullOrBlank()) {
                throw Exception("Empty content in OpenAI API response. Response body: $responseBody")
            }
            return content
        } else {
            val errorBody = response.errorBody()?.string() ?: "Unknown error"
            throw Exception("OpenAI API error: ${response.code()} ${response.message()}. Error body: $errorBody")
        }
    }
}