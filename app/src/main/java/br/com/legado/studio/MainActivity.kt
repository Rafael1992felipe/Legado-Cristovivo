package br.com.legado.studio

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Surface
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private lateinit var glSurfaceView: GLSurfaceView
    private lateinit var renderer: ChromaRenderer
    private lateinit var prompterScroll: ScrollView
    private lateinit var prompterText: TextView
    private lateinit var btnRecord: Button
    private lateinit var btnToggleKey: Button
    private lateinit var btnPlayPrompter: Button

    private var cameraProvider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var previewSurfaceTexture: SurfaceTexture? = null
    private var lensFacing = CameraSelector.LENS_FACING_FRONT

    private val prompterHandler = Handler(Looper.getMainLooper())
    private var isPrompterPlaying = false
    private val scrollRunnable = object : Runnable {
        override fun run() {
            if (isPrompterPlaying) {
                prompterScroll.smoothScrollBy(0, 3)
                prompterHandler.postDelayed(this, 40)
            }
        }
    }

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms.values.all { it }) {
            startCamera()
        } else {
            Toast.makeText(this, "Permita câmera e microfone para usar o app.", Toast.LENGTH_LONG).show()
        }
    }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { loadBackgroundFromUri(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        glSurfaceView = findViewById(R.id.glSurfaceView)
        prompterScroll = findViewById(R.id.prompterScroll)
        prompterText = findViewById(R.id.prompterText)
        btnRecord = findViewById(R.id.btnRecord)
        btnToggleKey = findViewById(R.id.btnToggleKey)
        btnPlayPrompter = findViewById(R.id.btnPlayPrompter)

        glSurfaceView.setEGLContextClientVersion(2)
        renderer = ChromaRenderer { st ->
            previewSurfaceTexture = st
            runOnUiThread { checkPermissionsAndStart() }
        }
        glSurfaceView.setRenderer(renderer)
        glSurfaceView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY

        setupControls()
    }

    private fun setupControls() {
        findViewById<Button>(R.id.btnTogglePrompter).setOnClickListener {
            prompterScroll.visibility = if (prompterScroll.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        findViewById<Button>(R.id.btnEditScript).setOnClickListener {
            val input = EditText(this).apply {
                setText(prompterText.text.toString())
                minLines = 6
            }
            AlertDialog.Builder(this)
                .setTitle("Editar roteiro do Teleprompter")
                .setView(input)
                .setPositiveButton("Salvar") { _, _ ->
                    prompterText.text = input.text.toString()
                    prompterScroll.scrollTo(0, 0)
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        findViewById<Button>(R.id.btnSwitchCamera).setOnClickListener {
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
                CameraSelector.LENS_FACING_BACK
            } else {
                CameraSelector.LENS_FACING_FRONT
            }
            renderer.isFrontCamera = (lensFacing == CameraSelector.LENS_FACING_FRONT)
            startCamera()
        }

        findViewById<Button>(R.id.btnPickBg).setOnClickListener {
            pickImageLauncher.launch("image/*")
        }

        btnToggleKey.setOnClickListener {
            renderer.keyMode = (renderer.keyMode + 1) % 3
            btnToggleKey.text = when (renderer.keyMode) {
                0 -> "Chroma: VERDE"
                1 -> "Chroma: AZUL"
                else -> "Chroma: OFF"
            }
        }

        btnPlayPrompter.setOnClickListener {
            isPrompterPlaying = !isPrompterPlaying
            btnPlayPrompter.text = if (isPrompterPlaying) "Pausar" else "Rolar"
            if (isPrompterPlaying) prompterHandler.post(scrollRunnable)
        }

        findViewById<SeekBar>(R.id.seekSimilarity).setOnSeekBarChangeListener(simpleSeek { p ->
            renderer.similarity = 0.05f + (p / 100f) * 0.70f
        })
        findViewById<SeekBar>(R.id.seekSmoothness).setOnSeekBarChangeListener(simpleSeek { p ->
            renderer.smoothness = 0.02f + (p / 100f) * 0.35f
        })
        findViewById<SeekBar>(R.id.seekSpill).setOnSeekBarChangeListener(simpleSeek { p ->
            renderer.spill = p / 100f
        })

        btnRecord.setOnClickListener { toggleRecording() }
    }

    private fun simpleSeek(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) = onChange(progress)
        override fun onStartTrackingTouch(sb: SeekBar?) {}
        override fun onStopTrackingTouch(sb: SeekBar?) {}
    }

    private fun checkPermissionsAndStart() {
        val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) startCamera() else permLauncher.launch(missing.toTypedArray())
    }

    private fun startCamera() {
        val st = previewSurfaceTexture ?: return
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            cameraProvider = providerFuture.get()
            val preview = Preview.Builder().build().also { p ->
                p.setSurfaceProvider { request ->
                    st.setDefaultBufferSize(request.resolution.width, request.resolution.height)
                    val surface = Surface(st)
                    request.provideSurface(surface, ContextCompat.getMainExecutor(this)) {
                        surface.release()
                    }
                }
            }

            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.HD))
                .build()
            videoCapture = VideoCapture.withOutput(recorder)

            val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
            try {
                cameraProvider?.unbindAll()
                cameraProvider?.bindToLifecycle(this, selector, preview, videoCapture)
            } catch (e: Exception) {
                Toast.makeText(this, "Erro ao iniciar câmera: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun toggleRecording() {
        val vc = videoCapture ?: return
        val cur = activeRecording
        if (cur != null) {
            cur.stop()
            activeRecording = null
            return
        }

        val name = "LEGADO_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/LegadoStudio")
        }

        val outputOptions = MediaStoreOutputOptions.Builder(
            contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(values).build()

        var pending = vc.output.prepareRecording(this, outputOptions)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            pending = pending.withAudioEnabled()
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    btnRecord.text = "■ PARAR"
                }
                is VideoRecordEvent.Finalize -> {
                    btnRecord.text = "● GRAVAR VÍDEO"
                    activeRecording = null
                    if (!event.hasError()) {
                        Toast.makeText(this, "Salvo em DCIM/LegadoStudio!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Erro ao gravar: ${event.error}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun loadBackgroundFromUri(uri: Uri) {
        try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val bmp = BitmapFactory.decodeStream(stream)
                if (bmp != null) {
                    renderer.updateBackground(bmp)
                    Toast.makeText(this, "Cenário aplicado!", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Erro ao abrir imagem.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        glSurfaceView.onResume()
    }

    override fun onPause() {
        super.onPause()
        isPrompterPlaying = false
        glSurfaceView.onPause()
    }
}
