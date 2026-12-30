package io.github.xtratter.appshelf

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import java.io.IOException
import java.util.concurrent.TimeUnit

// Taken from Zero Apps (https://github.com/AbsoluteXYZero/ZeroApps, GPL-3.0-or-later), which is based on AppShelf.
// Changed here: the registration of the phone is kept encrypted, and signing out forgets it too.

class TokenMissing : IOException("Google returned no token for this account")

/** Google wants the user to approve the access first: open [intent], then try again. */
class ApprovalNeeded(val intent: Intent) : IOException("Google asks for approval")

/**
 * The Google account the user chose for asking Google Play, and the device identity that Play gave this app. Both stay
 * on the phone: they are in a file of their own, which is neither in the exported settings nor in Android's backup.
 */
class PlayAccount(ctx: Context) {
    companion object {
        const val TYPE = "com.google"
        private const val TOKEN_TYPE = "androidmarket"
        private const val TIMEOUT_SECONDS = 60L
        /** The name of the preferences file; the backup rules leave it out. */
        private const val FILE = "play"

        /** Android's own account picker. Choosing an account there also lets this app use it. */
        fun pickerIntent(): Intent =
            AccountManager.newChooseAccountIntent(null, null, arrayOf(TYPE), null, null, null, null)

        /** Can this phone have Google accounts at all? Not without the services of Google. */
        fun possible(ctx: Context): Boolean = AccountManager.get(ctx).authenticatorTypes.any { it.type == TYPE }
    }

    private val prefs = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val manager = AccountManager.get(ctx.applicationContext)

    val name: String get() = prefs.getString("account", "").orEmpty()

    private fun secret(key: String) = Secret.decrypt(prefs.getString(key, null).orEmpty())

    /** Device id from the check-in, as hexadecimal text. Empty before the first sign-in. */
    val deviceId: String get() = secret("device_id")
    val consistencyToken: String get() = secret("consistency_token")
    val configToken: String get() = secret("config_token")

    /** Change the account. The device identity belongs to the phone, so it stays. */
    fun choose(newName: String) = prefs.edit().putString("account", newName).apply()

    /** Forget the account and the registration of the phone. Call [PlayCategories.signOut], which also drops the answers that may depend on the account. */
    fun signOut() = prefs.edit().clear().apply()

    fun saveDevice(id: String, consistency: String) = prefs.edit()
        .putString("device_id", Secret.encrypt(id))
        .putString("consistency_token", if (consistency.isEmpty()) "" else Secret.encrypt(consistency))
        .remove("config_token")
        .apply()

    fun saveConfigToken(token: String) = prefs.edit().putString("config_token", Secret.encrypt(token)).apply()

    /**
     * A token for the Play servers. Android hands it out each time, it is never stored here. Waits for Google Play
     * services, so never call it on the main thread.
     */
    fun token(): String {
        // With a time limit: a lost answer must not stop the work for ever.
        val result = manager.getAuthToken(Account(name, TYPE), TOKEN_TYPE, null, false, null, null)
            .getResult(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        val token = result.getString(AccountManager.KEY_AUTHTOKEN).orEmpty()
        if (token.isNotEmpty()) return token
        val approval = approvalIntent(result)
        if (approval != null) throw ApprovalNeeded(approval)
        throw TokenMissing()
    }

    fun invalidate(token: String) = manager.invalidateAuthToken(TYPE, token)

    private fun approvalIntent(result: Bundle): Intent? {
        if (Build.VERSION.SDK_INT >= 33) return result.getParcelable(AccountManager.KEY_INTENT, Intent::class.java)
        @Suppress("DEPRECATION")
        return result.getParcelable(AccountManager.KEY_INTENT)
    }
}
