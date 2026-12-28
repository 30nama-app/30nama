package app.nama30.tv

import android.app.Activity
import android.app.Dialog
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.core.content.getSystemService
import androidx.core.widget.doAfterTextChanged

/** A text field with the TV's own keyboard, which also brings its microphone. `end` is empty while typing. */
fun askText(activity: Activity, value: String, answer: (text: String, end: String) -> Unit): Dialog {
    val dialog = Dialog(activity, R.style.Theme_Nama_Typing)
    val field = EditText(activity)
    var finished = false
    fun finish(end: String) {
        if (finished) return
        finished = true
        answer(field.text.toString(), end)
        dialog.dismiss()
    }
    field.apply {
        setText(value)
        setSelection(value.length)
        textSize = 24f
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        val space = (24 * resources.displayMetrics.density).toInt()
        setPadding(space, space / 2, space, space / 2)
        doAfterTextChanged { if (!finished) answer(it.toString(), "") }
        setOnEditorActionListener { _, _, event ->
            if (event == null || event.action == KeyEvent.ACTION_DOWN) finish("done")
            true
        }
    }
    dialog.setContentView(field)
    dialog.setOnDismissListener { finish("cancel") }
    dialog.window?.apply {
        setLayout(MATCH_PARENT, WRAP_CONTENT)
        setGravity(Gravity.TOP)
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
    }
    dialog.show()
    field.requestFocus()
    // Some TVs ignore the wish above.
    field.postDelayed({ if (dialog.isShowing) activity.getSystemService<InputMethodManager>()?.showSoftInput(field, 0) }, 200)
    return dialog
}
