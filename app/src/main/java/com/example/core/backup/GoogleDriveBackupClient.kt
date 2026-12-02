package com.example.core.backup

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.IntentSenderRequest
import com.example.data.models.BackupHistoryEntry
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume

@JsonClass(generateAdapter = true)
data class DriveFileItem(
    val id: String,
    val name: String,
    val modifiedTime: String? = null,
    val size: String? = null
)

@JsonClass(generateAdapter = true)
data class DriveFileListResponse(
    val files: List<DriveFileItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class DriveUploadResponse(
    val id: String,
    val name: String,
    val modifiedTime: String? = null
)

interface GoogleDriveRestApi {
    @GET("drive/v3/files")
    suspend fun listAppDataBackups(
        @Header("Authorization") bearerToken: String,
        @Query("spaces") spaces: String = "appDataFolder",
        @Query("q") query: String = "name contains 'vaultmint_backup_' and trashed = false",
        @Query("fields") fields: String = "files(id,name,modifiedTime,size)",
        @Query("orderBy") orderBy: String = "modifiedTime desc",
        @Query("pageSize") pageSize: Int = 10
    ): Response<DriveFileListResponse>

    @Multipart
    @POST("upload/drive/v3/files?uploadType=multipart&fields=id,name,modifiedTime")
    suspend fun uploadEncryptedBackup(
        @Header("Authorization") bearerToken: String,
        @Part metadata: MultipartBody.Part,
        @Part media: MultipartBody.Part
    ): Response<DriveUploadResponse>

    @Streaming
    @GET("drive/v3/files/{fileId}?alt=media")
    suspend fun downloadBackupFile(
        @Header("Authorization") bearerToken: String,
        @Path("fileId") fileId: String
    ): Response<ResponseBody>
}

data class AppSigningDetails(
    val packageName: String,
    val sha1Fingerprint: String
)

sealed interface DriveAuthOutcome {
    data class Authorized(val accessToken: String, val email: String?) : DriveAuthOutcome
    data class NeedsUserConsent(val intentSenderRequest: IntentSenderRequest) : DriveAuthOutcome
    data class Failed(
        val message: String,
        val needsApiConsoleSetup: Boolean = false
    ) : DriveAuthOutcome
}

class GoogleDriveBackupClient(private val context: Context) {

    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val okHttp = OkHttpClient.Builder().build()

    private val api: GoogleDriveRestApi = Retrofit.Builder()
        .baseUrl("https://www.googleapis.com/")
        .client(okHttp)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(GoogleDriveRestApi::class.java)

    fun getAppSigningDetails(): AppSigningDetails {
        val packageName = context.packageName
        val sha1 = runCatching {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
                val signingInfo = info.signingInfo
                if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.GET_SIGNATURES
                ).signatures
            }
            val certBytes = signatures?.firstOrNull()?.toByteArray()
                ?: return@runCatching "Unavailable"
            val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
            digest.joinToString(":") { byte -> "%02X".format(byte) }
        }.getOrDefault("Unavailable")

        return AppSigningDetails(
            packageName = packageName,
            sha1Fingerprint = sha1
        )
    }

    suspend fun requestDriveAuthorization(activity: Activity? = null): DriveAuthOutcome =
        suspendCancellableCoroutine { cont ->
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(
                    listOf(
                        Scope(DRIVE_APPDATA_SCOPE),
                        Scope(USERINFO_EMAIL_SCOPE)
                    )
                )
                .build()

            val client = if (activity != null) {
                Identity.getAuthorizationClient(activity)
            } else {
                Identity.getAuthorizationClient(context)
            }

            client.authorize(request)
                .addOnSuccessListener { result: AuthorizationResult ->
                    if (result.hasResolution()) {
                        val pendingIntent = result.pendingIntent
                        if (pendingIntent != null) {
                            cont.resume(
                                DriveAuthOutcome.NeedsUserConsent(
                                    IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                )
                            )
                        } else {
                            cont.resume(DriveAuthOutcome.Failed("Authorization consent intent missing."))
                        }
                    } else {
                        val token = result.accessToken
                        if (!token.isNullOrBlank()) {
                            cont.resume(DriveAuthOutcome.Authorized(token, null))
                        } else {
                            cont.resume(
                                DriveAuthOutcome.Failed(
                                    message = "No OAuth access token returned. Register this app's Package Name and SHA-1 in Google Cloud Console.",
                                    needsApiConsoleSetup = true
                                )
                            )
                        }
                    }
                }
                .addOnFailureListener { e ->
                    cont.resume(mapAuthException(e))
                }
        }

    fun parseAuthorizationResult(data: Intent?): DriveAuthOutcome {
        return try {
            val result = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (!token.isNullOrBlank()) {
                DriveAuthOutcome.Authorized(token, null)
            } else {
                DriveAuthOutcome.Failed("Google Drive permission was not granted.")
            }
        } catch (e: Exception) {
            mapAuthException(e)
        }
    }

    private fun mapAuthException(error: Exception): DriveAuthOutcome.Failed {
        val raw = error.localizedMessage.orEmpty()
        val apiCode = (error as? ApiException)?.statusCode
        val looksUnregistered =
            raw.contains("unregister", ignoreCase = true) ||
                raw.contains("API console", ignoreCase = true) ||
                raw.contains("DEVELOPER_ERROR", ignoreCase = true) ||
                apiCode == CommonStatusCodes.DEVELOPER_ERROR ||
                apiCode == 28444

        return if (looksUnregistered) {
            val signing = getAppSigningDetails()
            DriveAuthOutcome.Failed(
                message = "Google Cloud Android OAuth client not registered for ${signing.packageName} (SHA-1: ${signing.sha1Fingerprint}). Expand 'Google Cloud OAuth Setup' below to copy these values.",
                needsApiConsoleSetup = true
            )
        } else if (apiCode == CommonStatusCodes.CANCELED) {
            DriveAuthOutcome.Failed("Google Drive sign-in was cancelled.")
        } else {
            DriveAuthOutcome.Failed(
                message = raw.ifBlank { "Google Drive OAuth authorization failed (code ${apiCode ?: "unknown"})." },
                needsApiConsoleSetup = apiCode == CommonStatusCodes.INTERNAL_ERROR || apiCode == 16
            )
        }
    }

    suspend fun fetchUserEmail(accessToken: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://www.googleapis.com/oauth2/v3/userinfo")
                .header("Authorization", "Bearer $accessToken")
                .build()
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                val regex = """"email"\s*:\s*"([^"]+)"""".toRegex()
                regex.find(body)?.groupValues?.getOrNull(1)
            }
        }.getOrNull()
    }

    suspend fun uploadEncryptedSnapshot(
        accessToken: String,
        encryptedBytes: ByteArray,
        versionTag: String
    ): Result<DriveUploadResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = "vaultmint_backup_${System.currentTimeMillis()}_${versionTag.take(8)}.vmvault"
            val metadataJson = """{"name":"$fileName","parents":["appDataFolder"]}"""
            val metadataPart = MultipartBody.Part.createFormData(
                "metadata",
                null,
                metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType())
            )
            val mediaPart = MultipartBody.Part.createFormData(
                "file",
                fileName,
                encryptedBytes.toRequestBody("application/octet-stream".toMediaType())
            )

            val response = api.uploadEncryptedBackup(
                bearerToken = "Bearer $accessToken",
                metadata = metadataPart,
                media = mediaPart
            )
            if (!response.isSuccessful) {
                throw IllegalStateException("Google Drive upload failed (HTTP ${response.code()})")
            }
            response.body() ?: throw IllegalStateException("Empty Google Drive upload response")
        }
    }

    suspend fun listBackups(accessToken: String): Result<List<BackupHistoryEntry>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val response = api.listAppDataBackups(bearerToken = "Bearer $accessToken")
                if (!response.isSuccessful) {
                    throw IllegalStateException("Failed to fetch Drive backup history (HTTP ${response.code()})")
                }
                val files = response.body()?.files.orEmpty()
                files.map { file ->
                    BackupHistoryEntry(
                        fileId = file.id,
                        fileName = file.name,
                        modifiedTimeMillis = parseIsoTime(file.modifiedTime),
                        sizeBytes = file.size?.toLongOrNull() ?: 0L,
                        versionId = file.name.substringAfterLast("_").substringBefore(".vmvault")
                    )
                }
            }
        }

    suspend fun downloadBackup(accessToken: String, fileId: String): Result<ByteArray> =
        withContext(Dispatchers.IO) {
            runCatching {
                val response = api.downloadBackupFile(
                    bearerToken = "Bearer $accessToken",
                    fileId = fileId
                )
                if (!response.isSuccessful) {
                    throw IllegalStateException("Failed to download backup (HTTP ${response.code()})")
                }
                response.body()?.bytes()
                    ?: throw IllegalStateException("Backup download returned empty payload")
            }
        }

    fun stagePendingEncryptedBackup(encryptedBytes: ByteArray): File {
        val file = pendingBackupFile(context)
        file.writeBytes(encryptedBytes)
        return file
    }

    fun clearPendingEncryptedBackup() {
        val file = pendingBackupFile(context)
        if (file.exists()) {
            file.delete()
        }
    }

    private fun parseIsoTime(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        return runCatching {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            fmt.parse(iso)?.time ?: 0L
        }.getOrDefault(0L)
    }

    companion object {
        const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        const val USERINFO_EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"

        fun pendingBackupFile(context: Context): File =
            File(context.filesDir, "pending_encrypted_backup.vmvault")
    }
}
