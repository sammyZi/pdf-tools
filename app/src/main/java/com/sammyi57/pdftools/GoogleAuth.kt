package com.sammyi57.pdftools

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.os.Build
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// Google's Authorization API: asks for the Drive "files this app created" scope and returns a short-lived access token.
// Tokens are always requested for a specific account, so background uploads can't silently use a different account.
// Needs an Android OAuth client (package + signing SHA-1) in the Google Cloud project; no client ID lives in the app.
object GoogleAuth {
  private val scopes = listOf(Scope("https://www.googleapis.com/auth/drive.file"))
  private val client get() = Identity.getAuthorizationClient(appContext)

  /**
   * Google's own account chooser (names and profile pictures, always shown, even with one account) with Drive consent in
   * the same step, instead of the phone maker's plain system list. Returns the chosen email.
   */
  suspend fun chooseAccount(): String {
    val request = AuthorizationRequest.builder().setRequestedScopes(scopes + Scope("email"))
      .setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT).build()
    val first = try { client.authorize(request).await() } catch (e: Exception) { throw UserError(describe(e)) }
    val result = if (!first.hasResolution()) first else {
      val pending = first.pendingIntent ?: throw UserError("Google sign-in failed.")
      val r = awaitResult(ActivityResultContracts.StartIntentSenderForResult(), IntentSenderRequest.Builder(pending).build())
      if (r.resultCode != Activity.RESULT_OK) throw UserError("Google sign-in was cancelled.")
      try { client.getAuthorizationResultFromIntent(r.data) } catch (e: ApiException) { throw UserError(describe(e)) }
    }
    return result.toGoogleSignInAccount()?.email
      ?: result.accessToken?.let { driveEmail(it) }
      ?: systemChooser() // an old Play services that hands back neither: the system list still works
  }

  // The signed-in Drive user's email, for when the chooser's result doesn't carry it.
  private suspend fun driveEmail(token: String): String? = withContext(Dispatchers.IO) {
    runCatching {
      val conn = URL("https://www.googleapis.com/drive/v3/about?fields=user(emailAddress)").openConnection() as HttpURLConnection
      conn.setRequestProperty("Authorization", "Bearer $token")
      try { JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONObject("user").getString("emailAddress") } finally { conn.disconnect() }
    }.getOrNull()
  }

  /** The system account picker: the fallback when Google's chooser can't say which account was picked. */
  private suspend fun systemChooser(): String {
    val types = arrayOf("com.google")
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      AccountManager.newChooseAccountIntent(null, null, types, null, null, null, null)
    } else {
      @Suppress("DEPRECATION")
      AccountManager.newChooseAccountIntent(null, null, types, true, null, null, null, null)
    }
    val r = awaitResult(ActivityResultContracts.StartActivityForResult(), intent)
    if (r.resultCode != Activity.RESULT_OK) throw UserError("Google sign-in was cancelled.")
    return r.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME) ?: throw UserError("No account was chosen.")
  }

  class NeedsConsent(email: String) : Exception("Google Drive access for $email needs to be allowed again.")

  /** A drive.file token for exactly this account. Non-interactive never shows UI: it throws NeedsConsent instead. */
  suspend fun token(email: String, interactive: Boolean): String {
    val request = AuthorizationRequest.builder().setRequestedScopes(scopes).setAccount(Account(email, "com.google")).build()
    val result = try { client.authorize(request).await() } catch (e: Exception) { throw UserError(describe(e)) }
    if (!result.hasResolution()) return result.accessToken ?: throw UserError("Google sign-in failed.")
    val pending = result.pendingIntent
    if (!interactive || pending == null) throw NeedsConsent(email)
    val r = awaitResult(ActivityResultContracts.StartIntentSenderForResult(), IntentSenderRequest.Builder(pending).build())
    if (r.resultCode != Activity.RESULT_OK) throw UserError("Google sign-in was cancelled.")
    return try {
      client.getAuthorizationResultFromIntent(r.data).accessToken ?: throw UserError("Google sign-in failed.")
    } catch (e: ApiException) {
      throw UserError(describe(e))
    }
  }

  /** Drops a token Google's cache still hands out after the server rejected it (401), or on sign-out. */
  suspend fun clearToken(token: String) {
    runCatching { client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await() }
  }

  private fun describe(e: Exception): String =
    if (e is ApiException && e.statusCode == 10) {
      "Google sign-in isn't set up for this app build. Add an Android OAuth client with this package name and signing SHA-1 in Google Cloud."
    } else {
      e.message ?: "Google sign-in failed."
    }
}
