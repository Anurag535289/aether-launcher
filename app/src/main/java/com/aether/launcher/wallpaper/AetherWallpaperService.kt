package com.aether.launcher.wallpaper

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class AetherWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = AetherGLEngine()

    inner class AetherGLEngine : Engine(), SensorEventListener {
        private var glSurfaceView: WallpaperGLSurfaceView? = null
        private var renderer: AetherShaderRenderer? = null
        private var sensorManager: SensorManager? = null
        private var accelSensor: Sensor? = null

        inner class WallpaperGLSurfaceView(context: Context) : GLSurfaceView(context) {
            override fun getHolder(): SurfaceHolder = surfaceHolder
            fun onDestroy() { super.onDetachedFromWindow() }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(true)
            glSurfaceView = WallpaperGLSurfaceView(this@AetherWallpaperService).apply {
                setEGLContextClientVersion(2)
                renderer = AetherShaderRenderer()
                setRenderer(renderer)
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            }
            sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            if (visible) {
                glSurfaceView?.onResume()
                accelSensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
            } else {
                glSurfaceView?.onPause()
                sensorManager?.unregisterListener(this)
            }
        }

        override fun onTouchEvent(event: MotionEvent) {
            super.onTouchEvent(event)

            if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
|---|glSurfaceView?.width?.coerceAtLeast(1) ?: 1080
                val height = glSurfaceView?.height?.coerceAtLeast(1) ?: 2400
                renderer?.setTouch(event.x / width, 1f - (event.y / height))
            }
        }

        override fun onSensorChanged(event: SensorEvent) {
            renderer?.setTilt(event.values[0] / 10f, event.values[1] / 10f)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

        override fun onDestroy() {
            super.onDestroy()
            sensorManager?.unregisterListener(this)
            glSurfaceView?.onDestroy()
        }
    }
}

private class AetherShaderRenderer : GLSurfaceView.Renderer {
    private var program = 0
    private var startTime = System.nanoTime()
    @Volatile private var tiltX = 0f
    @Volatile private var tiltY = 0f
    @Volatile private var touchX = 0.5f
    @Volatile private var touchY = 0.5f
    @Volatile private var touchPulse = 0f

    private val quadCoords = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(quadCoords.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(quadCoords); position(0) }

    fun setTilt(x: Float, y: Float) {
        tiltX = tiltX * 0.85f + x * 0.15f
        tiltY = tiltY * 0.85f + y * 0.15f
    }

    fun setTouch(x: Float, y: Float) {
        touchX = x
        touchY = y
        touchPulse = 1f
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        program = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vShader)
            GLES20.glAttachShader(it, fShader)
            GLES20.glLinkProgram(it)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val elapsed = (System.nanoTime() - startTime) / 1_000_000_000f
        touchPulse *= 0.94f

        GLES20.glUseProgram(program)
        val posHandle = GLES20.glGetAttribLocation(program, "aPosition")
        GLES20.glEnableVertexAttribArray(posHandle)
        GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uTime"), elapsed)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uTilt"), tiltX, tiltY)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uTouch"), touchX, touchY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uPulse"), touchPulse)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posHandle)
    }

    private fun compileShader(type: Int, code: String): Int =
        GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, code)
            GLES20.glCompileShader(it)
        }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec2 aPosition;
            varying vec2 vUv;
            void main() {
                vUv = aPosition * 0.5 + 0.5;
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vUv;
            uniform float uTime;
            uniform vec2 uTilt;
            uniform vec2 uTouch;
            uniform float uPulse;

            void main() {
                vec2 uv = vUv;
                vec2 p = uv - 0.5;
                vec2 parallax = uTilt * 0.14;

                float orb1 = length(p - vec2(-0.22, 0.28) + parallax * 1.4);
                float orb2 = length(p - vec2(0.28, -0.22) - parallax * 1.1);
                float wave = sin(p.x * 6.0 + uTime * 0.7 + parallax.x * 4.0) * cos(p.y * 5.0 - uTime * 0.5);

                vec3 base = vec3(0.03, 0.04, 0.07);
                vec3 indigo = vec3(0.24, 0.28, 0.78) * smoothstep(0.65, 0.05, orb1);
                vec3 cyan = vec3(0.04, 0.56, 0.68) * smoothstep(0.60, 0.05, orb2);
                vec3 depthHighlight = vec3(0.10, 0.14, 0.25) * (wave * 0.5 + 0.5) * 0.45;

                float distTouch = length(uv - uTouch);
                float ripple = smoothstep(0.28, 0.0, distTouch) * uPulse * 0.55;
                vec3 touchGlow = vec3(0.45, 0.75, 1.0) * ripple;

                vec3 color = base + indigo * 0.75 + cyan * 0.65 + depthHighlight + touchGlow;
                gl_FragColor = vec4(color, 1.0);
            }
        """
    }
}
