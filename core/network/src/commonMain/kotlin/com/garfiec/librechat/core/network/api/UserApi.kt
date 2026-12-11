package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.auth.EmailChangeResponse
import com.garfiec.librechat.core.model.auth.RequestEmailChangeRequest
import com.garfiec.librechat.core.model.request.OtpVerificationRequest
import com.garfiec.librechat.core.model.request.ResendVerificationRequest
import com.garfiec.librechat.core.model.request.UserPreferencesRequest
import com.garfiec.librechat.core.model.response.AvatarUploadResponse
import com.garfiec.librechat.core.model.response.TermsAcceptResponse
import com.garfiec.librechat.core.model.response.TermsResponse
import com.garfiec.librechat.core.model.user.DisplayNameBody
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.path

class UserApi constructor(
    private val client: HttpClient,
) {
    suspend fun getUser(): User =
        client.get {
            url { path("api/user") }
        }.body()

    suspend fun deleteUser(token: String? = null, backupCode: String? = null) {
        client.delete {
            url { path("api/user/delete") }
            if (token != null || backupCode != null) {
                setBody(OtpVerificationRequest(token = token, backupCode = backupCode))
            }
        }
    }

    suspend fun resendVerification(request: ResendVerificationRequest) {
        client.post {
            url { path("api/user/verify/resend") }
            setBody(request)
        }
    }

    /**
     * `POST /api/user/email/change` (v0.8.9-rc1): sends a confirmation link to the new address. The
     * change happens only when that link is opened, on the web. Never retried: every attempt that
     * gets past validation mails the old address, and a 429 counts toward a ban.
     */
    suspend fun requestEmailChange(request: RequestEmailChangeRequest): EmailChangeResponse =
        client.post {
            url { path("api/user/email/change") }
            setBody(request)
        }.body()

    /**
     * `PATCH /api/user/preferences` (v0.8.9-rc1): the default stateful workspace scope new agents
     * get. `400` an unknown value, `403` one this deployment doesn't allow.
     */
    suspend fun updatePreferences(request: UserPreferencesRequest) {
        client.patch {
            url { path("api/user/preferences") }
            setBody(request)
        }
    }

    /**
     * `PATCH /api/user/name`: answers the stored name. `400` a name `displayNameSchema` refuses,
     * `403` while `nameChange.enabled` is off, `404` an account that is gone.
     */
    suspend fun updateDisplayName(name: String): DisplayNameBody =
        client.patch {
            url { path("api/user/name") }
            setBody(DisplayNameBody(name))
        }.body()

    suspend fun getTerms(): TermsResponse =
        client.get {
            url { path("api/user/terms") }
        }.body()

    suspend fun acceptTerms(): TermsAcceptResponse =
        client.post {
            url { path("api/user/terms/accept") }
        }.body()

    /**
     * `POST /api/files/images/avatar`. Multer infers the type from [fileName]'s extension, so it must
     * match [imageBytes]. The server rejects anything over `fileConfig.avatarSizeLimit` (2 MB by
     * default). `manual=true` is what makes the server write the URL to the user's `avatar` field.
     */
    suspend fun uploadAvatar(imageBytes: ByteArray, mimeType: String, fileName: String): AvatarUploadResponse =
        client.submitFormWithBinaryData(
            formData = formData {
                append("file", imageBytes, Headers.build {
                    append(HttpHeaders.ContentDisposition, "filename=\"$fileName\"")
                    append(HttpHeaders.ContentType, mimeType)
                })
                append("manual", "true")
            },
        ) {
            url { path("api/files/images/avatar") }
        }.body()
}
