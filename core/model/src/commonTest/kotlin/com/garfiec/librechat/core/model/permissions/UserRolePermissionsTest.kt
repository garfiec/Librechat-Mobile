package com.garfiec.librechat.core.model.permissions

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserRolePermissionsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun projectsAreAllowedWhenTheRoleHasNoProjectsEntry() {
        val role = UserRolePermissions(name = "USER", permissions = mapOf("PROMPTS" to mapOf("USE" to true)))
        assertTrue(role.canUseProjects())
        assertTrue(role.canCreateProjects())
    }

    @Test
    fun projectsCreateNeedsUseAsWell() {
        val noUse =
            UserRolePermissions(name = "USER", permissions = mapOf("PROJECTS" to mapOf("USE" to false, "CREATE" to true)))
        assertFalse(noUse.canUseProjects())
        assertFalse(noUse.canCreateProjects())
        val noCreate =
            UserRolePermissions(name = "USER", permissions = mapOf("PROJECTS" to mapOf("USE" to true, "CREATE" to false)))
        assertTrue(noCreate.canUseProjects())
        assertFalse(noCreate.canCreateProjects())
    }

    @Test
    fun hasAccessReturnsTrueWhenPermissionExplicitlyGranted() {
        val role = UserRolePermissions(
            name = "ADMIN",
            permissions = mapOf("PROMPTS" to mapOf("USE" to true)),
        )
        assertTrue(role.hasAccess(PermissionType.PROMPTS, Permission.USE))
    }

    @Test
    fun hasAccessReturnsFalseWhenPermissionExplicitlyDenied() {
        val role = UserRolePermissions(
            name = "ADMIN",
            permissions = mapOf("PROMPTS" to mapOf("USE" to false)),
        )
        assertFalse(role.hasAccess(PermissionType.PROMPTS, Permission.USE))
    }

    @Test
    fun hasAccessReturnsTrueWhenPermissionTypeMissing() {
        val role = UserRolePermissions(
            name = "ADMIN",
            permissions = mapOf("PROMPTS" to mapOf("USE" to true)),
        )
        // AGENTS type not in map → permissive default
        assertTrue(role.hasAccess(PermissionType.AGENTS, Permission.USE))
    }

    @Test
    fun hasAccessReturnsTrueWhenActionMissingWithinKnownType() {
        val role = UserRolePermissions(
            name = "ADMIN",
            permissions = mapOf("PROMPTS" to mapOf("USE" to false)),
        )
        // CREATE action absent under PROMPTS → permissive default
        assertTrue(role.hasAccess(PermissionType.PROMPTS, Permission.CREATE))
    }

    @Test
    fun hasAccessReturnsTrueForEveryPermissionWhenPermissionsMapEmpty() {
        val role = UserRolePermissions(name = "ADMIN", permissions = emptyMap())
        assertTrue(role.hasAccess(PermissionType.PROMPTS, Permission.USE))
        assertTrue(role.hasAccess(PermissionType.AGENTS, Permission.CREATE))
        assertTrue(role.hasAccess(PermissionType.MCP_SERVERS, Permission.USE))
    }

    @Test
    fun deserializesLiveRolesAdminResponseFromV085Rc1() {
        // Captured 2026-04-24 from `GET /api/roles/ADMIN` on v0.8.5-rc1 test server
        // with mongo roles seeded from an earlier USE=false configuration.
        val decoded = json.decodeFromString(UserRolePermissions.serializer(), LIVE_ADMIN_ROLE_JSON)

        assertEquals("ADMIN", decoded.name)
        assertEquals("", decoded.description)

        // Spot-check a mix of denied + granted permissions from the live response.
        assertFalse(decoded.hasAccess(PermissionType.PROMPTS, Permission.USE))
        assertTrue(decoded.hasAccess(PermissionType.PROMPTS, Permission.CREATE))
        assertFalse(decoded.hasAccess(PermissionType.AGENTS, Permission.USE))
        assertFalse(decoded.hasAccess(PermissionType.MEMORIES, Permission.USE))
        assertTrue(decoded.hasAccess(PermissionType.MEMORIES, Permission.CREATE))
        assertFalse(decoded.hasAccess(PermissionType.MCP_SERVERS, Permission.USE))
        assertFalse(decoded.hasAccess(PermissionType.MARKETPLACE, Permission.USE))
        assertTrue(decoded.hasAccess(PermissionType.BOOKMARKS, Permission.USE))
        assertTrue(decoded.hasAccess(PermissionType.MULTI_CONVO, Permission.USE))
        assertTrue(decoded.hasAccess(PermissionType.TEMPORARY_CHAT, Permission.USE))
        assertTrue(decoded.hasAccess(PermissionType.RUN_CODE, Permission.USE))
        assertTrue(decoded.hasAccess(PermissionType.WEB_SEARCH, Permission.USE))
        assertTrue(decoded.hasAccess(PermissionType.FILE_SEARCH, Permission.USE))
        assertFalse(decoded.hasAccess(PermissionType.REMOTE_AGENTS, Permission.USE))
        assertFalse(decoded.hasAccess(PermissionType.REMOTE_AGENTS, Permission.CREATE))
    }

    @Test
    fun deserializesMinimalRolePayload() {
        val minimal = """{"name":"USER","permissions":{}}"""
        val decoded = json.decodeFromString(UserRolePermissions.serializer(), minimal)
        assertEquals("USER", decoded.name)
        assertTrue(decoded.permissions.isEmpty())
        assertTrue(decoded.hasAccess(PermissionType.PROMPTS, Permission.USE))
    }

    @Test
    fun ignoresUnknownTopLevelFieldsFromServer() {
        // Live payload includes `_id` and `__v` which aren't in our model; ensure it deserializes.
        val json = Json { ignoreUnknownKeys = true }
        val payload = """{"_id":"abc","name":"ADMIN","__v":0,"permissions":{"PROMPTS":{"USE":true}}}"""
        val decoded = json.decodeFromString(UserRolePermissions.serializer(), payload)
        assertEquals("ADMIN", decoded.name)
        assertTrue(decoded.hasAccess(PermissionType.PROMPTS, Permission.USE))
    }

    private companion object {
        // Verbatim response body from the running v0.8.5-rc1 test server, 2026-04-24.
        private val LIVE_ADMIN_ROLE_JSON = """
            {
                "_id": "69eab599e5c9757247ad5c21",
                "name": "ADMIN",
                "permissions": {
                    "BOOKMARKS": { "USE": true },
                    "PROMPTS": {
                        "USE": false,
                        "CREATE": true,
                        "SHARE": false,
                        "SHARE_PUBLIC": false
                    },
                    "MEMORIES": {
                        "USE": false,
                        "CREATE": true,
                        "UPDATE": true,
                        "READ": true,
                        "OPT_OUT": true
                    },
                    "AGENTS": {
                        "USE": false,
                        "CREATE": true,
                        "SHARE": false,
                        "SHARE_PUBLIC": false
                    },
                    "MULTI_CONVO": { "USE": true },
                    "TEMPORARY_CHAT": { "USE": true },
                    "RUN_CODE": { "USE": true },
                    "WEB_SEARCH": { "USE": true },
                    "PEOPLE_PICKER": {
                        "VIEW_USERS": true,
                        "VIEW_GROUPS": true,
                        "VIEW_ROLES": true
                    },
                    "MARKETPLACE": { "USE": false },
                    "FILE_SEARCH": { "USE": true },
                    "FILE_CITATIONS": { "USE": true },
                    "MCP_SERVERS": {
                        "USE": false,
                        "CREATE": true,
                        "SHARE": false,
                        "SHARE_PUBLIC": false
                    },
                    "REMOTE_AGENTS": {
                        "USE": false,
                        "CREATE": false,
                        "SHARE": false,
                        "SHARE_PUBLIC": false
                    }
                },
                "__v": 0,
                "description": ""
            }
        """.trimIndent()
    }

    @Test
    fun shareGroupsScopesGroupAndRoleGrantsApartFromPeople() {
        val role = UserRolePermissions(
            name = "USER",
            permissions = mapOf(
                "AGENTS" to mapOf("SHARE" to true, "SHARE_GROUPS" to false, "SHARE_PUBLIC" to false),
                "PEOPLE_PICKER" to mapOf("VIEW_USERS" to true, "VIEW_GROUPS" to true, "VIEW_ROLES" to true),
            ),
        )
        val scopes = role.shareScopes(PermissionType.AGENTS)
        assertTrue(scopes.allows("user"))
        assertFalse(scopes.allows("group"))
        assertFalse(scopes.allows("role"))
        assertTrue(scopes.canShare)
    }

    @Test
    fun anArtifactIsSharedByItsOwnScopes() {
        val role = UserRolePermissions(
            name = "USER",
            permissions = mapOf(
                "ARTIFACTS" to mapOf("USE" to true, "SHARE" to false, "SHARE_PUBLIC" to false),
                "PEOPLE_PICKER" to mapOf("VIEW_USERS" to true),
            ),
        )
        assertFalse(role.shareScopes(PermissionType.ARTIFACTS).allows("user"))
    }

    @Test
    fun shareGroupsFallsBackToShareOnAnOlderServer() {
        val role = UserRolePermissions(
            name = "USER",
            permissions = mapOf(
                "SKILLS" to mapOf("SHARE" to true),
                "PEOPLE_PICKER" to mapOf("VIEW_GROUPS" to true),
            ),
        )
        val scopes = role.shareScopes(PermissionType.SKILLS)
        assertTrue(scopes.allows("group"))
        assertFalse(scopes.allows("user"))
    }

    @Test
    fun noShareScopeAndNoPublicMeansNothingToShare() {
        val role = UserRolePermissions(
            name = "USER",
            permissions = mapOf(
                "PROMPTS" to mapOf("SHARE" to false, "SHARE_GROUPS" to true, "SHARE_PUBLIC" to false),
                "PEOPLE_PICKER" to mapOf("VIEW_USERS" to true),
            ),
        )
        assertFalse(role.shareScopes(PermissionType.PROMPTS).canShare)
        assertFalse(null.shareScopes(PermissionType.PROMPTS).canShare)
    }

    private fun agentSharer(
        name: String = "USER",
        people: Boolean,
        groups: Boolean,
        views: Array<String>,
        type: String = "AGENTS",
    ) = UserRolePermissions(
        name = name,
        permissions = mapOf(
            type to mapOf("SHARE" to people, "SHARE_GROUPS" to groups),
            "PEOPLE_PICKER" to views.associateWith { true },
        ),
    )

    @Test
    fun aPeopleSearchNamesTheTypesTheRoleMayGrantAndLookUp() {
        val all = arrayOf("VIEW_USERS", "VIEW_GROUPS", "VIEW_ROLES")
        fun types(role: UserRolePermissions?) = role.grantableSearchTypes(PermissionType.AGENTS)

        assertEquals(listOf("group", "role"), types(agentSharer(people = false, groups = true, views = all)))
        assertEquals(listOf("user"), types(agentSharer(people = true, groups = false, views = all)))
        assertEquals(listOf("group"), types(agentSharer(people = false, groups = true, views = arrayOf("VIEW_USERS", "VIEW_GROUPS"))))
        // Everything, or nothing: no filter is sent, since an empty one means every type.
        assertNull(types(agentSharer(people = true, groups = true, views = all)))
        assertNull(types(agentSharer(people = false, groups = false, views = all)))
        assertNull(types(null))
    }

    /** Servers up to v0.8.7 check an admin's own lookups, so naming a type without one is a 403. */
    @Test
    fun anAdminsSearchNamesNoTypeItsOwnPickerFlagsLeaveOut() {
        fun types(view: String) = agentSharer("ADMIN", people = true, groups = false, views = arrayOf(view), type = "SKILLS")
            .grantableSearchTypes(PermissionType.SKILLS)
        assertEquals(listOf("user"), types("VIEW_USERS"))
        assertNull(types("VIEW_GROUPS"))
    }

    @Test
    fun anAdminSharesAgentsWithAnyoneButStillNeedsSharePublic() {
        val scopes = agentSharer("ADMIN", people = false, groups = false, views = emptyArray()).shareScopes(PermissionType.AGENTS)
        assertTrue(listOf("user", "group", "role").all(scopes::allows))
        assertFalse(scopes.everyone)
    }
}
