package com.genieacs.client.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AI Assistant Service for dsBilling Staff.
 * Proxies queries through dsBilling Backend API (POST /api/mobile/ai/ask).
 * No hardcoded Gemini API keys on the client device.
 */
class GeminiAiService(
    private val dsBillingUrl: String,
    private val authToken: String = ""
) {

    private val apiService = DsBillingApiService(baseUrl = dsBillingUrl, authToken = authToken)

    suspend fun askGemini(prompt: String, networkContext: String = ""): Result<String> = withContext(Dispatchers.IO) {
        if (prompt.isBlank()) {
            return@withContext Result.failure(Exception("Perintah suara kosong"))
        }

        apiService.askAi(prompt, networkContext)
    }
}
