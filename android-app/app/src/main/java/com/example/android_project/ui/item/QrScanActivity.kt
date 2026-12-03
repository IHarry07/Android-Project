package com.example.android_project.ui.item

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import android.util.Size
import android.view.MotionEvent
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.example.android_project.R
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 물품을 넣을 때 쓰는 스캔 화면. 두 단계로 동작한다.
 *  1) 상품 찾기: QR·상품 바코드는 비추면 자동으로 읽는다. [글자 읽기]로 포장지 글자(유통기한·상품명)를 읽을 수도 있다.
 *  2) 유통기한 읽기: QR·바코드를 찾으면 화면을 닫지 않고 이어서 포장지의 유통기한을 찾는다.
 *     확실한 날짜가 보이면 자동으로 받고, 아니면 [지금 읽기]를 누르거나 [건너뛰기]로 닫는다.
 *
 * 돌려주는 값 (있는 것만):
 *  - EXTRA_QR_VALUE  : GS25 상품 QR 주소
 *  - EXTRA_BARCODE   : 상품 바코드 숫자(EAN-13·EAN-8·UPC, GS1 표준 QR 안의 상품번호 포함)
 * 상품과 상관없는 QR은 무시하고 안내만 바꾼 뒤 계속 찾는다. (QrContent)
 *  - EXTRA_OCR_DATE  : 유통기한 yyyy-MM-dd
 *  - EXTRA_OCR_NAMES : 글자에서 찾은 상품명 후보 (QR·바코드로 이름을 못 찾았을 때 쓴다)
 * [직접 입력]을 누르면 아무 값 없이 닫는다. 글자 인식은 폰 안에서만 하고 사진은 저장하거나 보내지 않는다.
 */
@ExperimentalGetImage
class QrScanActivity : com.example.android_project.ui.BaseActivity() {

    companion object {
        const val EXTRA_QR_VALUE = "qr_value"
        const val EXTRA_BARCODE = "barcode"
        const val EXTRA_OCR_DATE = "ocr_date"
        const val EXTRA_OCR_NAMES = "ocr_names"

        // 유통기한 단계에서 자동으로 글자를 읽는 간격
        private const val AUTO_READ_INTERVAL_MS = 700L
    }

    private lateinit var previewView: PreviewView
    private lateinit var tvGuide: TextView
    private lateinit var btnLeft: Button
    private lateinit var btnRight: Button
    private lateinit var cameraExecutor: ExecutorService

    // 결과를 한 번만 돌려준다.
    private val finished = AtomicBoolean(false)
    // 버튼으로 글자 읽기를 요청했다. (다음 화면 한 장으로 읽는다)
    private val readTextRequested = AtomicBoolean(false)
    // 글자 인식이 진행 중이면 다음 장을 건너뛴다.
    private val ocrBusy = AtomicBoolean(false)

    // 2단계(유통기한 읽기)에 들어가면 1단계에서 찾은 QR·바코드를 담아 둔다.
    @Volatile private var found: Intent? = null
    @Volatile private var lastAutoRead = 0L

    private val barcodeScanner by lazy {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(
                    Barcode.FORMAT_QR_CODE,
                    Barcode.FORMAT_EAN_13,
                    Barcode.FORMAT_EAN_8,
                    Barcode.FORMAT_UPC_A,
                    Barcode.FORMAT_UPC_E,
                )
                .build()
        )
    }

    private val textRecognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    private val requestCameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera()
            else tvGuide.text = "카메라 권한이 있어야 스캔할 수 있어요.\n[직접 입력]으로 넣거나, 설정에서 권한을 허용해 주세요."
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qr_scan)

        previewView = findViewById(R.id.previewView)
        tvGuide = findViewById(R.id.tvScanGuide)
        btnLeft = findViewById(R.id.btnManual)
        btnRight = findViewById(R.id.btnReadText)
        cameraExecutor = Executors.newSingleThreadExecutor()

        findViewById<ImageView>(R.id.ivBack).setOnClickListener { finish() }

        // 1단계 버튼: [직접 입력] [글자 읽기]
        btnLeft.setOnClickListener {
            val pending = found
            if (pending != null) finishWith(pending) // 2단계 [건너뛰기]: 유통기한 없이 상품만 돌려준다
            else finish()                              // 1단계 [직접 입력]
        }
        btnRight.setOnClickListener {
            if (readTextRequested.compareAndSet(false, true)) {
                btnRight.isEnabled = false
                tvGuide.text = "글자를 읽는 중이에요. 잠시만 그대로 비춰 주세요."
            }
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            requestCameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)

        providerFuture.addListener({
            val provider = providerFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            // 기본(640x480)은 작은 QR·바코드를 잘 못 읽어서 1280x720 근처로 분석한다.
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                        )
                        .build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                val mediaImage = imageProxy.image
                if (finished.get() || mediaImage == null) {
                    imageProxy.close()
                    return@setAnalyzer
                }
                val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                val manual = readTextRequested.get()
                val datePhase = found != null

                when {
                    // 글자 읽기: 버튼을 눌렀거나, 2단계에서 자동으로 읽을 차례
                    manual || (datePhase && SystemClock.elapsedRealtime() - lastAutoRead >= AUTO_READ_INTERVAL_MS) -> {
                        if (!ocrBusy.compareAndSet(false, true)) {
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        lastAutoRead = SystemClock.elapsedRealtime()
                        textRecognizer.process(image)
                            .addOnSuccessListener { text -> onTextRead(text, manual) }
                            .addOnFailureListener { e ->
                                Log.e("SCAN", "글자 인식 실패", e)
                                if (manual) runOnUiThread { textNotFound() }
                            }
                            .addOnCompleteListener {
                                ocrBusy.set(false)
                                imageProxy.close()
                            }
                    }
                    // 1단계: QR·바코드 찾기
                    !datePhase ->
                        barcodeScanner.process(image)
                            .addOnSuccessListener { barcodes -> onBarcodes(barcodes) }
                            .addOnFailureListener { e -> Log.e("SCAN", "바코드 인식 실패", e) }
                            .addOnCompleteListener { imageProxy.close() }
                    // 2단계에서 자동 읽기 간격을 기다리는 중
                    else -> imageProxy.close()
                }
            }

            try {
                provider.unbindAll()
                val camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                // 화면을 누르면 그 위치에 초점을 맞춘다. (가까이 댄 작은 코드)
                previewView.setOnTouchListener { view, event ->
                    if (event.action == MotionEvent.ACTION_UP) {
                        val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                        camera.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
                        view.performClick()
                    }
                    true
                }
            } catch (e: Exception) {
                Log.e("SCAN", "카메라 실행 실패", e)
                tvGuide.text = "카메라를 켜지 못했어요. [직접 입력]으로 넣어 주세요.\n(${e.message})"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun onBarcodes(barcodes: List<Barcode>) {
        if (found != null) return
        val product = barcodes.firstOrNull { it.format != Barcode.FORMAT_QR_CODE }?.rawValue
            ?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
        // QR은 상품 정보가 들어 있는 것만 쓴다. 상품과 상관없는 QR(가게·이벤트 주소 등)은 건너뛰고 바코드를 계속 찾는다.
        val qr = barcodes.filter { it.format == Barcode.FORMAT_QR_CODE }
            .map { QrContent.parse(it.rawValue) }
            .firstOrNull { it !is QrContent.Unsupported }
        val result = when {
            qr is QrContent.Gs25 -> Intent().putExtra(EXTRA_QR_VALUE, qr.url)
            qr is QrContent.Barcode -> Intent().putExtra(EXTRA_BARCODE, qr.code)
            product != null -> Intent().putExtra(EXTRA_BARCODE, product)
            else -> {
                if (barcodes.any { it.format == Barcode.FORMAT_QR_CODE }) runOnUiThread { showUnsupportedQr() }
                return
            }
        }
        found = result
        lastAutoRead = SystemClock.elapsedRealtime() // 상품을 찾은 직후의 장면(바코드 쪽)은 건너뛴다
        runOnUiThread { enterDatePhase(isQr = qr != null) }
    }

    private var unsupportedShown = false

    private fun showUnsupportedQr() {
        if (found != null || unsupportedShown) return
        unsupportedShown = true
        tvGuide.text = "이 QR에는 상품 정보가 없어요.\n포장지의 바코드(막대 줄무늬)를 비춰 주세요. 계속 찾고 있어요."
    }

    // 2단계: 같은 화면에서 이어서 유통기한을 찾는다.
    private fun enterDatePhase(isQr: Boolean) {
        val what = if (isQr) "QR" else "바코드"
        tvGuide.text = "$what 을(를) 읽었어요.\n이제 포장지의 유통기한을 비춰 주세요. 보이면 자동으로 넘어가요."
        btnLeft.text = "건너뛰기"
        btnRight.text = "지금 읽기"
        btnRight.isEnabled = true
        readTextRequested.set(false)
    }

    private fun onTextRead(text: Text, manual: Boolean) {
        val lines = text.textBlocks.flatMap { block ->
            block.lines.map { OcrParser.Line(it.text, it.boundingBox?.height() ?: 0) }
        }
        val pending = found
        val lineTexts = lines.map { it.text }

        if (pending == null) {
            // 1단계 [글자 읽기]: 유통기한과 상품명 후보를 함께 돌려준다.
            val date = OcrParser.findExpiryDates(lineTexts).firstOrNull()
            val names = OcrParser.findNameCandidates(lines)
            if (date == null && names.isEmpty()) {
                runOnUiThread { textNotFound() }
                return
            }
            finishWith(Intent().putExtra(EXTRA_OCR_DATE, date?.toString()).putStringArrayListExtra(EXTRA_OCR_NAMES, ArrayList(names)))
            return
        }

        // 2단계: 자동으로는 확실한 날짜만, [지금 읽기]는 가장 그럴듯한 날짜를 받는다.
        val date = if (manual) OcrParser.findExpiryDates(lineTexts).firstOrNull() else OcrParser.findConfidentExpiry(lineTexts)
        if (date == null) {
            if (manual) runOnUiThread { textNotFound() }
            return
        }
        // 상품명을 서버에서 못 찾을 때를 대비해 글자에서 찾은 이름 후보도 같이 보낸다.
        val names = OcrParser.findNameCandidates(lines)
        finishWith(
            Intent(pending)
                .putExtra(EXTRA_OCR_DATE, date.toString())
                .putStringArrayListExtra(EXTRA_OCR_NAMES, ArrayList(names))
        )
    }

    private fun textNotFound() {
        readTextRequested.set(false)
        btnRight.isEnabled = true
        tvGuide.text = if (found != null) {
            "유통기한을 찾지 못했어요.\n날짜가 화면 가운데에 크게 보이게 비추고 다시 누르거나, [건너뛰기]를 눌러 주세요."
        } else {
            "글자를 찾지 못했어요.\n유통기한이나 상품명이 화면 가운데에 크게 보이게 비추고 다시 눌러 주세요."
        }
    }

    private fun finishWith(data: Intent) {
        if (!finished.compareAndSet(false, true)) return
        runOnUiThread {
            setResult(RESULT_OK, data)
            finish()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        barcodeScanner.close()
        textRecognizer.close()
    }
}
