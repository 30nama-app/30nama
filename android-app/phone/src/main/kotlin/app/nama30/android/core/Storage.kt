package app.nama30.android.core

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.HandlerThread
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import androidx.core.content.edit
import kotlinx.serialization.KSerializer
import java.io.File
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps the sign-in encrypted with a key that never leaves this device. */
class SecretStore(context: Context) {
    private val preferences: SharedPreferences = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    private val alias = "provider-session"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun load(name: String): String? = try {
        preferences.getString(name, null)?.let { saved ->
            val bytes = Base64.decode(saved, Base64.NO_WRAP)
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
                String(doFinal(bytes, 12, bytes.size - 12))
            }
        }
    } catch (_: Exception) { null }
    fun save(name: String, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes = cipher.iv + cipher.doFinal(value.toByteArray())
        preferences.edit(commit = true) { putString(name, Base64.encodeToString(bytes, Base64.NO_WRAP)) }
    }
    fun remove(name: String) = preferences.edit(commit = true) { remove(name) }
}

/** JSON files written in order on one thread, each replaced only when the new one is complete. */
object Files {
    private val writer = Handler(HandlerThread("files").apply { start() }.looper)

    fun <T> read(file: File, type: KSerializer<T>): T? = try {
        if (file.exists() || File(file.path + ".bak").exists()) AppJson.decodeFromString(type, String(AtomicFile(file).readFully())) else null
    } catch (_: Exception) { null }

    fun <T> write(file: File, type: KSerializer<T>, value: T, failed: () -> Unit = {}) {
        writer.post { if (!writeNow(file, type, value)) failed() }
    }
    fun remove(file: File) = AtomicFile(file).delete()
    /** Waits until everything written so far is on the disk. */
    fun settle() { CountDownLatch(1).let { done -> writer.post { done.countDown() }; done.await() } }
    fun <T> writeNow(file: File, type: KSerializer<T>, value: T): Boolean {
        file.parentFile?.mkdirs()
        val target = AtomicFile(file)
        val stream = try { target.startWrite() } catch (_: Exception) { return false }
        return try {
            stream.write(AppJson.encodeToString(type, value).toByteArray())
            target.finishWrite(stream)
            true
        } catch (_: Exception) { target.failWrite(stream); false }
    }
}
