
package org.stypox.dicio.ai

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

@RequiresApi(Build.VERSION_CODES.M)
internal object ChatGptModelCatalog {

    private const val TAG =
        "JarvisPerformance"

    private const val MODELS_URL =
        "https://api.openai.com/v1/models"

    private const val MAX_RESPONSE =
        2_097_152

    private const val CACHE_TTL =
        300_000L

    data class Model(
        val slug: String,
        val displayName: String
    )

    private data class CacheOwner(
        val subject: String,
        val clientId: String,
        val savedAtMillis: Long
    )

    private data class ModelCache(
        val owner: CacheOwner,
        val models: List<Model>,
        val loadedAt: Long
    )

    private var cache: ModelCache? = null

    suspend fun load(
        context: Context
    ): List<Model> {

        val startedAt =
            SystemClock.elapsedRealtime()

        val manager = ChatGptSessionManager(
            context.applicationContext
        )

        return manager.withAuthorizedSession {
            session ->

            withContext(Dispatchers.IO) {

                val owner = CacheOwner(
                    subject = session.subject,
                    clientId = session.clientId,
                    savedAtMillis =
                        session.savedAtMillis
                )

                val now =
                    SystemClock.elapsedRealtime()

                val savedCache = cache

                if (
                    savedCache != null &&
                    savedCache.owner == owner &&
                    savedCache.models.isNotEmpty() &&
                    now - savedCache.loadedAt <
                        CACHE_TTL
                ) {

                    val elapsed =
                        SystemClock.elapsedRealtime() -
                            startedAt

                    Log.d(
                        TAG,
                        "Model catalog cache hit: ${elapsed} ms"
                    )

                    savedCache.models.toList()

                } else {

                    cache = null

                    val networkStartedAt =
                        SystemClock.elapsedRealtime()

                    val models =
                        fetchModels(
                            session.accessToken
                        )

                    val networkElapsed =
                        SystemClock.elapsedRealtime() -
                            networkStartedAt

                    cache = ModelCache(
                        owner = owner,
                        models = models.toList(),
                        loadedAt =
                            SystemClock.elapsedRealtime()
                    )

                    val totalElapsed =
                        SystemClock.elapsedRealtime() -
                            startedAt

                    Log.d(
                        TAG,
                        "Model catalog network: " +
                            "${networkElapsed} ms"
                    )

                    Log.d(
                        TAG,
                        "Model catalog total: " +
                            "${totalElapsed} ms"
                    )

                    models.toList()
                }
            }
        }
    }

    private fun fetchModels(
        accessToken: String
    ): List<Model> {

        val connection =
            URL(MODELS_URL).openConnection()
                as HttpsURLConnection

        try {

            connection.requestMethod = "GET"

            connection.instanceFollowRedirects =
                false

            connection.connectTimeout = 15000

            connection.readTimeout = 20000

            connection.useCaches = false

            connection.setRequestProperty(
                "Authorization",
                "Bearer $accessToken"
            )

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            connection.setRequestProperty(
                "Cache-Control",
                "no-store"
            )

            val status =
                connection.responseCode

            if (status !in 200..299) {

                connection.errorStream?.close()

                throw IOException(
                    "Nie można pobrać modeli AI. HTTP $status"
                )
            }

            val response =
                connection.inputStream.use {
                    input ->

                    val output =
                        ByteArrayOutputStream()

                    val buffer =
                        ByteArray(4096)

                    while (true) {

                        val count =
                            input.read(buffer)

                        if (count < 0) break

                        if (
                            output.size() + count >
                                MAX_RESPONSE
                        ) {

                            throw IOException(
                                "Lista modeli jest zbyt duża."
                            )
                        }

                        output.write(
                            buffer,
                            0,
                            count
                        )
                    }

                    output.toByteArray()
                }

            val json = JSONObject(
                response.toString(Charsets.UTF_8)
            )

            val models =
                json.getJSONArray("models")

            val result =
                mutableListOf<Model>()

            for (index in 0 until models.length()) {

                val item =
                    models.getJSONObject(index)

                if (
                    item.optString("visibility") !=
                        "list"
                ) {
                    continue
                }

                val slug =
                    item.optString("slug")

                if (slug.isBlank()) continue

                val name =
                    item.optString("display_name")
                        .ifBlank { slug }

                result.add(
                    Model(
                        slug = slug,
                        displayName = name
                    )
                )
            }

            if (result.isEmpty()) {

                throw IOException(
                    "Brak dostępnych modeli ChatGPT."
                )
            }

            return result.distinctBy {
                it.slug
            }

        } finally {

            connection.disconnect()
        }
    }
}
