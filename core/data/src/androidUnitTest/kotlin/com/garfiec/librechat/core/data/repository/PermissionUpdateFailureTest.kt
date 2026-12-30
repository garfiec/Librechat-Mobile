package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.acl.toAclError
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.ResourcePermissions
import com.garfiec.librechat.core.model.UpdateResourcePermissionsRequest
import com.garfiec.librechat.core.model.acl.AclError
import com.garfiec.librechat.core.model.acl.PermissionUpdateFailure
import com.garfiec.librechat.core.network.api.PermissionsApi
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test

/** The audited permission update fails closed with retryable codes (v0.8.9-rc1, `permissionErrorCode`). */
class PermissionUpdateFailureTest {

    private val api = mockk<PermissionsApi>()
    private val detected = MutableStateFlow<DetectedBackend?>(DetectedBackend("0.9.0-rc1"))
    private val configRepository = mockk<ConfigRepository> { every { detectedBackend } returns detected }
    private val repository = PermissionsRepositoryImpl(api, configRepository)
    private val body = UpdateResourcePermissionsRequest()

    private fun refused(status: Int, code: String) = ApiException(
        statusCode = status,
        message = "Failed to update permissions",
        body = """{"error":"Failed to update permissions","details":"x","code":"$code"}""",
    )

    private suspend fun failureFor(e: Exception): Result.Error {
        coEvery { api.updateResourcePermissions("agent", "a1", body) } throws e
        return repository.updateResourcePermissions("agent", "a1", body) as Result.Error
    }

    @Test
    fun `each approved code is read whatever the status`() = runTest {
        assertThat(failureFor(refused(409, "RESOURCE_PERMISSIONS_BUSY")).permissionUpdateFailure())
            .isEqualTo(PermissionUpdateFailure.BUSY)
        assertThat(failureFor(refused(503, "RESOURCE_PERMISSIONS_UNAVAILABLE")).permissionUpdateFailure())
            .isEqualTo(PermissionUpdateFailure.UNAVAILABLE)
        assertThat(failureFor(refused(500, "PERMISSION_AUDIT_UNAVAILABLE")).permissionUpdateFailure())
            .isEqualTo(PermissionUpdateFailure.AUDIT_UNAVAILABLE)
        assertThat(failureFor(refused(500, "PRINCIPAL_PREPARATION_FAILED")).permissionUpdateFailure())
            .isEqualTo(PermissionUpdateFailure.PRINCIPAL_PREPARATION_FAILED)
        assertThat(failureFor(refused(502, "DIRECTORY_VERIFICATION_UNAVAILABLE")).permissionUpdateFailure())
            .isEqualTo(PermissionUpdateFailure.DIRECTORY_VERIFICATION_UNAVAILABLE)
    }

    @Test
    fun `an unapproved code or no code is an ordinary failure`() = runTest {
        assertThat(failureFor(refused(500, "EOTHER")).permissionUpdateFailure()).isNull()
        val plain =
            ApiException(statusCode = 400, message = "Bad", body = """{"error":"Failed to update permissions"}""")
        assertThat(failureFor(plain).permissionUpdateFailure()).isNull()
    }

    @Test
    fun `the shared access editor words each refusal`() = runTest {
        assertThat(failureFor(refused(409, "RESOURCE_PERMISSIONS_BUSY")).toAclError()).isEqualTo(AclError.BUSY)
        assertThat(failureFor(refused(503, "RESOURCE_PERMISSIONS_UNAVAILABLE")).toAclError()).isEqualTo(AclError.UNAVAILABLE)
        assertThat(failureFor(refused(500, "PERMISSION_AUDIT_UNAVAILABLE")).toAclError()).isEqualTo(AclError.AUDIT_UNAVAILABLE)
        assertThat(failureFor(refused(500, "PRINCIPAL_PREPARATION_FAILED")).toAclError())
            .isEqualTo(AclError.PRINCIPAL_PREPARATION_FAILED)
        assertThat(failureFor(refused(502, "DIRECTORY_VERIFICATION_UNAVAILABLE")).toAclError())
            .isEqualTo(AclError.DIRECTORY_VERIFICATION_UNAVAILABLE)
    }

    private val grant = UpdateResourcePermissionsRequest(
        updated = listOf(Principal(type = "user", id = "u1", accessRoleId = "agent_viewer")),
    )

    private suspend fun answered(request: UpdateResourcePermissionsRequest, reply: String): Result<ResourcePermissions> {
        coEvery { api.updateResourcePermissions("agent", "a1", request) } returns
            Json { ignoreUnknownKeys = true }.decodeFromString(ResourcePermissions.serializer(), reply)
        return repository.updateResourcePermissions("agent", "a1", request)
    }

    @Test
    fun `a grant the server answers with nobody granted is refused`() = runTest {
        val refused = answered(grant, """{"message":"Permissions updated successfully","results":{"principals":[]}}""")
        assertThat((refused as Result.Error).permissionUpdateFailure()).isEqualTo(PermissionUpdateFailure.NOT_GRANTED)
        assertThat(refused.toAclError()).isEqualTo(AclError.NOT_GRANTED)
    }

    @Test
    fun `a grant that names who it added, or doesn't say, has landed`() = runTest {
        val granted = """{"results":{"principals":[{"type":"user","id":"u1","accessRoleId":"agent_viewer"}]}}"""
        listOf(granted, """{"message":"ok"}""", """{"results":{}}""", """{"results":null}""").forEach { reply ->
            assertThat(answered(grant, reply)).isInstanceOf(Result.Success::class.java)
        }
    }

    @Test
    fun `a revoke or a public change grants nobody and still lands`() = runTest {
        val nobody = """{"results":{"principals":[],"public":false}}"""
        val revoke = UpdateResourcePermissionsRequest(removed = grant.updated)
        assertThat(answered(revoke, nobody)).isInstanceOf(Result.Success::class.java)
        assertThat(answered(UpdateResourcePermissionsRequest(public = false), nobody)).isInstanceOf(Result.Success::class.java)
    }

    private val asPublic = grant.copy(public = true, publicAccessRoleId = "agent_editor")

    private fun publicOn(version: String?) {
        detected.value = version?.let { DetectedBackend(it, BackendBuildClass.OFFICIAL) }
        coEvery { api.getResourcePermissions("agent", "a1") } returns
            ResourcePermissions(public = true, publicAccessRoleId = "agent_editor")
        coEvery { api.updateResourcePermissions("agent", "a1", any()) } returns ResourcePermissions()
    }

    @Test
    fun `a server that drops public access when it is left out is sent it`() = runTest {
        publicOn("0.8.6")
        repository.updateResourcePermissions("agent", "a1", grant)
        coVerify(exactly = 1) { api.updateResourcePermissions("agent", "a1", asPublic) }

        val off = UpdateResourcePermissionsRequest(public = false)
        repository.updateResourcePermissions("agent", "a1", off)
        coVerify(exactly = 1) { api.updateResourcePermissions("agent", "a1", off) }

        // v0.8.4 and v0.8.5 report no build, so they are unknown servers.
        publicOn(null)
        repository.updateResourcePermissions("agent", "a1", grant)
        coVerify(exactly = 2) { api.updateResourcePermissions("agent", "a1", asPublic) }
    }

    @Test
    fun `a role that can't share publicly is refused there, and still served by a server of unknown version`() = runTest {
        val forbidden = ApiException(statusCode = 403, message = "Not publicly")
        publicOn("0.8.6")
        coEvery { api.updateResourcePermissions("agent", "a1", asPublic) } throws forbidden
        assertThat(repository.updateResourcePermissions("agent", "a1", grant)).isInstanceOf(Result.Error::class.java)
        coVerify(exactly = 0) { api.updateResourcePermissions("agent", "a1", grant) }

        publicOn(null)
        coEvery { api.updateResourcePermissions("agent", "a1", asPublic) } throws forbidden
        assertThat(repository.updateResourcePermissions("agent", "a1", grant)).isInstanceOf(Result.Success::class.java)
        coVerify(exactly = 1) { api.updateResourcePermissions("agent", "a1", grant) }
    }

    @Test
    fun `nothing is sent to that server when its public state can't be read`() = runTest {
        publicOn("0.8.6")
        coEvery { api.getResourcePermissions("agent", "a1") } throws ApiException(statusCode = 500, message = "Down")
        assertThat(repository.updateResourcePermissions("agent", "a1", grant)).isInstanceOf(Result.Error::class.java)
        coVerify(exactly = 0) { api.updateResourcePermissions(any(), any(), any()) }
    }

    @Test
    fun `public access stays out of the change where the server keeps it, or on a private item`() = runTest {
        publicOn("0.8.7-rc1")
        repository.updateResourcePermissions("agent", "a1", grant)
        coVerify(exactly = 0) { api.getResourcePermissions(any(), any()) }

        publicOn("0.8.4")
        coEvery { api.getResourcePermissions("agent", "a1") } returns ResourcePermissions(public = false)
        repository.updateResourcePermissions("agent", "a1", grant)
        coVerify(exactly = 2) { api.updateResourcePermissions("agent", "a1", grant) }
    }

    @Test
    fun `a reply naming only everyone granted no one`() = runTest {
        publicOn("0.8.6")
        val refused = answered(asPublic, """{"results":{"principals":[{"type":"public","id":null}],"public":true}}""")
        assertThat((refused as Result.Error).permissionUpdateFailure()).isEqualTo(PermissionUpdateFailure.NOT_GRANTED)
    }
}
