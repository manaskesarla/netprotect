package com.netprotect.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/** Needs the emulators running on the computer: `npm --prefix firebase run emulators`. */
@RunWith(AndroidJUnit4::class)
class EmulatorAccessTest {
    @Test
    fun unauthorisedReadIsRefused() {
        val backend = createBackend(InstrumentationRegistry.getInstrumentation().targetContext)
        backend.auth.signOut()
        try {
            Tasks.await(backend.db.document("households/home_01").get(Source.SERVER), 30, TimeUnit.SECONDS)
            fail("The read was allowed")
        } catch (e: ExecutionException) {
            val cause = e.cause as FirebaseFirestoreException
            assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, cause.code)
        }
    }
}
