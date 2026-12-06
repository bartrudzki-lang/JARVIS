package org.stypox.dicio.ai

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

@RequiresApi(Build.VERSION_CODES.M)
internal object ChatGptSignIn {

    private val loginMutex = Mutex()

    suspend fun signIn(
        context: Context
    ): ChatGptSessionManager.Status {

        check(loginMutex.tryLock()) {
            "Logowanie jest już w toku."
        }

        try {
            val appContext = context.applicationContext
            val manager = ChatGptSessionManager(appContext)

            check(
                manager.status() ==
                    ChatGptSessionManager.Status.SIGNED_OUT
            ) {
                "Najpierw zakończ poprzednią sesję."
            }

            val registration = manager.registration()

            return withContext(Dispatchers.IO) {
                ChatGptOAuthCallback().use { callback ->

                    val attempt = ChatGptOAuthRequest.prepare(
                        context = appContext,
                        callbackPort = callback.port,
                        registeredClientId = registration?.clientId,
                        registeredHostId = registration?.hostId
                    )

                    withContext(Dispatchers.Main) {
                        val intent = Intent(
                            Intent.ACTION_VIEW,
                            attempt.authorizationUri
                        ).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }

                        appContext.startActivity(intent)
                    }

                    val result = awaitCallback(
                        callback,
                        attempt
                    )

                    manager.completeSignIn(attempt, result)
                }
            }

        } finally {
            loginMutex.unlock()
        }
    }

    private suspend fun awaitCallback(
        callback: ChatGptOAuthCallback,
        attempt: ChatGptOAuthRequest.Attempt
    ): ChatGptOAuthCallback.Result =
        suspendCancellableCoroutine { continuation ->

            continuation.invokeOnCancellation {
                runCatching { callback.close() }
            }

            Thread {
                val result = runCatching {
                    callback.await(attempt)
                }

                continuation.resumeWith(result)
            }.apply {
                name = "JarvisChatGptOAuth"
                isDaemon = true
                start()
            }
        }
}
