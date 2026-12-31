package com.garfiec.librechat.feature.chat.library

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class LibraryPageProblemsTest {
    @Test
    fun `the texts of a page are cut, few, and carry no signed address`() {
        val signed = "https://chat.example.com/exhibit/ab.c1-_/files/"
        fun read(raw: String) = readProblems(Json.parseToJsonElement(raw).jsonObject["params"]!!.jsonObject)

        val error = """{"message":"a\u202eb\n c at ${signed}App.tsx","path":"${signed}App.tsx","line":0}"""
        val cleaned = read(pageReport("ok", errors = error))
        assertThat(cleaned!!.items.single()).isEqualTo(LibraryProblem(LibraryProblemKind.ERROR, "a b  c at App.tsx", "App.tsx"))

        val long = read(pageReport("errors", errors = """{"message":"${"x".repeat(499)}\ud83d\ude00"}"""))
        assertThat(long!!.items.single().text).isEqualTo("x".repeat(499))

        val many = read(pageReport("errors", files = List(50) { """{"url":"$it","reason":"404"}""" }.joinToString()))
        assertThat(many!!.items).hasSize(20)

        assertThat(read(pageReport("timeout", errors = """{"message":"x"}"""))).isNull()
        assertThat(read(pageReport("errors", errors = "7,null,{}"))!!.items).containsExactly(LibraryProblem(LibraryProblemKind.ERROR, ""))
    }
}

/** A page's report as it passes it on, from the JSON objects of each list. */
internal fun pageReport(status: String, errors: String = "", files: String = "", addresses: String = "") =
    """{"method":"exhibit/report","params":{"status":"$status","errors":[$errors],""" +
        """"failedRequests":[$files],"violations":[$addresses]}}"""
