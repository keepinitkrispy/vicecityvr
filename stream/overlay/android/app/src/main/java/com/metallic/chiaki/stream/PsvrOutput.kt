// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.stream

import android.app.Activity
import android.app.AlertDialog
import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.net.Uri
import android.opengl.GLSurfaceView
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

// Ordinals are the view IDs consumed by the PSVR fragment shader.
enum class PsvrView { FLAT, STEREO, FUSION, EYE_ID }

data class PsvrEye(val x: Float = 0f, val y: Float = 0f, val scale: Float = 1f)
data class PsvrCalibration(val left: PsvrEye = PsvrEye(), val right: PsvrEye = PsvrEye(),
                           val swap: Boolean = false, val warp: Boolean = false,
                           val k1: Float = .22f, val k2: Float = .24f) {
    fun eye(i: Int) = if (i == 0) left else right
    fun withEye(i: Int, e: PsvrEye) = if (i == 0) copy(left=e) else copy(right=e)
    fun json(): String {
        fun obj(e: PsvrEye) = JSONObject().put("x",e.x.toDouble()).put("y",e.y.toDouble()).put("scale",e.scale.toDouble())
        return JSONObject().put("version",1).put("eyes",org.json.JSONArray().put(obj(left)).put(obj(right)))
            .put("swap",swap).put("warp",warp).put("k1",k1.toDouble()).put("k2",k2.toDouble()).toString()
    }
    companion object {
        fun parse(s: String): PsvrCalibration {
            val j = JSONObject(s); val eyes = j.getJSONArray("eyes")
            fun eye(i: Int): PsvrEye {
                val e=eyes.getJSONObject(i)
                return PsvrEye(e.getDouble("x").toFloat().coerceIn(-440f,440f),
                    e.getDouble("y").toFloat().coerceIn(-490f,490f),
                    e.getDouble("scale").toFloat().coerceIn(.5f,1.6f))
            }
            return PsvrCalibration(eye(0),eye(1),j.optBoolean("swap"),j.optBoolean("warp"),
                j.optDouble("k1",.22).toFloat(),j.optDouble("k2",.24).toFloat())
        }
    }
}

/** Direct MediaCodec -> GL -> PSVR presentation. Phone stays the input surface. */
class PsvrOutput(private val activity: Activity, display: Display, width: Int, height: Int,
                 onSurface: (android.view.Surface) -> Unit): Presentation(activity,display) {
    companion object {
        fun find(context: Context): Display? =
            context.getSystemService(DisplayManager::class.java)
                ?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                ?.firstOrNull { it.isValid && (it.name.contains("SIE",true) || it.name.contains("PSVR",true)) &&
                    (it.mode.physicalWidth == 1920 && it.mode.physicalHeight == 1080) }
    }
    private val prefs = activity.getSharedPreferences("psvr_live",Context.MODE_PRIVATE)
    private fun imported(): PsvrCalibration? = try {
        val result=activity.contentResolver.call(Uri.parse("content://cal.psvr.alignment"),"read",null,null)
        result?.getString("calibration")?.let { PsvrCalibration.parse(it) }
    } catch (_: Exception) { null }
    private var calibration = prefs.getString("calibration",null)?.let {
        try { PsvrCalibration.parse(it) } catch (_: Exception) { null }
    } ?: imported() ?: PsvrCalibration()
    private val glView = GLSurfaceView(context)
    val renderer = VideoRenderer(width,height,false,0f,null,{ glView.requestRender() },onSurface)
    private var released = false
    override fun onCreate(state: android.os.Bundle?) {
        super.onCreate(state)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        window?.decorView?.systemUiVisibility = 5894
        glView.setEGLContextClientVersion(3)
        glView.setEGLConfigChooser(8,8,8,0,0,0)
        glView.preserveEGLContextOnPause = true
        renderer.psvrCalibration = calibration
        renderer.pinnedMap = prefs.getBoolean("pinned_map", true)
        renderer.mapPin = GameProfile.load(activity).pin
        renderer.psvrView = if (prefs.getBoolean("stereo_confirmed", false)) PsvrView.STEREO else PsvrView.FLAT
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        setContentView(glView)
    }
    // DualSense / gamepad input that lands on the headset display goes to the stream, like Momiji's own second screen.
    // (With per-display focus, e.g. Pixel desktop mode, the headset window can hold focus and would otherwise eat it.)
    override fun dispatchKeyEvent(event: KeyEvent) = activity.dispatchKeyEvent(event)
    override fun dispatchGenericMotionEvent(event: MotionEvent) = activity.dispatchGenericMotionEvent(event)
    fun resumeOutput() { if (!released) glView.onResume() }
    fun releaseOutput() {
        if (released) return
        released=true
        glView.onPause()
        renderer.release()
        dismiss()
    }
    /** Head tracking, from any thread: the screen stays fixed in space while the head turns */
    /** Called when the Align panel switches the game profile */
    var onGameChanged: ((GameProfile) -> Unit)? = null
    /** Head direction from straight ahead, for the pinned minimap; any thread (drawn with the next setHead) */
    fun setBody(yaw: Float, pitch: Float) { renderer.bodyYaw = yaw; renderer.bodyPitch = pitch }
    fun setHead(yaw: Float, pitch: Float, size: Float) {
        renderer.headYaw = yaw; renderer.headPitch = pitch; renderer.screenSize = size
        if (!released) glView.requestRender()
    }
    private fun apply(c: PsvrCalibration) {
        calibration=c; renderer.psvrCalibration=c; glView.requestRender()
    }
    private fun showView(view: PsvrView) {
        renderer.psvrView = view
        glView.requestRender()
    }
    private fun save(stereo: Boolean) {
        prefs.edit().putString("calibration", calibration.json()).putBoolean("stereo_confirmed", stereo).apply()
        showView(if (stereo) PsvrView.STEREO else PsvrView.FLAT)
    }
    fun showAlignment() {
        if (released) return
        showView(PsvrView.FUSION)
        var eye=0; var step=2f
        val layout=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL; setPadding(12,8,12,8) }
        val status=TextView(activity).apply { setTextColor(Color.WHITE); gravity=Gravity.CENTER }
        layout.addView(status)
        fun refresh() { val e=calibration.eye(eye); status.text =
            "${if(eye==0) "LEFT" else "RIGHT"} | X ${e.x.toInt()} Y ${e.y.toInt()} | Scale ${"%.3f".format(java.util.Locale.US,e.scale)} | ${if(step==2f) "Fine" else "Coarse"} | Lens ${calibration.warp} | Swap ${calibration.swap}" }
        fun change(dx:Float=0f,dy:Float=0f,mult:Float=1f) {
            val e=calibration.eye(eye)
            apply(calibration.withEye(eye,PsvrEye((e.x+dx).coerceIn(-440f,440f),(e.y+dy).coerceIn(-490f,490f),(e.scale*mult).coerceIn(.5f,1.6f))))
            refresh()
        }
        fun row(vararg buttons: Pair<String,()->Unit>) {
            val r=LinearLayout(activity); layout.addView(r)
            for ((name,action) in buttons) {
                val b=Button(activity).apply { text=name; isAllCaps=false; minWidth=0; minimumWidth=0; setPadding(0,0,0,0); setOnClickListener { action() } }
                r.addView(b,LinearLayout.LayoutParams(0,-2,1f))
            }
        }
        row("Fusion grid" to { showView(PsvrView.FUSION) },
            "Eye ID" to { showView(PsvrView.EYE_ID) },
            "Flat game" to { showView(PsvrView.FLAT) })
        row("Left eye" to {eye=0;refresh()}, "Right eye" to {eye=1;refresh()}, "Fine/coarse" to {step=if(step==2f)10f else 2f;refresh()})
        row("Left" to {change(dx=-step)}, "Up" to {change(dy=-step)}, "Right" to {change(dx=step)})
        row("Smaller" to {change(mult=if(step==2f).996f else .98f)}, "Down" to {change(dy=step)}, "Larger" to {change(mult=if(step==2f)1.004f else 1.02f)})
        row("Reset eye" to {apply(calibration.withEye(eye,PsvrEye()));refresh()}, "Swap" to {apply(calibration.copy(swap=!calibration.swap));refresh()},
            "Lens" to {apply(calibration.copy(warp=!calibration.warp));refresh()})
        fun tune(key: String, label: String, factor: Float, default: Float, min: Float, max: Float) {
            val v = (prefs.getFloat(key, default) * factor).coerceIn(min, max)
            prefs.edit().putFloat(key, v).apply(); status.text = "$label ${"%.1f".format(java.util.Locale.US, v)}"
        }
        fun tuneDelay(delta: Int) {
            val v = (prefs.getInt("cam_delay_ms", 80) + delta).coerceIn(0, 400)
            prefs.edit().putInt("cam_delay_ms", v).apply(); status.text = "Delay $v ms"
        }
        row("Camera slower" to { tune("cam_speed", "Camera speed", 1f / 1.15f, 4f, 0.5f, 20f) },
            "Camera faster" to { tune("cam_speed", "Camera speed", 1.15f, 4f, 0.5f, 20f) })
        row("Delay -10 ms" to { tuneDelay(-10) }, "Delay +10 ms" to { tuneDelay(10) })
        row("Game: ${GameProfile.load(activity).name}" to {
            val g = GameProfile.next(activity)
            renderer.mapPin = g.pin; glView.requestRender(); onGameChanged?.invoke(g)
            status.text = "Game: ${g.name} (reopen this panel to see it on the button)"
        })
        row("Pinned minimap on/off" to {
            val on = !prefs.getBoolean("pinned_map", true)
            prefs.edit().putBoolean("pinned_map", on).apply(); renderer.pinnedMap = on; glView.requestRender()
            status.text = if (on) "Pinned minimap on" else "Pinned minimap off"
        })
        row("Screen smaller" to { tune("screen_size", "Screen size", 1f / 1.05f, 0.85f, 0.4f, 2.5f) },
            "Screen larger" to { tune("screen_size", "Screen size", 1.05f, 0.85f, 0.4f, 2.5f) })
        row("Import saved alignment" to {
            val c=imported()
            if(c!=null){apply(c);refresh()}else android.widget.Toast.makeText(activity,"Alignment app does not expose saved values yet",android.widget.Toast.LENGTH_LONG).show()
        })
        refresh()
        AlertDialog.Builder(activity).setTitle("Live PSVR alignment").setView(layout)
            .setPositiveButton("Save / flat") { _,_ -> save(false) }
            .setNeutralButton("Save / stereo") { _,_ -> save(true) }
            .setOnCancelListener { save(false) }
            .show()
    }
}
