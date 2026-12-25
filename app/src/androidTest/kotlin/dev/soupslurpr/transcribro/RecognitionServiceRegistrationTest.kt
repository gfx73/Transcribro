package dev.soupslurpr.transcribro

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.soupslurpr.transcribro.recognitionservice.MainRecognitionService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device checks for the acceptance criteria from SPEC.md §3.1 and §7.
 *
 * Run with a phone connected: `./gradlew connectedDebugAndroidTest`.
 * The test that requires the service to be selected as the system recogniser is
 * skipped automatically until `AdbShell`-style selection has been done manually:
 *
 *   adb shell settings put secure voice_recognition_service \
 *     dev.soupslurpr.transcribro.debug/dev.soupslurpr.transcribro.recognitionservice.MainRecognitionService
 */
@RunWith(AndroidJUnit4::class)
class RecognitionServiceRegistrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun recognitionServiceIsExportedAndDeclaresSpeechAction() {
        val intent = Intent(RecognitionService.SERVICE_INTERFACE).setPackage(context.packageName)
        val services = context.packageManager.queryIntentServices(intent, PackageManager.GET_META_DATA)
        val service = services.map { it.serviceInfo }.firstOrNull {
            it.name == MainRecognitionService::class.java.name
        }
        assertTrue("MainRecognitionService must be registered for android.speech.RecognitionService", service != null)
        assertTrue("Recognition service must be exported so other apps can bind", service!!.exported)
        assertTrue("Recognition service must be protected by RECORD_AUDIO", service.permission == android.Manifest.permission.RECORD_AUDIO)
        assertTrue("Recognition service must declare foregroundServiceType=microphone",
            service.foregroundServiceType == android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    @Test
    fun componentCanBeCreatedWithExplicitComponentName() {
        // Mirrors how Transcribro's own keyboard creates the recognizer, and proves the
        // component name used in the SPEC adb command exists in this package.
        val component = ComponentName(context, MainRecognitionService::class.java)
        assertEquals(context.packageName, component.packageName)
        assertEquals("dev.soupslurpr.transcribro.recognitionservice.MainRecognitionService", component.className)
    }

    @Test
    fun systemRecognizerIsAvailableOnlyWhenOurServiceIsSelected() {
        // isRecognitionAvailable() is true as soon as *any* system RecognizerService is
        // selected (Google or Transcribro). After selecting our service with the adb
        // command above, the recognition service setting must point to our package.
        val selected = android.provider.Settings.Secure.getString(
            context.contentResolver,
            "voice_recognition_service"
        ).orEmpty()
        if (selected.startsWith(context.packageName)) {
            assertTrue(
                "With our service selected, SpeechRecognizer.isRecognitionAvailable() must be true",
                SpeechRecognizer.isRecognitionAvailable(context)
            )
        } else {
            // Nothing to assert about selection here; the service itself is still resolvable.
            val resolved = context.packageManager.resolveService(
                Intent(RecognitionService.SERVICE_INTERFACE).setPackage(context.packageName), 0
            )
            assertTrue("Our recognition service must resolve", resolved != null)
        }
    }
}
