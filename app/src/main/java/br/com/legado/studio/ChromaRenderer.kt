package br.com.legado.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class ChromaRenderer(
    private val onSurfaceReady: (SurfaceTexture) -> Unit
) : GLSurfaceView.Renderer {

    @Volatile var similarity: Float = 0.38f
    @Volatile var smoothness: Float = 0.12f
    @Volatile var spill: Float = 0.35f
    @Volatile var keyMode: Int = 0 // 0 = Verde, 1 = Azul, 2 = Off (Câmera limpa)
    @Volatile var isFrontCamera: Boolean = true
    @Volatile private var pendingBgBitmap: Bitmap? = null

    private var cameraTextureId = 0
    private var bgTextureId = 0
    private var surfaceTexture: SurfaceTexture? = null
    private val texMatrix = FloatArray(16)
    private var program = 0
    @Volatile private var frameAvailable = false

    private val vertexData = floatArrayOf(
        -1f, -1f, 0f, 0f,
         1f, -1f, 1f, 0f,
        -1f,  1f, 0f, 1f,
         1f,  1f, 1f, 1f
    )
    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(vertexData.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(vertexData)
        .apply { position(0) }

    fun updateBackground(bitmap: Bitmap) {
        pendingBgBitmap = bitmap
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)

        val textures = IntArray(2)
        GLES20.glGenTextures(2, textures, 0)
        cameraTextureId = textures[0]
        bgTextureId = textures[1]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        uploadBgTexture(createDefaultStudioBg())

        surfaceTexture = SurfaceTexture(cameraTextureId).apply {
            setOnFrameAvailableListener { frameAvailable = true }
        }
        surfaceTexture?.let { onSurfaceReady(it) }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (frameAvailable) {
            surfaceTexture?.updateTexImage()
            surfaceTexture?.getTransformMatrix(texMatrix)
            frameAvailable = false
        }

        pendingBgBitmap?.let { bmp ->
            uploadBgTexture(bmp)
            pendingBgBitmap = null
        }

        GLES20.glClearColor(0.04f, 0.05f, 0.07f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)

        val aPos = GLES20.glGetAttribLocation(program, "aPosition")
        val aTex = GLES20.glGetAttribLocation(program, "aTexCoord")
        vertexBuffer.position(0)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)
        GLES20.glEnableVertexAttribArray(aPos)
        vertexBuffer.position(2)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)
        GLES20.glEnableVertexAttribArray(aTex)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uCamTex"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bgTextureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uBgTex"), 1)

        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTexMatrix"), 1, false, texMatrix, 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uSimilarity"), similarity)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uSmoothness"), smoothness)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uSpill"), spill)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uKeyMode"), keyMode)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uMirror"), if (isFrontCamera) 1 else 0)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun uploadBgTexture(bitmap: Bitmap) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bgTextureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
    }

    private fun createDefaultStudioBg(): Bitmap {
        val w = 720
        val h = 1280
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(0xFF0E131B.toInt(), 0xFF1D1A12.toInt(), 0xFF0A0C10.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        return bmp
    }

    private fun buildProgram(vSrc: String, fSrc: String): Int {
        val v = compileShader(GLES20.GL_VERTEX_SHADER, vSrc)
        val f = compileShader(GLES20.GL_FRAGMENT_SHADER, fSrc)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        return p
    }

    private fun compileShader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        return s
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uCamTex;
            uniform sampler2D uBgTex;
            uniform mat4 uTexMatrix;
            uniform float uSimilarity;
            uniform float uSmoothness;
            uniform float uSpill;
            uniform int uKeyMode;
            uniform int uMirror;

            vec2 rgbToUv(vec3 rgb) {
                float u = -0.14713 * rgb.r - 0.28886 * rgb.g + 0.436 * rgb.b;
                float v =  0.615   * rgb.r - 0.51499 * rgb.g - 0.10001 * rgb.b;
                return vec2(u, v);
            }

            void main() {
                vec2 uv = vTexCoord;
                vec2 camCoord = uv;
                if (uMirror == 1) {
                    camCoord.x = 1.0 - camCoord.x;
                }
                vec2 transformed = (uTexMatrix * vec4(camCoord, 0.0, 1.0)).xy;
                vec3 fg = texture2D(uCamTex, transformed).rgb;
                vec3 bg = texture2D(uBgTex, vec2(uv.x, 1.0 - uv.y)).rgb;

                if (uKeyMode == 2) {
                    gl_FragColor = vec4(fg, 1.0);
                    return;
                }

                vec3 keyColor = (uKeyMode == 0) ? vec3(0.0, 0.75, 0.15) : vec3(0.05, 0.20, 0.85);
                float dist = distance(rgbToUv(fg), rgbToUv(keyColor));
                float alpha = smoothstep(uSimilarity, uSimilarity + max(uSmoothness, 0.02), dist);

                if (uKeyMode == 0) {
                    float gMax = max(fg.r, fg.b);
                    float spillAmount = max(0.0, fg.g - gMax);
                    fg.g -= spillAmount * uSpill;
                } else {
                    float bMax = max(fg.r, fg.g);
                    float spillAmount = max(0.0, fg.b - bMax);
                    fg.b -= spillAmount * uSpill;
                }

                vec3 color = mix(bg, fg, alpha);
                gl_FragColor = vec4(color, 1.0);
            }
        """
    }
}
