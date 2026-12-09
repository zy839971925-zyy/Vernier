package com.vernierweather.app.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object QWeatherHostValidator {

    private val IPV4_REGEX = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")
    private val LABEL_REGEX = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")
    private val FORBIDDEN_CHARS = charArrayOf(':', '/', '?', '#', '@', '[', ']')

    fun validateAndNormalize(raw: String): Result<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("和风天气 API Host 不能为空"))
        }
        if (trimmed.startsWith("http://", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("仅支持 HTTPS，请勿使用 http://"))
        }
        val withoutScheme = if (trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed.substring(8)
        } else {
            trimmed
        }
        val host = withoutScheme.trimEnd('/').lowercase(Locale.US)
        if (host.isEmpty()) {
            return Result.failure(IllegalArgumentException("和风天气 API Host 不能为空"))
        }
        if (host.any { it.isWhitespace() }) {
            return Result.failure(IllegalArgumentException("API Host 不能包含空白字符"))
        }
        if (host.any { it in FORBIDDEN_CHARS }) {
            return Result.failure(IllegalArgumentException("API Host 仅填写纯域名，勿包含端口、路径或参数"))
        }
        if (host == "localhost" || host.endsWith(".localhost")) {
            return Result.failure(IllegalArgumentException("不允许使用 localhost"))
        }
        if (IPV4_REGEX.matches(host)) {
            return Result.failure(IllegalArgumentException("不允许使用 IP 地址，请填写 .qweatherapi.com 域名"))
        }
        if (!host.endsWith(".qweatherapi.com")) {
            return Result.failure(IllegalArgumentException("API Host 必须以 .qweatherapi.com 结尾"))
        }
        val labels = host.split('.')
        if (labels.size < 3 || labels.any { it.isEmpty() || !LABEL_REGEX.matches(it) }) {
            return Result.failure(IllegalArgumentException("API Host 域名格式无效"))
        }
        return Result.success(host)
    }
}

@Serializable
data class QWeatherStoredCredentials(
    val apiKey: String = "",
    val jwtKeyId: String = "",
    val jwtProjectId: String = "",
    val jwtPrivateKeyPem: String = ""
) {
    fun hasApiKey(): Boolean = apiKey.isNotBlank()

    fun hasJwtCredentials(): Boolean =
        jwtKeyId.isNotBlank() && jwtProjectId.isNotBlank() && jwtPrivateKeyPem.isNotBlank()

    override fun toString(): String = "QWeatherStoredCredentials(<redacted>)"
}

class SecureCredentialStore(context: Context) {

    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val credFile: File by lazy {
        File(appContext.noBackupFilesDir, CREDS_FILE_NAME)
    }

    fun load(): QWeatherStoredCredentials = synchronized(lock) {
        val file = credFile
        if (!file.exists()) return@synchronized QWeatherStoredCredentials()
        return@synchronized runCatching {
            val bytes = file.readBytes()
            if (bytes.size <= GCM_IV_LENGTH_BYTES) {
                return@runCatching QWeatherStoredCredentials()
            }
            val iv = bytes.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val cipherText = bytes.copyOfRange(GCM_IV_LENGTH_BYTES, bytes.size)
            val key = getExistingKey() ?: return@runCatching QWeatherStoredCredentials()
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plainBytes = cipher.doFinal(cipherText)
            json.decodeFromString<QWeatherStoredCredentials>(plainBytes.decodeToString())
        }.getOrElse {
            QWeatherStoredCredentials()
        }
    }

    fun save(credentials: QWeatherStoredCredentials): Boolean = synchronized(lock) {
        var tmp: File? = null
        return@synchronized runCatching {
            val dir = appContext.noBackupFilesDir.apply { mkdirs() }
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            require(iv.size == GCM_IV_LENGTH_BYTES) { "Unexpected GCM IV size" }
            val plainBytes = json.encodeToString(credentials).encodeToByteArray()
            val cipherBytes = cipher.doFinal(plainBytes)

            val output = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, output, 0, iv.size)
            System.arraycopy(cipherBytes, 0, output, iv.size, cipherBytes.size)

            tmp = File(dir, "$CREDS_FILE_NAME.${UUID.randomUUID()}.tmp")
            tmp?.writeBytes(output)
            if (tmp?.renameTo(credFile) != true) {
                tmp?.copyTo(credFile, overwrite = true)
            }
            true
        }.getOrElse {
            false
        }.also {
            tmp?.takeIf { it.exists() }?.delete()
        }
    }

    fun save(
        apiKey: String = "",
        jwtKeyId: String = "",
        jwtProjectId: String = "",
        jwtPrivateKeyPem: String = ""
    ): Boolean = save(
        QWeatherStoredCredentials(
            apiKey = apiKey,
            jwtKeyId = jwtKeyId,
            jwtProjectId = jwtProjectId,
            jwtPrivateKeyPem = jwtPrivateKeyPem
        )
    )

    fun clear() = synchronized(lock) {
        if (credFile.exists()) {
            runCatching { credFile.delete() }
        }
    }

    fun hasApiKey(): Boolean = load().hasApiKey()

    fun hasJwtCredentials(): Boolean = load().hasJwtCredentials()

    private fun getExistingKey(): SecretKey? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (!ks.containsAlias(KEY_ALIAS)) return null
        return ks.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        getExistingKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "vernier_qweather_aes256_gcm_v1"
        const val CREDS_FILE_NAME = "vernier_qweather_creds.enc"
        const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_LENGTH_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}
