package com.chaldea.translator

import android.os.Bundle
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.chaldea.translator.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var ocrEngine: OcrEngine
    private lateinit var translationEngine: TranslationEngine

    private var translatorReady = false
    private var recognizedText = ""

    private val pickImage = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) {
            return@registerForActivityResult
        }
        binding.previewImage.setImageURI(uri)
        binding.ocrText.text = getString(R.string.status_reading)
        binding.translatedText.text = ""

        ocrEngine.recognize(
            uri,
            onResult = { text ->
                recognizedText = text
                binding.ocrText.text = text.ifBlank { getString(R.string.status_empty) }
                binding.translateButton.isEnabled = text.isNotBlank()
            },
            onError = { error ->
                binding.ocrText.text = getString(R.string.status_error, error.message ?: "")
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ocrEngine = OcrEngine(this)
        translationEngine = OnDeviceTranslationEngine()

        binding.pickButton.setOnClickListener {
            pickImage.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
        binding.translateButton.setOnClickListener { translateRecognizedText() }

        prepareTranslator()
    }

    private fun prepareTranslator() {
        translationEngine.prepare(
            onReady = { translatorReady = true },
            onError = { error ->
                binding.translatedText.text =
                    getString(R.string.status_error, error.message ?: "")
            },
        )
    }

    private fun translateRecognizedText() {
        if (recognizedText.isBlank()) {
            return
        }
        if (!translatorReady) {
            binding.translatedText.text = getString(R.string.status_preparing)
            prepareTranslator()
            return
        }

        translationEngine.translate(
            recognizedText,
            onResult = { translation -> binding.translatedText.text = translation },
            onError = { error ->
                binding.translatedText.text = getString(R.string.status_error, error.message ?: "")
            },
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        ocrEngine.close()
        translationEngine.close()
    }
}
