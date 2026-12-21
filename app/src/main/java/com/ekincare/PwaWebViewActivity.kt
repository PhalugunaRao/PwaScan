package com.ekincare

import androidx.lifecycle.lifecycleScope
import android.Manifest
import android.content.Intent
import androidx.databinding.DataBindingUtil
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebView.setWebContentsDebuggingEnabled
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ekincare.R
import com.ekincare.databinding.WebActivityBinding
import com.ekincare.ui.RootedDeviceWarningActivity
import com.ekincare.utils.JavaScriptCodeBuilder
import com.ekincare.utils.JavaScriptEvaluator
import com.ekincare.utils.JavaScriptInterfaceee
import com.ekincare.utils.NetworkUtil
import com.ekincare.utils.PaymentHandler
import com.ekincare.utils.MfaManager
import com.ekincare.utils.PaymentResponseData
import com.ekincare.utils.PermissionAllowDialog
import com.ekincare.utils.PermissionUtil.Companion.PERMISSIONS_ACTIVITY
import com.ekincare.utils.PermissionUtil.Companion.PERMISSIONS_BOTH
import com.ekincare.utils.PermissionUtil.Companion.PERMISSIONS_CAMERA
import com.ekincare.utils.PermissionUtil.Companion.PERMISSIONS_LOCATION
import com.ekincare.utils.PermissionUtil.Companion.PERMISSIONS_STORAGE
import com.ekincare.utils.PwaKeys
import com.ekincare.utils.PwaPermissionManager
import com.ekincare.utils.ReusableChromeClient
import com.ekincare.utils.ReusableDownloadListener
import com.ekincare.utils.ReusableWebViewClient
import com.ekincare.utils.TrustedPwa
import com.ekincare.utils.SecurityUtils
import com.ekincare.utils.WebViewMethodHandler
import com.ekincare.utils.initialLoadUrl
import com.ekincare.utils.isDeviceSecure
import com.ekincare.utils.remove
import com.ekincare.utils.show
import com.ekincare.utils.whiteStatus
import com.razorpay.PaymentData
import com.razorpay.PaymentResultWithDataListener
import com.ekincare.sec.Attestation
import com.ekincare.sec.EnvGuard
import com.ekincare.sec.BootState
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import android.webkit.ServiceWorkerController
import android.webkit.ServiceWorkerClient
import com.ekincare.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class PwaWebViewActivity : AppCompatActivity() ,
    JavaScriptInterfaceee.CallbackListener,
    PaymentResultWithDataListener,
    PermissionAllowDialog.PermissionCloseListener,
    PermissionAllowDialog.PermissionListener {
        lateinit var binding: WebActivityBinding
        var redirectPage = ""
        var deeplinkUrl: String? = null
        var appLinkData: Uri? = null
        var extraParams = JSONObject()
        var type: String? = ""
        var title: String? = ""
        var message: String? = ""
        var customerId: String? = ""
        var payloadData: JSONObject? = null
        var deviceId: String? = null
        var bundle: Bundle? = null
        val GOOGLE_FIT_PERMISSIONS_REQUEST_CODE = 100
        private lateinit var webViewMethodHandler: WebViewMethodHandler
        private val REQUEST_CODE_CONFIRM_DEVICE_CREDENTIALS = 22
        private val SECURITY_SETTING_REQUEST_CODE = 233
        private val CAMERA_STORAGE_PERMISSION_REQUEST_CODE = 6
        private val CAMERA_PERMISSION_REQUEST_CODE = 3
        private val STORAGE_PERMISSION_REQUEST_CODE = 2
        private val MY_PERMISSIONS_REQUEST_ACTIVITY_RECOGNITION = 3001
        private lateinit var webView: WebView
        private var appInBackground = false


        private val paymentHandler: PaymentHandler by lazy {
            PaymentHandler(webView)
        }
        private val permissionRequestCode = 1

        private lateinit var permissionManager: PwaPermissionManager

        private val REQUEST_LOCATION_SETTINGS = 10

        private var webChromeClient2: ReusableChromeClient? = null

        override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
            super.onActivityResult(requestCode, resultCode, data)
            if (resultCode == RESULT_OK) {
                if (requestCode == PwaKeys.GPS_REQUEST) {
                    if (permissionManager.isLocationEnabled()) {
                        permissionManager.getLocation()
                    } else {
                        permissionManager.checkLocationSettings()
                    }
                } else {
                    if (requestCode == GOOGLE_FIT_PERMISSIONS_REQUEST_CODE) {
                        val javascriptCode: String = JavaScriptCodeBuilder.buildCode2(
                            JavaScriptCodeBuilder.createGFConnectJsonData().toString(),
                        )
                        JavaScriptEvaluator.evaluateJavascript(
                            binding.webviewPwa,
                            javascriptCode,
                        ) { value ->
                            // Handle the result returned by JavaScript
                        }
                    } else {
                        webChromeClient2?.onActivityResult(requestCode, resultCode, data)
                    }
                }
            } else {
                if (requestCode == REQUEST_CODE_CONFIRM_DEVICE_CREDENTIALS) {
                    MfaManager(this).authenticationInProgress = false
                    MfaManager(this).authenticationPromptShown = false
                    if (resultCode == RESULT_OK) {
                        finish()
                    } else {
                        if (isDeviceSecure(this)) {
                            Handler(Looper.getMainLooper()).postDelayed({ MfaManager(this).showAuthenticationPrompt() }, 1000)
                        }
                    }
                } else {
                    webChromeClient2?.onActivityResult(requestCode, resultCode, data)
                }
            }
        }

        private val monitorHandler = android.os.Handler(android.os.Looper.getMainLooper())
        private val monitorCheck = object : Runnable {
            override fun run() {
                EnvGuard.requireLiveMonitor()
                monitorHandler.postDelayed(this, 1000L)
            }
        }

        override fun onResume() {
            super.onResume()
            // Re-check: Frida/hooks are often attached after launch.
            EnvGuard.guard(this, deep = true)
            verifyDeviceAccess()
            if (!isFinishing) verifyBeforeAccess()
            if (!BuildConfig.DEBUG) {
                EnvGuard.setForeground(true)
                monitorHandler.removeCallbacks(monitorCheck)
                monitorCheck.run()
            }
            MfaManager(this).authenticationPromptShown = false
        }

        override fun onPause() {
            monitorHandler.removeCallbacks(monitorCheck)
            EnvGuard.setForeground(false)
            super.onPause()
            appInBackground = true
        }

        override fun onStart() {
            super.onStart()
        }

        override fun onRequestPermissionsResult(
            requestCode: Int,
            permissions: Array<String>,
            grantResults: IntArray,
        ) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults)
            when (requestCode) {
                CAMERA_PERMISSION_REQUEST_CODE -> {
                    val cameraPermission = Manifest.permission.CAMERA
                    val cameraPermissionGranted =
                        grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    if (cameraPermissionGranted) {
                        permissionManager.storageJs(PwaKeys.CAMERA, PwaKeys.GRANTED)
                    } else {
                        permissionManager.storageJs(PwaKeys.CAMERA, PwaKeys.DENIED)
                        checkUserRequestedDontAskAgain(cameraPermission)
                    }
                }
                STORAGE_PERMISSION_REQUEST_CODE -> {
                    val readMediaImagesPermission = if (PwaKeys.VERSION > 32) {
                        Manifest.permission.READ_MEDIA_IMAGES
                    } else {
                        Manifest.permission.READ_EXTERNAL_STORAGE
                    }
                    val readMediaImagesPermissionGranted =
                        grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    if (readMediaImagesPermissionGranted) {
                        permissionManager.storageJs(PwaKeys.STORAGE, PwaKeys.GRANTED)
                    } else {
                        permissionManager.storageJs(PwaKeys.STORAGE, PwaKeys.DENIED)
                        checkUserRequestedDontAskAgain(readMediaImagesPermission)
                    }
                }
                CAMERA_STORAGE_PERMISSION_REQUEST_CODE -> {
                    val cameraPermission = Manifest.permission.CAMERA
                    val cameraPermissionGranted =
                        grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    val storagePermissionGranted =
                        grantResults.size > 1 && grantResults[1] == PackageManager.PERMISSION_GRANTED
                    permissionManager.storageJs(PwaKeys.CAMERA, if (cameraPermissionGranted) PwaKeys.GRANTED else PwaKeys.DENIED)
                    permissionManager.storageJs(PwaKeys.STORAGE, if (storagePermissionGranted) PwaKeys.GRANTED else PwaKeys.DENIED)

                    if (cameraPermissionGranted && storagePermissionGranted) {
                        // Both camera and storage permissions granted
                    } else {
                        if (cameraPermissionGranted) {
                        } else {
                            checkUserRequestedDontAskAgain(cameraPermission)
                        }
                    }
                }
                permissionRequestCode -> {
                    if (permissions.contains(Manifest.permission.ACCESS_FINE_LOCATION) &&
                        permissions.contains(Manifest.permission.ACCESS_COARSE_LOCATION)
                    ) {
                        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                            permissionManager.checkLocationSettings()
                        } else {
                            permissionManager.showPermissionDeniedDialog()
                        }
                    } else {
                    }
                }
            }
        }

    private fun verifyDeviceAccess() {
        if (EnvGuard.isCompromised(this)) endUnsafeSession()
        when (EnvGuard.bootVerdict) {
            // Explicit tamper (unlocked bootloader / failed verified boot) is a strong local signal.
            BootState.Verdict.UNSAFE -> endUnsafeSession(unverified = true)
            // UNAVAILABLE is normal on genuine devices: RKP chains omit the self-signed root, older
            // devices lack a Google-rooted chain. Do not block locally; the server Play Integrity
            // verdict is the real gate (Attestation / PlayIntegrityGate).
            BootState.Verdict.UNAVAILABLE, BootState.Verdict.VERIFIED_BOOT -> Unit
        }
        if (!EnvGuard.ensureWatchdog(this)) endUnsafeSession(unverified = true)
        // libkc withholds the start URL when its own checks fail or it was stubbed out.
        if (initialLoadUrl().isEmpty()) endUnsafeSession(unverified = true)
    }

    private fun endUnsafeSession(unverified: Boolean = false, clearSession: Boolean = true, blocked: Boolean = false): Nothing {
        // Cleanup must never prevent termination. The warning lives in a separate process.
        try {
            if (::webView.isInitialized) {
                runCatching {
                    webView.stopLoading()
                    webView.clearHistory()
                    if (clearSession) webView.clearCache(true)
                    (webView.parent as? android.view.ViewGroup)?.removeView(webView)
                    webView.destroy()
                }
            }
            // Temporary hardware provisioning errors must not erase the user's stored session.
            if (clearSession) {
                EnvGuard.endSession(this) // synchronous wipe + incident marker; the clears below are async
                runCatching { android.webkit.WebStorage.getInstance().deleteAllData() }
                runCatching {
                    val cookies = CookieManager.getInstance()
                    cookies.removeAllCookies(null)
                    cookies.flush()
                }
            }
            startActivity(Intent(this, RootedDeviceWarningActivity::class.java)
                .putExtra("unverified", unverified)
                .putExtra("device_blocked", blocked)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        } finally {
            android.os.Process.killProcess(android.os.Process.myPid())
            kotlin.system.exitProcess(0)
        }
    }

    fun mfa() {
        val mfaManager = MfaManager(this)
        mfaManager.performMfa()
    }

        private fun checkUserRequestedDontAskAgain(permission: String) {
            val rationalFlag = !shouldShowRequestPermissionRationale(permission)
            if (rationalFlag) {
                // The user has denied the permission and selected "Don't ask again"
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            }
        }



        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(null)
            whiteStatus(this)
            this.window.statusBarColor = ContextCompat.getColor(this, R.color.white)
            // Block repackaged / re-signed APKs. Skipped in debug (debug keystore has a different cert).
            // End the process, not just the screen, so nothing stays alive to attach to (VAPT F-1 root cause b).
            // Before any WebView exists: finish a session wipe a previous incident did not complete.
            EnvGuard.finishPendingCleanup(this)
            if (!BuildConfig.DEBUG && !SecurityUtils.isSignatureValid(this, SecurityUtils.APP_SIGNATURE_HASHES)) {
                EnvGuard.closeProcess()
            }
            EnvGuard.guard(this, deep = true) // Frida/hooks: every release build, ends session + kills on hit
            verifyDeviceAccess()

            binding = DataBindingUtil.setContentView(this, R.layout.web_activity)
            mfa()
            webView = binding.webviewPwa
            webViewMethodHandler = WebViewMethodHandler()
            permissionManager = PwaPermissionManager(this, binding.webviewPwa)

            try {
                val extras = intent.extras
                extras?.apply {
                    deeplinkUrl = getString("deeplink_url")
                }
            } catch (_: Exception) {
            }
            val appLinkIntent = intent
            appLinkData = appLinkIntent.data
            var userAgent = "Mozilla/5.0 (Windows NT 6.1) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/41.0.2228.0 Safari/537.36"
            binding.webviewPwa.isLongClickable = true
            binding.webviewPwa.setOnLongClickListener { true }
            binding.webviewPwa.settings.javaScriptCanOpenWindowsAutomatically = false
            binding.webviewPwa.settings.setSupportMultipleWindows(false)
            CookieManager.getInstance().setAcceptThirdPartyCookies(binding.webviewPwa, false)
            binding.webviewPwa.settings.apply {
                useWideViewPort = true
                loadWithOverviewMode = true
                javaScriptEnabled = true
                allowFileAccess = false
                safeBrowsingEnabled = true
                binding.webviewPwa.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                loadsImagesAutomatically = true
                builtInZoomControls = true
                displayZoomControls = false
                loadWithOverviewMode = true
                databaseEnabled = true
                domStorageEnabled = true
                allowContentAccess = false
                cacheMode = WebSettings.LOAD_DEFAULT
                userAgent = userAgent
                setGeolocationEnabled(true)
                allowFileAccessFromFileURLs = false
                allowUniversalAccessFromFileURLs = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }

            webChromeClient2 = ReusableChromeClient(this)

            binding.webviewPwa.apply {
                setWebContentsDebuggingEnabled(false)
                clearHistory()
                clearFormData()
                // clearCache(true)
                clearSslPreferences()
                val bridge = JavaScriptInterfaceee(applicationContext, this@PwaWebViewActivity)
                if (!TrustedPwa.install(this, bridge)) {
                    android.widget.Toast.makeText(this@PwaWebViewActivity,
                        "Update Android System WebView or Chrome to continue.", android.widget.Toast.LENGTH_LONG).show()
                    finish()
                    return
                }
                val pinnedClient = ReusableWebViewClient(this@PwaWebViewActivity)
                webViewClient = pinnedClient
                // The PWA's service worker fetches skip WebViewClient; send them through the same pinned path.
                ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
                    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? =
                        pinnedClient.shouldInterceptRequest(null, request)
                })
                val target = deeplinkUrl ?: appLinkData?.toString()
                val start = target?.takeIf(TrustedPwa::accepts) ?: initialLoadUrl()
                pendingUrl = start
                visibility = View.INVISIBLE
                setDownloadListener(
                    ReusableDownloadListener(
                        this@PwaWebViewActivity,
                        binding.webviewPwa,
                        pinnedClient,
                    ),
                )
                webChromeClient = webChromeClient2
            }



            binding.refresh.setOnClickListener {
                if (NetworkUtil.isNetworkAvailable(this)) {
                    if (canAccessPwa()) webView.reload() else navigate(initialLoadUrl())
                    CoroutineScope(Dispatchers.Main).launch {
                        delay(1000)
                        binding.noConnectionLayout.remove()
                    }
                }
            }
        }


        override fun onNewIntent(intent: Intent) {
            super.onNewIntent(intent)
            verifyDeviceAccess()
            setIntent(intent)  // Update the intent held by the activity
            handleIntent(intent)
        }
        private fun handleIntent(intent: Intent?) {
            intent?.let {
                val url = it.getStringExtra("deeplink_url")
                CoroutineScope(Dispatchers.Main).launch {
                    loadUrlData(url ?: "")
                }
            }
        }

        fun handleLocationSettings() {
            permissionManager.checkLocationSettings()
        }


        private suspend fun loadUrlData(url: String) {
            withContext(Dispatchers.Main) {
                navigate(url.takeIf(TrustedPwa::accepts) ?: initialLoadUrl())
            }
        }

        fun reloadLoadUrl() {
            runOnUiThread {
                binding.webviewPwa.clearCache(true)
                binding.webviewPwa.clearHistory()
                navigate(initialLoadUrl())
            }
        }
        fun getWebView(): WebView {
            return webView
        }

        override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_BACK -> {
                        if (!canAccessPwa()) return super.onKeyDown(keyCode, event)
                        if (binding.webviewPwa.canGoBack()) {
                            binding.webviewPwa.goBack()
                        } else {
                            if ((appLinkData.toString() != "null" || !deeplinkUrl.isNullOrEmpty()) &&
                                !binding.webviewPwa.canGoBack()){
                                CoroutineScope(Dispatchers.Main).launch {
                                    loadUrlData(initialLoadUrl())

                                    delay(500) // Add a small delay to ensure URL is loaded (you can adjust this value)
                                    binding.webviewPwa.clearHistory()

                                    deeplinkUrl= null
                                    appLinkData= null
                                }
                            }else {
                                finish()
                            }
                        }
                        dismissKeyboard()

                        return true
                    }
                }
            }
            return super.onKeyDown(keyCode, event)
        }

        private fun dismissKeyboard() {
            val inputMethodManager =
                getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            inputMethodManager.hideSoftInputFromWindow(binding.webviewPwa.windowToken, 0)
        }



        fun handleError() {
            if (NetworkUtil.isNetworkAvailable(this)) {
                binding.noConnectionLayout.remove()
            } else {
                binding.noConnectionLayout.show()
            }
        }

        override fun onNativewMethod(data: String?) {
            if (!canAccessPwa() || !TrustedPwa.accepts(webView.url) || !EnvGuard.allowProtectedAccess(this)) return
            webViewMethodHandler.handleOnNativeMethod(this, data)
        }



        /**
         * The server refused an API call for lack of a pass (401 attestation_required); the PWA asks
         * for a fresh one and retries once it hears back. A failed Google verdict ends the session.
         */
        fun reattest() {
            runOnUiThread {
                replyPending = true
                verifyBeforeAccess(force = true)
            }
        }

        private var pendingUrl: String? = null
        private var replyPending = false
        private var checking = false
        private var retryDialog: android.app.AlertDialog? = null
        private var renewal: kotlinx.coroutines.Job? = null
        @Volatile private var verified = false

        internal fun canAccessPwa() = BuildConfig.DEBUG || (verified && Attestation.isFresh())

        private fun navigate(url: String) {
            pendingUrl = url
            verifyBeforeAccess()
        }

        private fun verifyBeforeAccess(force: Boolean = false) {
            if (checking || retryDialog != null || isFinishing || isDestroyed) return
            if (BuildConfig.DEBUG || (!force && canAccessPwa())) {
                allowNavigation()
                return
            }
            checking = true
            verified = false
            renewal?.cancel()
            webView.visibility = View.INVISIBLE
            webView.onPause()
            findViewById<android.widget.ProgressBar>(R.id.verification_progress).visibility = View.VISIBLE
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) { Attestation.attest(applicationContext) }
                checking = false
                if (isFinishing || isDestroyed) return@launch
                findViewById<android.widget.ProgressBar>(R.id.verification_progress).visibility = View.GONE
                when (result) {
                    Attestation.Result.PASSED -> {
                        verified = true
                        allowNavigation()
                        renewal = lifecycleScope.launch {
                            delay(Attestation.refreshInMs())
                            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                                verifyBeforeAccess(force = true)
                            }
                        }
                    }
                    Attestation.Result.BLOCKED -> endUnsafeSession(blocked = true)
                    Attestation.Result.REFUSED -> endUnsafeSession(unverified = true)
                    Attestation.Result.FAILED -> {
                        retryDialog = android.app.AlertDialog.Builder(this@PwaWebViewActivity)
                            .setMessage(R.string.integrity_unavailable)
                            .setCancelable(false)
                            .setPositiveButton(R.string.integrity_retry) { _, _ ->
                                retryDialog = null
                                verifyBeforeAccess(force = true)
                            }
                            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                            .show()
                    }
                }
            }
        }

        private fun allowNavigation() {
            webView.onResume()
            webView.visibility = View.VISIBLE
            if (replyPending) {
                replyPending = false
                val reply = JSONObject().put("action", "reattested")
                    .put("payload", JSONObject().put("ok", true))
                JavaScriptEvaluator.evaluateJavascript(webView, JavaScriptCodeBuilder.buildCode2(reply.toString()))
            }
            pendingUrl?.let {
                pendingUrl = null
                webView.loadUrl(it)
            }
        }

        override fun onDestroy() {
            verified = false
            retryDialog?.dismiss()
            super.onDestroy()
        }

        fun startPayment(paymentData: PaymentResponseData) {
            paymentHandler.startPayment(this,paymentData)
        }

        override fun onPaymentSuccess(razorpayPaymentID: String?, paymentData: PaymentData?) {
            paymentHandler.handlePaymentSuccess(razorpayPaymentID, paymentData)
        }

        override fun onPaymentError(code: Int, response: String?, paymentData: PaymentData?) {
            paymentHandler.handlePaymentFailure(code)
        }

        fun storageJs(permissionName: String, permissionStatus: String) {
            val javascriptCode: String = JavaScriptCodeBuilder.buildCode2(
                JavaScriptCodeBuilder.permissionJsonData(permissionName, permissionStatus).toString(),
            )
            println("=====javascriptCode$javascriptCode")
            JavaScriptEvaluator.evaluateJavascript(
                binding.webviewPwa,
                javascriptCode,
            ) { value ->
                // Handle the result returned by JavaScript
            }
        }

        override fun onCLose(type: String) {
            when {
                type.equals(PERMISSIONS_LOCATION, true) -> {
                    permissionManager.locationFailed(PwaKeys.DENIED)
                }
                type.equals(PERMISSIONS_STORAGE, true) -> {
                    permissionManager.storageJs(PwaKeys.STORAGE, PwaKeys.PROMPT)
                }
                type.equals(PERMISSIONS_CAMERA, true) -> {
                    permissionManager.storageJs(PwaKeys.CAMERA, PwaKeys.PROMPT)
                }
                type.equals(PERMISSIONS_BOTH, true) -> {
                    permissionManager.storageJs(PwaKeys.STORAGE, PwaKeys.PROMPT)
                    permissionManager.storageJs(PwaKeys.CAMERA, PwaKeys.PROMPT)
                }
            }
        }
        override fun permissionGrant(type: String) {
            when {
                type.equals(PERMISSIONS_ACTIVITY, true) -> {
                    permissionManager.isActivityRecognitionPermissionGranted(this)
                }
                type.equals(PERMISSIONS_BOTH, true) -> {
                    if (!permissionManager.hasCameraPermission() && !permissionManager.hasStoragePermission()) {
                        permissionManager.requestCameraAndStoragePermissions()
                    } else {
                        permissionManager.storageJs(PwaKeys.STORAGE, PwaKeys.GRANTED)
                        permissionManager.storageJs(PwaKeys.CAMERA, PwaKeys.GRANTED)
                    }
                }
                type.equals(PERMISSIONS_LOCATION, true) -> {
                    if (!permissionManager.checkLocationPermissions()) {
                        permissionManager.requestLocationPermissions()
                    } else {
                        permissionManager.checkLocationSettings()
                    }
                }
                type.equals(PERMISSIONS_CAMERA, true) -> {
                    if (!permissionManager.hasCameraPermission()) {
                        permissionManager.requestCameraPermissions()
                    } else {
                        permissionManager.storageJs(PwaKeys.CAMERA, PwaKeys.GRANTED)
                    }
                }
                type.equals(PERMISSIONS_STORAGE, true) -> {
                    if (!permissionManager.hasStoragePermission()) {
                        permissionManager.requestStoragePermission()
                    } else {
                        permissionManager.storageJs(PwaKeys.STORAGE, PwaKeys.GRANTED)
                    }
                }
            }
        }
    }
