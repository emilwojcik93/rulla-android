// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.account

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.rulla.account.Token
import app.rulla.account.TokenStore
import io.github.aedev.flow.data.profile.ActiveProfile
import io.github.aedev.flow.data.profile.ProfileFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * One secret value in a file, encrypted with a key that does not leave the Android Keystore. The file is in the
 * no-backup folder of the Flow profile: Android does not copy it to a backup or to a new phone, and the backup and
 * sync of Flow copy only the stores that they name. A file that can not be read counts as no value.
 */
internal class SecretFile<T : Any>(context: Context, private val name: String, private val type: KSerializer<T>) {
    private val profile = ActiveProfile.get(context).id
    private val file = File(ProfileFiles.noBackupRoot(context), "$name.bin")
    private val alias = "${name}_$profile"

    suspend fun load(): T? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        try {
            val bytes = file.readBytes()
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV))
            Json.decodeFromString(type, cipher.doFinal(bytes, IV, bytes.size - IV).decodeToString())
        } catch (e: Exception) {
            // for example a key that is gone after the data of the Keystore was cleared
            file.delete()
            null
        }
    }

    suspend fun save(value: T) = withContext(Dispatchers.IO) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(Json.encodeToString(type, value).encodeToByteArray())
        file.parentFile?.mkdirs()
        val part = File(file.path + ".new")
        part.writeBytes(bytes)
        check(part.renameTo(file))
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        file.delete()
        Unit
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV = 12
    }
}

internal class KeystoreTokenStore(context: Context) : TokenStore {
    private val file = SecretFile(context, "rulla_account", Token.serializer())

    override suspend fun load() = file.load()
    override suspend fun save(token: Token) = file.save(token)
    override suspend fun clear() = file.clear()
}
