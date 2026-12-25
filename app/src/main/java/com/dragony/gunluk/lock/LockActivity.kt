package com.dragony.gunluk.lock

import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.dragony.gunluk.R
import com.dragony.gunluk.data.GnlPrefs
import com.dragony.gunluk.ui.GnlBaseActivity
import com.dragony.gunluk.ui.GnlGlass
import com.dragony.gunluk.ui.gnlAlpha
import com.dragony.gunluk.ui.gnlColor
import com.dragony.gunluk.ui.gnlDp
import com.dragony.gunluk.ui.gnlDpf
import com.dragony.gunluk.ui.gnlPressSpring

/**
 * The PIN screen. MODE_UNLOCK is shown over the app when the lock is on (optionally with the
 * fingerprint / face prompt); MODE_SET, MODE_VERIFY and MODE_CHANGE are opened from Settings
 * and return RESULT_OK on success. Only a custom keypad, no EditText.
 */
class LockActivity : GnlBaseActivity() {

    override val isLockScreen = true

    companion object {
        const val EXTRA_MODE = "gnl_lock_mode"
        const val MODE_UNLOCK = 0
        const val MODE_SET = 1
        const val MODE_VERIFY = 2
        const val MODE_CHANGE = 3

        fun intent(ctx: Context, mode: Int): Intent =
            Intent(ctx, LockActivity::class.java).putExtra(EXTRA_MODE, mode)

        private const val MAX_TRIES = 5
        private const val WAIT_MS = 30_000L
        private const val RED = 0xFFFF3B30.toInt()

        private const val STEP_CURRENT = 0
        private const val STEP_NEW = 1
        private const val STEP_REPEAT = 2

        private const val KEY_BIO_DONE = "gnl_lock_bio_done"

        // Kept for the whole process so leaving and reopening the screen does not reset them.
        @Volatile private var wrongTries = 0
        @Volatile private var waitUntil = 0L
    }

    private var mode = MODE_UNLOCK
    private var step = STEP_CURRENT
    private val typed = StringBuilder()
    private var firstPin: String? = null
    private var busy = false

    private lateinit var titleView: TextView
    private lateinit var message: TextView
    private lateinit var dotsRow: LinearLayout
    private lateinit var keypad: LinearLayout
    private val dots = ArrayList<View>()
    private val keys = ArrayList<View>()

    private val handler = Handler(Looper.getMainLooper())
    private var tick: Runnable? = null

    private var biometricPrompt: BiometricPrompt? = null
    private var bioAutoDone = false
    private var bioShowing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getIntExtra(EXTRA_MODE, MODE_UNLOCK)
        if (mode !in MODE_UNLOCK..MODE_CHANGE) mode = MODE_UNLOCK
        bioAutoDone = savedInstanceState?.getBoolean(KEY_BIO_DONE, false) ?: false
        setContentView(R.layout.gnl_activity_lock)
        if (mode == MODE_UNLOCK && !GnlLock.isEnabled(this)) {
            // The lock was turned off meanwhile: nothing to unlock.
            GnlLock.markUnlocked()
            GnlLock.lockShowing = false
            finish()
            return
        }

        val content = findViewById<LinearLayout>(R.id.gnl_lock_content)
        val close = findViewById<ImageView>(R.id.gnl_lock_close)
        val side = gnlDp(24)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.gnl_lock_root)) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            content.setPadding(
                bars.left + side, bars.top + gnlDp(56), bars.right + side, bars.bottom + gnlDp(24),
            )
            (close.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.topMargin = bars.top + gnlDp(8)
                lp.marginStart = bars.left + gnlDp(20)
                close.layoutParams = lp
            }
            insets
        }

        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)
        findViewById<View>(R.id.gnl_lock_icon_tile).background = GnlGlass.card(this, 24f)
        findViewById<ImageView>(R.id.gnl_lock_icon).imageTintList = ColorStateList.valueOf(accent)

        titleView = findViewById(R.id.gnl_lock_title)
        message = findViewById(R.id.gnl_lock_message)
        dotsRow = findViewById(R.id.gnl_lock_dots)
        keypad = findViewById(R.id.gnl_lock_keypad)

        if (mode != MODE_UNLOCK) {
            close.visibility = View.VISIBLE
            close.background = GnlGlass.circle(this)
            close.gnlPressSpring()
            close.setOnClickListener { cancelAndFinish() }
        }

        if (mode == MODE_UNLOCK && biometricAllowed()) setUpBiometric()

        buildDots()
        buildKeypad()

        step = when (mode) {
            MODE_SET -> STEP_NEW
            else -> STEP_CURRENT
        }
        showStep()
        if (isWaiting()) startWaitCountdown()

        onBackPressedDispatcher.addCallback(this) {
            if (mode == MODE_UNLOCK) {
                moveTaskToBack(true)
            } else {
                cancelAndFinish()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_BIO_DONE, bioAutoDone)
    }

    override fun onResume() {
        super.onResume()
        if (mode == MODE_UNLOCK && !bioAutoDone && biometricPrompt != null && !isWaiting()) {
            bioAutoDone = true
            window.decorView.post { if (!isFinishing && !isDestroyed) showBiometric() }
        }
    }

    override fun onStop() {
        super.onStop()
        // Coming back to the lock later shows the fingerprint prompt again.
        if (!bioShowing && !isChangingConfigurations) bioAutoDone = false
    }

    override fun onDestroy() {
        tick?.let { handler.removeCallbacks(it) }
        tick = null
        handler.removeCallbacksAndMessages(null)
        if (mode == MODE_UNLOCK) GnlLock.lockShowing = false
        super.onDestroy()
    }

    /* ---------------- Steps ---------------- */

    private fun showStep() {
        titleView.setText(
            when (step) {
                STEP_NEW -> if (mode == MODE_CHANGE) R.string.gnl_lock_title_new_change else R.string.gnl_lock_title_new
                STEP_REPEAT -> R.string.gnl_lock_title_repeat
                else -> if (mode == MODE_UNLOCK) R.string.gnl_lock_title_unlock else R.string.gnl_lock_title_current
            }
        )
        showHint()
        typed.setLength(0)
        updateDots(false)
    }

    private fun showHint() {
        message.setTextColor(gnlColor(R.attr.gnl_textMuted, Color.GRAY))
        message.setText(
            when (step) {
                STEP_NEW -> R.string.gnl_lock_hint_new
                STEP_REPEAT -> R.string.gnl_lock_hint_repeat
                else -> when (mode) {
                    MODE_VERIFY -> R.string.gnl_lock_hint_verify
                    MODE_CHANGE -> R.string.gnl_lock_hint_change
                    else -> R.string.gnl_lock_hint_unlock
                }
            }
        )
    }

    private fun showError(text: String) {
        message.setTextColor(RED)
        message.text = text
    }

    private fun submit() {
        val pin = typed.toString()
        when (step) {
            STEP_CURRENT -> {
                if (GnlLock.check(this, pin)) {
                    wrongTries = 0
                    if (mode == MODE_CHANGE) {
                        step = STEP_NEW
                        showStep()
                    } else {
                        succeed()
                    }
                } else {
                    wrongTries++
                    typed.setLength(0)
                    wrongFeedback()
                    if (wrongTries >= MAX_TRIES) {
                        wrongTries = 0
                        waitUntil = SystemClock.elapsedRealtime() + WAIT_MS
                        startWaitCountdown()
                    } else {
                        showError(getString(R.string.gnl_lock_wrong))
                    }
                }
            }
            STEP_NEW -> {
                firstPin = pin
                step = STEP_REPEAT
                showStep()
            }
            else -> {
                if (pin == firstPin) {
                    firstPin = null
                    GnlLock.setPin(this, pin)
                    succeed()
                } else {
                    firstPin = null
                    step = STEP_NEW
                    titleView.setText(
                        if (mode == MODE_CHANGE) R.string.gnl_lock_title_new_change else R.string.gnl_lock_title_new
                    )
                    typed.setLength(0)
                    wrongFeedback()
                    showError(getString(R.string.gnl_lock_mismatch))
                }
            }
        }
    }

    private fun succeed() {
        busy = true
        if (mode == MODE_UNLOCK) {
            GnlLock.markUnlocked()
            GnlLock.lockShowing = false
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        } else {
            setResult(RESULT_OK)
            finish()
        }
    }

    private fun cancelAndFinish() {
        setResult(RESULT_CANCELED)
        finish()
    }

    /* ---------------- Too many tries ---------------- */

    private fun isWaiting(): Boolean = SystemClock.elapsedRealtime() < waitUntil

    private fun startWaitCountdown() {
        tick?.let { handler.removeCallbacks(it) }
        setKeypadEnabled(false)
        typed.setLength(0)
        updateDots(false)
        val r = object : Runnable {
            override fun run() {
                val left = waitUntil - SystemClock.elapsedRealtime()
                if (left <= 0L) {
                    tick = null
                    setKeypadEnabled(true)
                    showHint()
                    return
                }
                val secs = ((left + 999L) / 1000L).toInt()
                showError(getString(R.string.gnl_lock_wait, secs))
                handler.postDelayed(this, 250L)
            }
        }
        tick = r
        r.run()
    }

    private fun setKeypadEnabled(on: Boolean) {
        keys.forEach { it.isEnabled = on }
        keypad.animate().alpha(if (on) 1f else 0.4f).setDuration(200L).start()
    }

    /* ---------------- Dots ---------------- */

    private fun buildDots() {
        dotsRow.removeAllViews()
        dots.clear()
        val size = gnlDp(14)
        repeat(GnlLock.PIN_LENGTH) { i ->
            val dot = View(this)
            dot.layoutParams = LinearLayout.LayoutParams(size, size).apply {
                if (i > 0) marginStart = gnlDp(18)
            }
            dot.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            dotsRow.addView(dot)
            dots += dot
        }
    }

    private fun updateDots(animateLast: Boolean) {
        val accent = gnlColor(R.attr.gnl_accent, Color.BLUE)
        val primary = gnlColor(R.attr.gnl_textPrimary, Color.BLACK)
        val n = typed.length
        dots.forEachIndexed { i, dot ->
            val filled = i < n
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (filled) {
                    setColor(accent)
                } else {
                    setColor(gnlColor(R.attr.gnl_glassFill, Color.TRANSPARENT))
                    setStroke(gnlDpf(1.5f).toInt().coerceAtLeast(1), gnlAlpha(primary, 0.35f))
                }
            }
            if (animateLast && filled && i == n - 1) {
                dot.scaleX = 0.5f
                dot.scaleY = 0.5f
                dot.animate().scaleX(1f).scaleY(1f).setDuration(260L)
                    .setInterpolator(OvershootInterpolator(3f)).start()
            }
        }
        dotsRow.contentDescription = getString(R.string.gnl_lock_dots_desc, n, GnlLock.PIN_LENGTH)
    }

    private fun wrongFeedback() {
        if (Build.VERSION.SDK_INT >= 30) {
            dotsRow.performHapticFeedback(HapticFeedbackConstants.REJECT)
        } else {
            dotsRow.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
        val d = gnlDpf(14f)
        ObjectAnimator.ofFloat(dotsRow, View.TRANSLATION_X, 0f, d, -d, d * 0.7f, -d * 0.7f, d * 0.35f, -d * 0.35f, 0f)
            .apply {
                duration = 460L
                interpolator = DecelerateInterpolator()
                start()
            }
        updateDots(false)
    }

    /* ---------------- Keypad ---------------- */

    private fun buildKeypad() {
        keypad.removeAllViews()
        keys.clear()
        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("bio", "0", "del"),
        )
        rows.forEachIndexed { r, labels ->
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { if (r > 0) topMargin = gnlDp(14) }
            labels.forEach { label ->
                val key = layoutInflater.inflate(R.layout.gnl_lock_key, row, false) as FrameLayout
                val digit = key.findViewById<TextView>(R.id.gnl_lock_key_digit)
                val icon = key.findViewById<ImageView>(R.id.gnl_lock_key_icon)
                when (label) {
                    "bio" -> {
                        if (mode == MODE_UNLOCK && biometricPrompt != null) {
                            icon.setImageResource(R.drawable.gnl_ic_fingerprint)
                            icon.imageTintList = ColorStateList.valueOf(gnlColor(R.attr.gnl_accent, Color.BLUE))
                            icon.visibility = View.VISIBLE
                            key.contentDescription = getString(R.string.gnl_lock_biometric)
                            styleKey(key)
                            key.setOnClickListener {
                                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                showBiometric()
                            }
                        } else {
                            key.visibility = View.INVISIBLE
                            key.isClickable = false
                            key.isFocusable = false
                        }
                    }
                    "del" -> {
                        icon.setImageResource(R.drawable.gnl_ic_backspace)
                        icon.visibility = View.VISIBLE
                        key.contentDescription = getString(R.string.gnl_lock_backspace)
                        styleKey(key)
                        key.setOnClickListener {
                            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            backspace()
                        }
                        key.setOnLongClickListener {
                            if (busy || typed.isEmpty()) return@setOnLongClickListener false
                            typed.setLength(0)
                            updateDots(false)
                            true
                        }
                    }
                    else -> {
                        digit.text = label
                        key.contentDescription = label
                        styleKey(key)
                        key.setOnClickListener {
                            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onDigit(label[0])
                        }
                    }
                }
                row.addView(key)
            }
            keypad.addView(row)
        }
    }

    private fun styleKey(key: View) {
        key.background = GnlGlass.circle(this)
        key.gnlPressSpring(0.88f)
        keys += key
        ViewCompat.setAccessibilityDelegate(key, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
            }
        })
    }

    private fun onDigit(c: Char) {
        if (busy || isWaiting() || typed.length >= GnlLock.PIN_LENGTH) return
        if (message.currentTextColor == RED && tick == null) showHint()
        typed.append(c)
        updateDots(true)
        if (typed.length == GnlLock.PIN_LENGTH) {
            busy = true
            handler.postDelayed({
                busy = false
                if (!isFinishing && !isDestroyed) submit()
            }, 160L)
        }
    }

    private fun backspace() {
        if (busy || isWaiting() || typed.isEmpty()) return
        typed.setLength(typed.length - 1)
        updateDots(false)
    }

    /* ---------------- Fingerprint / face ---------------- */

    private fun biometricAllowed(): Boolean =
        GnlPrefs.biometricOn(this) && try {
            BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                BiometricManager.BIOMETRIC_SUCCESS
        } catch (e: Exception) {
            false
        }

    private fun setUpBiometric() {
        biometricPrompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    bioShowing = false
                    wrongTries = 0
                    if (!isFinishing && !isDestroyed) succeed()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    bioShowing = false
                }

                override fun onAuthenticationFailed() {
                    // the prompt shows its own "not recognized" and stays open
                }
            },
        )
    }

    private fun showBiometric() {
        val prompt = biometricPrompt ?: return
        if (bioShowing || busy || isWaiting()) return
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.gnl_lock_bio_title))
            .setSubtitle(getString(R.string.gnl_lock_bio_subtitle))
            .setNegativeButtonText(getString(R.string.gnl_lock_bio_use_pin))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .build()
        try {
            bioShowing = true
            prompt.authenticate(info)
        } catch (e: Exception) {
            bioShowing = false
        }
    }
}
