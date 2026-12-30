package com.garfiec.librechat.feature.agents.viewmodel

/** Whether the agent editor offers sharing; who has access is the shared `AclState`. */
data class AgentAclUiState(
    /**
     * Fail-CLOSED: whether the viewer may share THIS agent: role AGENTS.SHARE (or ADMIN), and ADMIN
     * or the agent's ACL SHARE bit; the author counts only when the bits can't be read. Both
     * `GET` and `PUT /api/permissions/agent/:id` check the ACL SHARE bit, and the PUT also runs
     * checkShareAccess for the role. False until the role, the signed-in user and the agent's bits
     * have all answered.
     */
    val canShare: Boolean = false,
    /**
     * The signed-in user or the agent's bits failed to load, and with them the viewer might be
     * able to share. The section shows this with a Retry rather than hiding itself for good.
     */
    val shareCheckFailed: Boolean = false,
    /** The Retry after [shareCheckFailed] is on its way. */
    val isCheckingShare: Boolean = false,
    /** The signed-in user, who is asked before they change their own access. */
    val viewerId: String? = null,
)
