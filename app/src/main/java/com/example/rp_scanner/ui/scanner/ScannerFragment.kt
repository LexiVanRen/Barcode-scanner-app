package com.example.rp_scanner.ui.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.rp_scanner.R
import com.example.rp_scanner.databinding.FragmentScannerBinding
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import android.view.View
import androidx.lifecycle.lifecycleScope
import coil.load
import kotlinx.coroutines.launch


class ScannerFragment : Fragment() {

    private var _binding: FragmentScannerBinding? = null
    private val binding get() = _binding!!

    private var cameraProvider: ProcessCameraProvider? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var camera: Camera? = null
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val repo = com.example.rp_scanner.data.RepairRepository()

    // Save latest RP + anti-spam
    private var lastRp: String? = null
    private var lastNonRpShown: String? = null
    private var lastNonRpTimeMs: Long = 0

    private enum class Source { Live, Gallery }

    // Camera permission
    private val requestCameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCamera() else setStatusNoBarcode("Camera denied")
    }

    // Image from android gallery
    private val pickImage = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        setScanning()
        scanUri(uri)

        if (uri != null) {
            // Show the chosen image on the screen as debug
            binding.galleryImage.setImageURI(uri)
            binding.galleryImage.fadeIn()
            binding.repairimage.visibility = View.GONE
        }

    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentScannerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // Start status of text (=No barcode found)
        setStatusNoBarcode()

        // Button "choose from gallery"
        binding.btnPick?.setOnClickListener {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        // Button image fetcher from scanned barcode RP
        binding.btnFetch?.setOnClickListener {
            val rp = lastRp ?: run {
                // Toast = error/warning message pop up
                Toast.makeText(requireContext(), "No RP code to fetch", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // UI: disable + loading tekst
            binding.btnFetch?.isEnabled = false
            binding.btnFetch?.text = "Fetching..."

            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    // Ask for the repair image
                    val resp = repo.fetchRepairImage(rp)
                    // Get image URL
                    val url = resp.imageUrl

                    if (!url.isNullOrBlank()) {
                        // Image below the gallery
                        binding.repairimage?.apply {
                            visibility = View.VISIBLE
                            load(url)  // Coil builds image from URL
                        }
                    } else {
                        // Toast for no image
                        Toast.makeText(requireContext(), "No repair image found $rp", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    // Toast for general error
                    Toast.makeText(requireContext(), "Fetching error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    // Enable fetcher button at last
                    binding.btnFetch?.isEnabled = true
                    binding.btnFetch?.text = "Fetch repair image"
                }
            }
        }

        // Disable fetch, since useless without scanned RP
        binding.btnFetch?.isEnabled = false

        // Fill display on real phones better
        binding.previewScanner?.scaleType = androidx.camera.view.PreviewView.ScaleType.FILL_CENTER
    }

    override fun onResume() {
        super.onResume()
        val granted = ContextCompat.checkSelfPermission(
            requireContext(), Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) startCamera() else requestCameraPermission.launch(Manifest.permission.CAMERA)
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(requireContext())
        future.addListener({
            cameraProvider = future.get()
            bindUseCases()
        }, ContextCompat.getMainExecutor(requireContext()))
    }

    // Start camera pipeline and connect barcode analyzer
    private fun bindUseCases() {
        val provider = cameraProvider ?: return

        // Create preview and set live camera
        val preview = Preview.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .build().also { it.setSurfaceProvider(binding.previewScanner?.surfaceProvider) }

        // Set the barcode scanner
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
            .build()
        val scanner = BarcodeScanning.getClient(options)

        // Analyse the frames
        imageAnalysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST) // Most recent frame
            .build().also { analysis ->
                // Async to processor to read the barcodes
                analysis.setAnalyzer(cameraExecutor) { proxy -> processImageProxy(scanner, proxy) }
            }

        try {
            provider.unbindAll()
            // Now connect the preview and analyser together
            camera = provider.bindToLifecycle(
                viewLifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                imageAnalysis
            )
        } catch (se: SecurityException) {
            setStatusNoBarcode("Need camera permission")
        } catch (e: Exception) {
            setStatusNoBarcode("Failed to start camera: ${e.message}")
        }
    }

    /** ---------------- Status helpers ---------------- */

    // Set barcode status (error/None message)
    private fun setStatusNoBarcode(extra: String? = null) {
        binding.rpnumber?.text = extra?.let { "No barcode found\n($it)" } ?: "No barcode found"
        binding.btnFetch?.isEnabled = false
    }

    // Feedback for user when scanning
    private fun setScanning() {
        binding.rpnumber?.text = "Scanning..."
        binding.btnFetch?.isEnabled = false
    }

    // Update RP field
    private fun setRpFound(rp: String, from: Source) {
        // RP found (Live): RP123456  of  RP found (Gallery): RP123456 (==> Debug)
        val src = if (from == Source.Live) "Live" else "Gallery"
        binding.rpnumber?.text = "RP found ($src): $rp"
        binding.btnFetch?.isEnabled = true
    }

    /** ---------------- Parsing helpers ---------------- */

    // Exact RP + 6 cijfers => Safety (wrong barcodes discarded)
    private fun extractRp(text: String): String? {
        val m = Regex("""\bRP\d{6}\b""", RegexOption.IGNORE_CASE).find(text)
        return m?.value?.uppercase()
    }

    private fun maybeNotifyNonRp(foundValue: String) {
        val now = System.currentTimeMillis()
        // Only show toast if new RP is not latest or more than 2 seconds ago
        val shouldNotify = foundValue != lastNonRpShown || (now - lastNonRpTimeMs) > 2000
        if (shouldNotify) {
            lastNonRpShown = foundValue
            lastNonRpTimeMs = now
            Toast.makeText(requireContext(), "Barcode gevonden, maar geen RP-code: $foundValue", Toast.LENGTH_SHORT).show()
            if (lastRp == null) setStatusNoBarcode()
        }
    }

    /** ---------------- Live analyzer ---------------- */
    @OptIn(ExperimentalGetImage::class)
    private fun processImageProxy(
        scanner: com.google.mlkit.vision.barcode.BarcodeScanner,
        imageProxy: ImageProxy
    ) {
        // Take input image with correct rotation
        val mediaImage = imageProxy.image ?: run { imageProxy.close(); return }
        val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

        // Execute scanning
        scanner.process(image)
            .addOnSuccessListener { codes ->
                // Get text from barcode
                val raws = codes.mapNotNull { it.rawValue?.trim() }
                // Check regex
                val rp = raws.asSequence().mapNotNull { extractRp(it) }.firstOrNull()

                if (rp != null) {
                    // Update RP feedback
                    if (rp != lastRp) {
                        lastRp = rp
                        setRpFound(rp, Source.Live)
                        // Delete all images on screen
                        binding.repairimage.visibility = View.GONE
                        binding.galleryImage.visibility = View.GONE
                    }
                } else if (raws.isNotEmpty()) {
                    // No RP, but barcode found (QR code for example)
                    maybeNotifyNonRp(raws.first())
                } else if (lastRp == null) {
                    setStatusNoBarcode()
                }
            }
            .addOnCompleteListener {
                imageProxy.image?.close()
                imageProxy.close()
            }
    }

    /** ---------------- Scan from gallery---------------- */
    private fun scanUri(uri: Uri) {
        // Get input message
        val scanner = BarcodeScanning.getClient()
        val image = InputImage.fromFilePath(requireContext(), uri)

        scanner.process(image)
            .addOnSuccessListener { codes ->
                // Get the text
                val texts = codes.mapNotNull { it.rawValue ?: it.displayValue }
                    .map { it.trim() }

                // Check regex
                val rp = texts.asSequence()
                    .mapNotNull { extractRp(it) }
                    .firstOrNull()

                when {
                    rp != null -> {
                        if (rp != lastRp) {
                            lastRp = rp
                            setRpFound(rp, Source.Gallery) // “RP found (Gallery): …”
                        }
                    }
                    codes.isNotEmpty() -> {
                        maybeNotifyNonRp(texts.firstOrNull() ?: "Unknown")
                        setStatusNoBarcode()

                    }
                    else -> {
                        // No barcode at all
                        Toast.makeText(
                            requireContext(),
                            "No barcode found in image",
                            Toast.LENGTH_SHORT
                        ).show()
                        setStatusNoBarcode()
                    }
                }
            }
            .addOnFailureListener { e ->
                setStatusNoBarcode("Scan error: ${e.message}")
            }
    }


    override fun onDestroyView() {
        super.onDestroyView()
        cameraProvider?.unbindAll()
        cameraExecutor.shutdown()
        _binding = null
    }

    // Fade in for images (cleaner)
    fun View.fadeIn() {
        alpha = 0f; visibility = View.VISIBLE
        animate().alpha(1f).setDuration(1000).start()
    }

}
