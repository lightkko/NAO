package com.light.nao

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 금고 (피클의 금고처럼): 사이트별 아이디·비밀번호를 이 폰의 안드로이드 키 저장소로 암호화해서 보관한다.
 * 나오 두뇌에게는 절대 보내지 않고, 로그인 칸에 넣을 때만 꺼낸다. 꺼내기 전에 지문/화면 잠금으로 본인 확인.
 */
object Vault {
    private const val ALIAS = "nao_vault_key"
    private const val PREFS = "nao_vault"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return g.generateKey()
    }

    /** 사이트 이름 정리: m., www., nid. 같은 앞부분을 떼서 같은 사이트로 묶음 */
    fun site(host: String): String = host.lowercase().removePrefix("www.").removePrefix("m.")
        .let { h -> val p = h.split('.'); if (p.size > 2 && p.takeLast(2).joinToString(".") !in setOf("co.kr", "or.kr", "go.kr", "ac.kr")) p.takeLast(2).joinToString(".") else if (p.size > 3) p.takeLast(3).joinToString(".") else h }

    fun save(ctx: Context, host: String, id: String, pw: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val enc = c.doFinal(JSONObject().put("id", id).put("pw", pw).toString().toByteArray())
        val v = JSONObject().put("iv", Base64.encodeToString(c.iv, Base64.NO_WRAP)).put("d", Base64.encodeToString(enc, Base64.NO_WRAP))
            .put("idHint", id.take(2) + "•••")
        ctx.getSharedPreferences(PREFS, 0).edit().putString(site(host), v.toString()).apply()
    }

    fun has(ctx: Context, host: String) = ctx.getSharedPreferences(PREFS, 0).contains(site(host))

    fun sites(ctx: Context): List<Pair<String, String>> = ctx.getSharedPreferences(PREFS, 0).all.mapNotNull { (k, v) ->
        try { k to JSONObject(v as String).optString("idHint") } catch (_: Throwable) { null }
    }.sortedBy { it.first }

    fun remove(ctx: Context, site: String) = ctx.getSharedPreferences(PREFS, 0).edit().remove(site).apply()

    private fun open(ctx: Context, host: String): Pair<String, String>? = try {
        val v = JSONObject(ctx.getSharedPreferences(PREFS, 0).getString(site(host), null) ?: return null)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(v.getString("iv"), Base64.NO_WRAP)))
        val j = JSONObject(String(c.doFinal(Base64.decode(v.getString("d"), Base64.NO_WRAP))))
        j.getString("id") to j.getString("pw")
    } catch (_: Throwable) { null }

    /** 지문/얼굴/화면 잠금으로 본인 확인한 뒤 꺼낸다 */
    fun unlock(a: android.app.Activity, host: String, onResult: (Pair<String, String>?) -> Unit) {
        val auth = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val bm = a.getSystemService(BiometricManager::class.java)
        if (bm == null || bm.canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
            // 화면 잠금이 아예 없는 폰: 확인 없이 꺼냄 (화면 잠금을 켜 두는 걸 권장)
            onResult(open(a, host)); return
        }
        val p = BiometricPrompt.Builder(a).setTitle("금고 열기").setSubtitle("${site(host)} 로그인 정보를 쓸게요")
            .setAllowedAuthenticators(auth).build()
        p.authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { onResult(open(a, host)) }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) { onResult(null) }
        })
    }
}
