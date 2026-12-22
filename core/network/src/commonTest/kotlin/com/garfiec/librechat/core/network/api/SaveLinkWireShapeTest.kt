package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.exhibits.SaveLibraryArtifactLinkRequest
import com.garfiec.librechat.core.model.exhibits.SeenLink
import com.garfiec.librechat.core.network.di.librechatJson
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** `PUT /api/artifacts/:id/link`: the server's strict schema requires `seen` and `version`, null included. */
class SaveLinkWireShapeTest {

    private fun encode(request: SaveLibraryArtifactLinkRequest) =
        librechatJson.encodeToString(JsonObject.serializer(), saveLinkBody(request))

    @Test
    fun aFirstLinkSendsSeenAndVersionAsNull() {
        assertEquals(
            """{"seen":null,"version":null}""",
            encode(SaveLibraryArtifactLinkRequest(seen = null, version = null)),
        )
    }

    @Test
    fun aChangeSendsTheLinkOnScreenAndTheDays() {
        assertEquals(
            """{"seen":{"linkId":"L1","revision":2},"version":3,"days":7}""",
            encode(SaveLibraryArtifactLinkRequest(seen = SeenLink("L1", 2), version = 3, days = 7)),
        )
    }
}
