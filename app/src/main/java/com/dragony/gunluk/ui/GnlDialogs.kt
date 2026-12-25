package com.dragony.gunluk.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.dragony.gunluk.R

/**
 * Liquid Glass dialogs: a solid-backed glass card that pops in (scale + fade) over a soft dim.
 * Every dialog closes by itself when its screen is destroyed.
 */
object GnlDialogs {

    /** iOS system red, for destructive buttons and icons. */
    @ColorInt
    internal const val RED: Int = 0xFFFF3B30.toInt()

    private const val CARD_RADIUS = 28f

    /**
     * "Delete this entry?" style question. [destructive] makes the confirm pill red (trash icon),
     * otherwise it uses the accent (info icon). [onConfirm] runs after the dialog closes.
     */
    fun confirm(
        activity: Activity,
        title: String,
        message: String,
        confirmText: String,
        destructive: Boolean = true,
        onConfirm: () -> Unit,
    ): Dialog = confirmWithIcon(
        activity, title, message, confirmText, destructive,
        if (destructive) R.drawable.gnl_ic_trash else R.drawable.gnl_ic_info,
        onConfirm,
    )

    /** Same as [confirm] with a chosen icon in the tile. */
    fun confirmWithIcon(
        activity: Activity,
        title: String,
        message: String,
        confirmText: String,
        destructive: Boolean,
        @DrawableRes icon: Int,
        onConfirm: () -> Unit,
    ): Dialog {
        val root = activity.layoutInflater.inflate(R.layout.gnl_edit_dialog_confirm, FrameLayout(activity), false)
        val card = root.findViewById<View>(R.id.gnl_edit_confirm_card)
        card.background = cardBackground(activity)

        val tint = if (destructive) RED else activity.gnlColor(R.attr.gnl_accent, Color.BLUE)
        root.findViewById<View>(R.id.gnl_edit_confirm_icon_tile).background = GnlGlass.iconTile(activity, tint, 26f)
        root.findViewById<ImageView>(R.id.gnl_edit_confirm_icon).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(tint)
        }
        root.findViewById<TextView>(R.id.gnl_edit_confirm_title).text = title
        val messageView = root.findViewById<TextView>(R.id.gnl_edit_confirm_message)
        messageView.text = message
        messageView.visibility = if (message.isBlank()) View.GONE else View.VISIBLE

        val cancel = root.findViewById<TextView>(R.id.gnl_edit_confirm_cancel)
        cancel.background = GnlGlass.pill(activity)
        val ok = root.findViewById<TextView>(R.id.gnl_edit_confirm_ok)
        ok.text = confirmText
        ok.background = if (destructive) redPill(activity) else GnlGlass.accentPill(activity)
        listOf(cancel, ok).forEach {
            asButton(it)
            it.gnlPressSpring(0.95f)
        }

        val dialog = show(activity, root, card, editable = false)
        cancel.setOnClickListener { dialog.dismiss() }
        ok.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }
        return dialog
    }

    /* ---------------- Building blocks (used by EditActivity's sheets too) ---------------- */

    /** Opaque window color under the glass so text stays readable over any screen. */
    internal fun cardBackground(ctx: Context, radiusDp: Float = CARD_RADIUS): Drawable {
        val solid = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = ctx.gnlDpf(radiusDp)
            setColor(ctx.gnlColor(android.R.attr.colorBackground, Color.WHITE))
        }
        return LayerDrawable(arrayOf(solid, GnlGlass.card(ctx, radiusDp)))
    }

    internal fun redPill(ctx: Context): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = ctx.gnlDpf(999f)
        setColor(RED)
    }

    /** TalkBack reads the view as a button. */
    internal fun asButton(v: View) {
        ViewCompat.setAccessibilityDelegate(v, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
            }
        })
    }

    /**
     * Shows [root] in a borderless dialog with a dim behind and pops [card] in.
     * [editable] lets EditTexts inside take focus and bring up the keyboard
     * ([showKeyboard] opens it right away).
     */
    internal fun show(
        activity: Activity,
        root: View,
        card: View,
        editable: Boolean,
        showKeyboard: Boolean = false,
    ): Dialog {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        dialog.setCanceledOnTouchOutside(true)

        val owner = activity as? LifecycleOwner
        val observer = object : LifecycleEventObserver {
            override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                if (event == Lifecycle.Event.ON_DESTROY && dialog.isShowing) {
                    dialog.setOnDismissListener(null)
                    dialog.dismiss()
                }
            }
        }
        owner?.lifecycle?.addObserver(observer)
        dialog.setOnDismissListener { owner?.lifecycle?.removeObserver(observer) }

        if (activity.isFinishing || activity.isDestroyed) return dialog
        dialog.show()
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.CENTER)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(if (activity.gnlIsNight()) 0.55f else 0.32f)
            if (editable) {
                w.clearFlags(
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                )
                val state = if (showKeyboard) {
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                } else {
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                }
                w.setSoftInputMode(state or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
        }
        card.alpha = 0f
        card.scaleX = 0.9f
        card.scaleY = 0.9f
        card.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(320L)
            .setInterpolator(OvershootInterpolator(1.3f))
            .start()
        return dialog
    }
}
