package com.garfiec.librechat.feature.chat.components.artifact

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProvideArtifactDownloadsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val restoration by lazy { StateRestorationTester(composeRule) }
    private val picked = File(RuntimeEnvironment.getApplication().filesDir, "picked").apply { createNewFile() }
    private val picker = Picker()
    private var viewerOpen by mutableStateOf(true)
    private lateinit var inViewer: ArtifactDownloads

    /** The test dispatcher resumes on the I/O thread, which can't show a toast. */
    @Before
    fun muteToasts() {
        mockkStatic(Toast::class)
        every { Toast.makeText(any(), any<CharSequence>(), any()) } returns mockk(relaxed = true)
    }

    @After
    fun restoreToasts() = unmockkStatic(Toast::class)

    /** Opens the picker for a file whose viewer is then closed and the Activity recreated. */
    private fun saveThenRecreate() {
        Robolectric.buildContentProvider(Documents::class.java).create(AUTHORITY).get().file = picked
        restoration.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                ProvideArtifactDownloads { if (viewerOpen) inViewer = LocalArtifactDownloads.current }
            }
        }
        composeRule.runOnIdle {
            inViewer.onTap()
            inViewer.onDownload("a.csv", "data:text/csv,hello")
        }
        composeRule.waitUntil(5_000) { picker.launched != null }
        viewerOpen = false
        restoration.emulateSavedInstanceStateRestore()
    }

    /** Returns once the save has ended, which it always says. */
    private fun pickDocument() {
        composeRule.runOnIdle { picker.pick() }
        verify(timeout = 5_000) { Toast.makeText(any(), any<CharSequence>(), any()) }
    }

    @Test
    fun `a file is saved though its viewer closed and the Activity was recreated under the picker`() {
        saveThenRecreate()
        pickDocument()
        assertEquals("hello", picked.readText())
    }

    @Test
    fun `a save whose bytes are gone leaves no empty document`() {
        saveThenRecreate()
        File(RuntimeEnvironment.getApplication().cacheDir, "file-saver").deleteRecursively()
        pickDocument()
        assertFalse(picked.exists())
    }

    @Test
    fun `a failed save keeps a document that holds something`() {
        saveThenRecreate()
        picked.writeText("mine")
        File(RuntimeEnvironment.getApplication().cacheDir, "file-saver").deleteRecursively()
        pickDocument()
        assertEquals("mine", picked.readText())
    }

    private class Picker : ActivityResultRegistry(), ActivityResultRegistryOwner {
        var launched: Int? = null
        override val activityResultRegistry get() = this

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launched = requestCode
        }

        fun pick() {
            dispatchResult(launched!!, Activity.RESULT_OK, Intent().setData(Uri.parse("content://$AUTHORITY/document/1")))
        }
    }

    class Documents : ContentProvider() {
        lateinit var file: File

        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<String>?, sel: String?, args: Array<String>?, sort: String?) =
            MatrixCursor(arrayOf(OpenableColumns.SIZE)).apply { addRow(arrayOf(file.length())) }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            if (method == "android:deleteDocument") file.delete()
            return Bundle()
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    }

    private companion object {
        const val AUTHORITY = "test.documents"
    }
}
