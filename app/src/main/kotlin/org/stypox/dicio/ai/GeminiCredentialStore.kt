package org.stypox.dicio.ai

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RequiresApi(Build.VERSION_CODES.M)
internal object GeminiCredentialStore {

    private const val KEY_ALIAS =
        "jarvis.gemini.credentials.v1"

    private const val KEYSTORE =
        "AndroidKeyStore"

    private const val CIPHER =
        "AES/GCM/NoPadding"

    private const val FILE_NAME =
        "gemini-credentials-v1.enc"

    private const val IV_BYTES = 12

    private const val TAG_BITS = 128

    private const val MAX_KEY_LENGTH = 4096

    private const val VERSION: Byte = 1

    private val aad =
        KEY_ALIAS.toByteArray(Charsets.UTF_8)

    private fun storage(
        context: Context
    ): AtomicFile {

        return AtomicFile(
            File(
                context.applicationContext.noBackupFilesDir,
                FILE_NAME
            )
        )
    }

    private fun encryptionKey(
        create: Boolean
    ): SecretKey {

        val store = KeyStore.getInstance(
            KEYSTORE
        ).apply {
            load(null)
        }

        val existing =
            store.getKey(KEY_ALIAS, null)

        if (existing != null) {
            return existing as SecretKey
        }

        check(create) {
            "Brak klucza szyfrowania Gemini."
        }

        return KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            KEYSTORE
        ).apply {

            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or
                        KeyProperties.PURPOSE_DECRYPT
                )
                    .setKeySize(256)
                    .setBlockModes(
                        KeyProperties.BLOCK_MODE_GCM
                    )
                    .setEncryptionPaddings(
                        KeyProperties.ENCRYPTION_PADDING_NONE
                    )
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )

        }.generateKey()
    }

    @Synchronized
    fun save(
        context: Context,
        apiKey: String
    ) {

        val normalized = apiKey.trim()

        require(normalized.length in 16..MAX_KEY_LENGTH)

        require(normalized.none {
            it.isWhitespace() || it.isISOControl()
        })

        val plaintext =
            normalized.toByteArray(Charsets.UTF_8)

        try {

            val cipher =
                Cipher.getInstance(CIPHER)

            cipher.init(
                Cipher.ENCRYPT_MODE,
                encryptionKey(create = true)
            )

            cipher.updateAAD(aad)

            val iv = cipher.iv

            check(iv.size == IV_BYTES)

            val encrypted =
                byteArrayOf(VERSION) +
                    iv +
                    cipher.doFinal(plaintext)

            try {

                val file = storage(context)

                val stream = file.startWrite()

                try {

                    stream.write(encrypted)

                    file.finishWrite(stream)

                } catch (e: Exception) {

                    file.failWrite(stream)

                    throw e
                }

            } finally {

                encrypted.fill(0)
            }

        } finally {

            plaintext.fill(0)
        }
    }

    @Synchronized
    fun read(context: Context): String? {

        val encrypted = try {

            storage(context).openRead().use {
                it.readBytes()
            }

        } catch (_: FileNotFoundException) {

            return null
        }

        try {

            require(
                encrypted.size in
                    (1 + IV_BYTES + TAG_BITS / 8)..16384
            )

            require(encrypted[0] == VERSION)

            val cipher =
                Cipher.getInstance(CIPHER)

            cipher.init(
                Cipher.DECRYPT_MODE,
                encryptionKey(create = false),
                GCMParameterSpec(
                    TAG_BITS,
                    encrypted.copyOfRange(
                        1,
                        1 + IV_BYTES
                    )
                )
            )

            cipher.updateAAD(aad)

            val plaintext = cipher.doFinal(
                encrypted,
                1 + IV_BYTES,
                encrypted.size - 1 - IV_BYTES
            )

            try {

                val apiKey =
                    plaintext.toString(Charsets.UTF_8)

                require(
                    apiKey.length in 16..MAX_KEY_LENGTH
                )

                require(apiKey.none {
                    it.isWhitespace() || it.isISOControl()
                })

                return apiKey

            } finally {

                plaintext.fill(0)
            }

        } finally {

            encrypted.fill(0)
        }
    }

    @Synchronized
    fun isConfigured(
        context: Context
    ): Boolean {

        return storage(context).baseFile.exists()
    }

    @Synchronized
    fun clear(context: Context) {

        storage(context).delete()
    }
}
