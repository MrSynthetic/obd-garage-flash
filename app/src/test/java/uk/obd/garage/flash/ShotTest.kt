package uk.obd.garage.flash

import android.graphics.Bitmap
import android.os.Looper
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Screenshots of the one screen, before and after a (simulated) read. Saved to app/build/shots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class ShotTest {
    @Test fun screens() {
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val out = File("build/shots").apply { mkdirs() }
        fun shot(name: String, h: Int = 1720) {
            shadowOf(Looper.getMainLooper()).idle()
            val v = act.window.decorView
            v.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, 800, h)
            val b = Bitmap.createBitmap(800, h, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(b))
            File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        shot("01_start")
        val k = Kwp2000(SimEcu(emptySet(), SimEcu.DEMO, handoff = true)); k.connect()
        val info = EcuInfo.read(k)
        act.show(info, Verdict.of(info), k.greeting)
        shot("02_result", 3000)
    }
}
