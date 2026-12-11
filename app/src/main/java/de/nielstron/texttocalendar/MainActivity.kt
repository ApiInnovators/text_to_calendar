package de.nielstron.texttocalendar

import com.google.android.play.core.review.ReviewManagerFactory
import androidx.lifecycle.Lifecycle
import android.content.ActivityNotFoundException
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.text.SpannedString
import android.util.Log
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.MobileAds
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
// import dev.langchain4j.data.message.UserMessage
// import dev.langchain4j.model.openai.OpenAiChatModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.time.ZonedDateTime
import java.util.TimeZone

@Serializable
data class RawEvent(
    val title: String = "",
    val summary: String = "",
    val location: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
)

data class ProperEvent(
    val title: String,
    val description: String,
    val startTime: ZonedDateTime?,
    val location: String? = null,
    val endTime: ZonedDateTime? = null,
    val allDay: Boolean = false,
)


class MainActivity : AppCompatActivity() {

    private val reviewPrefs by lazy { getSharedPreferences("play_review", MODE_PRIVATE) }
    private val updatePrefs by lazy { getSharedPreferences("play_updates", MODE_PRIVATE) }
    private val updateManager: AppUpdateManager by lazy { AppUpdateManagerFactory.create(this) }
    private var updateReadyDialogShown = false
    private val updateResult = registerForActivityResult(StartIntentSenderForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) Log.i("InAppUpdate", "User did not complete the update flow")
    }
    private val updateListener = InstallStateUpdatedListener { state ->
        if (state.installStatus() == InstallStatus.DOWNLOADED) showReadyToInstallUpdate()
    }

    override fun onStart() {
        super.onStart()
        updateManager.registerListener(updateListener)
        requestAvailableUpdate()
        if (!editing && !busy && intent.action == Intent.ACTION_MAIN && reviewPrefs.getInt("drafts", 0) >= 3 &&
            reviewPrefs.getBoolean("multipleDays", false)) {
            requestPlayReview()
        }
    }

    override fun onStop() {
        updateManager.unregisterListener(updateListener)
        super.onStop()
    }

    private fun requestAvailableUpdate() {
        if (intent.action != Intent.ACTION_MAIN) return
        updateManager.appUpdateInfo.addOnSuccessListener(this) { info ->
            val requestedVersion = updatePrefs.getInt("requestedVersion", 0)
            if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
                info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE) &&
                info.availableVersionCode() > requestedVersion) {
                updatePrefs.edit().putInt("requestedVersion", info.availableVersionCode()).apply()
                updateManager.startUpdateFlowForResult(
                    info,
                    updateResult,
                    AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build()
                )
            } else if (info.installStatus() == InstallStatus.DOWNLOADED) {
                showReadyToInstallUpdate()
            }
        }
    }

    private fun showReadyToInstallUpdate() {
        if (updateReadyDialogShown || isFinishing || isDestroyed) return
        updateReadyDialogShown = true
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.update_ready_title)
            .setMessage(R.string.update_ready_message)
            .setPositiveButton(R.string.update_install) { _, _ -> updateManager.completeUpdate() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun requestPlayReview() {
        if (reviewPrefs.getBoolean("requested", false)) return
        val manager = ReviewManagerFactory.create(this)
        manager.requestReviewFlow().addOnSuccessListener(this) { info ->
            if (!this.isFinishing && this.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                && !reviewPrefs.getBoolean("requested", false)) {
                reviewPrefs.edit().putBoolean("requested", true).apply()
                manager.launchReviewFlow(this, info)
            }
        }
    }

    private fun recordCalendarDraft() {
        val today = java.time.LocalDate.now().toEpochDay()
        val firstDay = reviewPrefs.getLong("firstDay", today)
        reviewPrefs.edit().putLong("firstDay", firstDay)
            .putBoolean("multipleDays", reviewPrefs.getBoolean("multipleDays", false) || today != firstDay)
            .putInt("drafts", (reviewPrefs.getInt("drafts", 0) + 1).coerceAtMost(3)).apply()
    }

    private var editing = false
    private var busy = false
    private var loadingDialog: AlertDialog? = null
    private val backToSources = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showHome()
    }

    private val cameraAuthority get() = "$packageName.camera"
    private var pendingCaptureUri: Uri? = null
    private var imageUri: Uri? = null
    private var attachment: ImageAttachment? = null
    private var loadImageJob: Job? = null
    private var extractJob: Job? = null
    private val editor by lazy { findViewById<EditText>(R.id.editTextText) }
    private val create by lazy { findViewById<Button>(R.id.createEventButton) }
    private val error by lazy { findViewById<TextView>(R.id.errorText) }
    private val preview by lazy { findViewById<ImageView>(R.id.imagePreview) }
    private val remove by lazy { findViewById<ImageButton>(R.id.removeImageButton) }
    private val reportButton by lazy { findViewById<Button>(R.id.reportBugButton) }
    private val resetAiSettingsButton by lazy { findViewById<Button>(R.id.resetAiSettingsButton) }
    private val pickImage = registerForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) useSelectedImage(uri)
    }
    private val takePicture = registerForActivityResult(TakePicture()) { captured ->
        val uri = pendingCaptureUri ?: return@registerForActivityResult
        pendingCaptureUri = null
        if (captured) useSelectedImage(uri) else deleteCameraPhoto(uri)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pendingImage", imageUri?.toString())
        outState.putString("pendingCapture", pendingCaptureUri?.toString())
        outState.putBoolean("editing", editing)
        outState.putBoolean("resumeExtraction", busy)
        // The view hierarchy restores the editor after onCreate. Keep input for interrupted requests.
        if (busy) outState.putCharSequence("draftText", SpannedString(editor.text))
        if (reportButton.visibility == View.VISIBLE) {
            outState.putCharSequence("reportableError", findViewById<TextView>(R.id.errorText).text)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                showHome()
                true
            }
            R.id.action_settings -> {
                val intent = Intent(this, SettingsActivitiy::class.java)
                startActivity(intent)
                true
            }
            R.id.action_report_bug -> {
                reportBug()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun reportBug() {
        val email = getString(R.string.bug_report_email)
        val subject = getString(R.string.bug_report_subject, BuildConfig.VERSION_NAME)
        val draft = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$email?subject=${Uri.encode(subject)}"))
        try {
            startActivity(draft)
        } catch (_: ActivityNotFoundException) {
            AlertDialog.Builder(this)
                .setTitle(R.string.report_bug)
                .setMessage(getString(R.string.bug_report_no_mail, email))
                .setPositiveButton(R.string.copy_email_address) { _, _ ->
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Email", email))
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // initialize ad
        CoroutineScope(Dispatchers.IO).launch {
            // Initialize the Google Mobile Ads SDK on a background thread.
            MobileAds.initialize(this@MainActivity) {}
        }
        val adView = findViewById<com.google.android.gms.ads.AdView>(R.id.adView)
        // Start loading the ad in the background.
        val adRequest = AdRequest.Builder().build()
        adView.loadAd(adRequest)


        onBackPressedDispatcher.addCallback(this, backToSources)
        findViewById<Button>(R.id.fromClipboardButton).setOnClickListener { createFromClipboard() }
        findViewById<Button>(R.id.manualButton).setOnClickListener {
            clearImage()
            editor.text.clear()
            showEditor()
        }
        reportButton.setOnClickListener { reportBug() }
        resetAiSettingsButton.setOnClickListener {
            AppPreferencesConfig.getSharedPreferences(this).edit()
                .putString(AppPreferencesConfig.KEY_MODEL, AppPreferencesConfig.DEFAULT_MODEL)
                .putString(AppPreferencesConfig.KEY_API_KEY, null)
                .apply()
            error.text = ""
            resetAiSettingsButton.visibility = View.GONE
            reportButton.visibility = View.GONE
        }
        listOf(R.id.fromImageButton, R.id.chooseImageButton).forEach { id ->
            findViewById<Button>(id).setOnClickListener {
                pickImage.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
            }
        }
        listOf(R.id.fromCameraButton, R.id.cameraImageButton).forEach { id ->
            findViewById<Button>(id).setOnClickListener { launchCamera() }
        }
        remove.setOnClickListener { clearImage() }
        create.setOnClickListener { extractEventAndOpenCalendar() }
        if (savedInstanceState == null) {
            renderScreen()
            handleInputIntent(intent)
        } else {
            pendingCaptureUri = savedInstanceState.getString("pendingCapture")?.let(Uri::parse)
            editing = savedInstanceState.getBoolean("editing")
            renderScreen()
            editor.setText(savedInstanceState.getCharSequence("draftText"))
            val resume = savedInstanceState.getBoolean("resumeExtraction")
            val savedUri = savedInstanceState.getString("pendingImage")
            if (savedUri != null) importImage(Uri.parse(savedUri), submit = resume)
            else if (resume) extractEventAndOpenCalendar()
            savedInstanceState.getCharSequence("reportableError")?.let {
                error.text = it
                reportButton.visibility = View.VISIBLE
            }
        }
    }

    private fun renderScreen() {
        val showSources = !editing && !busy
        findViewById<View>(R.id.sourceActions).visibility = if (showSources) View.VISIBLE else View.GONE
        findViewById<LinearLayout>(R.id.mainContent).gravity = if (showSources) Gravity.BOTTOM else Gravity.TOP
        findViewById<View>(R.id.manualEditor).visibility = if (showSources) View.GONE else View.VISIBLE
        backToSources.isEnabled = !showSources
        supportActionBar?.setDisplayHomeAsUpEnabled(!showSources)
        supportActionBar?.setTitle(if (showSources) R.string.app_name else R.string.edit_event)
    }

    private fun showEditor() {
        editing = true
        renderScreen()
    }

    private fun showHome() {
        extractJob?.cancel()
        clearImage()
        editor.text.clear()
        editing = false
        setExtracting(false)
    }

    private fun launchCamera() {
        val file = try {
            val directory = File(cacheDir, "camera").apply { mkdirs() }
            File.createTempFile("photo-", ".jpg", directory)
        } catch (e: IOException) {
            Log.w("MainActivity", "Could not prepare camera photo", e)
            error.setText(R.string.camera_file_failed)
            return
        }
        val uri = FileProvider.getUriForFile(this, cameraAuthority, file)
        pendingCaptureUri = uri
        try {
            takePicture.launch(uri)
        } catch (_: ActivityNotFoundException) {
            pendingCaptureUri = null
            deleteCameraPhoto(uri)
            error.setText(R.string.camera_unavailable)
        }
    }

    private fun useSelectedImage(uri: Uri) {
        if (imageUri != null) editor.text.clear()
        importImage(uri)
    }

    private fun deleteCameraPhoto(uri: Uri?) {
        if (uri?.authority != cameraAuthority) return
        val segments = uri.pathSegments
        if (segments.size != 2 || segments[0] != "camera") return
        val filename = segments[1]
        if (filename.startsWith("photo-") && filename.endsWith(".jpg") && '/' !in filename) {
            contentResolver.delete(uri, null, null)
        }
    }

    override fun onDestroy() {
        loadingDialog?.dismiss()
        if (isFinishing) {
            deleteCameraPhoto(pendingCaptureUri)
            deleteCameraPhoto(imageUri)
        }
        super.onDestroy()
    }

    private fun createFromClipboard() {
        clearImage()
        editor.text.clear()
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        if (clip != null && clip.itemCount > 0) {
            val item = clip.getItemAt(0)
            val uri = item.uri
            val styled = styledInput(item.text, item.htmlText)
            val isImage = uri?.scheme == "content" && (clip.description.hasMimeType("image/*") ||
                runCatching { contentResolver.getType(uri)?.startsWith("image/") }.getOrNull() == true)
            if (isImage) {
                editor.setText(styled)
                importImage(uri)
                return
            }
            val text = styled ?: uri?.takeIf { it.scheme in listOf("https", "http") }?.toString()
            if (!text.isNullOrBlank()) {
                editor.setText(text)
                extractEventAndOpenCalendar()
                return
            }
        }
        error.setText(R.string.empty_clipboard)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN) return
        setIntent(intent)
        deleteCameraPhoto(pendingCaptureUri)
        pendingCaptureUri = null
        showHome()
        handleInputIntent(intent)
    }

    private fun handleInputIntent(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            editor.setText(intent.sharedInput())
            if (uri == null) {
                error.setText(R.string.image_read_failed)
                reportButton.visibility = View.VISIBLE
            } else importImage(uri)
            return
        }
        val sharedText = when (intent.action) {
            Intent.ACTION_SEND -> when (intent.type) {
                "text/plain", "text/html" -> intent.sharedInput()
                else -> return
            }
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            else -> return
        }
        editor.setText(sharedText)
        if (sharedText != null) extractEventAndOpenCalendar() else error.setText(R.string.error_no_shared_text)
    }

    private fun clearImage() {
        loadImageJob?.cancel()
        deleteCameraPhoto(imageUri)
        imageUri = null
        attachment = null
        preview.setImageDrawable(null)
        findViewById<View>(R.id.attachmentPanel).visibility = View.GONE
        editor.setHint(R.string.text_hint)
        create.isEnabled = true
        error.text = ""
        reportButton.visibility = View.GONE
    }

    private fun importImage(uri: Uri, submit: Boolean = !editing) {
        clearImage()
        imageUri = uri
        findViewById<View>(R.id.attachmentPanel).visibility = View.VISIBLE
        editor.setHint(R.string.image_note_hint)
        create.isEnabled = false
        if (submit) setExtracting(true) else error.setText(R.string.reading_image)
        loadImageJob = lifecycleScope.launch {
            try {
                val image = readImageAttachment(applicationContext, uri)
                attachment = image
                preview.setImageBitmap(image.bitmap)
                error.text = ""
                if (submit && busy) extractEventAndOpenCalendar() else create.isEnabled = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MainActivity", "Could not read selected image", e)
                if (submit) {
                    showEditor()
                    setExtracting(false)
                }
                error.setText(R.string.image_read_failed)
                reportButton.visibility = View.VISIBLE
            }
        }
    }

    private fun setExtracting(busy: Boolean) {
        findViewById<View>(R.id.attachmentSources).isEnabled = !busy
        remove.isEnabled = !busy
        create.isEnabled = !busy && (imageUri == null || attachment != null)
        editor.isEnabled = !busy
        this.busy = busy
        renderScreen()
        if (busy && loadingDialog == null) {
            loadingDialog = MaterialAlertDialogBuilder(this)
                .setTitle(R.string.extracting_event)
                .setView(R.layout.dialog_event_loading)
                .setNegativeButton(android.R.string.cancel) { _, _ -> cancelExtraction() }
                .setOnCancelListener { cancelExtraction() }
                .show().also { it.setCanceledOnTouchOutside(false) }
        } else if (!busy) {
            loadingDialog?.dismiss()
            loadingDialog = null
        }
    }

    private fun cancelExtraction() {
        extractJob?.cancel()
        editing = true
        setExtracting(false)
    }

    private fun extractEventAndOpenCalendar() {
        val text = editor.text.toCalendarText()
        val image = attachment
        if (text.isBlank() && image == null) {
            error.setText(R.string.no_text_entered)
            return
        }
        error.text = ""
        reportButton.visibility = View.GONE
        setExtracting(true)
        extractJob = lifecycleScope.launch {
            try {
                val launchData = withContext(Dispatchers.IO) { extractEvent(text, image) }
                showEditor()
                openCalendarAddEvent(launchData)
            } catch (e: NoEventDetailsException) {
                showEditor()
                error.setText(R.string.nothing_found)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showEditor()
                val message = getString(R.string.error_trying_to_create_event, e.localizedMessage)
                val model = AppPreferencesConfig.getSharedPreferences(this@MainActivity)
                    .getString(AppPreferencesConfig.KEY_MODEL, AppPreferencesConfig.DEFAULT_MODEL)
                val endpoint = AppPreferencesConfig.getSharedPreferences(this@MainActivity)
                    .getString(AppPreferencesConfig.KEY_ENDPOINT, AppPreferencesConfig.DEFAULT_ENDPOINT)
                error.text = if (endpoint == AppPreferencesConfig.DEFAULT_ENDPOINT && model != AppPreferencesConfig.DEFAULT_MODEL) {
                    getString(R.string.error_reset_ai_settings, message)
                } else {
                    message
                }
                resetAiSettingsButton.visibility = if (endpoint == AppPreferencesConfig.DEFAULT_ENDPOINT && model != AppPreferencesConfig.DEFAULT_MODEL) View.VISIBLE else View.GONE
                reportButton.visibility = View.VISIBLE
            } finally {
                if (isActive) setExtracting(false)
            }
        }
    }

    private suspend fun extractEvent(text: String, image: ImageAttachment?): CalendarLaunchData {
        val sharedPrefs = AppPreferencesConfig.getSharedPreferences(this)
        val endpoint = sharedPrefs.getString(AppPreferencesConfig.KEY_ENDPOINT, AppPreferencesConfig.DEFAULT_ENDPOINT)
        val defaultKey = if (endpoint == AppPreferencesConfig.DEFAULT_ENDPOINT) BundledApiKey.value else null
        val apiKey = sharedPrefs.getString(AppPreferencesConfig.KEY_API_KEY, null) ?: defaultKey
        Log.d("MainActivity", "Using endpoint: $endpoint")
        Log.d("MainActivity", "API key available: ${!apiKey.isNullOrEmpty()}")

        if (apiKey.isNullOrEmpty()) {
            throw Exception("No API key available. Please set up your OpenAI API key.")
        }

        val keepLangsDefault = AppPreferencesConfig.defaultKeepLanguageFor(resources)
        val autoTranslateToDefault = AppPreferencesConfig.defaultAutoTranslateTo(resources)
        val keepLangs = sharedPrefs.getString(AppPreferencesConfig.KEY_KEEP_LANGUAGE_FOR, keepLangsDefault) ?: keepLangsDefault
        val autoTranslateTo = sharedPrefs.getString(AppPreferencesConfig.KEY_AUTO_TRANSLATE_TO, autoTranslateToDefault) ?: autoTranslateToDefault
        val model = sharedPrefs.getString(AppPreferencesConfig.KEY_MODEL, AppPreferencesConfig.DEFAULT_MODEL)!!
        val reasoningEffort = sharedPrefs.getString(AppPreferencesConfig.KEY_REASONING_EFFORT, AppPreferencesConfig.DEFAULT_REASONING_EFFORT)
            ?: AppPreferencesConfig.DEFAULT_REASONING_EFFORT
        val forceJson = sharedPrefs.getBoolean(AppPreferencesConfig.KEY_FORCE_JSON, AppPreferencesConfig.DEFAULT_FORCE_JSON)

        val promptSettings = PromptSettings(
            endpoint = endpoint ?: AppPreferencesConfig.DEFAULT_ENDPOINT,
            apiKey = apiKey,
            model = model,
            reasoningEffort = reasoningEffort,
            forceJson = forceJson,
            keepLanguageFor = keepLangs,
            autoTranslateTo = autoTranslateTo,
        )

        Log.d("MainActivity", "Extracting calendar details with model $model")
        val properEvent = extractEventFromInput(
            text = text,
            settings = promptSettings,
            descriptionFormatter = { summary, original ->
                val source = getString(R.string.original_text_description, original)
                if (summary.isBlank()) source else "$summary\n\n$source"
            },
            imageDataUrl = image?.dataUrl(),
            encodeDetail = { region -> image?.detailDataUrl(region) },
        )
        return buildCalendarLaunchData(properEvent)
    }

    private fun openCalendarAddEvent(launchData: CalendarLaunchData) {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            if (launchData.title.isNotBlank()) putExtra(CalendarContract.Events.TITLE, launchData.title)
            if (launchData.description.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, launchData.description)
            launchData.startTimeEpochMillis?.let { putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it) }
            if (launchData.allDay) {
                putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
                // Calendar editors need UTC to interpret the exclusive end as midnight.
                putExtra(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            } else if (launchData.startTimeZoneId != null) {
                putExtra(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getTimeZone("GMT" + launchData.startTimeZoneId))
            }
            if (launchData.endTimeEpochMillis != null) {
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, launchData.endTimeEpochMillis)
            }
            if (launchData.location != null) {
                putExtra(CalendarContract.Events.EVENT_LOCATION, launchData.location)
            }
            if (!launchData.allDay && launchData.endTimeZoneId != null) {
                putExtra(CalendarContract.Events.EVENT_END_TIMEZONE, TimeZone.getTimeZone("GMT" + launchData.endTimeZoneId))
            }
        }
        
        Log.d("MainActivity", "Starting calendar activity...")
        
        try {
            startActivity(intent)
            recordCalendarDraft()
            Log.d("MainActivity", "Calendar activity started successfully")
        } catch (e: Exception) {
            Log.e("MainActivity", "Failed to start calendar activity: ${e.message}", e)
            throw Exception("Cannot open calendar app: ${e.message}")
        }
    }
}
