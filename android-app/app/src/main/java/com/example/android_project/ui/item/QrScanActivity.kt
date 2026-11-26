package com.example.android_project.ui.item

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.example.android_project.R
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 물품을 넣을 때 쓰는 스캔 화면. 결과는 셋 중 하나로 돌려준다.
 *  - QR(GS25 상품 QR 주소)            → EXTRA_QR_VALUE
 *  - 상품 바코드(EAN-13·EAN-8·UPC)    → EXTRA_BARCODE
 *  - [글자 읽기]로 읽은 포장지 글자     → EXTRA_OCR_DATE(유통기한 yyyy-MM-dd), EXTRA_OCR_NAMES(상품명 후보)
 * [직접 입력]을 누르면 아무 결과 없이 닫는다. 상품명 조회는 이 화면이 하지 않는다. (ItemFormActivity가 서버에 묻는다)
 * 글자 인식은 폰 안에서만 한다. 사진은 저장하거나 밖으로 보내지 않는다.
 */
@ExperimentalGetImage
class QrScanActivity : com.example.android_project.ui.BaseActivity() {

    companion object {
        const val EXTRA_QR_VALUE = "qr_value"
        const val EXTRA_BARCODE = "barcode"
        const val EXTRA_OCR_DATE = "ocr_date"
        const val EXTRA_OCR_NAMES = "ocr_names"
    }

    private lateinit var previewView: PreviewView
    private lateinit var tvGuide: TextView
    private lateinit var btnReadText: Button
    private lateinit var cameraExecutor: ExecutorService

    // 결과를 한 번만 돌려준다.
    private val finished = AtomicBoolean(false)
    // [글자 읽기]를 누르면 다음 화면 한 장으로 글자를 읽는다.
    private val readTextRequested = AtomicBoolean(false)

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
        btnReadText = findViewById(R.id.btnReadText)
        cameraExecutor = Executors.newSingleThreadExecutor()

        findViewById<ImageView>(R.id.ivBack).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnManual).setOnClickListener { finish() }
        btnReadText.setOnClickListener {
            if (readTextRequested.compareAndSet(false, true)) {
                btnReadText.isEnabled = false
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

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                val mediaImage = imageProxy.image
                if (finished.get() || mediaImage == null) {
                    imageProxy.close()
                    return@setAnalyzer
                }
                val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

                if (readTextRequested.get()) {
                    // [글자 읽기]: 이 한 장에서 글자를 읽는다.
                    textRecognizer.process(image)
                        .addOnSuccessListener { text -> onTextRead(text) }
                        .addOnFailureListener { e ->
                            Log.e("SCAN", "글자 인식 실패", e)
                            runOnUiThread { textNotFound() }
                        }
                        .addOnCompleteListener { imageProxy.close() }
                    return@setAnalyzer
                }

                // 평소에는 QR·바코드를 찾는다.
                barcodeScanner.process(image)
                    .addOnSuccessListener { barcodes -> onBarcodes(barcodes) }
                    .addOnFailureListener { e -> Log.e("SCAN", "바코드 인식 실패", e) }
                    .addOnCompleteListener { imageProxy.close() }
            }

            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                Log.e("SCAN", "카메라 실행 실패", e)
                tvGuide.text = "카메라를 켜지 못했어요. [직접 입력]으로 넣어 주세요.\n(${e.message})"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun onBarcodes(barcodes: List<Barcode>) {
        val qr = barcodes.firstOrNull { it.format == Barcode.FORMAT_QR_CODE }?.rawValue
        val product = barcodes.firstOrNull { it.format != Barcode.FORMAT_QR_CODE }?.rawValue
            ?.takeIf { it.all(Char::isDigit) }
        val result = when {
            qr != null -> Intent().putExtra(EXTRA_QR_VALUE, qr)
            product != null -> Intent().putExtra(EXTRA_BARCODE, toGtin(product))
            else -> return
        }
        finishWith(result)
    }

    // UPC-E(8자리, 0으로 시작)는 그대로 두고, 나머지는 ML Kit가 준 숫자를 그대로 쓴다.
    private fun toGtin(raw: String): String = raw.trim()

    private fun onTextRead(text: com.google.mlkit.vision.text.Text) {
        val lines = text.textBlocks.flatMap { block ->
            block.lines.map { OcrParser.Line(it.text, it.boundingBox?.height() ?: 0) }
        }
        val date = OcrParser.findExpiryDates(lines.map { it.text }).firstOrNull()
        val names = OcrParser.findNameCandidates(lines)
        if (date == null && names.isEmpty()) {
            runOnUiThread { textNotFound() }
            return
        }
        finishWith(
            Intent()
                .putExtra(EXTRA_OCR_DATE, date?.toString())
                .putStringArrayListExtra(EXTRA_OCR_NAMES, ArrayList(names))
        )
    }

    private fun textNotFound() {
        readTextRequested.set(false)
        btnReadText.isEnabled = true
        tvGuide.text = "글자를 찾지 못했어요.\n유통기한이나 상품명이 화면 가운데에 크게 보이게 비추고 다시 눌러 주세요."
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
