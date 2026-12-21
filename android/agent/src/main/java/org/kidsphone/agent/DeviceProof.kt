package org.kidsphone.agent

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-specific pairing credential. Never expose it through the launcher provider. */
internal object DeviceProof {
    private const val alias = "org.kidsphone.agent.pairing"
    private const val provider = "AndroidKeyStore"
    private fun key(create: Boolean, name: String): SecretKey {
        val store = KeyStore.getInstance(provider).apply { load(null) }
        (store.getKey(name, null) as? SecretKey)?.let { return it }
        check(create)
        val spec = KeyGenParameterSpec.Builder(
            name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, provider)
            .apply { init(spec) }.generateKey()
    }

    fun seal(id: String, proof: String): String = sealWith(alias, id, proof)

    // A damaged enrollment key must never be regenerated under its previous alias.
    fun sealForRepair(id: String, proof: String): String {
        val slot = randomHex(16)
        return "v2:$slot:" + sealWith("$alias.$slot", id, proof)
    }

    private fun sealWith(name: String, id: String, proof: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true, name))
        cipher.updateAAD(id.toByteArray())
        check(cipher.iv.size == 12)
        return Base64.encodeToString(cipher.iv + cipher.doFinal(proof.toByteArray()), Base64.NO_WRAP)
    }

    fun open(id: String, stored: String): String {
        val name = if (stored.startsWith("v2:")) {
            val slot = stored.substringAfter(':').substringBefore(':')
            require(slot.matches(Regex("[0-9a-f]{32}")))
            "$alias.$slot"
        } else {
            require(':' !in stored)
            alias
        }
        val bytes = Base64.decode(stored.substringAfterLast(':'), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false, name), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(id.toByteArray())
        return cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
    }
}
